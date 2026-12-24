package com.aiyifan.app.core.sync

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Date
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

private const val PROVIDER = "AndroidKeyStore"
private const val SERVER = "ymtv.tls.v1"

private fun keyStore() = KeyStore.getInstance(PROVIDER).apply { load(null) }

private fun X509Certificate.pin() =
    MessageDigest.getInstance("SHA-256").digest(encoded).hexString()

internal class LanBinding(directory: File, tv: Boolean) {
    private val alias = if (tv) "ymtv.server.v1" else "ymtv.client.v1"
    private val file = AtomicFile(File(directory, alias))

    private fun key(): SecretKey {
        val stored = keyStore().getKey(alias, null) as? SecretKey
        if (stored != null) return stored
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
            init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            generateKey()
        }
    }

    fun read(): LanRecord? {
        val sealed = try {
            file.readFully()
        } catch (_: FileNotFoundException) {
            return null
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed.copyOfRange(0, 12)))
        return LanRecord.parse(cipher.doFinal(sealed, 12, sealed.size - 12).decodeToString())
    }

    fun write(peer: LanRecord?) {
        if (peer == null) {
            file.delete()
            check(!file.baseFile.exists())
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        check(cipher.iv.size == 12)
        val sealed = cipher.iv + cipher.doFinal(peer.encode().toByteArray())
        val output = file.startWrite()
        try {
            output.write(sealed)
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }
}

internal class LanIdentity : X509ExtendedKeyManager() {
    private val store = keyStore()

    init {
        // Some 32-bit devices interpret AndroidKeyStore's default 2048 end date as expired.
        // Rotate only an unusable identity; a changed certificate requires fresh pairing.
        val existing = store.getCertificate(SERVER) as? X509Certificate
        val legacy = existing?.notBefore?.time == 0L
        if (existing == null || legacy || runCatching { existing.checkValidity() }.isFailure) {
            val now = System.currentTimeMillis()
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, PROVIDER).run {
                initialize(
                    KeyGenParameterSpec.Builder(SERVER, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                        .setCertificateNotBefore(Date(now - TimeUnit.DAYS.toMillis(1)))
                        .setCertificateNotAfter(Date(now + TimeUnit.DAYS.toMillis(365 * 5L)))
                        .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384,
                            KeyProperties.DIGEST_SHA512)
                        .build(),
                )
                generateKeyPair()
            }
        }
    }

    private val certificate = (store.getCertificate(SERVER) as X509Certificate).apply { checkValidity() }
    private val key = store.getKey(SERVER, null) as PrivateKey
    val pin = certificate.pin()
    val tls = SSLContext.getInstance("TLS").apply { init(arrayOf(this@LanIdentity), null, null) }

    override fun chooseServerAlias(type: String, issuers: Array<out Principal>?, socket: Socket?) =
        SERVER.takeIf { type == "EC" }

    override fun chooseEngineServerAlias(type: String, issuers: Array<out Principal>?, engine: SSLEngine?) =
        chooseServerAlias(type, issuers, null)

    override fun getServerAliases(type: String, issuers: Array<out Principal>?) =
        arrayOf(SERVER).takeIf { type == "EC" }

    override fun getPrivateKey(alias: String) = key.takeIf { alias == SERVER }
    override fun getCertificateChain(alias: String) = arrayOf(certificate).takeIf { alias == SERVER }
    override fun getClientAliases(type: String, issuers: Array<out Principal>?): Array<String>? = null
    override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?): String? = null
}

internal fun pinnedTls(pin: String): SSLContext {
    val trust = object : X509TrustManager {
        override fun getAcceptedIssuers() = emptyArray<X509Certificate>()

        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            throw CertificateException()
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            val leaf = chain?.firstOrNull() ?: throw CertificateException()
            if (!sameSecret(pin, leaf.pin())) throw CertificateException()
            leaf.checkValidity()
        }
    }
    return SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
}
