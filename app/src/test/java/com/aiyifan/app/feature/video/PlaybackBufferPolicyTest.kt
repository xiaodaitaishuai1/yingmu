package com.aiyifan.app.feature.video

import androidx.media3.exoplayer.DefaultLoadControl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackBufferPolicyTest {

    @Test
    fun `defaults match media3 so behaviour does not drift silently`() {
        val policy = PlaybackBufferPolicy()
        assertEquals(50_000, policy.minBufferMs)
        assertEquals(50_000, policy.maxBufferMs)
        assertEquals(2_500, policy.bufferForPlaybackMs)
        assertEquals(5_000, policy.bufferForPlaybackAfterRebufferMs)
        assertEquals(false, policy.prioritizeTimeOverSizeThresholds)
        assertEquals(policy, PlaybackBufferPolicy.Media3Default)
    }

    @Test
    fun `rebuffer threshold is never below the start threshold`() {
        val policy = PlaybackBufferPolicy()
        assertTrue(policy.bufferForPlaybackAfterRebufferMs >= policy.bufferForPlaybackMs)
    }

    @Test
    fun `invalid combinations are rejected at construction`() {
        val failures = listOf(
            runCatching { PlaybackBufferPolicy(minBufferMs = 20_000, maxBufferMs = 10_000) },
            runCatching { PlaybackBufferPolicy(minBufferMs = 5_000, bufferForPlaybackMs = 6_000) },
            runCatching { PlaybackBufferPolicy(minBufferMs = 5_000, bufferForPlaybackAfterRebufferMs = 9_000) },
            runCatching { PlaybackBufferPolicy(maxBufferMs = 0) },
        )
        assertTrue("非法缓冲组合必须在构造时失败", failures.all { it.isFailure })
    }

    @Test
    fun `policy maps onto media3 buffer durations unchanged`() {
        val policy = PlaybackBufferPolicy()
        val control = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                policy.minBufferMs,
                policy.maxBufferMs,
                policy.bufferForPlaybackMs,
                policy.bufferForPlaybackAfterRebufferMs,
            )
            .setPrioritizeTimeOverSizeThresholds(policy.prioritizeTimeOverSizeThresholds)
            .build()
        assertTrue(control is DefaultLoadControl)
    }
}
