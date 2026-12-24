package com.aiyifan.app.feature.video

import android.content.Context
import android.content.ContentValues
import android.provider.MediaStore
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.ImageButton
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import org.junit.Assert.*
import org.junit.Test
import org.junit.Before
import org.junit.After
import org.junit.runner.RunWith
import java.io.File

/** Uses a small deterministic clip, without depending on the catalog or streaming network. */
@RunWith(AndroidJUnit4::class)
class PlaybackDeviceTest {
    @org.junit.Before fun enableOnlineSession() { com.aiyifan.app.core.startup.StartupSession.mode = com.aiyifan.app.core.startup.AppMode.ONLINE }
    @org.junit.After fun clearOnlineSession() { com.aiyifan.app.core.startup.StartupSession.mode = null }
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun onlineFullscreenLockKeepsPlayingAndUnlocks() {
        val clip = File(context.cacheDir, "fullscreen-lock-test.mp4")
        instrumentation.context.assets.open("playback-test.mp4").use { input -> clip.outputStream().use(input::copyTo) }
        val episode = Episode("qa-lock-first", "1", 1, clip.toURI().toString())
        val detail = VideoDetail("qa-fullscreen-lock", "全屏锁定验证", "", 2, episodes = listOf(episode))
        mainValue {
            AppGraph.videoPlaybackController.release()
            AppGraph.videoPlaybackController.apply {
                openVideo(detail.mediaKey)
                prepare(detail, episode)
            }
        }
        try {
            ActivityScenario.launch<VideoPlayerActivity>(VideoPlayerActivity.intent(context, detail.mediaKey)).use { scenario ->
                lateinit var activity: VideoPlayerActivity
                scenario.onActivity { activity = it }
                exerciseFullscreenLock(activity)
            }
        } finally {
            clip.delete()
        }
    }


    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun exerciseFullscreenLock(activity: androidx.appcompat.app.AppCompatActivity) {
        val playerView = mainValue { activity.findViewById<PlayerView>(R.id.playerView) }
        val player = mainValue { playerView.player!! }
        val lock = mainValue { activity.findViewById<android.view.View>(R.id.fullScreenLockButton) }
        val overlay = mainValue { activity.findViewById<android.view.View>(R.id.fullScreenLockOverlay) }
        val unlock = mainValue { activity.findViewById<android.view.View>(R.id.fullScreenUnlockButton) }
        await { player.isPlaying }
        mainValue { activity.findViewById<android.view.View>(R.id.fullScreenButton).performClick() }
        await { activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE }
        // Configuration updates before the system finishes the rotation animation.
        SystemClock.sleep(700L)
        mainValue { playerView.showController() }
        instrumentation.waitForIdleSync()
        lockScreenshot("online-controls")
        tapView(lock)
        await { overlay.visibility == android.view.View.VISIBLE }
        val position = mainValue {
            assertFalse(playerView.useController)
            assertEquals(android.view.View.GONE, unlock.visibility)
            player.currentPosition
        }
        SystemClock.sleep(600L)
        mainValue {
            assertTrue(player.isPlaying)
            assertTrue("Playback continues under the touch lock", player.currentPosition > position)
        }
        tapView(overlay)
        await { unlock.visibility == android.view.View.VISIBLE }
        await { unlock.visibility == android.view.View.GONE }
        mainValue {
            assertEquals(android.view.View.VISIBLE, overlay.visibility)
            assertFalse(playerView.useController)
        }
        repeat(3) {
            tapView(overlay, 0.25f)
            await { unlock.visibility == android.view.View.VISIBLE }
            tapView(overlay, 0.25f)
            await { unlock.visibility == android.view.View.GONE }
        }
        tapView(overlay)
        await { unlock.visibility == android.view.View.VISIBLE }
        lockScreenshot("online-unlock")
        tapView(unlock)
        await { overlay.visibility == android.view.View.GONE }
        mainValue { assertTrue(playerView.useController) }
        tapView(lock)
        await { overlay.visibility == android.view.View.VISIBLE }
        shell("input keyevent KEYCODE_BACK")
        await { activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT }
        SystemClock.sleep(700L)
        mainValue {
            assertFalse(activity.isFinishing)
            assertEquals(android.view.View.GONE, overlay.visibility)
            assertTrue(playerView.useController)
        }
    }

    private fun tapView(view: android.view.View, xFraction: Float = 0.5f) {
        val point = mainValue {
            val location = IntArray(2)
            view.getLocationOnScreen(location)
            (location[0] + view.width * xFraction) to (location[1] + view.height / 2f)
        }
        val now = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            MotionEvent.obtain(now, SystemClock.uptimeMillis(), action, point.first, point.second, 0).also {
                it.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                instrumentation.sendPointerSync(it)
                it.recycle()
            }
        }
        instrumentation.waitForIdleSync()
    }

    private fun lockScreenshot(name: String) {
        instrumentation.waitForIdleSync()
        SystemClock.sleep(300L)
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: error("Screenshot unavailable")
        val file = File(context.getExternalFilesDir(null), "fullscreen-lock-$name.png")
        file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        shell("mkdir -p /data/local/tmp/aiyifan-lock-qa")
        shell("cp ${file.absolutePath} /data/local/tmp/aiyifan-lock-qa/${file.name}")
        file.delete()
    }

    @Before fun preserveHistory() = Unit

    @After fun restoreHistory() {
        instrumentation.runOnMainSync { AppGraph.videoPlaybackController.release() }
        AppGraph.catalogRepository.removeHistory(setOf("qa-fullscreen-lock", "qa-playback", "qa-floating"))
    }

    @Test
    fun nextBrightnessLockAndResume() {
        val clip = File(context.cacheDir, "playback-test.mp4")
        instrumentation.context.assets.open("playback-test.mp4").use { input ->
            clip.outputStream().use(input::copyTo)
        }
        val first = Episode("qa-first", "第一集", 1, clip.toURI().toString())
        val second = first.copy(episodeKey = "qa-second", episodeTitle = "第二集", uniqueId = 2)
        val detail = VideoDetail("qa-playback", "播放器验证", "", 2, episodes = listOf(first, second))
        lateinit var controller: VideoPlaybackController
        instrumentation.runOnMainSync {
            AppGraph.videoPlaybackController.release()
            controller = AppGraph.videoPlaybackController
            controller.openVideo(detail.mediaKey)
            assertTrue(controller.prepare(detail, first))
        }
        var scenario: ActivityScenario<VideoPlayerActivity>? = null
        try {
            scenario = ActivityScenario.launch(VideoPlayerActivity.intent(context, detail.mediaKey))
            await { controller.isPlaying }
            scenario.onActivity { activity ->
                val playerView = activity.findViewById<PlayerView>(R.id.playerView)
                val next = playerView.findViewById<ImageButton>(R.id.playerNextEpisodeButton)
                assertEquals(View.GONE, next.visibility)
                activity.findViewById<View>(R.id.fullScreenButton).performClick()
                assertEquals(View.VISIBLE, next.visibility)
                assertTrue(next.isEnabled)
                next.performClick()
            }
            await { controller.activeSession?.episode?.episodeKey == second.episodeKey && controller.isPlaying }
            scenario.onActivity { activity ->
                val playerView = activity.findViewById<PlayerView>(R.id.playerView)
                assertFalse(playerView.findViewById<ImageButton>(R.id.playerNextEpisodeButton).isEnabled)
                activity.findViewById<View>(R.id.fullScreenBackButton).performClick()
                val now = SystemClock.uptimeMillis()
                val x = playerView.width * 0.2f
                val y = playerView.height * 0.7f
                for ((action, eventTime, touchY) in listOf(
                    Triple(MotionEvent.ACTION_DOWN, now, y),
                    Triple(MotionEvent.ACTION_MOVE, now + 30, y - playerView.height * 0.3f),
                    Triple(MotionEvent.ACTION_UP, now + 60, y - playerView.height * 0.3f),
                )) {
                    MotionEvent.obtain(now, eventTime, action, x, touchY, 0).also {
                        playerView.dispatchTouchEvent(it)
                        it.recycle()
                    }
                }
                assertTrue("Window brightness must change without permission", activity.window.attributes.screenBrightness in 0.01f..1f)
                controller.seekTo(7_000L)
            }
            await { controller.currentPositionMs >= 7_000L }
            scenario.onActivity { it.findViewById<ImageButton>(R.id.fullScreenButton).performClick() }
            SystemClock.sleep(600L)
            shell("input keyevent KEYCODE_SLEEP")
            await { !controller.playWhenReady }
            val lockedPosition = mainValue { controller.currentPositionMs }
            shell("input keyevent KEYCODE_WAKEUP")
            shell("wm dismiss-keyguard")
            assertFalse(mainValue { controller.playWhenReady })
            assertTrue(kotlin.math.abs(mainValue { controller.currentPositionMs } - lockedPosition) < 500L)
            val saved = kotlinx.coroutines.runBlocking { AppGraph.catalogRepository.getHistory() }.first { it.mediaKey == detail.mediaKey }
            assertEquals(second.episodeKey, saved.episodeKey)
            assertTrue(saved.progressMs >= 7_000L)
            // Waking the device returns before keyguard dismissal has completed.
            await { com.aiyifan.app.core.ui.ScreenOffPlaybackObserver.canPlay(context) }
            scenario.onActivity { controller.togglePlayPause() }
            await { controller.isPlaying }
            scenario.onActivity { it.findViewById<ImageButton>(R.id.fullScreenBackButton).performClick() }
            shell("input keyevent KEYCODE_HOME")
            SystemClock.sleep(1_000L)
            assertTrue("Visible picture in picture keeps playing", mainValue { controller.playWhenReady })
            shell("input keyevent KEYCODE_SLEEP")
            await { !controller.playWhenReady }
            shell("input keyevent KEYCODE_WAKEUP")
            shell("wm dismiss-keyguard")
            assertFalse(mainValue { controller.playWhenReady })
            scenario.close()
            scenario = null

            // Reopening a still-active paused session must preserve the selected episode and position.
            instrumentation.runOnMainSync {
                controller = AppGraph.videoPlaybackController
                controller.openVideo(detail.mediaKey)
                val target = PlaybackResumePolicy.target(detail, saved)!!
                controller.prepare(detail, target.episode, target.positionMs, shouldPlay = false)
            }
            scenario = ActivityScenario.launch(VideoPlayerActivity.intent(context, detail.mediaKey))
            await { controller.durationMs > 0 }
            assertEquals(second.episodeKey, mainValue { controller.activeSession?.episode?.episodeKey })
            assertTrue(mainValue { controller.currentPositionMs } >= saved.progressMs)
            assertFalse(mainValue { controller.playWhenReady })
        } finally {
            shell("input keyevent KEYCODE_WAKEUP")
            shell("wm dismiss-keyguard")
            scenario?.close()
            instrumentation.runOnMainSync { controller.release() }
            clip.delete()
        }
    }

    @Test
    fun floatingWindowPausesOnScreenOff() {
        val clip = File(context.cacheDir, "floating-test.mp4")
        instrumentation.context.assets.open("playback-test.mp4").use { input -> clip.outputStream().use(input::copyTo) }
        val episode = Episode("qa-floating-1", "1", 1, clip.toURI().toString())
        val detail = VideoDetail("qa-floating", "悬浮窗验证", "", 2, episodes = listOf(episode))
        val previousMode = shell("appops get ${context.packageName} SYSTEM_ALERT_WINDOW")
        val restoreMode = Regex("SYSTEM_ALERT_WINDOW: (allow|ignore|deny|default|foreground)").find(previousMode)?.groupValues?.get(1) ?: "default"
        lateinit var controller: VideoPlaybackController
        var scenario: ActivityScenario<VideoPlayerActivity>? = null
        try {
            shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
            instrumentation.runOnMainSync {
                AppGraph.videoPlaybackController.release()
                controller = AppGraph.videoPlaybackController
                controller.openVideo(detail.mediaKey)
                controller.prepare(detail, episode)
            }
            scenario = ActivityScenario.launch(VideoPlayerActivity.intent(context, detail.mediaKey))
            await { controller.isPlaying }
            scenario.onActivity { it.findViewById<ImageButton>(R.id.floatingWindowButton).performClick() }
            await { controller.hasOverlayOwner }
            assertTrue(mainValue { controller.playWhenReady })
            shell("input keyevent KEYCODE_SLEEP")
            await { !controller.playWhenReady }
            shell("input keyevent KEYCODE_WAKEUP")
            shell("wm dismiss-keyguard")
            assertFalse(mainValue { controller.playWhenReady })
        } finally {
            shell("input keyevent KEYCODE_WAKEUP")
            shell("wm dismiss-keyguard")
            context.stopService(FloatingPlayerService.intent(context))
            scenario?.close()
            instrumentation.runOnMainSync { AppGraph.videoPlaybackController.release() }
            shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW $restoreMode")
            clip.delete()
        }
    }


    private fun shell(command: String): String =
        instrumentation.uiAutomation.executeShellCommand(command).use { descriptor ->
            android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes().toString(Charsets.UTF_8) }
        }

    private fun <T> mainValue(block: () -> T): T {
        var value: T? = null
        instrumentation.runOnMainSync { value = block() }
        @Suppress("UNCHECKED_CAST")
        return value as T
    }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 15_000L
        while (!mainValue(condition)) {
            check(SystemClock.elapsedRealtime() < deadline) { "Playback condition timed out" }
            SystemClock.sleep(100L)
        }
    }
}
