package com.aiyifan.app.core.ui

import android.app.Application
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import com.aiyifan.app.R
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class StaggeredEntranceInterruptTest {
    private lateinit var app: Application

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }

    @Test
    fun `cancelStaggeredEntrance clears offset and animating tag on recycle`() {
        val card = View(app).apply {
            isClickable = true
            isEnabled = true
        }
        val animator = StaggeredEntranceAnimator()

        animator.animateIfNeeded(card, position = 2)
        assertEquals(true, card.getTag(R.id.tag_stagger_animating))
        assertTrue(card.translationY > 0f)

        card.cancelStaggeredEntrance()

        assertNull(card.getTag(R.id.tag_stagger_animating))
        assertEquals(0f, card.translationY, 0.01f)
        assertEquals(1f, card.alpha, 0.01f)
        assertEquals(1f, card.scaleX, 0.01f)
        assertEquals(1f, card.scaleY, 0.01f)
    }

    @Test
    fun `second press before recovery finishes preserves original position and opacity`() {
        val card = View(app).apply {
            isClickable = true
            attachPressFeedback(PressFeedbackTier.CARD)
        }
        animateStaggeredEntrance(card, 3)
        repeat(2) {
            val now = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL)) {
                val event = MotionEvent.obtain(now, now, action, 10f, 10f, 0)
                try {
                    card.dispatchTouchEvent(event)
                } finally {
                    event.recycle()
                }
            }
        }
        ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS)
        assertEquals(0f, card.translationY, 0.01f)
        assertEquals(1f, card.alpha, 0.01f)
        assertNull(card.getTag(R.id.tag_stagger_animating))
    }

    @Test
    fun `touch interruption during staggered entrance converges translationY back to zero`() {
        val card = View(app).apply {
            isClickable = true
            isEnabled = true
            attachPressFeedback(PressFeedbackTier.CARD)
        }
        val animator = StaggeredEntranceAnimator()

        animator.animateIfNeeded(card, position = 3)
        assertTrue(card.translationY > 0f)

        val now = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 10f, 10f, 0)
        val cancel = MotionEvent.obtain(now, now + 16L, MotionEvent.ACTION_CANCEL, 10f, 30f, 0)
        try {
            card.dispatchTouchEvent(down)
            assertNull(card.getTag(R.id.tag_stagger_animating))
            card.dispatchTouchEvent(cancel)
        } finally {
            down.recycle()
            cancel.recycle()
        }

        ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS)

        assertNull(card.getTag(R.id.tag_stagger_animating))
        assertEquals(0f, card.translationY, 0.01f)
        assertEquals(1f, card.alpha, 0.01f)
        assertEquals(1f, card.scaleX, 0.01f)
        assertEquals(1f, card.scaleY, 0.01f)
    }
}
