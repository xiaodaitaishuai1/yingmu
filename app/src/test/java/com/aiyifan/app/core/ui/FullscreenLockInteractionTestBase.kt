package com.aiyifan.app.core.ui

import android.app.Application
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.SystemClock
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.media3.ui.PlayerView
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.feature.video.VideoPlayerActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * 全屏锁定交互的共享用例。
 *
 * 为什么拆成按 SDK 分开的两个子类：Robolectric 在同一 JVM 里切换 SDK 时，
 * 第二次加载 native runtime 会走 `FileSystems.newFileSystem` 并抛
 * `FileSystemAlreadyExistsException`（Robolectric 4.14.1 的已知限制）。
 * 表现是该类里第一个「非首个 SDK」的用例必挂，与并行、forkEvery 都无关
 * （实测 forkEvery=1、maxParallelForks=1 均仍失败）。
 *
 * 所以每个 SDK 一个子类、每个子类只声明一个 SDK：JVM 内只加载一次 native runtime。
 * 覆盖没有减少——SDK 28 与 35 各跑一遍全部用例。
 * 不要在子类上再写 `sdk = [28, 35]`，那会让这个问题复现。
 */
abstract class FullscreenLockInteractionTestBase {
    @Test fun `online unlock prompt hides on timeout and repeated taps`() = withPlayer { checkPromptHiding(it) }

    private fun checkPromptHiding(fixture: Fixture) {
        fixture.lock.performClick()
        fixture.overlay.performClick()
        assertEquals(View.VISIBLE, fixture.unlock.visibility)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(3000))
        assertEquals("Unlock icon must not stay on the video", View.GONE, fixture.unlock.visibility)
        assertEquals(View.VISIBLE, fixture.overlay.visibility)
        assertFalse(fixture.player.useController)
        repeat(3) {
            fixture.overlay.performClick()
            assertEquals(View.VISIBLE, fixture.unlock.visibility)
            fixture.overlay.performClick()
            assertEquals(View.GONE, fixture.unlock.visibility)
        }
        fixture.overlay.performClick()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(2000))
        fixture.unlock.performClick()
        fixture.lock.performClick()
        fixture.overlay.performClick()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1000))
        assertEquals("Previous lock timer must be cancelled", View.VISIBLE, fixture.unlock.visibility)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(2000))
        assertEquals(View.GONE, fixture.unlock.visibility)
        fixture.overlay.performClick()
        fixture.activity.onBackPressedDispatcher.onBackPressed()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(3000))
        assertEquals(View.GONE, fixture.overlay.visibility)
        assertTrue(fixture.player.useController)
    }

    @Test fun `online player consumes touches and requires a separate unlock tap`() = withPlayer { checkLockInteraction(it) }

    @Test fun `online back exits full screen and restores controller input`() = withPlayer { checkBack(it) }

    @Test fun `online stop clears the lock`() = withPlayer { fixture ->
        fixture.lock.performClick()
        fixture.activity.javaClass.getDeclaredMethod("onStop").apply { isAccessible = true }.invoke(fixture.activity)
        assertEquals(View.GONE, fixture.overlay.visibility)
        assertTrue(fixture.player.useController)
    }

    @Test fun `pip round trip cannot restore a locked controller`() = withPlayer { fixture ->
        fixture.lock.performClick()
        (fixture.activity as VideoPlayerActivity).onPictureInPictureModeChanged(true)
        assertEquals(View.GONE, fixture.overlay.visibility)
        assertFalse(fixture.player.useController)
        fixture.activity.onPictureInPictureModeChanged(false)
        assertTrue(fixture.player.useController)
        assertEquals(View.GONE, fixture.overlay.visibility)
    }


    private fun checkLockInteraction(fixture: Fixture) {
        var playerTouches = 0
        fixture.player.setOnTouchListener { _, _ -> playerTouches++; true }
        fixture.lock.performClick()
        assertFalse("Media3 must not automatically show controls while locked", fixture.player.useController)
        assertEquals(View.GONE, fixture.topBar.visibility)
        assertEquals(View.VISIBLE, fixture.overlay.visibility)
        assertEquals(View.GONE, fixture.unlock.visibility)
        fixture.player.showController()
        assertEquals(View.GONE, fixture.topBar.visibility)
        val root = fixture.overlay.parent as View
        root.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1000, 600)
        assertTrue("Overlay bounds: ${fixture.overlay.width} x ${fixture.overlay.height}, root: ${root.width} x ${root.height}", fixture.overlay.width >= 1000 && fixture.overlay.height >= 600)
        tap(root, 500f, 300f)
        assertEquals(0, playerTouches)
        assertEquals(View.VISIBLE, fixture.unlock.visibility)
        assertEquals(View.VISIBLE, fixture.overlay.visibility)
        root.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1000, 600)
        tap(root, fixture.unlock.x + fixture.unlock.width / 2f, fixture.unlock.y + fixture.unlock.height / 2f)
        assertEquals(0, playerTouches)
        assertEquals(View.GONE, fixture.overlay.visibility)
        assertTrue(fixture.player.useController)
        assertEquals(View.VISIBLE, fixture.topBar.visibility)
    }

    private fun checkBack(fixture: Fixture) {
        fixture.lock.performClick()
        fixture.activity.onBackPressedDispatcher.onBackPressed()
        assertFalse(fixture.activity.isFinishing)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, fixture.activity.requestedOrientation)
        assertEquals(View.GONE, fixture.overlay.visibility)
        assertTrue(fixture.player.useController)
    }

    private fun tap(view: View, x: Float, y: Float) {
        val time = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            MotionEvent.obtain(time, time, action, x, y, 0).also { view.dispatchTouchEvent(it); it.recycle() }
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun withPlayer(test: (Fixture) -> Unit) {
        com.aiyifan.app.core.startup.StartupSession.mode = com.aiyifan.app.core.startup.AppMode.ONLINE
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
        val type = VideoPlayerActivity::class.java
        val intent = Intent().putExtra("contentUri", "content://media/external/video/media/1").putExtra("id", 1L)
        val controller = Robolectric.buildActivity(type, intent)
        val activity = controller.get()
        shadowOf(activity.application).grantPermissions("${activity.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        activity.setTheme(R.style.AppTheme)
        AppGraph.initialize(activity)
        controller.create()
        (activity.lifecycle as LifecycleRegistry).currentState = Lifecycle.State.STARTED
        val player = activity.findViewById<PlayerView>(R.id.playerView)
        // No network or decoder is needed for input dispatch and presentation behavior.
        player.player?.stop()
        controller.visible()
        val fixture = Fixture(
            activity, player,
            activity.findViewById(R.id.fullScreenLockButton),
            activity.findViewById(R.id.fullScreenLockOverlay),
            activity.findViewById(R.id.fullScreenUnlockButton),
            activity.findViewById(R.id.fullScreenTitleBar),
        )
        try {
            activity.findViewById<View>(R.id.fullScreenButton).performClick()
            player.showController()
            test(fixture)
        } finally {
            activity.finish()
            controller.destroy()
            com.aiyifan.app.core.startup.StartupSession.mode = null
        }
    }

    private data class Fixture(val activity: AppCompatActivity, val player: PlayerView, val lock: View, val overlay: View, val unlock: View, val topBar: View)
}
