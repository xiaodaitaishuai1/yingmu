package com.aiyifan.app.core.sync

import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.security.MessageDigest
import java.security.SecureRandom

private const val MAX_FRAME = 4 * 1024 * 1024
private val secretFormat = Regex("[a-f0-9]{64}")
private val random = SecureRandom()

internal fun ByteArray.hexString(): String = joinToString("") { "%02x".format(it) }

internal fun lanSecret(): String = ByteArray(32).also(random::nextBytes).hexString()

internal fun sameSecret(a: String, b: String): Boolean =
    MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

internal fun DataInputStream.readFrame(limit: Int = MAX_FRAME): String {
    val size = readInt()
    require(size in 1..limit)
    return ByteArray(size).also { readFully(it) }.decodeToString(throwOnInvalidSequence = true)
}

internal fun DataOutputStream.writeFrame(value: String) {
    val bytes = value.toByteArray()
    require(bytes.size in 1..MAX_FRAME)
    writeInt(bytes.size)
    write(bytes)
    flush()
}

internal data class LanAddress(val ip: InetAddress, val port: Int) {
    init {
        require(ip.address.size == 4 && ip.isSiteLocalAddress && port in 1024..65535)
    }
}

internal class LanPeer(val address: LanAddress, val pin: String, val secret: String) {
    init {
        require(secretFormat.matches(pin) && secretFormat.matches(secret))
    }

    fun encode() = "ymtv:1|${address.ip.hostAddress}|${address.port}|$pin|$secret"

    companion object {
        fun parse(value: String): LanPeer {
            require(value.length <= 192)
            val parts = value.split('|')
            require(parts.size == 5 && parts.first() == "ymtv:1")
            // Never resolve a hostname supplied by a QR code.
            val octets = parts[1].split('.')
            require(octets.size == 4)
            val bytes = octets.map {
                val n = it.toInt()
                require(n in 0..255 && n.toString() == it)
                n.toByte()
            }.toByteArray()
            return LanPeer(LanAddress(InetAddress.getByAddress(bytes), parts[2].toInt()), parts[3], parts[4])
        }
    }
}

/** Keep the original QR endpoint as a fallback if discovery later becomes unavailable. */
internal class LanRecord(
    val peer: LanPeer,
    val original: LanAddress = peer.address,
    val syncedAt: Long? = null,
) {
    fun encode() = "${peer.encode()}\n${original.ip.hostAddress}|${original.port}\n${syncedAt ?: 0L}"

    companion object {
        fun parse(value: String): LanRecord {
            val lines = value.split('\n')
            val peer = LanPeer.parse(lines.first())
            if (lines.size == 1) return LanRecord(peer)
            require(lines.size == 3)
            val original = LanPeer.parse("ymtv:1|${lines[1]}|${peer.pin}|${peer.secret}").address
            return LanRecord(peer, original, lines.last().toLong().takeIf { it > 0 })
        }
    }
}

internal class LanInvitation(val peer: LanPeer, private val issued: Long) {
    private var used = false

    fun valid(now: Long) = !used && (now - issued) in 0L until 120_000L

    fun consume(secret: String, now: Long): Boolean {
        if (!valid(now) || !sameSecret(peer.secret, secret)) return false
        used = true
        return true
    }
}
