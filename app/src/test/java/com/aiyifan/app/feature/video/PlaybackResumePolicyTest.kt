package com.aiyifan.app.feature.video

import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.model.WatchHistory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackResumePolicyTest {
    private val first = Episode("first", "1", 1, null)
    private val second = Episode("second", "2", 2, null)
    private val detail = VideoDetail("video", "Video", "", 2, episodes = listOf(first, second))
    private fun history(key: String = "second", position: Long = 42_000L, duration: Long = 100_000L) =
        WatchHistory("video", key, "Video", "", 2, position, duration, 1L)

    @Test fun `resume chooses the stored episode and position`() {
        assertEquals(PlaybackResumeTarget(second, 42_000L), PlaybackResumePolicy.target(detail, history()))
    }

    @Test fun `missing episode falls back without applying another episodes position`() {
        assertEquals(PlaybackResumeTarget(first, 0L), PlaybackResumePolicy.target(detail, history("deleted")))
    }

    @Test fun `completed and negative positions restart the same episode`() {
        for (position in listOf(-1L, 0L, 100_000L, Long.MAX_VALUE)) {
            assertEquals(PlaybackResumeTarget(second, 0L), PlaybackResumePolicy.target(detail, history(position = position)))
        }
    }

    @Test fun `unknown duration preserves a positive resume position`() {
        assertEquals(42_000L, PlaybackResumePolicy.target(detail, history(duration = 0L))?.positionMs)
    }

    @Test fun `another video history is never reused`() {
        assertEquals(PlaybackResumeTarget(first, 0L), PlaybackResumePolicy.target(detail, history().copy(mediaKey = "other")))
    }

    @Test fun `playing without history starts at the first episode`() {
        assertEquals(PlaybackResumeTarget(first, 0L), PlaybackResumePolicy.target(detail, null))
    }

    @Test fun `playing has no target when the title has no episodes`() {
        assertNull(PlaybackResumePolicy.target(detail.copy(episodes = emptyList()), history()))
    }

    @Test fun `explicit episode number picks target episode and ignores other episode history`() {
        val episodes = (1..12).map { Episode("ep-$it", "%02d".format(it), it, null) }
        val series = detail.copy(episodes = episodes)
        assertEquals(
            PlaybackResumeTarget(episodes[4], 0L),
            PlaybackResumePolicy.explicitTarget(series, 5, history(key = "ep-2", position = 42_000L)),
        )
        assertEquals(
            PlaybackResumeTarget(episodes[4], 30_000L),
            PlaybackResumePolicy.explicitTarget(series, 5, history(key = "ep-5", position = 30_000L)),
        )
    }

    @Test fun `explicit episode number resolves descending and second season lists`() {
        val descending = (6 downTo 1).map { Episode("ep-$it", "第${it}集", it, null) }
        assertEquals(
            "ep-5",
            PlaybackResumePolicy.episodeForNumber(detail.copy(episodes = descending), 5)?.episodeKey,
        )
        val secondSeason = (13..24).map { Episode("s2-$it", "$it · 标题", it, null) }
        assertEquals(
            "s2-17",
            PlaybackResumePolicy.episodeForNumber(detail.copy(episodes = secondSeason), 5)?.episodeKey,
        )
    }

    @Test fun `brightness starts from window override and remains visible at minimum`() {
        assertEquals(70, PlayerGesturePolicy.brightnessPercent(0.7f, 128))
        assertEquals(50, PlayerGesturePolicy.brightnessPercent(-1f, 128))
        assertEquals(1, PlayerGesturePolicy.adjustVertical(50, 1000f, 100, 1, 100))
    }
}
