package com.aiyifan.app.feature.video

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.lifecycle.Lifecycle
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.R as MediaR
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.data.CatalogRepository
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.feature.main.MainActivity
import com.aiyifan.app.feature.download.FixtureServer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class PlayerExperienceDeviceTest {
    @org.junit.Before fun enableOnlineSession() { com.aiyifan.app.core.startup.StartupSession.mode = com.aiyifan.app.core.startup.AppMode.ONLINE }
    @org.junit.After fun clearOnlineSession() { com.aiyifan.app.core.startup.StartupSession.mode = null }
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val automation get() = instrumentation.uiAutomation

    @Test
    fun listenVideoShowsEpisodePickerAndSwitchesSelectedEpisode() = withPlayback { scenario, controller ->
        fun page() = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
            .filterIsInstance<ListenVideoActivity>().singleOrNull()

        val originalFlags = automation.serviceInfo.flags
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
        }
        try {
            scenario.onActivity { assertTrue(it.findViewById<View>(R.id.listenVideoButton).performClick()) }
            await { page()?.findViewById<View>(R.id.cover)?.width?.let { it > 0 } == true }
            mainValue {
                val activity = checkNotNull(page())
                val cover = activity.findViewById<View>(R.id.cover)
                val title = activity.findViewById<TextView>(R.id.mediaTitle)
                val episode = activity.findViewById<TextView>(R.id.episodeNumberText)
                val selector = activity.findViewById<View>(R.id.episodeSelector)
                val controls = activity.findViewById<View>(R.id.controls)
                val content = activity.findViewById<View>(R.id.contentContainer)
                assertEquals(controller.activeSession?.detail?.title, cover.contentDescription?.toString())
                assertTrue(cover.isImportantForAccessibility)
                assertEquals((cover.width * 1.5f).roundToInt(), cover.height)
                assertTrue(cover.width <= (280 * activity.resources.displayMetrics.density).toInt())
                assertTrue(kotlin.math.abs(cover.left + cover.right - content.left - content.right) <= 1)
                assertTrue(cover.bottom <= title.top)
                assertTrue(title.bottom <= selector.top)
                assertTrue(selector.bottom <= controls.top)
                assertEquals("播放器验证", title.text.toString())
                assertEquals("第 01 集 · 共 2 集", episode.text.toString())
                assertTrue(selector.isEnabled)
            }
            mainValue { assertTrue(checkNotNull(page()).findViewById<View>(R.id.episodeSelector).performClick()) }
            val secondEpisode = waitForText("第 02 集")
            val secondEpisodeTarget = generateSequence(secondEpisode) { it.parent }
                .first { it.isClickable }
            assertTrue(secondEpisodeTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            await { controller.activeSession?.episode?.episodeKey == "qa-second" }
            mainValue {
                assertEquals(
                    "第 02 集 · 共 2 集",
                    checkNotNull(page()).findViewById<TextView>(R.id.episodeNumberText).text.toString(),
                )
            }
            mainValue { checkNotNull(page()).onBackPressedDispatcher.onBackPressed() }
            await { !controller.isListening }
            assertEquals("qa-second", controller.activeSession?.episode?.episodeKey)
        } finally {
            automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
        }
    }

    /** 仅显式指定参数时熄屏，常规设备回归不改变屏幕电源状态。 */
    @Test(timeout = 240_000)
    fun extendedPlaybackAndScreenOffListening() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("extendedPlayback") == "true")
        withPlayback { scenario, controller ->
            val player = mainValue { checkNotNull(controller.mediaSession).player }
            val power = context.getSystemService(android.os.PowerManager::class.java)
            val originalRepeat = mainValue { player.repeatMode }
            val originalVolume = mainValue { player.volume }
            try {
                mainValue {
                    player.repeatMode = androidx.media3.common.Player.REPEAT_MODE_ONE
                    player.volume = 0f
                    controller.togglePlayPause()
                }
                await { controller.isPlaying }
                repeat(18) { sample ->
                    if (sample == 15) {
                        scenario.onActivity {
                            it.findViewById<PlayerView>(R.id.playerView).showController()
                            assertTrue(it.findViewById<View>(R.id.listenVideoButton).performClick())
                        }
                        await { controller.isListening && controller.isPlaying }
                        shell("input keyevent KEYCODE_SLEEP")
                    }
                    val position = mainValue { controller.currentPositionMs }
                    SystemClock.sleep(10_000)
                    mainValue {
                        assertTrue("Stopped at sample $sample", controller.isPlaying)
                        assertTrue(controller.currentPositionMs != position)
                        if (sample >= 15) {
                            assertTrue(controller.isListening)
                            assertFalse(power.isInteractive)
                        }
                        android.util.Log.i("MaintenanceQA", "sample=$sample pos=${controller.currentPositionMs} listening=${controller.isListening}")
                    }
                }
            } finally {
                shell("input keyevent KEYCODE_WAKEUP")
                mainValue {
                    player.repeatMode = originalRepeat
                    player.volume = originalVolume
                }
            }
        }
    }

    @Test
    fun listenVideoContinuesWithAudioOnlyAndReturnsToVideo() = withPlayback { scenario, controller ->
        fun page() = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
            .filterIsInstance<ListenVideoActivity>().singleOrNull()
        fun tap(id: Int) = mainValue {
            val view = checkNotNull(page()).findViewById<View>(id)
            assertTrue(view.isEnabled && view.performClick())
        }
        fun capture(suffix: String) {
            instrumentation.waitForIdleSync()
            SystemClock.sleep(750)
            shell("mkdir -p /data/local/tmp/aiyifan-player-qa")
            shell("screencap -p /data/local/tmp/aiyifan-player-qa/listen-video-$suffix.png")
        }
        val player = mainValue { checkNotNull(controller.mediaSession).player }
        val video = androidx.media3.common.C.TRACK_TYPE_VIDEO
        val audio = androidx.media3.common.C.TRACK_TYPE_AUDIO
        val autoSkip = AutoSkipPreferenceStore(context)
        val originalAutoAdvance = autoSkip.isAutoAdvanceEnabled()
        try {
            autoSkip.setAutoAdvanceEnabled(true)
            scenario.onActivity {
                controller.seekTo(3_000L)
                it.findViewById<PlayerView>(R.id.playerView).showController()
            }
            await { player.currentTracks.isTypeSelected(video) }
            capture("portrait-entry")
            scenario.onActivity { assertTrue(it.findViewById<View>(R.id.listenVideoButton).performClick()) }
            await { page() != null && player.currentTracks.isTypeSelected(audio) && !player.currentTracks.isTypeSelected(video) }
            mainValue {
                assertFalse(controller.playWhenReady)
                assertFalse(checkNotNull(page()).findViewById<View>(R.id.previousEpisode).isEnabled)
                assertTrue(controller.currentPositionMs in 2_800L..3_200L)
            }
            capture("page")
            tap(R.id.nextEpisode)
            await { controller.activeSession?.episode?.episodeKey == "qa-second" }
            mainValue {
                assertFalse(checkNotNull(page()).findViewById<View>(R.id.nextEpisode).isEnabled)
                assertEquals(
                    "第 02 集 · 共 2 集",
                    checkNotNull(page()).findViewById<TextView>(R.id.episodeNumberText).text.toString(),
                )
            }
            tap(R.id.previousEpisode)
            await { controller.activeSession?.episode?.episodeKey == "qa-first" }
            tap(R.id.playPause)
            await { controller.isPlaying }
            assertTrue(shell("dumpsys activity services ${context.packageName}").contains("isForeground=true"))
            shell("input keyevent KEYCODE_HOME")
            await { page() == null && controller.isPlaying }
            mainValue { checkNotNull(controller.mediaSession?.sessionActivity).send() }
            await { page() != null && controller.isPlaying }

            val beforeReturn = mainValue { controller.currentPositionMs }
            mainValue { checkNotNull(page()).onBackPressedDispatcher.onBackPressed() }
            await { !controller.isListening && player.currentTracks.isTypeSelected(video) && controller.isPlaying }
            mainValue {
                assertEquals("qa-first", controller.activeSession?.episode?.episodeKey)
                assertTrue(controller.currentPositionMs >= beforeReturn)
            }
            scenario.onActivity { it.findViewById<View>(R.id.fullScreenButton).performClick() }
            await {
                val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<VideoPlayerActivity>().singleOrNull()
                activity?.findViewById<View>(R.id.fullScreenListenVideoButton)?.isShown == true
            }
            capture("fullscreen-entry")
            scenario.onActivity { assertTrue(it.findViewById<View>(R.id.fullScreenListenVideoButton).performClick()) }
            await { page() != null && controller.isListening }
            mainValue { checkNotNull(page()).requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            await { page()?.resources?.configuration?.orientation == Configuration.ORIENTATION_LANDSCAPE }
            capture("from-fullscreen")
            mainValue { checkNotNull(page()).requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
            await { page()?.resources?.configuration?.orientation == Configuration.ORIENTATION_PORTRAIT && controller.isListening }
            mainValue { checkNotNull(page()).onBackPressedDispatcher.onBackPressed() }
            await { !controller.isListening }
        } finally {
            autoSkip.setAutoAdvanceEnabled(originalAutoAdvance)
            shell("input keyevent KEYCODE_WAKEUP")
            shell("wm dismiss-keyguard")
        }
    }

    @Test
    fun permissionSettingsReturnRequiresAnotherClickAndNeverOpensPip() = withPlayback { scenario, controller ->
        val previousMode = shell("appops get ${context.packageName} SYSTEM_ALERT_WINDOW")
        val restoreMode = Regex("SYSTEM_ALERT_WINDOW: (allow|ignore|deny|default|foreground)")
            .find(previousMode)?.groupValues?.get(1) ?: "default"
        lateinit var activity: VideoPlayerActivity
        try {
            shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW deny")
            scenario.onActivity {
                activity = it
                controller.togglePlayPause()
                it.findViewById<ImageButton>(R.id.floatingWindowButton).performClick()
                assertFalse(it.isInPictureInPictureMode)
            }
            await { !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
            assertFalse(mainValue { activity.isInPictureInPictureMode })
            assertFalse(mainValue { controller.hasOverlayOwner })
            shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
            shell("input keyevent KEYCODE_BACK")
            await { activity.lifecycle.currentState == Lifecycle.State.RESUMED }
            scenario.onActivity {
                assertFalse(controller.hasOverlayOwner)
                assertFalse(it.isInPictureInPictureMode)
                assertNotNull(it.findViewById<androidx.media3.ui.PlayerView>(R.id.playerView).player)
                it.findViewById<ImageButton>(R.id.floatingWindowButton).performClick()
            }
            await { controller.hasOverlayOwner }
        } finally {
            context.stopService(FloatingPlayerService.intent(context))
            shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW $restoreMode")
        }
    }

    @Test
    fun overlayKeepsPlayingWhileStashedOnBothEdges() = withPlayback { scenario, controller ->
        val previousMode = shell("appops get ${context.packageName} SYSTEM_ALERT_WINDOW")
        val restoreMode = Regex("SYSTEM_ALERT_WINDOW: (allow|ignore|deny|default|foreground)")
            .find(previousMode)?.groupValues?.get(1) ?: "default"
        val originalFlags = automation.serviceInfo.flags
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                    AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
            scenario.onActivity {
                controller.togglePlayPause()
                it.findViewById<ImageButton>(R.id.floatingWindowButton).performClick()
            }
            await { controller.hasOverlayOwner && controller.isPlaying }
            val width = context.resources.displayMetrics.widthPixels
            for (edge in listOf(0, width - 1)) {
                val before = bounds("floatingPlayerView")
                val y = before.top + before.height() * 3 / 4
                shell("input swipe ${before.centerX()} $y $edge $y 500")
                // The handle becomes VISIBLE before WindowManager applies its new bounds.
                await {
                    val handleBounds = node("floatingRestoreHandle")?.let { Rect().also(it::getBoundsInScreen) }
                    handleBounds != null && if (edge == 0) handleBounds.left == 0 else handleBounds.right == width
                }
                val handle = bounds("floatingRestoreHandle")
                assertTrue("Only the edge handle should remain visible", handle.width() < before.width() / 4)
                assertTrue("Handle must remain on screen", handle.left >= 0 && handle.right <= width)
                val visibleVideo = node("floatingPlayerView")?.let { Rect().also(it::getBoundsInScreen) }
                assertTrue("Video should be stashed, not clamped back onscreen: $visibleVideo", visibleVideo == null || visibleVideo.width() <= handle.width() + 2)
                val position = mainValue { controller.currentPositionMs }
                await { controller.isPlaying && controller.currentPositionMs > position + 300L }
                screenshot(if (edge == 0) "floating-left-edge.png" else "floating-right-edge.png")
                shell("input tap ${handle.centerX()} ${handle.centerY()}")
                await { node("floatingRestoreHandle") == null }
                assertTrue(bounds("floatingPlayerView").width() > handle.width())
            }
        } finally {
            context.stopService(FloatingPlayerService.intent(context))
            shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW $restoreMode")
            automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
        }
    }

    @Test
    @androidx.test.filters.SdkSuppress(minSdkVersion = 26)
    fun launcherReturnRestoresFullscreenWhenSystemPipIsDenied() = withSeededPlayback(startIndex = 1) { detail, controller ->
        org.junit.Assume.assumeTrue(context.packageManager.hasSystemFeature(
            android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE,
        ))
        val app = context.packageName
        val operation = "PICTURE_IN_PICTURE"
        val previousMode = requireNotNull(
            Regex("(?:$operation|Default mode): (allow|ignore|deny|default|foreground)")
                .find(shell("appops get $app $operation")),
        ).groupValues[1]
        val launcher = requireNotNull(context.packageManager.getLaunchIntentForPackage(app)?.component)
        val launchCommand = "am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER " +
            "-f 0x10200000 -n ${launcher.flattenToShortString()}"
        val lifecycleMonitor = ActivityLifecycleMonitorRegistry.getInstance()
        fun resumedActivities() = lifecycleMonitor.getActivitiesInStage(Stage.RESUMED)
        var main: MainActivity? = null
        var player: VideoPlayerActivity? = null
        try {
            shell("appops set $app $operation ignore")
            assertTrue(shell("appops get $app $operation").contains("$operation: ignore"))
            shell("$launchCommand --activity-clear-task")
            await { resumedActivities().any { it is MainActivity } }
            mainValue {
                val mainActivity = resumedActivities().filterIsInstance<MainActivity>().single()
                main = mainActivity
                mainActivity.startActivity(VideoPlayerActivity.intent(mainActivity, detail.mediaKey))
            }
            await { controller.canSeek && resumedActivities().any { it is VideoPlayerActivity } }
            val activity = mainValue {
                resumedActivities().filterIsInstance<VideoPlayerActivity>().single().also {
                    player = it
                    it.findViewById<ImageButton>(R.id.fullScreenButton).performClick()
                    controller.seekTo(2_000L)
                    controller.togglePlayPause()
                }
            }
            await { activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE && controller.isPlaying }
            shell("input keyevent KEYCODE_HOME")
            await { !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
            val pausedPosition = mainValue {
                assertFalse(activity.isInPictureInPictureMode)
                assertFalse(controller.playWhenReady)
                controller.currentPositionMs.also { assertTrue(it >= 2_000L) }
            }

            shell(launchCommand)
            await { activity in resumedActivities() && activity.hasWindowFocus() }
            mainValue {
                assertEquals(
                    "Returning from Home must not show the in-app mini player",
                    View.GONE,
                    activity.findViewById<View>(R.id.inAppMiniPlayer).visibility,
                )
                assertEquals(Configuration.ORIENTATION_LANDSCAPE, activity.resources.configuration.orientation)
                assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.playerContainer).visibility)
                val playerView = activity.findViewById<androidx.media3.ui.PlayerView>(R.id.playerView)
                assertNotNull(playerView.player)
                assertTrue(playerView.useController)
                assertEquals("qa-second", controller.activeSession?.episode?.episodeKey)
                assertTrue(kotlin.math.abs(controller.currentPositionMs - pausedPosition) < 500L)
                assertFalse(controller.playWhenReady)
            }
            shell("input keyevent KEYCODE_BACK")
            await { activity in resumedActivities() && activity.findViewById<View>(R.id.contentScroll).isShown }
        } finally {
            mainValue {
                player?.finish()
                main?.finish()
            }
            shell("appops set $app $operation $previousMode")
        }
    }

    @Test
    @androidx.test.filters.SdkSuppress(minSdkVersion = 26)
    fun launcherReturnRestoresPortraitDetailWhenSystemPipIsDenied() = withSeededPlayback(startIndex = 1) { detail, controller ->
        org.junit.Assume.assumeTrue(context.packageManager.hasSystemFeature(
            android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE,
        ))
        val app = context.packageName
        val operation = "PICTURE_IN_PICTURE"
        val previousMode = requireNotNull(
            Regex("(?:$operation|Default mode): (allow|ignore|deny|default|foreground)")
                .find(shell("appops get $app $operation")),
        ).groupValues[1]
        val launcher = requireNotNull(context.packageManager.getLaunchIntentForPackage(app)?.component)
        val launchCommand = "am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER " +
            "-f 0x10200000 -n ${launcher.flattenToShortString()}"
        val lifecycleMonitor = ActivityLifecycleMonitorRegistry.getInstance()
        fun resumedActivities() = lifecycleMonitor.getActivitiesInStage(Stage.RESUMED)
        var main: MainActivity? = null
        var player: VideoPlayerActivity? = null
        try {
            shell("appops set $app $operation ignore")
            assertTrue(shell("appops get $app $operation").contains("$operation: ignore"))
            shell("$launchCommand --activity-clear-task")
            await { resumedActivities().any { it is MainActivity } }
            mainValue {
                val mainActivity = resumedActivities().filterIsInstance<MainActivity>().single()
                main = mainActivity
                mainActivity.startActivity(VideoPlayerActivity.intent(mainActivity, detail.mediaKey))
            }
            await { controller.canSeek && resumedActivities().any { it is VideoPlayerActivity } }
            val activity = mainValue {
                resumedActivities().filterIsInstance<VideoPlayerActivity>().single().also {
                    player = it
                    controller.seekTo(2_000L)
                    controller.togglePlayPause()
                }
            }
            await { activity.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT && controller.isPlaying }
            shell("input keyevent KEYCODE_HOME")
            await { !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
            val pausedPosition = mainValue {
                assertFalse(activity.isInPictureInPictureMode)
                assertFalse(controller.playWhenReady)
                controller.currentPositionMs.also { assertTrue(it >= 2_000L) }
            }

            shell(launchCommand)
            await { activity in resumedActivities() && activity.hasWindowFocus() }
            mainValue {
                assertEquals(
                    "Returning from Home must restore the portrait detail page",
                    View.GONE,
                    activity.findViewById<View>(R.id.inAppMiniPlayer).visibility,
                )
                assertEquals(Configuration.ORIENTATION_PORTRAIT, activity.resources.configuration.orientation)
                assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.playerContainer).visibility)
                assertTrue(activity.findViewById<View>(R.id.contentScroll).isShown)
                val playerView = activity.findViewById<androidx.media3.ui.PlayerView>(R.id.playerView)
                assertNotNull(playerView.player)
                assertTrue(playerView.useController)
                assertEquals("qa-second", controller.activeSession?.episode?.episodeKey)
                assertTrue(kotlin.math.abs(controller.currentPositionMs - pausedPosition) < 500L)
                assertFalse(controller.playWhenReady)
            }
            screenshot("home-return-portrait-detail.png")
        } finally {
            mainValue {
                player?.finish()
                main?.finish()
            }
            shell("appops set $app $operation $previousMode")
        }
    }

    @Test
    @androidx.test.filters.SdkSuppress(minSdkVersion = 26)
    fun systemPipContainsOnlyVideoAndReturnsToDetail() = verifySystemPip(fullscreen = false)

    @Test
    @androidx.test.filters.SdkSuppress(minSdkVersion = 26)
    fun systemPipFromFullscreenContainsOnlyVideo() = verifySystemPip(fullscreen = true)

    private fun verifySystemPip(fullscreen: Boolean) = withPlayback(startIndex = 1) { scenario, controller ->
        org.junit.Assume.assumeTrue(context.packageManager.hasSystemFeature(
            android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE,
        ))
        val lifecycleMonitor = ActivityLifecycleMonitorRegistry.getInstance()
        fun activities(stage: Stage) =
            lifecycleMonitor.getActivitiesInStage(stage).filterIsInstance<VideoPlayerActivity>()
        fun pinnedActivity() = (activities(Stage.PAUSED) + activities(Stage.RESUMED))
            .firstOrNull { it.isInPictureInPictureMode && it.window.decorView.isAttachedToWindow }

        lateinit var original: VideoPlayerActivity
        scenario.onActivity {
            original = it
            if (fullscreen) it.findViewById<View>(R.id.fullScreenButton).performClick()
            controller.seekTo(2_000L)
            controller.togglePlayPause()
        }
        await {
            controller.isPlaying && (!fullscreen ||
                original.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
        }
        shell("input keyevent KEYCODE_HOME")
        val originalFlags = automation.serviceInfo.flags
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                    AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            await { pinnedActivity() != null && automation.windows.any { it.isInPictureInPictureMode } }
            await { controller.currentPositionMs >= 3_000L }
            if (!fullscreen) {
                val previous = mainValue { requireNotNull(pinnedActivity()).also { it.recreate() } }
                await { pinnedActivity()?.let { it !== previous } == true }
            }
            screenshot(if (fullscreen) "system-pip-fullscreen.png" else "system-pip.png")
            mainValue {
                val activity = requireNotNull(pinnedActivity())
                val root = activity.findViewById<View>(R.id.root)
                val player = activity.findViewById<androidx.media3.ui.PlayerView>(R.id.playerView)
                assertTrue(root.height > 0 && root.width > 0)
                assertFalse("Details visible in PiP", activity.findViewById<View>(R.id.detailBody).isShown)
                assertEquals("Player height in PiP", root.height, player.height)
                assertEquals("Player width in PiP", root.width, player.width)
                assertFalse(player.useController)
                assertEquals("qa-second", controller.activeSession?.episode?.episodeKey)
                assertTrue(controller.currentPositionMs >= 2_000L)
            }
            val pipBounds = Rect().also { bounds ->
                automation.windows.first { it.isInPictureInPictureMode }.getBoundsInScreen(bounds)
            }
            shell("input tap ${pipBounds.centerX()} ${pipBounds.centerY()}")
            tapSystemPipAction("pip_pause")
            await { !controller.playWhenReady }
            if (node("expand_button", "com.android.systemui") == null) {
                shell("input tap ${pipBounds.centerX()} ${pipBounds.centerY()}")
            }
            tapSystemPipAction("pip_play")
            await { controller.isPlaying }
            if (node("expand_button", "com.android.systemui") == null) {
                shell("input tap ${pipBounds.centerX()} ${pipBounds.centerY()}")
            }
            val expand = waitForNode("expand_button", "com.android.systemui")
            assertTrue(expand.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        } finally {
            automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
        }
        // Android can recreate the player Activity when leaving the pinned window.
        await {
            activities(Stage.RESUMED).any { !it.isInPictureInPictureMode && it.hasWindowFocus() }
        }
        instrumentation.waitForIdleSync()
        mainValue {
            val activity = activities(Stage.RESUMED).single { !it.isInPictureInPictureMode && it.hasWindowFocus() }
            val player = activity.findViewById<androidx.media3.ui.PlayerView>(R.id.playerView)
            assertTrue(player.isShown)
            assertTrue(player.useController)
            if (fullscreen) {
                assertEquals(Configuration.ORIENTATION_LANDSCAPE, activity.resources.configuration.orientation)
            } else {
                assertTrue(activity.findViewById<View>(R.id.contentScroll).isShown)
            }
            assertFalse(controller.isReleased)
            assertEquals("qa-second", controller.activeSession?.episode?.episodeKey)
            assertTrue(controller.currentPositionMs >= 2_000L)
        }
    }

    @Suppress("DiscouragedApi")
    private fun tapSystemPipAction(resourceName: String) {
        val systemUi = "com.android.systemui"
        val resources = context.packageManager.getResourcesForApplication(systemUi)
        val description = resources.getString(resources.getIdentifier(resourceName, "string", systemUi))
        val deadline = SystemClock.elapsedRealtime() + 4_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            val action = node("actions_group", systemUi)?.findAccessibilityNodeInfosByText(description)
                ?.firstOrNull { it.isVisibleToUser && it.isClickable && it.contentDescription?.toString() == description }
            if (action != null && action.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            SystemClock.sleep(100L)
        }
        error("Missing system PiP action: $resourceName")
    }

    @Test
    @androidx.media3.common.util.UnstableApi
    fun pipLayoutFillsWindowAndRestoresAfterRepeatedCallbacks() = withPlayback { scenario, controller ->
        var originalHeight = 0
        var originalBottomPadding = 0
        val session = mainValue { controller.activeSession }
        scenario.onActivity { activity ->
            originalHeight = activity.findViewById<View>(R.id.playerContainer).layoutParams.height
            originalBottomPadding = activity.findViewById<View>(R.id.pageContent).paddingBottom
            repeat(2) {
                VideoPlayerActivity::class.java.getDeclaredMethod("preparePictureInPictureLayout")
                    .apply { isAccessible = true }.invoke(activity)
            }
        }
        instrumentation.waitForIdleSync()
        scenario.onActivity { activity ->
            val page = activity.findViewById<View>(R.id.pageContent)
            val container = activity.findViewById<View>(R.id.playerContainer)
            val player = activity.findViewById<androidx.media3.ui.PlayerView>(R.id.playerView)
            assertEquals(page.height, container.height)
            assertEquals(page.width, container.width)
            assertEquals(0, container.top)
            assertEquals(0, page.paddingBottom)
            assertEquals(container.height, player.height)
            assertFalse(player.useController)
            for (id in listOf(R.id.contentScroll, R.id.playerTopBar, R.id.fullScreenTitleBar, R.id.inAppMiniPlayer)) {
                assertFalse("Visible during PiP: ${activity.resources.getResourceEntryName(id)}",
                    activity.findViewById<View>(id).isShown)
            }
            repeat(2) {
                VideoPlayerActivity::class.java.getDeclaredMethod("restorePictureInPictureLayout")
                    .apply { isAccessible = true }.invoke(activity)
            }
        }
        instrumentation.waitForIdleSync()
        scenario.onActivity { activity ->
            assertEquals(originalHeight, activity.findViewById<View>(R.id.playerContainer).layoutParams.height)
            assertEquals(originalBottomPadding, activity.findViewById<View>(R.id.pageContent).paddingBottom)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.contentScroll).visibility)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.playerTopBar).visibility)
            assertTrue(activity.findViewById<androidx.media3.ui.PlayerView>(R.id.playerView).useController)
            // activeSession is a value snapshot, reconstructed on every read.
            assertEquals(session, controller.activeSession)
        }
    }

    @Test
    fun episodeRailCentersSelectionFromEitherSideAndPreservesUserScroll() =
        withPlayback(episodeCount = 30, startIndex = 14) { scenario, controller ->
            lateinit var rail: RecyclerView
            scenario.onActivity { activity ->
                rail = activity.findViewById(R.id.episodeRecycler)
                assertEquals(RecyclerView.HORIZONTAL, (rail.layoutManager as LinearLayoutManager).orientation)
                assertEquals(30, rail.adapter!!.itemCount)
                val content = activity.findViewById<View>(R.id.contentColumn)
                val railContainer = rail.parent as View
                val bottomPadding = activity.resources.getDimensionPixelSize(R.dimen.dp_24)
                assertEquals("Detail content ends after the episode rail", bottomPadding, content.height - railContainer.bottom)
                activity.findViewById<ScrollView>(R.id.contentScroll).fullScroll(View.FOCUS_DOWN)
            }

            fun awaitCentered(position: Int) {
                await {
                    rail.findViewHolderForAdapterPosition(position)?.itemView?.let { item ->
                        item.isSelected && kotlin.math.abs(item.left + item.right - rail.width) <= 3
                    } == true
                }
            }

            awaitCentered(14)
            for (position in listOf(15, 14)) {
                scenario.onActivity {
                    val item = checkNotNull(rail.findViewHolderForAdapterPosition(position)).itemView
                    assertTrue(item.performClick())
                }
                awaitCentered(position)
                await { controller.canSeek && controller.activeSession?.episode?.uniqueId == position + 1 }
            }
            screenshot("horizontal-episode-rail.png")

            val (x, y, distance) = mainValue {
                val location = IntArray(2).also(rail::getLocationOnScreen)
                Triple(location[0] + rail.width / 2, location[1] + rail.height / 2, rail.width / 5)
            }
            shell("input swipe $x $y ${x - distance} $y 450")
            await { rail.scrollState == RecyclerView.SCROLL_STATE_IDLE }
            val offset = mainValue {
                val selected = rail.findViewHolderForAdapterPosition(14)!!.itemView
                assertTrue(selected.isSelected)
                assertTrue(selected.left + selected.right < rail.width - 3)
                selected.left
            }
            scenario.onActivity { controller.seekTo(2_000L) }
            await { controller.canSeek && controller.currentPositionMs == 2_000L }
            instrumentation.waitForIdleSync()
            scenario.onActivity {
                assertEquals(offset, rail.findViewHolderForAdapterPosition(14)!!.itemView.left)
            }

            val originalFlags = automation.serviceInfo.flags
            try {
                automation.serviceInfo = automation.serviceInfo.apply {
                    flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                        AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                }
                scenario.onActivity {
                    rail.scrollToPosition(29)
                    it.findViewById<View>(R.id.episodeAllButton).performClick()
                }
                await { rail.findViewHolderForAdapterPosition(14) == null }
                waitForNode("episodeGrid")
                fun selectedCard() = node("episodeGrid")?.findAccessibilityNodeInfosByText("第 15 集")
                    ?.firstOrNull { it.isVisibleToUser && it.isClickable && it.isSelected }
                repeat(6) {
                    if (selectedCard() == null) {
                        assertTrue(waitForNode("episodeGrid").performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))
                        SystemClock.sleep(350)
                    }
                }
                assertTrue(checkNotNull(selectedCard()).performAction(AccessibilityNodeInfo.ACTION_CLICK))
                awaitCentered(14)
                assertEquals(2_000L, mainValue { controller.currentPositionMs })
                assertFalse(mainValue { controller.playWhenReady })
                screenshot("review-picker-recentered.png")
            } finally {
                automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
            }
        }

    @Test
    fun animeSkipSettingsCanBeSavedBeforeFirstPlayback() {
        val mediaKey = "bangumi:987654321"
        val episodes = (1..2).map { Episode("qa-anime-$it", "$it · 番剧测试", it, "") }
        val detail = VideoDetail(mediaKey, "首播前设置验证", "", 2, episodes = episodes)
        val original = AppGraph.catalogRepository
        val delegate = AppGraph.javaClass.getDeclaredField("catalogRepository\$delegate").apply { isAccessible = true }.get(AppGraph)
        val value = delegate.javaClass.getDeclaredField("_value").apply { isAccessible = true }
        val preferences = AutoSkipPreferenceStore(context)
        val originalTimes = preferences.getSeriesTimes(mediaKey)
        val originalEnabled = preferences.isEnabled()
        val originalFlags = automation.serviceInfo.flags
        val detailResponse = kotlinx.coroutines.CompletableDeferred<VideoDetail>()
        val fixture = object : CatalogRepository by original {
            override suspend fun getVideoDetail(mediaKey: String): VideoDetail = detailResponse.await()
            override suspend fun latestHistory(mediaKeys: Set<String>) = emptyMap<String, com.aiyifan.app.core.model.WatchHistory>()
        }
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                    AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            mainValue {
                AppGraph.videoPlaybackController.release()
                value.set(delegate, fixture)
                preferences.setEnabled(false)
            }
            ActivityScenario.launch<VideoPlayerActivity>(VideoPlayerActivity.intent(context, mediaKey)).use { scenario ->
                scenario.onActivity { activity ->
                    activity.findViewById<View>(R.id.fullScreenButton).performClick()
                    assertEquals(View.GONE, activity.findViewById<View>(R.id.playerEpisodePickerButton).visibility)
                }
                detailResponse.complete(detail)
                waitForNode("playerEpisodePickerButton")
                assertTrue(waitForNode("playerEpisodePickerButton").performAction(AccessibilityNodeInfo.ACTION_CLICK))
                waitForNode("episodeGrid")
                screenshot("review-fullscreen-titled-before-play.png")
                val grid = bounds("episodeGrid")
                shell("input tap ${grid.left / 2} ${grid.centerY()}")
                waitForNode("fullScreenMenuButton", context.packageName)
                scenario.onActivity { it.findViewById<View>(R.id.fullScreenBackButton).performClick() }
                waitForText(detail.title)
                val gear = waitForNode("portraitPlayerMenuButton", context.packageName)
                assertTrue(gear.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                assertTrue(waitForNode("optionSwitch").performAction(AccessibilityNodeInfo.ACTION_CLICK))
                await { preferences.isEnabled() }
                screenshot("review-anime-settings-before-play.png")
                assertTrue(waitForText("设置本剧跳过时间").performAction(AccessibilityNodeInfo.ACTION_CLICK))
                waitForNode("saveButton")
                scenario.onActivity { assertFalse(seriesSkipSheet(it).findViewById<View>(R.id.markCard).isShown) }
                screenshot("series-skip-before-playback.png")
                assertTrue(waitForNode("manualToggle").performAction(AccessibilityNodeInfo.ACTION_CLICK))
                waitForNode("introSeconds")
                scenario.onActivity { activity ->
                    assertNull(activity.findViewById<androidx.media3.ui.PlayerView>(R.id.playerView).player)
                    val sheet = seriesSkipSheet(activity)
                    sheet.findViewById<android.widget.EditText>(R.id.introSeconds).setText("04")
                    assertTrue(sheet.findViewById<View>(R.id.saveButton).performClick())
                }
                assertEquals(4L, preferences.getSeriesTimes(mediaKey).introSeconds)
            }
        } finally {
            mainValue {
                AppGraph.videoPlaybackController.release()
                value.set(delegate, original)
                preferences.setEnabled(originalEnabled)
                preferences.setSeriesTimes(mediaKey, originalTimes)
            }
            automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
        }
    }
    @Test
    fun playbackEndAdvancesOnPageAndStopsAtFinalEpisode() = withPlayback { scenario, controller ->
        scenario.onActivity { activity ->
            assertNotNull(activity.findViewById<ImageButton>(androidx.media3.ui.R.id.exo_play_pause))
            assertNotNull(activity.findViewById<ImageButton>(R.id.playerNextEpisodeButton))
            controller.seekTo(controller.durationMs)
            controller.togglePlayPause()
        }
        await { controller.activeSession?.episode?.episodeKey == "qa-second" && controller.canSeek }
        scenario.onActivity { activity ->
            assertEquals("播放器验证 · 第 2 集", activity.findViewById<TextView>(R.id.fullScreenVideoTitle).text.toString())
            assertTrue(controller.playWhenReady)
            controller.seekTo(controller.durationMs)
        }
        await { controller.isPlaybackEnded }
        instrumentation.waitForIdleSync()
        assertEquals("qa-second", mainValue { controller.activeSession?.episode?.episodeKey })
        assertFalse(mainValue { controller.isLoading })
    }

    @Test
    fun overlayEndAdvancesWithoutEpisodeNavigationButtons() = withPlayback { scenario, controller ->
        val previousMode = shell("appops get ${context.packageName} SYSTEM_ALERT_WINDOW")
        val restoreMode = Regex("SYSTEM_ALERT_WINDOW: (allow|ignore|deny|default|foreground)")
            .find(previousMode)?.groupValues?.get(1) ?: "default"
        val originalFlags = automation.serviceInfo.flags
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                    AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                    AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
            }
            shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
            scenario.onActivity { activity ->
                activity.findViewById<ImageButton>(R.id.floatingWindowButton).performClick()
            }
            await { controller.hasOverlayOwner }
            waitForNode("floatingPlayPauseButton")
            assertNull(node("floatingPreviousEpisodeButton"))
            assertNull(node("floatingNextEpisodeButton"))
            screenshot("floating-player-without-episode-buttons.png")
            mainValue {
                controller.seekTo(controller.durationMs)
                controller.togglePlayPause()
            }
            await { controller.activeSession?.episode?.episodeKey == "qa-second" && controller.canSeek }
            assertTrue(mainValue { controller.hasOverlayOwner && controller.playWhenReady })
            mainValue { controller.seekTo(controller.durationMs) }
            await { controller.isPlaybackEnded }
            assertEquals("qa-second", mainValue { controller.activeSession?.episode?.episodeKey })
        } finally {
            context.stopService(FloatingPlayerService.intent(context))
            shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW $restoreMode")
            automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
        }
    }

    @Test
    fun titlesSelectionAndMiniPlayerControlsRetainPausedPlayback() = withPlayback { scenario, controller ->
        scenario.onActivity { activity ->
            assertEquals("播放器验证 · 第 1 集", activity.findViewById<TextView>(R.id.fullScreenVideoTitle).text.toString())
            assertEquals("播放器验证", activity.findViewById<TextView>(R.id.title).text.toString())
            val recycler = activity.findViewById<RecyclerView>(R.id.episodeRecycler)
            recycler.findViewHolderForAdapterPosition(1)!!.itemView.performClick()
            assertEquals("qa-second", controller.pendingEpisode?.episodeKey ?: controller.activeSession?.episode?.episodeKey)
        }
        await { controller.activeSession?.episode?.episodeKey == "qa-second" && controller.canSeek }
        scenario.onActivity { activity ->
            assertEquals("播放器验证 · 第 2 集", activity.findViewById<TextView>(R.id.fullScreenVideoTitle).text.toString())
            assertTrue(activity.findViewById<RecyclerView>(R.id.episodeRecycler)
                .findViewHolderForAdapterPosition(1)!!.itemView.isSelected)
            controller.pause()
            controller.seekTo(2_000L)
            VideoPlayerActivity::class.java.getDeclaredMethod("showInAppMiniPlayer").apply { isAccessible = true }.invoke(activity)
        }
        instrumentation.waitForIdleSync()
        await { controller.canSeek && controller.currentPositionMs == 2_000L }
        scenario.onActivity { activity ->
            activity.findViewById<ImageButton>(R.id.inAppMiniForwardButton).performClick()
        }
        await { controller.canSeek && controller.currentPositionMs == 12_000L }
        scenario.onActivity { activity ->
            activity.findViewById<ImageButton>(R.id.inAppMiniRewindButton).performClick()
        }
        await { controller.canSeek && controller.currentPositionMs == 2_000L }
        scenario.onActivity { activity ->
            assertFalse(controller.playWhenReady)
            val mini = activity.findViewById<View>(R.id.inAppMiniPlayer)
            val oldWidth = mini.width
            val left = mini.left
            val top = mini.top
            val handle = activity.findViewById<View>(R.id.inAppMiniResizeHandle)
            dragLocally(handle, -90f)
            assertTrue(mini.layoutParams.width < oldWidth)
            assertEquals(left, (mini.layoutParams as android.widget.FrameLayout.LayoutParams).leftMargin)
            assertEquals(top, (mini.layoutParams as android.widget.FrameLayout.LayoutParams).topMargin)
        }
        instrumentation.waitForIdleSync()
        scenario.onActivity { activity ->
            val mini = activity.findViewById<View>(R.id.inAppMiniPlayer)
            val oldWidth = mini.width
            pinchLocally(mini, 1.3f)
            assertTrue("Mini pinch must grow $oldWidth to ${mini.layoutParams.width}", mini.layoutParams.width > oldWidth)
            assertEquals(mini.layoutParams.width * 9f / 16f, mini.layoutParams.height.toFloat(), 1f)
            assertFalse(controller.playWhenReady)
        }
        screenshot("mini-player.png")
    }

    @Test
    @androidx.test.filters.SdkSuppress(minSdkVersion = 29)
    @androidx.media3.common.util.UnstableApi
    fun floatingWindowUsesHardwareTextureWithDecodedVideo() = withPlayback { scenario, controller ->
        val previousMode = shell("appops get ${context.packageName} SYSTEM_ALERT_WINDOW")
        val restoreMode = Regex("SYSTEM_ALERT_WINDOW: (allow|ignore|deny|default|foreground)")
            .find(previousMode)?.groupValues?.get(1) ?: "default"
        try {
            shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
            scenario.onActivity { activity ->
                activity.findViewById<ImageButton>(R.id.floatingWindowButton).performClick()
            }
            await { controller.hasOverlayOwner }
            var texture: android.view.TextureView? = null
            await {
                val root = android.view.inspector.WindowInspector.getGlobalWindowViews()
                    .firstOrNull { it.findViewById<View>(R.id.floatingPlayerView) != null }
                if (root == null) false else {
                    assertTrue("Service window must be hardware accelerated", root.isHardwareAccelerated)
                    val player = root.findViewById<androidx.media3.ui.PlayerView>(R.id.floatingPlayerView)
                    assertTrue(player.videoSurfaceView is android.view.TextureView)
                    texture = player.videoSurfaceView as android.view.TextureView
                    texture.isAvailable
                }
            }
            mainValue {
                controller.seekTo(2_000L)
                controller.togglePlayPause()
            }
            await {
                val bitmap = texture!!.bitmap
                if (bitmap == null) false else {
                    try {
                        // The local test clip has coloured pixels; an unrendered texture stays black.
                        (1..3).any { y -> (1..3).any { x ->
                            bitmap.getPixel(bitmap.width * x / 4, bitmap.height * y / 4) and 0x00ffffff != 0
                        } }
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
            screenshot("floating-texture-video.png")
        } finally {
            context.stopService(FloatingPlayerService.intent(context))
            shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW $restoreMode")
        }
    }

    @Test
    fun overlayControlsResizeHideAndRestoreWithoutLosingSession() = withPlayback { scenario, controller ->
        val previousMode = shell("appops get ${context.packageName} SYSTEM_ALERT_WINDOW")
        val restoreMode = Regex("SYSTEM_ALERT_WINDOW: (allow|ignore|deny|default|foreground)")
            .find(previousMode)?.groupValues?.get(1) ?: "default"
        val originalFlags = automation.serviceInfo.flags
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                    AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                    AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
            }
            shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
            scenario.onActivity { activity ->
                controller.pause()
                controller.seekTo(2_000L)
                activity.findViewById<ImageButton>(R.id.floatingWindowButton).performClick()
            }
            await { controller.hasOverlayOwner }
            await { controller.canSeek && controller.currentPositionMs == 2_000L }
            waitForNode("floatingForwardButton").performAction(AccessibilityNodeInfo.ACTION_CLICK)
            await { controller.canSeek && controller.currentPositionMs == 12_000L }
            waitForNode("floatingRewindButton").performAction(AccessibilityNodeInfo.ACTION_CLICK)
            await { controller.canSeek && controller.currentPositionMs == 2_000L }
            val before = bounds("floatingPlayerView")
            val handle = bounds("floatingResizeHandle")
            shell("input swipe ${handle.centerX()} ${handle.centerY()} ${handle.centerX() - 160} ${handle.centerY()} 500")
            val smaller = bounds("floatingPlayerView")
            assertTrue(smaller.width() < before.width())
            assertEquals(before.left, smaller.left)
            assertEquals(before.top, smaller.top)
            pinchOnScreen(smaller, 1.2f)
            val larger = bounds("floatingPlayerView")
            assertTrue("Overlay pinch must grow ${smaller.width()} to ${larger.width()}", larger.width() > smaller.width())
            assertEquals(larger.width() * 9f / 16f, larger.height().toFloat(), 2f)
            assertFalse(mainValue { controller.playWhenReady })
            screenshot("floating-player.png")
            SystemClock.sleep(2_800L)
            assertEquals(null, node("floatingForwardButton"))
            val overlay = waitForNode("floatingPlayerView")
            assertEquals(context.getString(R.string.floating_player_toggle_controls), overlay.contentDescription?.toString())
            assertTrue(overlay.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            waitForNode("floatingForwardButton")
            assertTrue(waitForNode("floatingPlayerView").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            await { node("floatingForwardButton") == null }
            val x = larger.centerX()
            val y = larger.top + larger.height() / 3
            shell("input tap $x $y")
            waitForNode("floatingForwardButton")
            shell("input tap $x $y")
            shell("input tap $x $y")
            await { !controller.hasOverlayOwner }
            scenario.onActivity { activity ->
                assertEquals("播放器验证 · 第 1 集", activity.findViewById<TextView>(R.id.fullScreenVideoTitle).text.toString())
                assertEquals(2_000L, controller.currentPositionMs)
                assertFalse(controller.playWhenReady)
            }
        } finally {
            context.stopService(FloatingPlayerService.intent(context))
            shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW $restoreMode")
            automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
        }
    }

    @Test
    @androidx.media3.common.util.UnstableApi
    fun sleepTimerDialogSharesCountdownAcrossPortraitFullscreenAndMini() = withPlayback { scenario, controller ->
        val originalFlags = automation.serviceInfo.flags
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        fun chooseTwice(first: SleepTimerOption, second: SleepTimerOption) {
            scenario.onActivity { activity ->
                val dialog = VideoPlayerActivity::class.java.getDeclaredField("sleepTimerDialog")
                    .apply { isAccessible = true }.get(activity) as android.app.Dialog
                val choices = dialog.findViewById<android.widget.RadioGroup>(R.id.choices)
                assertTrue(choices.getChildAt(first.ordinal).performClick())
                if (dialog.isShowing) assertTrue(choices.getChildAt(second.ordinal).performClick())
            }
            await { controller.sleepTimerState.option == first }
        }
        try {
            scenario.onActivity { activity ->
                activity.findViewById<androidx.media3.ui.PlayerView>(R.id.playerView).showController()
                assertEquals(View.GONE, activity.findViewById<View>(R.id.playerSleepTimerButton).visibility)
                assertTrue(activity.findViewById<View>(R.id.portraitPlayerMenuButton).performClick())
            }
            assertTrue(waitForText("定时暂停").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            waitForText("15 分钟后")
            chooseTwice(SleepTimerOption.MINUTES_15, SleepTimerOption.OFF)
            screenshot("sleep-timer-portrait.png")
            scenario.onActivity { activity -> activity.findViewById<View>(R.id.fullScreenButton).performClick() }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                activity.findViewById<androidx.media3.ui.PlayerView>(R.id.playerView).showController()
                assertTrue(activity.findViewById<TextView>(R.id.playerSleepTimerButton).text.startsWith("定时 "))
                activity.findViewById<View>(R.id.playerSleepTimerButton).performClick()
            }
            assertTrue(waitForText("15 分钟后").isChecked)
            screenshot("sleep-timer-fullscreen-dialog.png")
            chooseTwice(SleepTimerOption.MINUTES_30, SleepTimerOption.OFF)
            waitForNode("fullScreenMenuButton")
            scenario.onActivity { activity -> activity.findViewById<View>(R.id.fullScreenBackButton).performClick() }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                VideoPlayerActivity::class.java.getDeclaredMethod("showInAppMiniPlayer").apply { isAccessible = true }.invoke(activity)
                assertTrue(activity.findViewById<TextView>(R.id.inAppMiniSleepTimerButton).text.startsWith("定时 "))
                activity.findViewById<View>(R.id.inAppMiniSleepTimerButton).performClick()
            }
            waitForText("关闭定时").performAction(AccessibilityNodeInfo.ACTION_CLICK)
            await { controller.sleepTimerState.option == SleepTimerOption.OFF }
            assertFalse(mainValue { controller.playWhenReady })
            screenshot("sleep-timer-mini.png")
        } finally {
            automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
        }
    }

    @Test
    fun overlaySleepTimerDialogStopsAtEpisodeEndWithoutAdvancing() = withPlayback { scenario, controller ->
        val previousMode = shell("appops get ${context.packageName} SYSTEM_ALERT_WINDOW")
        val restoreMode = Regex("SYSTEM_ALERT_WINDOW: (allow|ignore|deny|default|foreground)")
            .find(previousMode)?.groupValues?.get(1) ?: "default"
        val originalFlags = automation.serviceInfo.flags
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                    AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
            scenario.onActivity { activity ->
                controller.setSleepTimer(SleepTimerOption.MINUTES_30)
                activity.findViewById<View>(R.id.floatingWindowButton).performClick()
            }
            await { controller.hasOverlayOwner }
            waitForNode("floatingSleepTimerButton").performAction(AccessibilityNodeInfo.ACTION_CLICK)
            assertTrue(waitForText("30 分钟后").isChecked)
            screenshot("sleep-timer-overlay-dialog.png")
            waitForText("播完当前集").performAction(AccessibilityNodeInfo.ACTION_CLICK)
            await { controller.sleepTimerState.option == SleepTimerOption.END_OF_EPISODE }
            mainValue {
                controller.seekTo((controller.durationMs - 500L).coerceAtLeast(0L))
                controller.togglePlayPause()
            }
            await { controller.sleepTimerState.option == SleepTimerOption.OFF && !controller.playWhenReady }
            assertEquals("qa-first", mainValue { controller.activeSession?.episode?.episodeKey })
            assertTrue(mainValue { controller.hasOverlayOwner })
            screenshot("sleep-timer-overlay-ended.png")
        } finally {
            context.stopService(FloatingPlayerService.intent(context))
            shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW $restoreMode")
            automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
        }
    }

    private fun waitForText(text: String): AccessibilityNodeInfo {
        val deadline = SystemClock.elapsedRealtime() + 8_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            automation.windows.asSequence().mapNotNull { it.root }
                .flatMap { it.findAccessibilityNodeInfosByText(text).asSequence() }
                .firstOrNull { it.isVisibleToUser && it.text?.toString() == text }?.let { return it }
            SystemClock.sleep(100L)
        }
        val visibleTexts = automation.windows.asSequence().mapNotNull { it.root }
            .flatMap { root -> root.findAccessibilityNodeInfosByText("").asSequence() }
            .mapNotNull { it.text?.toString() }
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString()
        error("Missing visible text: $text; visible texts: $visibleTexts")
    }

    @Test
    fun seriesSkipSettingsPersistAndWarningFollowsThePlayer() = withPlayback(episodeCount = 3) { scenario, controller ->
        val preferences = AutoSkipPreferenceStore(context)
        val mediaKey = mainValue { controller.activeSession!!.detail.mediaKey }
        val previousTimes = preferences.getSeriesTimes(mediaKey)
        val otherTimes = preferences.getSeriesTimes("qa-unrelated-series")
        val wasEnabled = preferences.isEnabled()
        val originalFlags = automation.serviceInfo.flags
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                    AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            preferences.setEnabled(false)
            preferences.setSeriesTimes(mediaKey, SeriesSkipTimes())
            mainValue { controller.seekTo(2_000L) }
            await { controller.canSeek && controller.currentPositionMs == 2_000L }
            showPlayerSettings(scenario)
            val autoSkip = waitForNode("optionSwitch")
            assertFalse(autoSkip.isChecked)
            assertTrue(autoSkip.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            await { preferences.isEnabled() }
            assertTrue(waitForNode("optionSwitch").isChecked)
            screenshot("series-skip-gear.png")
            assertTrue(waitForText("设置本剧跳过时间").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            waitForNode("markIntroButton")
            scenario.onActivity { activity ->
                val sheet = seriesSkipSheet(activity)
                assertTrue(sheet.findViewById<View>(R.id.skipTimeline).isShown)
                assertEquals("片头 默认", sheet.findViewById<TextView>(R.id.trackIntroLabel).text.toString())
                assertEquals("片尾 默认", sheet.findViewById<TextView>(R.id.trackOutroLabel).text.toString())
            }
            screenshot("review-zero-skip-timeline.png")
            screenshot("series-skip-sheet.png")
            assertTrue(waitForNode("manualToggle").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            scenario.onActivity { activity ->
                val sheet = seriesSkipSheet(activity)
                sheet.findViewById<android.widget.EditText>(R.id.introMinutes).setText("")
                sheet.findViewById<android.widget.EditText>(R.id.introSeconds).setText("2")
                sheet.findViewById<android.widget.EditText>(R.id.outroMinutes).setText("0")
                val seconds = sheet.findViewById<android.widget.EditText>(R.id.outroSeconds)
                seconds.setText("60")
                sheet.findViewById<View>(R.id.saveButton).performClick()
                assertNotNull(seconds.error)
                assertTrue(sheet.isShowing)
                seconds.setText("3")
                sheet.findViewById<View>(R.id.saveButton).performClick()
            }
            await { (automation.windows.none { it.root?.findAccessibilityNodeInfosByText("设置本剧跳过时间")?.isNotEmpty() == true }) }
            assertEquals(SeriesSkipTimes(2L, 3L), AutoSkipPreferenceStore(context).getSeriesTimes(mediaKey))
            assertEquals(otherTimes, preferences.getSeriesTimes("qa-unrelated-series"))
            scenario.onActivity {
                kotlinx.coroutines.runBlocking { controller.switchEpisode(1) }
            }
            await { controller.canSeek && controller.currentPositionMs == 2_000L }

            scenario.onActivity {
                controller.seekTo(8_000L)
                controller.togglePlayPause()
            }
            waitForText("即将播放下一集")
            screenshot("series-skip-portrait.png")
            scenario.onActivity { it.findViewById<View>(R.id.fullScreenButton).performClick() }
            waitForText("即将播放下一集")
            screenshot("series-skip-fullscreen.png")
            scenario.onActivity {
                it.findViewById<View>(R.id.fullScreenBackButton).performClick()
                VideoPlayerActivity::class.java.getDeclaredMethod("showInAppMiniPlayer")
                    .apply { isAccessible = true }.invoke(it)
                assertTrue(it.findViewById<View>(R.id.miniNextEpisodeHint).isShown)
            }
            screenshot("series-skip-mini.png")
            scenario.onActivity {
                controller.pause()
                assertFalse(it.findViewById<View>(R.id.miniNextEpisodeHint).isShown)
                controller.seekTo(16_600L)
                controller.togglePlayPause()
            }
            await { controller.activeSession?.episode?.episodeKey == "qa-episode-3" }
            assertFalse(mainValue { controller.showNextEpisodeHint })
        } finally {
            preferences.setSeriesTimes(mediaKey, previousTimes)
            preferences.setEnabled(wasEnabled)
            automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
        }
    }

    @Test
    fun seriesSkipMarkersSaveFromBothPlayerSizesWithoutKeyboard() = withPlayback { scenario, controller ->
        val preferences = AutoSkipPreferenceStore(context)
        val mediaKey = mainValue { controller.activeSession!!.detail.mediaKey }
        val previousTimes = preferences.getSeriesTimes(mediaKey)
        val originalFlags = automation.serviceInfo.flags
        fun openFromGear() {
            showPlayerSettings(scenario)
            assertTrue(waitForText("设置本剧跳过时间").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            waitForNode("saveButton")
        }
        fun assertEmptyTimeHints() {
            for (id in listOf("introMinutes", "introSeconds", "outroMinutes", "outroSeconds")) {
                val field = waitForNode(id)
                assertTrue(field.isShowingHintText)
                assertEquals("00", field.text.toString())
            }
        }
        fun assertTimelineAndKeyboardHidden(positionMs: Long) {
            scenario.onActivity { activity ->
                val sheet = seriesSkipSheet(activity)
                assertFalse(sheet.findViewById<View>(R.id.manualFields).isShown)
                val track = sheet.findViewById<View>(R.id.skipTimeline)
                assertTrue(track.isShown && sheet.findViewById<View>(R.id.playbackTimeBar).isShown)
                val expectedTime = "${SeriesSkipLabels.duration(positionMs / 1_000L)} / " +
                    SeriesSkipLabels.duration(controller.durationMs / 1_000L)
                assertEquals(expectedTime, sheet.findViewById<TextView>(R.id.playbackTime).text.toString())
                val intro = sheet.findViewById<View>(R.id.markIntroButton)
                val outro = sheet.findViewById<View>(R.id.markOutroButton)
                assertEquals(intro.top, outro.top)
                assertTrue(kotlin.math.abs(intro.width - outro.width) <= 1)
                for ((titleId, durationId) in listOf(
                    R.id.markIntroTitle to R.id.markIntroDuration,
                    R.id.markOutroTitle to R.id.markOutroDuration,
                )) {
                    val title = sheet.findViewById<View>(titleId)
                    val duration = sheet.findViewById<TextView>(durationId)
                    val bounds = Rect()
                    assertTrue(title.bottom <= duration.top && duration.text.startsWith("跳过"))
                    assertTrue(duration.getGlobalVisibleRect(bounds) && bounds.height() == duration.height)
                }
                val card = sheet.findViewById<View>(R.id.markCard)
                val hint = sheet.findViewById<View>(R.id.applyHint)
                val manual = sheet.findViewById<View>(R.id.manualToggle)
                assertTrue(card.bottom <= hint.top && hint.bottom <= manual.top)
                val visible = Rect()
                val save = sheet.findViewById<View>(R.id.saveButton)
                assertTrue(save.getGlobalVisibleRect(visible) && visible.height() == save.height)
                val insets = androidx.core.view.ViewCompat.getRootWindowInsets(sheet.window!!.decorView)
                assertNotNull(insets)
                assertFalse(insets!!.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()))
            }
        }
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                    AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            preferences.setSeriesTimes(mediaKey, SeriesSkipTimes())
            mainValue { controller.pause(); controller.seekTo(0L) }
            await { controller.canSeek && controller.currentPositionMs == 0L }
            openFromGear()
            assertFalse(waitForNode("markIntroButton").isEnabled)
            assertFalse(waitForNode("markOutroButton").isEnabled)
            assertTrue(waitForNode("manualToggle").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertEmptyTimeHints()
            screenshot("series-skip-empty-portrait.png")
            assertTrue(waitForNode("manualToggle").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            mainValue { controller.seekTo(2_000L) }
            await { controller.canSeek && controller.currentPositionMs == 2_000L }
            val introButton = waitForNode("markIntroButton")
            assertTrue("The ready player should allow marking the intro", introButton.isEnabled)
            assertTrue(introButton.contentDescription.toString().contains("跳过 00:02"))
            assertTrue(introButton.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            waitForText("片头 跳过 00:02")
            assertTimelineAndKeyboardHidden(2_000L)
            screenshot("series-skip-markers-portrait.png")
            assertTrue(waitForNode("manualToggle").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertEquals("02", waitForNode("introSeconds").text.toString())
            assertEquals(SeriesSkipTimes(), preferences.getSeriesTimes(mediaKey))
            assertTrue(waitForNode("saveButton").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            await { preferences.getSeriesTimes(mediaKey) == SeriesSkipTimes(2L, 0L) }

            scenario.onActivity { activity ->
                activity.findViewById<View>(R.id.fullScreenButton).performClick()
                controller.seekTo(controller.durationMs - 3_000L)
            }
            await { controller.canSeek && controller.durationMs - controller.currentPositionMs == 3_000L }
            openFromGear()
            assertTrue(waitForNode("markOutroButton").contentDescription.toString().contains("跳过 00:03"))
            assertTrue(waitForNode("markOutroButton").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            waitForText("片尾 跳过 00:03")
            assertTimelineAndKeyboardHidden(mainValue { controller.durationMs - 3_000L })
            screenshot("series-skip-markers-fullscreen.png")
            assertTrue(waitForNode("manualToggle").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertEquals("03", waitForNode("outroSeconds").text.toString())
            screenshot("series-skip-manual-fullscreen.png")
            assertTrue(waitForNode("closeButton").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertEquals(SeriesSkipTimes(2L, 0L), preferences.getSeriesTimes(mediaKey))

            openFromGear()
            waitForText("片尾 默认")
            assertTrue(waitForNode("markOutroButton").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertTrue(waitForNode("manualToggle").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertEquals("03", waitForNode("outroSeconds").text.toString())
            assertTrue(waitForNode("saveButton").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            await { preferences.getSeriesTimes(mediaKey) == SeriesSkipTimes(2L, 3L) }
            openFromGear()
            assertTrue(waitForNode("resetButton").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            waitForText("片头 默认")
            waitForText("片尾 默认")
            assertTrue(waitForNode("manualToggle").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertEmptyTimeHints()
            screenshot("series-skip-empty-fullscreen.png")
            assertEquals(SeriesSkipTimes(2L, 3L), preferences.getSeriesTimes(mediaKey))
            assertTrue(waitForNode("saveButton").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            await { preferences.getSeriesTimes(mediaKey) == SeriesSkipTimes() }
        } finally {
            preferences.setSeriesTimes(mediaKey, previousTimes)
            automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
        }
    }

    @Test
    fun fullscreenDrawerAndPlaybackGestures() = withPlayback { scenario, controller ->
        lateinit var player: androidx.media3.ui.PlayerView
        scenario.onActivity {
            player = it.findViewById(R.id.playerView)
            assertTrue(player.findViewById<View>(androidx.media3.ui.R.id.exo_play_pause).isShown)
            assertEquals(View.GONE, player.findViewById<View>(R.id.playerNextEpisodeButton).visibility)
            assertEquals(View.GONE, player.findViewById<View>(R.id.playerEpisodePickerButton).visibility)
        }
        screenshot("playback-toolbar-portrait.png")
        mainValue { (player.context as VideoPlayerActivity).findViewById<View>(R.id.episodeAllButton).performClick() }
        screenshot("playback-episodes-bottom-sheet.png")
        val screen = automation.takeScreenshot() ?: error("Screenshot unavailable")
        try {
            assertEquals("Episode sheet surface reaches the window bottom",
                mainValue { player.context.getColor(R.color.surface) },
                screen.getPixel(screen.width / 2, screen.height - 2))
        } finally {
            screen.recycle()
        }
        shell("input keyevent KEYCODE_BACK")
        await { node("episodeGrid") == null }
        fun touch(action: Int, start: Long, fraction: Float) = mainValue {
            MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, player.width * fraction, player.height * 0.4f, 0)
                .also { player.dispatchTouchEvent(it); it.recycle() }
        }
        fun hold(fraction: Float) {
            val tap = SystemClock.uptimeMillis()
            touch(MotionEvent.ACTION_DOWN, tap, fraction)
            touch(MotionEvent.ACTION_UP, tap, fraction)
            SystemClock.sleep(70L)
            val start = SystemClock.uptimeMillis()
            touch(MotionEvent.ACTION_DOWN, start, fraction)
            await { player.player?.playbackParameters?.speed == 2f && controller.playWhenReady }
            scenario.onActivity { activity ->
                val feedback = activity.findViewById<TextView>(R.id.playerGestureFeedback)
                val container = activity.findViewById<View>(R.id.playerContainer)
                assertTrue(feedback.isShown)
                assertEquals(activity.getString(R.string.player_gesture_boost), feedback.text.toString())
                assertSame(container, feedback.parent)
                val expectedTop = if (
                    activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                ) {
                    activity.findViewById<View>(R.id.fullScreenTitleBar).paddingTop +
                        activity.resources.getDimensionPixelSize(R.dimen.dp_52)
                } else {
                    activity.resources.getDimensionPixelSize(R.dimen.dp_52)
                }
                assertEquals(expectedTop, feedback.y.toInt())
            }
            screenshot(if (fraction < .5f) "toolbar-portrait-boost.png" else "toolbar-fullscreen-boost.png")
            touch(MotionEvent.ACTION_UP, start, fraction)
            await { player.player?.playbackParameters?.speed == 1.25f && !controller.playWhenReady }
        }
        mainValue { player.player!!.setPlaybackSpeed(1.25f) }
        hold(0.15f)
        scenario.onActivity { it.findViewById<View>(R.id.fullScreenButton).performClick() }
        await {
            player.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE &&
                player.rootView.width > player.rootView.height &&
                player.findViewById<View>(R.id.playerEpisodePickerButton).isShown
        }
        screenshot("playback-toolbar-fullscreen.png")
        scenario.onActivity { activity ->
            player.showController()
            assertEquals(android.graphics.Color.WHITE, player.findViewById<TextView>(androidx.media3.ui.R.id.exo_duration).currentTextColor)
            assertTrue(activity.findViewById<View>(R.id.fullScreenMenuButton).performClick())
        }
        await { !player.useController }
        screenshot("playback-fullscreen-menu.png")
        shell("input tap ${player.rootView.width / 4} ${player.rootView.height / 2}")
        await { player.useController && player.isControllerFullyVisible }
        mainValue {
            player.showController()
            val speed = player.findViewById<View>(R.id.playerSpeedButton)
            assertTrue(speed.isShown)
            assertTrue(speed.performClick())
        }
        await { !player.isControllerFullyVisible && !player.useController }
        screenshot("playback-speed-drawer.png")
        shell("input keyevent KEYCODE_BACK")
        await { player.useController }
        mainValue {
            player.showController()
            val picker = player.findViewById<View>(R.id.playerEpisodePickerButton)
            assertTrue(picker.isShown)
            assertTrue(picker.performClick())
        }
        await { !player.useController }
        await {
            val activity = player.context as VideoPlayerActivity
            val drawer = VideoPlayerActivity::class.java.getDeclaredField("activeSidePanel")
                .apply { isAccessible = true }.get(activity) as android.app.Dialog
            val grid = drawer.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.episodeGrid)
            (grid.layoutManager as androidx.recyclerview.widget.GridLayoutManager).spanCount in 2..3 &&
                grid.childCount >= 2 && grid.getChildAt(1).left > grid.getChildAt(0).left
        }
        screenshot("playback-episodes-drawer.png")
        shell("input keyevent KEYCODE_BACK")
        await { player.useController }
        hold(0.85f)
        fun doubleTap() {
            repeat(2) { index ->
                if (index != 0) SystemClock.sleep(70)
                val time = SystemClock.uptimeMillis()
                touch(MotionEvent.ACTION_DOWN, time, 0.5f)
                touch(MotionEvent.ACTION_UP, time, 0.5f)
            }
        }
        mainValue { player.showController() }
        val firstTap = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, firstTap, 0.5f)
        touch(MotionEvent.ACTION_UP, firstTap, 0.5f)
        SystemClock.sleep(70L)
        val secondTap = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, secondTap, 0.5f)
        assertFalse(mainValue { controller.playWhenReady })
        touch(MotionEvent.ACTION_UP, secondTap, 0.5f)
        await { controller.playWhenReady && player.isControllerFullyVisible }
        mainValue { player.hideController() }

        mainValue {
            val detail = controller.activeSession!!.detail
            val last = detail.episodes.last()
            assertTrue(controller.prepare(detail, last, shouldPlay = true))
        }
        await { controller.isPlaying }
        mainValue { controller.seekTo(controller.durationMs) }
        await { controller.isPlaybackEnded }
        doubleTap()
        await { controller.isPlaying && controller.currentPositionMs < 5_000 && !player.isControllerFullyVisible }
    }

    @Test
    @androidx.media3.common.util.UnstableApi
    fun playbackReviewRegressions() = withPlayback { scenario, controller ->
        val prefs = AutoSkipPreferenceStore(context)
        val (detail, first) = mainValue { controller.activeSession!! }
        val previousTimes = prefs.getSeriesTimes(detail.mediaKey)
        val wasSkipEnabled = prefs.isEnabled()
        val wasAdvanceEnabled = prefs.isAutoAdvanceEnabled()
        lateinit var player: androidx.media3.ui.PlayerView
        scenario.onActivity { activity ->
            player = activity.findViewById(R.id.playerView)
        }
        fun touch(action: Int, start: Long, fraction: Float) = mainValue {
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, player.width * fraction, player.height / 2f, 0)
            player.dispatchTouchEvent(event)
            event.recycle()
        }
        var requestedNext = false
        val removeListener = mainValue { controller.addStateListener { if (controller.pendingEpisode != null) requestedNext = true } }
        try {
            prefs.setEnabled(true)
            prefs.setAutoAdvanceEnabled(true)
            prefs.setSeriesTimes(detail.mediaKey, SeriesSkipTimes(introSeconds = 7L, outroSeconds = 4L))
            mainValue { assertTrue(controller.prepare(detail, first, shouldPlay = false)) }
            await { controller.canSeek }
            val outroStart = mainValue { controller.durationMs - 4_000L }
            mainValue {
                controller.seekTo(outroStart - 1_000L)
                player.player!!.setPlaybackSpeed(1.25f)
                player.controllerShowTimeoutMs = 0
                player.hideController()
            }
            val holdStart = SystemClock.uptimeMillis()
            touch(MotionEvent.ACTION_DOWN, holdStart, 0.15f)
            await { controller.currentPositionMs > outroStart + 250L && player.player!!.playbackParameters.speed == 2f }
            screenshot("review-boost-past-outro.png")
            touch(MotionEvent.ACTION_UP, holdStart, 0.15f)
            await { !controller.playWhenReady && player.player!!.playbackParameters.speed == 1.25f }
            mainValue {
                assertFalse(requestedNext)
                assertEquals(first.episodeKey, controller.activeSession!!.episode.episodeKey)
                player.showController()
                assertTrue(player.findViewById<View>(R.id.fullScreenButton).performClick())
            }
            val picker = mainValue { player.findViewById<View>(R.id.playerEpisodePickerButton) }
            await { player.rootView.width > player.rootView.height && picker.isShown }
            screenshot("review-fullscreen-controls.png")
            mainValue {
                assertTrue(controller.prepare(detail, detail.episodes.last(), shouldPlay = false))
                player.hideController()
            }
            await { controller.canSeek }
            mainValue {
                controller.seekTo(controller.durationMs - 250L)
                controller.togglePlayPause()
            }
            await { controller.isPlaybackEnded }
            repeat(2) { index ->
                if (index != 0) SystemClock.sleep(70L)
                val start = SystemClock.uptimeMillis()
                touch(MotionEvent.ACTION_DOWN, start, 0.5f)
                touch(MotionEvent.ACTION_UP, start, 0.5f)
            }
            await { controller.isPlaying }
            mainValue {
                assertTrue("Replays at the configured intro boundary", controller.currentPositionMs in 7_000L..8_500L)
                assertFalse(player.isControllerFullyVisible)
            }
            screenshot("review-double-tap-replay.png")
            mainValue {
                controller.pause()
                player.showController()
                assertTrue(player.findViewById<View>(R.id.fullScreenButton).performClick())
            }
            val secondary = mainValue { player.findViewById<View>(R.id.playerSecondaryControls) }
            await {
                player.rootView.height > player.rootView.width && !picker.isShown &&
                    secondary.width == 0 && player.isControllerFullyVisible
            }
            mainValue {
                val fullscreen = player.findViewById<View>(R.id.fullScreenButton)
                assertTrue(fullscreen.isShown)
                val margin = (fullscreen.layoutParams as android.view.ViewGroup.MarginLayoutParams).rightMargin
                assertEquals((fullscreen.parent as View).width, fullscreen.right + margin)
                assertNull(player.findViewById<View>(androidx.media3.ui.R.id.exo_overflow_show))
            }
            screenshot("review-after-fullscreen-exit.png")
        } finally {
            mainValue { removeListener() }
            prefs.setSeriesTimes(detail.mediaKey, previousTimes)
            prefs.setEnabled(wasSkipEnabled)
            prefs.setAutoAdvanceEnabled(wasAdvanceEnabled)
        }
    }

    @Test
    @androidx.media3.common.util.UnstableApi
    fun playerAccessibilityClickTogglesControlsBeforeAndAfterPlayerAttachment() = withPlayback { scenario, _ ->
        val originalFlags = automation.serviceInfo.flags
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                    AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            lateinit var playerView: PlayerView
            scenario.onActivity { activity ->
                playerView = activity.findViewById(R.id.playerView)
                playerView.controllerShowTimeoutMs = 0
                playerView.hideController()
            }
            fun verifyClick() {
                assertTrue(waitForNode("playerView").performAction(AccessibilityNodeInfo.ACTION_CLICK))
                await { playerView.isControllerFullyVisible }
                assertTrue(waitForNode("playerView").performAction(AccessibilityNodeInfo.ACTION_CLICK))
                await { !playerView.isControllerFullyVisible }
            }
            verifyClick()
            val player = mainValue { checkNotNull(playerView.player).also { playerView.player = null } }
            try {
                verifyClick()
            } finally {
                mainValue { playerView.player = player }
            }
        } finally {
            automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
        }
    }

    @Test
    @androidx.media3.common.util.UnstableApi
    fun portraitGesturesAndPlaybackMenu() = withPlayback { scenario, controller ->
        val prefs = AutoSkipPreferenceStore(context)
        val originalAdvance = prefs.isAutoAdvanceEnabled()
        val originalFlags = automation.serviceInfo.flags
        lateinit var player: androidx.media3.ui.PlayerView
        lateinit var top: View
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                    AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            scenario.onActivity { activity ->
                player = activity.findViewById(R.id.playerView)
                top = activity.findViewById(R.id.playerTopBar)
                player.controllerShowTimeoutMs = 0
                player.showController()
                assertEquals(0, player.findViewById<View>(R.id.playerSecondaryControls).width)
                assertFalse(player.findViewById<View>(R.id.playerCompactPlayPause).isShown)
                assertTrue(player.findViewById<View>(androidx.media3.ui.R.id.exo_play_pause).isShown)
            }
            fun tap() = mainValue {
                val now = SystemClock.uptimeMillis()
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    MotionEvent.obtain(now, now, action, player.width * .5f, player.height * .4f, 0).also {
                        player.dispatchTouchEvent(it)
                        it.recycle()
                    }
                }
            }
            fun doubleTap() {
                tap()
                SystemClock.sleep(70)
                tap()
            }
            tap()
            await { !player.isControllerFullyVisible && !top.isShown }
            doubleTap()
            await { controller.playWhenReady && !player.isControllerFullyVisible && !top.isShown }
            tap()
            await { player.isControllerFullyVisible && top.isShown }
            doubleTap()
            await { !controller.playWhenReady && player.isControllerFullyVisible && top.isShown }
            screenshot("toolbar-portrait.png")

            scenario.onActivity { activity ->
                assertTrue(activity.findViewById<View>(R.id.portraitPlayerMenuButton).performClick())
            }
            waitForNode("inlineSpeeds")
            screenshot("toolbar-portrait-menu.png")
            val autoSkip = bounds("optionSwitch")
            val skipTime = Rect().also { waitForText("设置本剧跳过时间").getBoundsInScreen(it) }
            val sleepTimer = Rect().also { waitForText("定时暂停").getBoundsInScreen(it) }
            assertEquals(autoSkip.bottom, skipTime.top)
            assertEquals(skipTime.bottom, sleepTimer.top)
            assertTrue(waitForText("1.5×").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            await { player.player!!.playbackParameters.speed == 1.5f }
            val toggle = waitForNode("autoAdvanceSwitch")
            if (toggle.isChecked) assertTrue(toggle.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            await { !prefs.isAutoAdvanceEnabled() }
            shell("input keyevent KEYCODE_BACK")
            scenario.onActivity { activity ->
                val video = activity.findViewById<View>(R.id.playerContainer)
                val feedback = activity.findViewById<View>(R.id.playerGestureFeedback)
                assertSame(video, feedback.parent)
            }
            val first = mainValue { controller.activeSession!!.episode }
            mainValue { controller.togglePlayPause() }
            await { controller.isPlaying }
            mainValue { controller.seekTo(controller.durationMs) }
            await { controller.isPlaybackEnded }
            assertEquals(first, mainValue { controller.activeSession!!.episode })
            assertFalse(mainValue { controller.showNextEpisodeHint })
        } finally {
            prefs.setAutoAdvanceEnabled(originalAdvance)
            automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
        }
    }

    @Test
    fun compactControlsPlayAndPause() = withPlayback { scenario, controller ->
        lateinit var player: androidx.media3.ui.PlayerView
        scenario.onActivity { activity ->
            player = activity.findViewById(R.id.playerView)
            player.layoutParams = player.layoutParams.apply {
                height = (88 * player.resources.displayMetrics.density).toInt()
            }
            player.showController()
        }
        await {
            player.findViewById<View>(R.id.playerCompactPlayPause).isShown &&
                !player.findViewById<View>(androidx.media3.ui.R.id.exo_play_pause).isShown
        }
        scenario.onActivity {
            assertTrue(player.findViewById<View>(R.id.playerCompactPlayPause).performClick())
        }
        await { controller.isPlaying }
        screenshot("review-compact-playback-controls.png")
        scenario.onActivity {
            player.showController()
            assertTrue(player.findViewById<View>(R.id.playerCompactPlayPause).performClick())
        }
        await { !controller.playWhenReady }
    }

    @Test
    fun seriesSkipTimelineTracksPlaybackAndSeeksTheVideoBeforeRelease() = withPlayback { scenario, controller ->
        val originalFlags = automation.serviceInfo.flags
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                    AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            repeat(2) { pass ->
                scenario.onActivity { activity ->
                    if (pass == 1) activity.findViewById<View>(R.id.fullScreenButton).performClick()
                    controller.pause()
                    controller.seekTo(2_000L)
                }
                await { controller.canSeek && controller.currentPositionMs == 2_000L }
                showPlayerSettings(scenario)
                assertTrue(waitForText("设置本剧跳过时间").performAction(AccessibilityNodeInfo.ACTION_CLICK))
                waitForNode("playbackTimeBar")
                lateinit var playbackTime: TextView
                scenario.onActivity { activity ->
                    playbackTime = seriesSkipSheet(activity).findViewById(R.id.playbackTime)
                    assertEquals("00:02 / 00:20", playbackTime.text.toString())
                }
                mainValue { controller.togglePlayPause() }
                await {
                    val elapsed = controller.currentPositionMs / 1_000L
                    playbackTime.isShown && elapsed in 3L..8L &&
                        playbackTime.text.toString() == "${SeriesSkipLabels.duration(elapsed)} / 00:20"
                }
                val down = SystemClock.uptimeMillis()
                scenario.onActivity { activity ->
                    dispatchScrubEvent(seriesSkipSheet(activity).findViewById(R.id.playbackTimeBar),
                        down, MotionEvent.ACTION_DOWN, .4f)
                }
                await { !controller.playWhenReady && controller.currentPositionMs in 7_000L..9_000L }
                SystemClock.sleep(170L)
                scenario.onActivity { activity ->
                    dispatchScrubEvent(seriesSkipSheet(activity).findViewById(R.id.playbackTimeBar),
                        down, MotionEvent.ACTION_MOVE, .6f)
                }
                await { controller.currentPositionMs in 11_000L..13_000L }
                scenario.onActivity { activity ->
                    dispatchScrubEvent(seriesSkipSheet(activity).findViewById(R.id.playbackTimeBar),
                        down, MotionEvent.ACTION_UP, .6f)
                }
                await { controller.canSeek && controller.currentPositionMs in 11_000L..13_000L }
                val marked = mainValue { SeriesSkipMarkers.fromPlayback(controller.currentPositionMs, controller.durationMs).introSeconds!! }
                assertTrue(waitForNode("markIntroButton").performAction(AccessibilityNodeInfo.ACTION_CLICK))
                waitForText("片头 跳过 ${SeriesSkipLabels.duration(marked)}")
                screenshot(if (pass == 0) "series-skip-scrub-portrait.png" else "series-skip-scrub-fullscreen.png")
                assertTrue(waitForNode("closeButton").performAction(AccessibilityNodeInfo.ACTION_CLICK))
                await { node("saveButton") == null }
            }
        } finally {
            automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
        }
    }

    @Test
    @androidx.test.filters.SdkSuppress(minSdkVersion = 30)
    fun narrowDrawerKeepsTimeFieldsAndNumberedEpisodesReadable() = withPlayback { scenario, controller ->
        lateinit var drawer: PlayerSidePanel
        lateinit var refreshPlayback: () -> Unit
        var playback: SeriesAutoSkipSheet.Playback? = SeriesAutoSkipSheet.Playback(null, 20_000L, 2_000L)
        scenario.onActivity { activity ->
            val density = activity.resources.displayMetrics.density
            drawer = PlayerSidePanel(activity, (500 * density).toInt(), wide = true)
            SeriesAutoSkipSheet.show(activity, SeriesSkipTimes(59_999, 599),
                playback = { playback },
                observePlayback = { refresh -> refreshPlayback = refresh; {} },
                beginSeekPreview = controller::beginSeekPreview,
                sidePanel = drawer, onSave = {})
            drawer.findViewById<View>(R.id.manualToggle).performClick()
        }
        await { drawer.findViewById<View>(R.id.introSeconds).width > 0 }
        scenario.onActivity {
            val card = drawer.findViewById<View>(R.id.markCard)
            val manual = drawer.findViewById<View>(R.id.manualFields)
            val introMinutes = drawer.findViewById<android.widget.EditText>(R.id.introMinutes)
            assertTrue(card.isShown)
            val timeBar = drawer.findViewById<View>(R.id.playbackTimeBar)
            assertFalse(timeBar.isEnabled)
            val markIntro = drawer.findViewById<View>(R.id.markIntroButton)
            val markOutro = drawer.findViewById<View>(R.id.markOutroButton)
            assertTrue(markIntro.isEnabled && markOutro.isEnabled)
            assertTrue(markIntro.contentDescription.toString().contains("00:02"))
            assertTrue(markOutro.contentDescription.toString().contains("00:18"))
            playback = playback?.copy(positionMs = 2_600L)
            assertTrue(markIntro.performClick())
            assertTrue(markOutro.performClick())
            assertEquals("02", drawer.findViewById<TextView>(R.id.introSeconds).text.toString())
            assertEquals("18", drawer.findViewById<TextView>(R.id.outroSeconds).text.toString())
            introMinutes.setText("999")
            playback = null
            refreshPlayback()
            assertFalse(card.isShown)
            assertTrue(manual.isShown)
            assertEquals("999", introMinutes.text.toString())
            playback = SeriesAutoSkipSheet.Playback(null, 20_000L, 5_000L, supportsSeeking = true)
            refreshPlayback()
            assertTrue(card.isShown)
            assertTrue(timeBar.isEnabled)
            assertEquals("00:05 / 00:20", drawer.findViewById<TextView>(R.id.playbackTime).text.toString())
            assertEquals("999", introMinutes.text.toString())
            for (id in listOf(R.id.introMinutes, R.id.introSeconds, R.id.outroMinutes, R.id.outroSeconds)) {
                val input = drawer.findViewById<android.widget.EditText>(id)
                val textWidth = input.paint.measureText(input.text.toString())
                assertTrue("Input does not fit: ${input.text}",
                    textWidth <= input.width - input.compoundPaddingStart - input.compoundPaddingEnd)
            }
        }
        val previousFlags = automation.serviceInfo.flags
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                    AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            val fieldLabels = mapOf(
                "introMinutes" to R.string.series_skip_intro_minutes,
                "introSeconds" to R.string.series_skip_intro_seconds,
                "outroMinutes" to R.string.series_skip_outro_minutes,
                "outroSeconds" to R.string.series_skip_outro_seconds,
            )
            fieldLabels.forEach { (field, label) ->
                val input = waitForNode(field)
                assertEquals(context.getString(label), input.labeledBy?.contentDescription?.toString())
            }
        } finally {
            automation.serviceInfo = automation.serviceInfo.apply { flags = previousFlags }
        }
        screenshot("review-narrow-skip-fields.png")
        scenario.onActivity { drawer.dismissImmediately() }
        scenario.onActivity { activity ->
            val density = activity.resources.displayMetrics.density
            drawer = PlayerSidePanel(activity, (680 * density).toInt())
            val episodes = (100..105).map { Episode("review-$it", "$it", it, "") }
            val detail = VideoDetail("review-numbers", "三位集号", "", episodes.size, episodes = episodes)
            EpisodePickerSheet.show(activity, detail, episodes.first(), setOf(episodes[1].episodeKey), drawer) { true }
        }
        await { drawer.findViewById<RecyclerView>(R.id.episodeGrid).childCount > 1 }
        scenario.onActivity {
            val grid = drawer.findViewById<RecyclerView>(R.id.episodeGrid)
            assertEquals(2, (grid.layoutManager as androidx.recyclerview.widget.GridLayoutManager).spanCount)
            for (index in 0..1) {
                val cell = grid.getChildAt(index)
                val number = cell.findViewById<TextView>(R.id.pickNumber)
                assertEquals(3, number.text.length)
                assertNotNull(cell.findViewById<TextView>(R.id.pickNumber).compoundDrawablesRelative[0])
                assertTrue(number.paint.measureText(number.text.toString()) <= number.width)
            }
        }
        screenshot("review-narrow-episode-numbers.png")
        scenario.onActivity { activity ->
            val grid = drawer.findViewById<RecyclerView>(R.id.episodeGrid)
            val panel = grid.parent.parent as View
            val inset = (80 * activity.resources.displayMetrics.density).toInt()
            val cutout = android.view.WindowInsets.Type.displayCutout()
            panel.dispatchApplyWindowInsets(android.view.WindowInsets.Builder()
                .setInsets(cutout, android.graphics.Insets.of(0, 0, inset, 0))
                .setVisible(cutout, true).build())
            assertEquals(inset, panel.paddingRight)
        }
        await {
            val grid = drawer.findViewById<RecyclerView>(R.id.episodeGrid)
            (grid.layoutManager as androidx.recyclerview.widget.GridLayoutManager).spanCount == 1 &&
                grid.childCount >= 2 && grid.getChildAt(1).top >= grid.getChildAt(0).bottom
        }
        screenshot("review-cutout-episode-numbers.png")
        scenario.onActivity { drawer.dismissImmediately() }
    }

    private fun showPlayerSettings(scenario: ActivityScenario<VideoPlayerActivity>) {
        scenario.onActivity { activity ->
            val player = activity.findViewById<androidx.media3.ui.PlayerView>(R.id.playerView)
            player.showController()
            val portraitMenu = activity.findViewById<View>(R.id.portraitPlayerMenuButton)
            val menu = if (portraitMenu.isShown) portraitMenu else activity.findViewById(R.id.fullScreenMenuButton)
            assertTrue(menu.performClick())
        }
    }

    private fun seriesSkipSheet(activity: VideoPlayerActivity): android.app.Dialog =
        VideoPlayerActivity::class.java.getDeclaredField("seriesSkipSheet")
            .apply { isAccessible = true }.get(activity) as android.app.Dialog

    @Test
    fun portraitAndFullscreenSeekPreviewAndPictureMode() =
        FixtureServer(instrumentation.context).use { server ->
            val oldFlags = automation.serviceInfo.flags
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            try {
                withPlayback(sourceUrl = server.url("/playback-test.mp4")) { scenario, controller ->
                    lateinit var player: PlayerView
                    lateinit var progress: View
                    lateinit var feedback: TextView
                    lateinit var card: View
                    lateinit var image: ImageView
                    lateinit var frame: View
                    scenario.onActivity { activity ->
                        player = activity.findViewById(R.id.playerView)
                        progress = player.findViewById(MediaR.id.exo_progress)
                        feedback = activity.findViewById(R.id.playerGestureFeedback)
                        card = activity.findViewById(R.id.playerSeekPreview)
                        image = activity.findViewById(R.id.playerSeekPreviewImage)
                        frame = player.findViewById(MediaR.id.exo_content_frame)
                        player.controllerShowTimeoutMs = 0
                    }
                    fun touch(view: View, start: Long, action: Int, x: Float, y: Float = .5f) = mainValue {
                        MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, view.width * x, view.height * y, 0)
                            .also { view.dispatchTouchEvent(it); it.recycle() }
                    }
                    fun horizontal(startMs: Long, endX: Float, endAction: Int, expectedMs: Long, capture: String? = null) {
                        mainValue { controller.seekTo(startMs); player.hideController() }
                        await { controller.canSeek && controller.currentPositionMs == startMs }
                        val time = SystemClock.uptimeMillis()
                        touch(player, time, MotionEvent.ACTION_DOWN, .5f)
                        touch(player, time, MotionEvent.ACTION_MOVE, endX)
                        mainValue {
                            assertTrue(feedback.isShown)
                            assertEquals(startMs, controller.currentPositionMs)
                        }
                        capture?.let { screenshot("seek-gesture-$it.png") }
                        touch(player, time, endAction, endX)
                        await { controller.canSeek && kotlin.math.abs(controller.currentPositionMs - expectedMs) <= 100 }
                        mainValue {
                            assertFalse(feedback.isShown)
                            assertFalse(player.isControllerFullyVisible)
                            assertFalse(controller.playWhenReady)
                        }
                    }
                    fun verifyPreview(suffix: String) {
                        mainValue { player.showController() }
                        await { progress.isShown }
                        val time = SystemClock.uptimeMillis()
                        touch(progress, time, MotionEvent.ACTION_DOWN, .08f)
                        await { card.isShown && image.isShown }
                        val first = mainValue { (image.drawable as BitmapDrawable).bitmap }
                        val oldX = mainValue { card.x }
                        touch(progress, time, MotionEvent.ACTION_MOVE, .76f)
                        await {
                            card.x > oldX && image.isShown &&
                                !first.sameAs((image.drawable as BitmapDrawable).bitmap)
                        }
                        screenshot("seek-preview-$suffix.png")
                        touch(progress, time, MotionEvent.ACTION_CANCEL, .76f)
                        await { !card.isShown }
                    }
                    fun chooseMode(menu: Int, label: String, expected: Int) {
                        scenario.onActivity { assertTrue(it.findViewById<View>(menu).performClick()) }
                        assertTrue(waitForText("画面比例").performAction(AccessibilityNodeInfo.ACTION_CLICK))
                        assertTrue(waitForText(label).performAction(AccessibilityNodeInfo.ACTION_CLICK))
                        await { player.resizeMode == expected && player.isControllerFullyVisible }
                    }
                    horizontal(5_000, .75f, MotionEvent.ACTION_UP, 10_000, capture = "portrait")
                    horizontal(10_000, .25f, MotionEvent.ACTION_CANCEL, 10_000)
                    verifyPreview("portrait")
                    chooseMode(R.id.portraitPlayerMenuButton, "填充", AspectRatioFrameLayout.RESIZE_MODE_FILL)
                    scenario.onActivity { it.findViewById<View>(R.id.fullScreenButton).performClick() }
                    await { player.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE && player.width > player.height }
                    await { frame.height == player.height && frame.width == player.width }
                    verifyPreview("fullscreen")
                    screenshot("picture-fill-fullscreen.png")
                    horizontal(10_000, .25f, MotionEvent.ACTION_UP, 5_000, capture = "fullscreen")
                    mainValue { player.showController() }
                    chooseMode(R.id.fullScreenMenuButton, "裁剪", AspectRatioFrameLayout.RESIZE_MODE_ZOOM)
                    await { frame.height > player.height || frame.width > player.width }
                    screenshot("picture-crop-fullscreen.png")
                    chooseMode(R.id.fullScreenMenuButton, "适应", AspectRatioFrameLayout.RESIZE_MODE_FIT)
                    await { (frame.height < player.height || frame.width < player.width) }
                    screenshot("picture-fit-fullscreen.png")
                    chooseMode(R.id.fullScreenMenuButton, "裁剪", AspectRatioFrameLayout.RESIZE_MODE_ZOOM)
                    val detailBody = mainValue {
                        val activity = player.context as VideoPlayerActivity
                        activity.findViewById<View>(R.id.fullScreenButton).performClick()
                        activity.findViewById<View>(R.id.detailBody)
                    }
                    await { detailBody.isShown }
                    assertEquals(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, mainValue { player.resizeMode })
                    assertFalse(mainValue { controller.playWhenReady })
                }
            } finally {
                automation.serviceInfo = automation.serviceInfo.apply { flags = oldFlags }
            }
        }

    @Test
    fun hlsScrubbingShowsTargetTimeWithoutThumbnail() = FixtureServer(instrumentation.context).use { server ->
        withPlayback(sourceUrl = server.url("/download/master.m3u8")) { scenario, controller ->
            lateinit var progress: View
            lateinit var card: View
            val start = SystemClock.uptimeMillis()
            scenario.onActivity {
                val player = it.findViewById<PlayerView>(R.id.playerView)
                player.showController()
                progress = player.findViewById(MediaR.id.exo_progress)
                card = it.findViewById(R.id.playerSeekPreview)
                MotionEvent.obtain(start, start, MotionEvent.ACTION_DOWN, progress.width * .5f, progress.height * .5f, 0)
                    .also { event -> progress.dispatchTouchEvent(event); event.recycle() }
                assertTrue(card.isShown)
                assertFalse(it.findViewById<View>(R.id.playerSeekPreviewImage).isShown)
                assertNull(controller.seekPreviewSource)
            }
            screenshot("seek-preview-hls.png")
            mainValue {
                MotionEvent.obtain(start, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, progress.width * .5f,
                    progress.height * .5f, 0).also { progress.dispatchTouchEvent(it); it.recycle() }
            }
            await { !card.isShown && controller.currentPositionMs > 0L }
        }
    }

    @Test
    fun resizingPlayerCancelsScrubBeforeRelease() = withPlayback { scenario, controller ->
        val initialPosition = 5_000L
        lateinit var progress: View
        lateinit var card: View
        lateinit var container: View
        scenario.onActivity {
            val player = it.findViewById<PlayerView>(R.id.playerView)
            player.controllerShowTimeoutMs = 0
            player.showController()
            progress = player.findViewById(MediaR.id.exo_progress)
            card = it.findViewById(R.id.playerSeekPreview)
            container = it.findViewById(R.id.playerContainer)
            controller.seekTo(initialPosition)
        }
        await { progress.isShown && controller.canSeek && controller.currentPositionMs == initialPosition }
        val start = SystemClock.uptimeMillis()
        val previousHeight = mainValue {
            dispatchScrubEvent(progress, start, MotionEvent.ACTION_DOWN, .75f)
            assertTrue(card.isShown)
            assertTrue(progress.isPressed)
            container.height.also { height ->
                container.layoutParams = container.layoutParams.apply { this.height = height - 24 }
            }
        }
        await { container.height != previousHeight }
        mainValue {
            assertFalse(card.isShown)
            assertFalse(progress.isPressed)
            dispatchScrubEvent(progress, start, MotionEvent.ACTION_UP, .75f)
            assertEquals(initialPosition, controller.currentPositionMs)
        }
        screenshot("seek-preview-resize-canceled.png")
        mainValue {
            val next = SystemClock.uptimeMillis()
            dispatchScrubEvent(progress, next, MotionEvent.ACTION_DOWN, .75f)
            dispatchScrubEvent(progress, next, MotionEvent.ACTION_UP, .75f)
        }
        await { controller.currentPositionMs > initialPosition }
    }

    @Test
    fun changingScrubTargetDisconnectsStalledPreviewRange() =
        FixtureServer(instrumentation.context, holdFirstPreviewRange = true).use { server ->
            withPlayback(sourceUrl = server.url("/playback-test.mp4")) { scenario, _ ->
                lateinit var progress: View
                lateinit var image: View
                lateinit var previewTime: TextView
                val start = SystemClock.uptimeMillis()
                scenario.onActivity {
                    val player = it.findViewById<PlayerView>(R.id.playerView)
                    player.controllerShowTimeoutMs = 0
                    player.showController()
                    progress = player.findViewById(MediaR.id.exo_progress)
                    image = it.findViewById(R.id.playerSeekPreviewImage)
                    previewTime = it.findViewById(R.id.playerSeekPreviewTime)
                    dispatchScrubEvent(progress, start, MotionEvent.ACTION_DOWN, .08f)
                }
                assertTrue("First preview request reached the server", server.firstPreviewRangeStarted.await(5, TimeUnit.SECONDS))
                mainValue {
                    val firstTime = previewTime.text.toString()
                    dispatchScrubEvent(progress, start, MotionEvent.ACTION_MOVE, .76f)
                    assertNotEquals(firstTime, previewTime.text.toString())
                }
                assertTrue("Old response closed before its 1.5 s timeout",
                    server.firstPreviewRangeDisconnected.await(1, TimeUnit.SECONDS))
                await { image.isShown }
                screenshot("seek-preview-after-range-canceled.png")
                mainValue { dispatchScrubEvent(progress, start, MotionEvent.ACTION_CANCEL, .76f) }
            }
        }

    private fun dispatchScrubEvent(progress: View, start: Long, action: Int, fraction: Float) {
        val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action,
            progress.width * fraction, progress.height * .5f, 0)
        try {
            progress.dispatchTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    private fun withPlayback(
        episodeCount: Int = 2,
        startIndex: Int = 0,
        sourceUrl: String? = null,
        block: (ActivityScenario<VideoPlayerActivity>, VideoPlaybackController) -> Unit,
    ) = withSeededPlayback(episodeCount, startIndex, sourceUrl) { detail, controller ->
        val originalNightMode = androidx.appcompat.app.AppCompatDelegate.getDefaultNightMode()
        val testMode = when (InstrumentationRegistry.getArguments().getString("playerTestTheme")) {
            "light" -> androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO
            "dark" -> androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
            else -> originalNightMode
        }
        mainValue { androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(testMode) }
        try {
            ActivityScenario.launch<VideoPlayerActivity>(VideoPlayerActivity.intent(context, detail.mediaKey)).use { scenario ->
                await { controller.canSeek }
                instrumentation.waitForIdleSync()
                block(scenario, controller)
            }
        } finally {
            mainValue { androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(originalNightMode) }
        }
    }

    private fun withSeededPlayback(
        episodeCount: Int = 2,
        startIndex: Int = 0,
        sourceUrl: String? = null,
        block: (VideoDetail, VideoPlaybackController) -> Unit,
    ) {
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        val clip = File(context.cacheDir, "player-experience-test.mp4")
        instrumentation.context.assets.open("playback-test.mp4").use { input -> clip.outputStream().use(input::copyTo) }
        val first = Episode("qa-first", "1", 1, sourceUrl ?: clip.toURI().toString())
        val second = first.copy(episodeKey = "qa-second", episodeTitle = "2", uniqueId = 2)
        val episodes = listOf(first, second) + (3..episodeCount).map { index ->
            first.copy(episodeKey = "qa-episode-$index", episodeTitle = "$index", uniqueId = index)
        }
        val detail = VideoDetail("qa-experience", "播放器验证", "", 2, episodes = episodes)
        lateinit var controller: VideoPlaybackController
        mainValue {
            AppGraph.videoPlaybackController.release()
            controller = AppGraph.videoPlaybackController
            controller.openVideo(detail.mediaKey)
            controller.prepare(detail, episodes[startIndex], shouldPlay = false)
        }
        try {
            block(detail, controller)
        } finally {
            mainValue { controller.release() }
            AppGraph.catalogRepository.removeHistory(setOf(detail.mediaKey))
            clip.delete()
        }
    }

    private fun dragLocally(view: View, deltaX: Float) {
        val start = SystemClock.uptimeMillis()
        listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP).forEachIndexed { index, action ->
            MotionEvent.obtain(start, start + index * 30L, action, 12f + if (index == 0) 0f else deltaX, 12f, 0)
                .also { view.dispatchTouchEvent(it); it.recycle() }
        }
    }

    private fun pinchLocally(view: View, factor: Float) = pinch(view.left + view.width / 2f, view.top + view.height / 4f, view.width * 0.4f, factor) {
        // Dispatch through the real parent, including its ACTION_DOWN target selection.
        (view.parent as View).dispatchTouchEvent(it)
    }

    private fun pinchOnScreen(bounds: Rect, factor: Float) = pinch(bounds.exactCenterX(), bounds.top + bounds.height() / 4f, bounds.width() * 0.4f, factor) {
        automation.injectInputEvent(it, true)
    }

    private fun pinch(x: Float, y: Float, radius: Float, factor: Float, dispatch: (MotionEvent) -> Unit) {
        val start = SystemClock.uptimeMillis()
        val properties = Array(2) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        fun send(action: Int, count: Int, scale: Float, step: Int) {
            val points = Array(count) { i -> MotionEvent.PointerCoords().apply {
                this.x = x + if (i == 0) -radius * scale else radius * scale
                this.y = y
                pressure = 1f
                size = 1f
            } }
            MotionEvent.obtain(start, start + step * 30L, action, count, properties, points, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
                .also { dispatch(it); it.recycle() }
        }
        send(MotionEvent.ACTION_DOWN, 1, 1f, 0)
        send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, 1f, 1)
        for (step in 1..8) send(MotionEvent.ACTION_MOVE, 2, 1f + (factor - 1f) * step / 8f, step + 1)
        send(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, factor, 10)
        send(MotionEvent.ACTION_UP, 1, factor, 11)
    }

    private fun node(id: String, packageName: String = context.packageName): AccessibilityNodeInfo? = automation.windows.asSequence()
        .mapNotNull { it.root }.flatMap { it.findAccessibilityNodeInfosByViewId("$packageName:id/$id").asSequence() }
        .firstOrNull { it.isVisibleToUser }

    private fun waitForNode(id: String, packageName: String = context.packageName): AccessibilityNodeInfo {
        val deadline = SystemClock.elapsedRealtime() + 8_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            node(id, packageName)?.let { return it }
            SystemClock.sleep(100L)
        }
        error("Missing visible control: $id")
    }

    private fun bounds(id: String) = Rect().also { waitForNode(id).getBoundsInScreen(it) }

    private fun screenshot(name: String) {
        instrumentation.waitForIdleSync()
        SystemClock.sleep(500L)
        instrumentation.waitForIdleSync()
        val bitmap = automation.takeScreenshot() ?: error("Screenshot unavailable")
        val file = File(context.getExternalFilesDir(null), name)
        file.outputStream().use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
        // Gradle may uninstall the test target after the run; retain QA images outside its sandbox.
        shell("mkdir -p /data/local/tmp/aiyifan-player-qa")
        shell("cp ${file.absolutePath} /data/local/tmp/aiyifan-player-qa/$name")
    }

    private fun shell(command: String) = automation.executeShellCommand(command).use { descriptor ->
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
            check(SystemClock.elapsedRealtime() < deadline) { "Player condition timed out" }
            SystemClock.sleep(100L)
        }
    }
}
