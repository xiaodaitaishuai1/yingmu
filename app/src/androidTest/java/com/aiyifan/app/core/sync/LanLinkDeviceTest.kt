package com.aiyifan.app.core.sync

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LanLinkDeviceTest {
    @Test
    fun pairExchangePersistAndRevokeOverLocalNetwork() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        assumeNotNull(LanNetwork.current(app))
        val directory = File(app.cacheDir, UUID.randomUUID().toString()).apply { mkdirs() }
        val context = object : ContextWrapper(app) {
            override fun getNoBackupFilesDir() = directory
        }
        val receivedTv = CompletableDeferred<String?>()
        val receivedPhone = CompletableDeferred<String>()
        val tv = LanLink(context, true) {
            receivedTv.complete(it)
            "tv"
        }
        val phone = LanLink(context, false) {
            if (it != null) receivedPhone.complete(it)
            "mobile"
        }
        var phase = "start"
        try {
            withTimeout(35_000) {
                tv.start()
                delay(1200)
                assertTrue(tv.qr.value == null)
                tv.showPairing()
                phone.start()
                phase = "first invitation"
                val oldCode = tv.qr.filterNotNull().first()
                tv.hidePairing()
                assertTrue(tv.qr.value == null)
                tv.showPairing()
                phase = "refresh invitation"
                val code = tv.qr.filterNotNull().first { it != oldCode }
                val invite = LanPeer.parse(code)
                phase = "reject old invitation"
                phone.pair(oldCode)
                check(phone.status.first { it.startsWith("二维码已失效") || it.startsWith("配对失败") }.startsWith("二维码已失效"))
                assertTrue(!tv.paired.value && !phone.paired.value)
                phase = "reject wrong pin"
                phone.pair(code.replace(invite.pin, lanSecret()))
                phone.status.first { it.startsWith("配对失败") }
                assertTrue(!tv.paired.value && !phone.paired.value)
                phase = "valid pairing and exchange"
                phone.pair(code)
                assertEquals("mobile", receivedTv.await())
                assertEquals("tv", receivedPhone.await())
                tv.lastSync.filterNotNull().first()
                val before = phone.lastSync.filterNotNull().first()
                assertTrue(phone.bindingSession == tv.bindingSession)
                phase = "manual sync"
                phone.syncNow()
                withTimeout(7_000) { phone.lastSync.filterNotNull().first { it > before } }
                val stored = checkNotNull(LanBinding(directory, false).read())
                assertTrue(stored.syncedAt != null && stored.peer.secret != invite.secret)
                assertTrue(stored.peer.secret == LanBinding(directory, true).read()?.peer?.secret)
                assertTrue(tv.qr.value == null)
                tv.hidePairing()
                phase = "revoke"
                phone.unpair()
                phone.paired.first { !it }
                tv.paired.first { !it }
                assertTrue(runCatching { phone.bindingSession }.isFailure)
                assertTrue(tv.lastSync.value == null && phone.lastSync.value == null)
                assertTrue(LanBinding(directory, false).read() == null && LanBinding(directory, true).read() == null)
            }
        } catch (failure: Exception) {
            throw AssertionError(
                "$phase TV=${tv.status.value} (${tv.failureType}), phone=${phone.status.value} (${phone.failureType})",
                failure,
            )
        } finally {
            phone.stop()
            tv.stop()
            directory.deleteRecursively()
        }
        Unit
    }
}
