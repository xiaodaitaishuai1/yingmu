package com.aiyifan.app.feature.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerFeedbackControllerTest {

    private class Harness(defaultDelayMs: Long = 1_500L) {
        var visible = false
        var text: CharSequence? = null
        var announcePolite = false
        var renderCount = 0
        var scheduledDelayMs: Long? = null
        private var scheduledAction: (() -> Unit)? = null

        val state = PlayerFeedbackState(
            defaultAutoHideDelayMs = defaultDelayMs,
            render = { isVisible, renderedText, polite ->
                visible = isVisible
                text = renderedText
                announcePolite = polite
                renderCount++
            },
            scheduleAutoHide = { delayMs, action ->
                scheduledDelayMs = delayMs
                scheduledAction = action
            },
            cancelAutoHide = {
                scheduledDelayMs = null
                scheduledAction = null
            },
        )

        fun triggerTimeout() {
            val action = scheduledAction
            scheduledDelayMs = null
            scheduledAction = null
            action?.invoke()
        }
    }

    @Test
    fun `transient feedback overrides persistent hint and restores it after timeout`() {
        val harness = Harness(defaultDelayMs = 1_500L)

        harness.state.setPersistentHint("即将播放下一集")
        assertTrue(harness.visible)
        assertEquals("即将播放下一集", harness.text)
        assertTrue(harness.announcePolite)

        harness.state.showTransient("音量 60%", announcePolite = false)
        assertTrue(harness.visible)
        assertEquals("音量 60%", harness.text)
        assertFalse(harness.announcePolite)
        assertEquals(1_500L, harness.scheduledDelayMs)

        harness.triggerTimeout()
        assertTrue(harness.visible)
        assertEquals("即将播放下一集", harness.text)
        assertTrue(harness.announcePolite)
    }

    @Test
    fun `repeated identical persistent hint does not trigger redundant renders`() {
        val harness = Harness()

        harness.state.setPersistentHint("即将播放下一集")
        assertEquals(1, harness.renderCount)

        harness.state.setPersistentHint("即将播放下一集")
        assertEquals(1, harness.renderCount)
    }

    @Test
    fun `held transient feedback stays visible until explicitly cleared`() {
        val harness = Harness()

        harness.state.showTransient("2× 倍速播放中", autoHideDelayMs = null)
        assertTrue(harness.visible)
        assertEquals("2× 倍速播放中", harness.text)
        assertNull(harness.scheduledDelayMs)

        harness.state.clearTransient()
        assertFalse(harness.visible)
    }

    @Test
    fun `lock hides both transient and persistent hints and restores persistent on unlock`() {
        val harness = Harness()

        harness.state.setPersistentHint("即将播放下一集")
        harness.state.showTransient("亮度 80%", announcePolite = false)
        assertTrue(harness.visible)

        harness.state.setLocked(true)
        assertFalse(harness.visible)

        harness.state.showTransient("音量 50%")
        assertFalse(harness.visible)

        harness.state.setLocked(false)
        assertTrue(harness.visible)
        assertEquals("即将播放下一集", harness.text)

        harness.state.showTransient("音量 50%")
        assertTrue(harness.visible)
        assertEquals("音量 50%", harness.text)
    }

    @Test
    fun `reset clears both transient and persistent feedback`() {
        val harness = Harness()

        harness.state.setPersistentHint("即将播放下一集")
        harness.state.showTransient("已切换 1.5x 倍速", autoHideDelayMs = 2_200L)
        assertTrue(harness.visible)

        harness.state.reset()
        assertFalse(harness.visible)
        assertNull(harness.scheduledDelayMs)
    }

    @Test
    fun `custom default auto hide delay applies when showTransient uses default delay`() {
        val harness = Harness(defaultDelayMs = 2_800L)
        harness.state.showTransient("自定义默认延时")
        assertEquals(2_800L, harness.scheduledDelayMs)
    }
}
