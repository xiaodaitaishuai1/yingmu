package com.aiyifan.app.feature.video

import android.app.Application
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PlayerFeedbackDelayTest {
    @Test
    fun `controller schedules injected delay unless overridden or disabled`() {
        val delays = mutableListOf<Long>()
        val view = object : TextView(RuntimeEnvironment.getApplication()) {
            override fun postDelayed(action: Runnable, delayMillis: Long): Boolean {
                delays.add(delayMillis)
                return true
            }
        }
        val controller = PlayerFeedbackController(view, defaultAutoHideDelayMs = 2_800L)

        controller.showTransient("默认延时")
        controller.showTransient("指定延时", autoHideDelayMs = 900L)
        controller.showTransient("手动关闭", autoHideDelayMs = null)

        assertEquals(listOf(2_800L, 900L), delays)
    }
}
