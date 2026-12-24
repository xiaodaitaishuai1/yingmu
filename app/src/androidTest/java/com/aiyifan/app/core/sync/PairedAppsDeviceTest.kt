package com.aiyifan.app.core.sync

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.platform.app.InstrumentationRegistry
import com.aiyifan.app.BuildConfig
import com.aiyifan.app.core.data.InMemoryFavoriteStore
import com.aiyifan.app.core.data.SqliteWatchHistoryStore
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.model.WatchHistory
import com.aiyifan.app.feature.mine.decodeCode
import com.google.zxing.RGBLuminanceSource
import java.io.File
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in two-process check. Only the ephemeral QR image crosses the test harness. */
class PairedAppsDeviceTest {
    @Test fun roundTrip() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("pairedApps") == "yes")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val name = UUID.randomUUID().toString()
        val directory = File(app.cacheDir, name).apply { mkdirs() }
        val context = object : ContextWrapper(app) {
            override fun getNoBackupFilesDir() = directory
        }
        val tv = BuildConfig.FLAVOR == "tv"
        val history = SqliteWatchHistoryStore(app, name)
        val stars = InMemoryFavoriteStore()
        val sync = WatchSync(app, history, stars)
        val entry = WatchHistory("film", "two", "电影", "", 1, 15000, 75000, 1200)
        val movie = VideoDetail("film", "电影", "", 1)
        val code = File(app.cacheDir, "test-pairing.png")
        lateinit var link: LanLink
        link = LanLink(context, tv) { input -> sync.exchange(input, tv, link.bindingSession) }
        try {
            withTimeout(80_000) {
                link.start()
                if (tv) {
                    history.save(entry)
                    link.showPairing()
                    val qr = pairingBitmap(link.qr.filterNotNull().first(), 520)
                    code.outputStream().use { check(qr.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                    link.lastSync.filterNotNull().first()
                    check(stars.favorites().single().mediaKey == "film")
                    link.hidePairing()
                    code.delete()
                    stars.remove("film")
                    while (history.getHistory().isNotEmpty()) delay(150)
                    link.paired.first { !it }
                } else {
                    stars.toggle(movie, 1000)
                    val bitmap = checkNotNull(BitmapFactory.decodeFile(code.path))
                    code.delete()
                    val pixels = IntArray(bitmap.width * bitmap.height)
                    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                    link.pair(checkNotNull(decodeCode(RGBLuminanceSource(bitmap.width, bitmap.height, pixels))))
                    link.lastSync.filterNotNull().first()
                    check(history.getHistory().single() == entry)
                    link.stop()
                    delay(1200)
                    history.remove(setOf("film"))
                    link.start()
                    while (stars.favorites().isNotEmpty()) delay(150)
                    link.unpair()
                    link.paired.first { !it }
                    delay(1500)
                }
            }
        } finally {
            link.stop()
            code.delete()
            history.close()
            app.deleteDatabase("$name.db")
            directory.deleteRecursively()
        }
        Unit
    }
}
