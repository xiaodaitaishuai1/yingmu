package com.aiyifan.app.core.ui

import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.model.VideoSummary
import com.aiyifan.app.core.model.WatchHistory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchResultPresentationTest {

    @Test
    fun `success hides message while empty and failure show messages`() {
        assertTrue(SearchPageState.Success.showResults)
        assertFalse(SearchPageState.Success.showMessage)
        assertTrue(SearchPageState.Empty.showMessage)
        assertTrue(SearchPageState.Failure.showRetry)
    }

    @Test
    fun `presentation formats badges metadata description and six episode slots`() {
        val result = SearchResultPresentation.from(
            video = VideoSummary(
                mediaKey = "demo",
                title = "示例剧集",
                coverUrl = "",
                videoType = 1,
                score = "9.2",
                year = "2026",
                mediaType = "电视剧",
                contentType = "剧情",
                area = "中国大陆",
                updateStatus = "更新至12集",
                actor = "主演甲",
                director = "导演乙",
                episodePreviews = (1..8).map { Episode("ep-$it", "$it", it, null) },
            ),
            history = WatchHistory(
                mediaKey = "demo",
                episodeKey = "ep-5",
                title = "示例剧集",
                coverUrl = "",
                videoType = 1,
                progressMs = 10_000L,
                durationMs = 60_000L,
                updatedAt = 1L,
                episodeTitle = "第5集",
            ),
        )

        assertEquals("更新至12集", result.posterPill)
        assertEquals("9.2", result.score)
        assertEquals("电视剧", result.category)
        assertEquals("2026 · 中国大陆 · 剧情", result.metaLine)
        assertEquals("导演：导演乙 · 主演：主演甲", result.description)
        assertEquals(5, result.watchedEpisodeNumber)
        assertEquals(12, result.episodeCount)
        assertTrue(result.showEpisodeGrid)
        assertEquals(
            listOf(
                SearchEpisodeSlot.Episode(1),
                SearchEpisodeSlot.Episode(2),
                SearchEpisodeSlot.Ellipsis,
                SearchEpisodeSlot.Episode(5, current = true),
                SearchEpisodeSlot.Episode(6),
                SearchEpisodeSlot.Episode(12, isNew = true),
            ),
            result.episodeSlots,
        )
    }

    @Test
    fun `single episode movie hides episode grid`() {
        val result = SearchResultPresentation.from(
            VideoSummary(
                mediaKey = "movie-1",
                title = "沙丘 2",
                coverUrl = "",
                videoType = 1,
                score = "8.3",
                year = "2024",
                area = "美国",
                mediaType = "电影",
                contentType = "科幻史诗",
                updateStatus = "4K HDR",
            ),
        )

        assertEquals("4K HDR", result.posterPill)
        assertEquals("8.3", result.score)
        assertEquals("电影", result.category)
        assertEquals("2024 · 美国 · 科幻史诗", result.metaLine)
        assertFalse(result.showEpisodeGrid)
        assertEquals(0, result.watchedEpisodeNumber)
    }

    @Test
    fun `six slot algorithm matches preview rules for short watched and penultimate cases`() {
        assertEquals(
            listOf(
                SearchEpisodeSlot.Episode(1),
                SearchEpisodeSlot.Episode(2, current = true),
                SearchEpisodeSlot.Episode(3),
                SearchEpisodeSlot.Episode(4, isNew = true),
            ),
            SearchResultPresentation.buildSearchEpisodeSlots(totalEpisodes = 4, watchedEpisode = 2, isUpdating = true),
        )

        assertEquals(
            listOf(
                SearchEpisodeSlot.Episode(1),
                SearchEpisodeSlot.Episode(2),
                SearchEpisodeSlot.Episode(3),
                SearchEpisodeSlot.Ellipsis,
                SearchEpisodeSlot.Episode(9, current = true),
                SearchEpisodeSlot.Episode(10, isNew = true),
            ),
            SearchResultPresentation.buildSearchEpisodeSlots(totalEpisodes = 10, watchedEpisode = 9, isUpdating = true),
        )

        assertEquals(
            listOf(
                SearchEpisodeSlot.Episode(1, current = true),
                SearchEpisodeSlot.Episode(2),
                SearchEpisodeSlot.Episode(3),
                SearchEpisodeSlot.Episode(4),
                SearchEpisodeSlot.Ellipsis,
                SearchEpisodeSlot.Episode(28, isNew = false),
            ),
            SearchResultPresentation.buildSearchEpisodeSlots(totalEpisodes = 28, watchedEpisode = 1, isUpdating = false),
        )
    }

    @Test
    fun `anime detail strips html introduce and resolves watched index by episodeKey`() {
        val summary = VideoSummary(
            mediaKey = "bangumi:14",
            title = "葬送的芙莉莲",
            coverUrl = "",
            videoType = 2,
            year = "2023",
            mediaType = "番剧",
            contentType = "治愈奇幻",
        )
        val episodes = (1..28).map {
            Episode("bangumi:${100 + it}", "$it · 第${it}集", 100 + it, null)
        }
        val detail = VideoDetail(
            mediaKey = summary.mediaKey,
            title = summary.title,
            coverUrl = "",
            videoType = 2,
            introduce = "<p>打倒魔王后的漫长旅途</p>",
            episodes = episodes,
        )
        val history = WatchHistory(
            mediaKey = summary.mediaKey,
            episodeKey = "bangumi:122",
            title = summary.title,
            coverUrl = "",
            videoType = 2,
            progressMs = 1000L,
            durationMs = 2000L,
            updatedAt = 1L,
            episodeTitle = "自定义标题",
        )

        val result = SearchResultPresentation.from(summary, detail, history)

        assertEquals("打倒魔王后的漫长旅途", result.description)
        assertEquals(22, result.watchedEpisodeNumber)
        assertEquals(28, result.episodeCount)
        assertEquals("全28集", result.posterPill)
        assertNull(result.score)
    }

    @Test
    fun `descending detail episodes resolve watched episode number by ordinal title`() {
        val summary = VideoSummary(
            mediaKey = "vod:99",
            title = "测试剧集",
            coverUrl = "",
            videoType = 1,
        )
        val detail = VideoDetail(
            mediaKey = summary.mediaKey,
            title = summary.title,
            coverUrl = "",
            videoType = 1,
            episodes = listOf(
                Episode("ep12", "第12集", 12, null),
                Episode("ep11", "第11集", 11, null),
                Episode("ep1", "第01集", 1, null),
            ),
        )
        val history = WatchHistory(
            mediaKey = summary.mediaKey,
            episodeKey = "ep12",
            title = summary.title,
            coverUrl = "",
            videoType = 1,
            progressMs = 1000L,
            durationMs = 2000L,
            updatedAt = 1L,
            episodeTitle = "第12集",
        )

        assertEquals(12, SearchResultPresentation.parseWatchedEpisodeNumber(history, detail))
    }
}
