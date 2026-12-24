package com.aiyifan.app.feature.video

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.data.FakeCatalogRepository
import com.aiyifan.app.core.data.anime.AnimeHttpException
import com.aiyifan.app.core.data.anime.AnimeLineKey
import com.aiyifan.app.core.data.anime.AnimePlaybackLine
import com.aiyifan.app.core.data.anime.AnimePlaybackSite
import com.aiyifan.app.core.data.anime.AnimePlaybackSources
import com.aiyifan.app.core.data.anime.AnimeStream
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.startup.AppMode
import com.aiyifan.app.core.startup.StartupSession
import com.aiyifan.app.core.ui.ThemeMode
import com.aiyifan.app.core.ui.ThemePreferenceStore
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AnimePlaybackUiDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun rendersBothThemesAndSwitchesPausedMedia3Playback() {
        val theme = ThemePreferenceStore(context)
        val originalMode = theme.currentMode()
        val clip = File(context.cacheDir, "source-switch-test.mp4")
        instrumentation.context.assets.open("playback-test.mp4").use { input ->
            clip.outputStream().use(input::copyTo)
        }
        StartupSession.mode = AppMode.ONLINE
        try {
            for (mode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
                onMain { theme.select(mode) }
                verifySourceSheetAndSwitch(clip, mode)
            }
        } finally {
            onMain { theme.select(originalMode) }
            StartupSession.mode = null
            clip.delete()
        }
    }

    private fun verifySourceSheetAndSwitch(clip: File, mode: ThemeMode) {
        val episode = Episode("bangumi:900001", "第 1 集", 1, clip.toURI().toString())
        val next = episode.copy(episodeKey = "bangumi:900002", episodeTitle = "第 2 集", uniqueId = 2)
        val detail = VideoDetail("bangumi:900001", "动漫片源切换验证", "", 2, episodes = listOf(episode, next))
        val fixture = PlaybackFixture(clip)
        lateinit var controller: VideoPlaybackController
        lateinit var player: ExoPlayer
        var firstFrameAt = 0L
        onMain {
            AppGraph.videoPlaybackController.release()
            AppGraph.videoPlaybackController.apply {
                openVideo(detail.mediaKey)
                prepare(detail, episode)
                pause()
            }
            player = ExoPlayer.Builder(context).build().apply {
                addListener(object : Player.Listener {
                    override fun onRenderedFirstFrame() {
                        firstFrameAt = SystemClock.elapsedRealtime()
                    }
                })
            }
            val engine = Media3PlaybackEngine(player, null, context)
            controller = VideoPlaybackController(engine, FakeCatalogRepository(), object : PlaybackSession {
                override fun release() = Unit
            }, animeSources = fixture)
            controller.openVideo(detail.mediaKey)
        }
        try {
            ActivityScenario.launch<VideoPlayerActivity>(VideoPlayerActivity.intent(context, detail.mediaKey)).use { scenario ->
                lateinit var activity: VideoPlayerActivity
                scenario.onActivity {
                    activity = it
                    val expected = if (mode == ThemeMode.DARK) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                    assertEquals(expected, it.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)
                    assertTrue(it.findViewById<android.view.View>(R.id.anime_playback_source).isShown)
                    controller.attach(it.findViewById(R.id.playerView))
                    fixture.startTiming()
                    it.lifecycleScope.launch { controller.loadEpisode(detail, episode, startPlaying = true) }
                }
                await { onMain { firstFrameAt >= fixture.startedAt && controller.activeAnimeLine == fixture.main.key } }
                onMain { fixture.record("startup-" + mode.storageValue, firstFrameAt) }
                screenshot("anime-player-${mode.storageValue}")
                scenario.onActivity {
                    controller.pause()
                    controller.seekTo(1_200L)
                    AnimePlaybackSourceSheet(
                        activity, fixture, controller::animeSourceQuery, onAutomatic = {}, onUpdated = {}, onDismissed = {},
                        onLine = { target, line -> activity.lifecycleScope.launch {
                            controller.switchAnimeLine(detail, target, line)
                        } },
                    ).apply {
                        highlight(controller.activeAnimeLine)
                        show()
                        load(detail, episode)
                    }
                }
                awaitNode(context.getString(R.string.anime_source_access_restricted))
                screenshot("anime-source-sheet-${mode.storageValue}")
                val main = awaitNode("测试片源 · 高清主线路一")
                val backup = awaitNode("测试片源 · 高清备用线路二")
                val third = awaitNode("测试片源 · 普通线路三")
                assertTrue(main.isChecked)
                assertFalse(backup.isChecked)
                val backupBounds = bounds(backup)
                val thirdBounds = bounds(third)
                assertTrue(thirdBounds.top >= backupBounds.bottom ||
                    thirdBounds.top == backupBounds.top && thirdBounds.left >= backupBounds.right)
                onMain { fixture.startTiming() }
                assertTrue(backup.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                await { onMain { firstFrameAt >= fixture.startedAt && controller.activeAnimeLine == fixture.backup.key } }
                onMain {
                    assertFalse(controller.playWhenReady)
                    assertEquals(1_200L, controller.currentPositionMs)
                    assertEquals(3, fixture.lookups)
                    fixture.record("manual-" + mode.storageValue, firstFrameAt)
                }
                scenario.onActivity {
                    controller.togglePlayPause()
                    player.seekTo(player.duration - 100L)
                    player.addListener(object : Player.Listener {
                        override fun onPlaybackStateChanged(playbackState: Int) {
                            if (playbackState != Player.STATE_ENDED) return
                            player.removeListener(this)
                            fixture.startTiming()
                            it.lifecycleScope.launch { controller.advanceToNextEpisodeIfEnded() }
                        }
                    })
                }
                await { onMain {
                    firstFrameAt >= fixture.startedAt && controller.activeSession?.episode?.episodeKey == next.episodeKey
                } }
                onMain {
                    assertEquals(fixture.backup.key, controller.activeAnimeLine)
                    fixture.record("next-" + mode.storageValue, firstFrameAt)
                }
                scenario.onActivity {
                    controller.pause()
                    controller.seekTo(1_200L)
                    fixture.startTiming()
                    it.lifecycleScope.launch { controller.switchAnimeLine(detail, next, fixture.broken, 1_200L) }
                }
                await { onMain { firstFrameAt >= fixture.startedAt && controller.activeAnimeLine == fixture.main.key } }
                onMain {
                    assertEquals(1_200L, controller.currentPositionMs)
                    assertFalse(controller.playWhenReady)
                    fixture.record("recovery-" + mode.storageValue, firstFrameAt)
                }
            }
        } finally {
            onMain { controller.release() }
        }
    }

    private fun bounds(node: AccessibilityNodeInfo): Rect = Rect().also(node::getBoundsInScreen)

    private fun awaitNode(label: String): AccessibilityNodeInfo {
        var node: AccessibilityNodeInfo? = null
        await {
            node = instrumentation.uiAutomation.rootInActiveWindow
                ?.findAccessibilityNodeInfosByText(label)
                ?.firstOrNull { it.contentDescription?.toString() == label || it.text?.toString() == label }
            node != null
        }
        return checkNotNull(node)
    }

    private fun await(predicate: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 12_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            if (predicate()) return
            SystemClock.sleep(100L)
        }
        error("Timed out waiting for the anime player or source sheet")
    }

    private fun screenshot(name: String) {
        instrumentation.waitForIdleSync()
        SystemClock.sleep(300L)
        val screenshot = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        File(context.cacheDir, "$name.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG, 100, it) }
        screenshot.recycle()
    }

    private fun <T> onMain(action: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(action) }
        return checkNotNull(result).getOrThrow()
    }

    private class PlaybackFixture(private val clip: File) : AnimePlaybackSources {
        val main = AnimePlaybackLine(AnimeLineKey("fixture", "高清主线路一"), "main")
        val backup = AnimePlaybackLine(AnimeLineKey("fixture", "高清备用线路二"), "backup")
        val broken = AnimePlaybackLine(AnimeLineKey("fixture", "普通线路三"), "third")
        private val lines = listOf(main, backup, broken)
        private var preference: AnimeLineKey? = null
        var lookups = 0
            private set
        var startedAt = 0L
            private set
        private var resolveStartedAt = 0L
        private var resolveFinishedAt = 0L

        fun startTiming() {
            startedAt = SystemClock.elapsedRealtime()
            resolveStartedAt = 0L
            resolveFinishedAt = 0L
        }

        fun record(label: String, firstFrameAt: Long) {
            Log.i("AnimePlaybackFixture", "$label selectionMs=" + (resolveStartedAt - startedAt) +
                " resolveMs=" + (resolveFinishedAt - resolveStartedAt) +
                " renderMs=" + (firstFrameAt - resolveFinishedAt) +
                " firstFrameMs=" + (firstFrameAt - startedAt))
        }

        override suspend fun sites() = listOf(
            AnimePlaybackSite("restricted", "访问受限的站点"),
            AnimePlaybackSite("fixture", "测试片源", tier = 0),
            AnimePlaybackSite("empty", "暂无剧集的站点"),
        )

        override suspend fun lines(detail: VideoDetail, episode: Episode, siteId: String): List<AnimePlaybackLine> {
            lookups++
            return when (siteId) {
                "fixture" -> { delay(50L); lines }
                "restricted" -> { delay(1_800L); throw AnimeHttpException(403) }
                else -> emptyList()
            }
        }

        override suspend fun stream(line: AnimePlaybackLine): AnimeStream? {
            resolveStartedAt = SystemClock.elapsedRealtime()
            delay(25L)
            resolveFinishedAt = SystemClock.elapsedRealtime()
            return if (line == broken) null else AnimeStream(clip.toURI().toString())
        }
        override fun rememberedLine(mediaKey: String): AnimeLineKey? = preference
        override fun rememberLine(mediaKey: String, key: AnimeLineKey) { preference = key }
    }
}
