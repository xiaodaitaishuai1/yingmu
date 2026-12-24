package com.aiyifan.app.core.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDetailEpisodeTitleTest {

    private fun detail(vararg titles: String) = VideoDetail(
        mediaKey = "key",
        title = "标题",
        coverUrl = "",
        videoType = 1,
        episodes = titles.mapIndexed { index, title ->
            Episode(episodeKey = "ep$index", episodeTitle = title, uniqueId = index + 1, mediaUrl = null)
        },
    )

    @Test
    fun `bangumi style titles count as titled episodes`() {
        val detail = detail("1 · 初次相遇", "2 · 雨夜里的电话")
        assertTrue(detail.hasTitledEpisodes)
    }

    @Test
    fun `English episode names count as titled episodes`() {
        assertTrue(detail("01", "EP02: The Long Way Home").hasTitledEpisodes)
    }

    @Test
    fun `tripdata numeric-only titles keep the compact grid`() {
        val detail = detail("01", "02", "03")
        assertFalse(detail.hasTitledEpisodes)
    }

    @Test
    fun `mixed short drama numbering still counts as untitled`() {
        // 短剧偶有「第12集」这类写法，仍属于序号而不是剧名。
        val detail = detail("01", "第12集")
        assertFalse(detail.hasTitledEpisodes)
    }

    @Test
    fun `empty episode list falls back to the grid`() {
        assertFalse(detail().hasTitledEpisodes)
    }

    @Test
    fun `total episodes keeps upstream count when larger than the loaded page`() {
        val detail = VideoDetail(
            mediaKey = "key",
            title = "标题",
            coverUrl = "",
            videoType = 1,
            totalEpisodes = 72,
            episodes = listOf(Episode("ep1", "01", 1, null)),
        )
        assertTrue(detail.totalEpisodes > detail.episodes.size)
    }
}
