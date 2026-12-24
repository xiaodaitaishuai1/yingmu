package com.aiyifan.app.feature.shortdrama

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.graphics.drawable.BitmapDrawable
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.feature.main.MainActivity
import com.aiyifan.app.feature.video.VideoPlayerActivity
import com.google.android.material.tabs.TabLayout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Explicit live-service checks; run separately from deterministic unit tests. */
@RunWith(AndroidJUnit4::class)
class ShortDramaDeviceTest {
    @org.junit.Before fun enableOnlineSession() { com.aiyifan.app.core.startup.StartupSession.mode = com.aiyifan.app.core.startup.AppMode.ONLINE }
    @org.junit.After fun clearOnlineSession() { com.aiyifan.app.core.startup.StartupSession.mode = null }
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun navigationKeepsOnlineTabsWithoutLocalMediaEntry() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val tabs = activity.findViewById<TabLayout>(R.id.bottomTabs)
                val expected = if (com.aiyifan.app.BuildConfig.ANIME_ENABLED) {
                    listOf("首页", "短剧", "追番", "下载", "我的")
                } else {
                    listOf("首页", "短剧", "下载", "我的")
                }
                assertEquals(expected, (0 until tabs.tabCount).map { tabs.getTabAt(it)?.text.toString() })
                activity.selectDestination(MainActivity.Destination.MINE)
                activity.supportFragmentManager.executePendingTransactions()
                val rows = activity.findViewById<android.view.ViewGroup>(R.id.contentGroup)
                assertFalse((0 until rows.childCount).any {
                    rows.getChildAt(it).contentDescription == "本地媒体"
                })
            }
            screenshot("mine-without-local-entry")
            scenario.recreate()
            scenario.onActivity {
                assertEquals(MainActivity.Destination.MINE, it.activeDestination)
            }
        }
    }

    @Test fun liveDramaLoadsPlaysSwitchesAndResumes() {
        val store = com.aiyifan.app.core.data.SqliteWatchHistoryStore(context)
        val historyBefore = store.getHistory().associate { it.mediaKey to store.episodeHistories(it.mediaKey) }
        var player: Activity? = null
        var favoriteKey: String? = null
        var addedFavorite = false
        val monitor = instrumentation.addMonitor(VideoPlayerActivity::class.java.name, null, false)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { it.findViewById<TabLayout>(R.id.bottomTabs).getTabAt(1)!!.select() }
                await {
                    var count = 0
                    scenario.onActivity { count = it.findViewById<RecyclerView>(R.id.dramaRecycler)?.adapter?.itemCount ?: 0 }
                    count >= 30
                }
                await {
                    var loaded = false
                    scenario.onActivity {
                        loaded = it.findViewById<RecyclerView>(R.id.dramaRecycler)
                            .findViewHolderForAdapterPosition(0)?.itemView
                            ?.findViewById<ImageView>(R.id.cardPoster)?.drawable is BitmapDrawable
                    }
                    loaded
                }
                screenshot("short-drama-list")
                scenario.onActivity {
                    it.findViewById<RecyclerView>(R.id.dramaRecycler).findViewHolderForAdapterPosition(0)!!.itemView.performClick()
                }
                player = instrumentation.waitForMonitorWithTimeout(monitor, 5_000)
                assertNotNull(player)
                await { mainValue { AppGraph.videoPlaybackController.isPlaying } }
                val detail = mainValue { AppGraph.videoPlaybackController.activeSession!!.detail }
                favoriteKey = detail.mediaKey
                if (!AppGraph.catalogRepository.isFavorite(detail.mediaKey)) {
                    instrumentation.runOnMainSync { player!!.findViewById<View>(R.id.favoriteButton).performClick() }
                    addedFavorite = true
                    assertTrue(AppGraph.catalogRepository.isFavorite(detail.mediaKey))
                }
                assertTrue(detail.episodes.size > 1)
                instrumentation.runOnMainSync {
                    player!!.findViewById<View>(R.id.fullScreenButton).performClick()
                    val next = player!!.findViewById<ImageButton>(R.id.playerNextEpisodeButton)
                    assertTrue(next.isShown)
                    next.performClick()
                }
                await { mainValue {
                    val controller = AppGraph.videoPlaybackController
                    controller.isPlaying && controller.activeSession?.episode?.episodeKey == detail.episodes[1].episodeKey
                } }
                instrumentation.runOnMainSync { AppGraph.videoPlaybackController.seekTo(70_000) }
                await { mainValue { AppGraph.videoPlaybackController.currentPositionMs >= 70_000 } }
                screenshot("short-drama-playback")
                instrumentation.runOnMainSync { AppGraph.videoPlaybackController.pause(); player!!.finish() }
                instrumentation.waitForIdleSync()
                val saved = kotlinx.coroutines.runBlocking { AppGraph.catalogRepository.getHistory() }.first { it.mediaKey == detail.mediaKey }
                assertEquals(detail.episodes[1].episodeKey, saved.episodeKey)
                assertTrue(saved.progressMs >= 70_000)
                val resumed = ActivityScenario.launch<VideoPlayerActivity>(VideoPlayerActivity.intent(context, detail.mediaKey))
                resumed.onActivity { player = it }
                await { mainValue {
                    val controller = AppGraph.videoPlaybackController
                    controller.activeSession?.episode?.episodeKey == saved.episodeKey
                } }
                resumed.close()
            }
        } finally {
            instrumentation.runOnMainSync { player?.finish(); AppGraph.videoPlaybackController.release() }
            if (addedFavorite) favoriteKey?.let { AppGraph.catalogRepository.removeFavorite(it) }
            favoriteKey?.let { key ->
                kotlinx.coroutines.runBlocking { AppGraph.catalogRepository.latestHistory(setOf(key)) }
                store.remove(setOf(key))
                historyBefore[key].orEmpty().forEach(store::save)
            }
            store.close()
            instrumentation.removeMonitor(monitor)
        }
    }

    private fun <T> mainValue(block: () -> T): T {
        var result: T? = null
        instrumentation.runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 45_000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            SystemClock.sleep(250)
        }
        fail("Condition not met within 45 seconds")
    }

    private fun screenshot(name: String) {
        instrumentation.waitForIdleSync()
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        File(context.getExternalFilesDir(null), "$name.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }
}
