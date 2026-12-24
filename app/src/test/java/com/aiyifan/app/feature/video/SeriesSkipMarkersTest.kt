package com.aiyifan.app.feature.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeriesSkipMarkersTest {
    @Test
    fun `marks use elapsed time for intro and remaining time for outro`() {
        assertEquals(SeriesSkipMarkers(2_620L, 90L), SeriesSkipMarkers.fromPlayback(2_620_000L, 2_710_000L))
        assertEquals(SeriesSkipMarkers(81L, 19L), SeriesSkipMarkers.fromPlayback(80_600L, 100_000L))
    }

    @Test
    fun `unavailable and invalid positions cannot be marked`() {
        val unavailable = SeriesSkipMarkers()
        assertEquals(unavailable, SeriesSkipMarkers.fromPlayback(2_000L, 0L))
        assertEquals(unavailable, SeriesSkipMarkers.fromPlayback(0L, 10_000L))
        assertEquals(unavailable, SeriesSkipMarkers.fromPlayback(10_000L, 10_000L))
        assertEquals(unavailable, SeriesSkipMarkers.fromPlayback(-1L, 10_000L))
        assertEquals(unavailable, SeriesSkipMarkers.fromPlayback(10_001L, 10_000L))
    }

    @Test
    fun `rounding cannot turn a mark into zero or the full episode`() {
        assertEquals(SeriesSkipMarkers(), SeriesSkipMarkers.fromPlayback(200L, 10_000L))
        assertEquals(SeriesSkipMarkers(), SeriesSkipMarkers.fromPlayback(9_800L, 10_000L))
        assertEquals(SeriesSkipMarkers(null, 10L), SeriesSkipMarkers.fromPlayback(60_000_000L, 60_010_000L))
    }

    @Test
    fun `known duration shows a full main track when both skip times are zero`() {
        assertEquals(
            SeriesSkipLabels.Track(0L, 50_000L, 0L),
            SeriesSkipLabels.track(50_000L, null, null, SeriesSkipTimes()),
        )
    }

    @Test
    fun `short episode preview follows effective playback times`() {
        assertEquals(
            SeriesSkipLabels.Track(10_000L, 20_000L, 20_000L),
            SeriesSkipLabels.track(50_000L, null, null, SeriesSkipTimes(10L, 20L)),
        )
        assertEquals(
            SeriesSkipLabels.Track(2_000L, 43_000L, 5_000L),
            SeriesSkipLabels.track(50_000L, 2L, 45L, SeriesSkipTimes(40L, 20L)),
        )
        assertEquals(null, SeriesSkipLabels.track(0L, 2L, 45L, SeriesSkipTimes()))
    }

    @Test
    fun `can mark while buffering as long as duration and position are valid`() {
        // 播放中缓冲：isLoading 为 true、canSeek 为 false，但时长与位置都有效。
        // 之前 canMark 复用了 canSeek，这种情况下时间轴和「标为…」按钮全灰。
        assertTrue(
            SeriesSkipMarkers.canMark(
                sameEpisode = true,
                hasPlaybackError = false,
                positionMs = 507_000L,     // 08:27
                durationMs = 663_000L,     // 11:03
            ),
        )
    }

    @Test
    fun `cannot mark when there is no real position or duration`() {
        assertFalse(SeriesSkipMarkers.canMark(true, false, positionMs = 0L, durationMs = 663_000L))
        assertFalse(SeriesSkipMarkers.canMark(true, false, positionMs = 507_000L, durationMs = 0L))
        assertFalse(SeriesSkipMarkers.canMark(true, false, positionMs = 663_000L, durationMs = 663_000L))
        assertFalse(SeriesSkipMarkers.canMark(true, true, positionMs = 507_000L, durationMs = 663_000L))
        assertFalse(SeriesSkipMarkers.canMark(false, false, positionMs = 507_000L, durationMs = 663_000L))
    }
}
