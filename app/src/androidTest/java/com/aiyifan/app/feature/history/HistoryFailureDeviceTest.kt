package com.aiyifan.app.feature.history

import android.database.sqlite.SQLiteException
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.View
import androidx.appcompat.app.AppCompatDelegate
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.aiyifan.app.BuildConfig
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.data.CatalogRepository
import com.aiyifan.app.core.data.FakeCatalogRepository
import com.aiyifan.app.core.data.HistoryKind
import com.aiyifan.app.core.download.OfflineDownloadRepository
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.FavoriteVideo
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.model.WatchHistory
import com.aiyifan.app.core.startup.AppMode
import com.aiyifan.app.core.startup.StartupSession
import com.aiyifan.app.feature.collection.CollectionActivity
import com.aiyifan.app.feature.download.FixtureServer
import com.aiyifan.app.feature.main.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class HistoryFailureDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test fun localFailureCanRetryInBothThemes() = withFailingHistory { fixture ->
        val previous = AppCompatDelegate.getDefaultNightMode()
        try {
            for ((theme, mode) in listOf("light" to AppCompatDelegate.MODE_NIGHT_NO, "dark" to AppCompatDelegate.MODE_NIGHT_YES)) {
                instrumentation.runOnMainSync { AppCompatDelegate.setDefaultNightMode(mode) }
                fixture.fail = true
                ActivityScenario.launch(HistoryActivity::class.java).use { scenario ->
                    scenario.onActivity { assertTrue(it.findViewById<View>(R.id.historyError).isShown) }
                    capture("history-error-$theme")
                    scenario.onActivity {
                        fixture.fail = false
                        assertTrue(it.findViewById<View>(R.id.retryButton).performClick())
                        assertFalse(it.findViewById<View>(R.id.historyError).isShown)
                    }
                    capture("history-recovered-$theme")
                    scenario.onActivity {
                        assertTrue(it.findViewById<RecyclerView>(R.id.recycler).adapter!!.itemCount > 0)
                    }
                }
            }
        } finally {
            instrumentation.runOnMainSync { AppCompatDelegate.setDefaultNightMode(previous) }
        }
    }

    @Test fun historyFailureDoesNotBlockMineOrAnime() = withFailingHistory { fixture ->
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.selectDestination(MainActivity.Destination.MINE)
                assertTrue(fixture.readCount > 0)
                if (BuildConfig.ANIME_ENABLED) {
                    it.selectDestination(MainActivity.Destination.ANIME)
                    assertTrue(fixture.readAnime)
                }
                it.selectHome()
            }
        }
    }

    @Test fun fiveHundredFavoritesStillRenderOnHistoryFailure() = withFailingHistory { fixture ->
        ActivityScenario.launch(CollectionActivity::class.java).use { scenario ->
            scenario.onActivity {
                assertEquals(500, it.findViewById<RecyclerView>(R.id.recycler).adapter!!.itemCount)
                assertEquals(500, fixture.checked)
                assertTrue(fixture.latestRead)
                assertTrue("No per-title render", fixture.listReads < 10)
            }
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Test fun offlinePlayFallsBackToFirstAvailableEpisode() = withFailingHistory { fixture ->
        runBlocking {
            val server = FixtureServer(instrumentation.context)
            val downloads = withContext(Dispatchers.Main) { OfflineDownloadRepository(context, fixture) }
            val previousRequirements = withContext(Dispatchers.Main) { downloads.manager.requirements }
            val episode = Episode("first", "1", 1, server.url("/playback-test.mp4"))
            val detail = VideoDetail("qa-history-offline", "离线播放验证", "", 1, episodes = listOf(episode))
            var task: String? = null
            try {
                val id = withContext(Dispatchers.Main) {
                    // 测试源只监听 127.0.0.1，无需外部网络验证。
                    downloads.manager.requirements = androidx.media3.exoplayer.scheduler.Requirements(0)
                    downloads.enqueue(detail, episode, allowMobileOnce = true)
                }
                task = id
                withTimeout(30_000) { while (downloads.playableDownload(id) == null) delay(100) }
                server.close()
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    scenario.onActivity { it.selectDestination(MainActivity.Destination.DOWNLOADS) }
                    withTimeout(10_000) {
                        var clicked = false
                        while (!clicked) {
                            scenario.onActivity { activity ->
                                val list = activity.findViewById<RecyclerView>(R.id.films)
                                val row = list.findViewHolderForAdapterPosition(0)?.itemView
                                val play = row?.findViewById<View>(R.id.playButton)
                                if (play?.contentDescription == context.getString(R.string.download_play_film, detail.title)) {
                                    clicked = play.performClick()
                                }
                            }
                            delay(100)
                        }
                        withContext(Dispatchers.Main) {
                            val player = AppGraph.videoPlaybackController
                            while (player.activeSession?.offlineDownloadId != id || !player.isPlaying) delay(100)
                            player.pause()
                        }
                    }
                    assertTrue(fixture.latestRead)
                    assertTrue(fixture.episodeRead)
                }
            } finally {
                server.close()
                withContext(Dispatchers.Main) {
                    AppGraph.videoPlaybackController.release()
                    downloads.manager.requirements = previousRequirements
                    task?.let { downloads.remove(it) }
                }
            }
        }
    }

    private fun capture(name: String) {
        instrumentation.waitForIdleSync()
        SystemClock.sleep(400)
        val image = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            File(context.filesDir, "$name.png").outputStream().use {
                image.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        } finally {
            image.recycle()
        }
    }

    private fun withFailingHistory(test: (FailingHistory) -> Unit) {
        val original = AppGraph.catalogRepository
        val delegate = AppGraph.javaClass.getDeclaredField("catalogRepository\$delegate").apply { isAccessible = true }.get(AppGraph)
        val value = delegate.javaClass.getDeclaredField("_value").apply { isAccessible = true }
        val mode = StartupSession.mode
        val fixture = FailingHistory()
        try {
            StartupSession.mode = AppMode.ONLINE
            value.set(delegate, fixture)
            test(fixture)
        } finally {
            value.set(delegate, original)
            StartupSession.mode = mode
        }
    }

    private class FailingHistory : CatalogRepository by FakeCatalogRepository() {
        var fail = true
        var readCount = 0
        var readAnime = false
        var latestRead = false
        var episodeRead = false
        override suspend fun resolveDownload(detail: VideoDetail, episode: Episode) = episode
        override suspend fun getEpisodeHistory(mediaKey: String, episodeKey: String): WatchHistory? {
            episodeRead = true
            throw SQLiteException("test")
        }
        var listReads = 0
        var checked = 0
        private val favorites = List(500) {
            FavoriteVideo("m$it", "影片 $it", "", 1, it.toLong())
        }
        override fun getFavorites() = favorites.also { listReads++ }
        override suspend fun checkFavoriteUpdates(mediaKey: String, force: Boolean) { checked++ }

        override suspend fun getHistory(): List<WatchHistory> {
            if (fail) throw SQLiteException("test")
            return listOf(WatchHistory("film", "ep", "观看记录恢复测试", "", 1, 5000, 60000, System.currentTimeMillis()))
        }

        override suspend fun historyCount(kind: HistoryKind): Int {
            readCount++
            throw SQLiteException("test")
        }

        override suspend fun recentHistory(limit: Int, kind: HistoryKind, hiddenAt: Map<String, Long>): List<WatchHistory> {
            if (kind == HistoryKind.ANIME) readAnime = true
            throw SQLiteException("test")
        }

        override suspend fun latestHistory(mediaKeys: Set<String>): Map<String, WatchHistory> {
            latestRead = true
            throw SQLiteException("test")
        }
    }
}
