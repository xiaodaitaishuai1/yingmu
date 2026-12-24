package com.aiyifan.app.core.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BottomSheetSpringPhysicsTest {

    @Test
    fun `short content produces a single natural-height anchor`() {
        val anchors = BottomSheetSnapPolicy.computeAnchors(
            naturalHeight = 720,
            usableHeight = 2000,
            topInset = 80,
            density = 2.5f,
        )
        assertEquals(listOf(720), anchors)
    }

    @Test
    fun `tall content produces half and expanded anchors bounded by top inset and ninety percent cap`() {
        val anchors = BottomSheetSnapPolicy.computeAnchors(
            naturalHeight = 2200,
            usableHeight = 2000,
            topInset = 80,
            density = 2.5f,
        )
        // 58% of 2000 = 1160; 90% of 2000 = 1800 (< 2000 - 80 - 30 = 1890)
        assertEquals(listOf(1160, 1800), anchors)
    }

    @Test
    fun `marginally tall content without enough separation collapses to a single anchor`() {
        val anchors = BottomSheetSnapPolicy.computeAnchors(
            naturalHeight = 1220,
            usableHeight = 2000,
            topInset = 80,
            density = 2.5f,
        )
        assertEquals(listOf(1220), anchors)
    }

    @Test
    fun `release velocity projects upward flick from half anchor to expanded anchor`() {
        val anchors = listOf(1160, 1800)
        val target = BottomSheetSnapPolicy.resolveReleaseTarget(
            currentVisibleHeight = 1210f,
            downwardVelocityPxPerSec = -2200f,
            anchors = anchors,
            density = 2.5f,
        )
        assertEquals(BottomSheetSnapPolicy.SnapTarget.Anchor(1800), target)
    }

    @Test
    fun `moderate downward flick from expanded anchor stops at half anchor instead of dismissing`() {
        val anchors = listOf(1160, 1800)
        val target = BottomSheetSnapPolicy.resolveReleaseTarget(
            currentVisibleHeight = 1720f,
            downwardVelocityPxPerSec = 2400f,
            anchors = anchors,
            density = 2.5f,
        )
        assertEquals(BottomSheetSnapPolicy.SnapTarget.Anchor(1160), target)
    }

    @Test
    fun `downward flick from half anchor dismisses sheet`() {
        val anchors = listOf(1160, 1800)
        val target = BottomSheetSnapPolicy.resolveReleaseTarget(
            currentVisibleHeight = 1140f,
            downwardVelocityPxPerSec = 2100f,
            anchors = anchors,
            density = 2.5f,
        )
        assertEquals(BottomSheetSnapPolicy.SnapTarget.Dismiss, target)
    }

    @Test
    fun `critically damped enter and content expand springs settle cleanly without overshoot`() {
        for (spec in listOf(SpringSpec.ENTER, SpringSpec.CONTENT_EXPAND)) {
            var value = 800f
            var velocity = 0f
            val target = 1800f
            var settled = false
            repeat(90) {
                val step = stepSpring(value, target, velocity, 1f / 60f, spec)
                value = step.value
                velocity = step.velocity
                assertTrue("Critical damping must never overshoot target ($value)", value <= target + 0.01f)
                if (step.settled) settled = true
            }
            assertTrue(settled)
            assertEquals(target, value, 0.01f)
        }
    }

    @Test
    fun `critically damped gesture snap preserves initial velocity without underdamped oscillation`() {
        var value = 1200f
        var velocity = 2500f
        val target = 1800f
        val first = stepSpring(value, target, velocity, 1f / 60f, SpringSpec.GESTURE_SNAP)
        assertTrue("First frame must advance in velocity direction", first.value > value)
        value = first.value
        velocity = first.velocity
        var settled = false
        repeat(90) {
            val step = stepSpring(value, target, velocity, 1f / 60f, SpringSpec.GESTURE_SNAP)
            assertTrue("Critically damped gesture snap must not overshoot ($step)", step.value <= target + 0.01f)
            value = step.value
            velocity = step.velocity
            if (step.settled) settled = true
        }
        assertTrue(settled)
        assertEquals(target, value, 0.01f)
    }
}
