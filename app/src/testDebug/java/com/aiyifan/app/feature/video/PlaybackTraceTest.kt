package com.aiyifan.app.feature.video

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 诊断代码的契约：它可以被打开，但绝不能影响播放路径。
 *
 * 这条用例的价值在于：纯 JVM 单测里 android.os / android.util 不可用，
 * 一旦有人把打点写成「不做异常隔离」，这里会失败，而不是等到 29 个播放用例一起挂。
 */
class PlaybackTraceTest {

    @After
    fun restore() {
        setPlaybackTraceEnabled(true)
    }

    @Test
    fun `diagnostics degrade to no-op when the host lacks android classes`() {
        setPlaybackTraceEnabled(true)
        // 宿主没有 android.os.SystemClock 时应静默降级，而不是抛异常。
        playbackTraceStart("episode")
        playbackTraceMark("catalogResolved")
        playbackTraceFinish()
        assertTrue("首次不可用后应自动关闭，避免每个调用点重复支付异常成本", !playbackTraceOn())
    }

    @Test
    fun `turning it off makes every call a no-op`() {
        setPlaybackTraceEnabled(false)
        assertEquals(false, playbackTraceOn())
        playbackTraceStart("episode")
        playbackTraceMark("firstFrame")
        playbackTraceFinish()
        assertEquals(false, playbackTraceOn())
    }
}
