package com.aiyifan.app.core.ui

import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.EpisodeTitles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class EpisodeLabelTest {

    private fun episode(title: String, uniqueId: Int = 1) =
        Episode(episodeKey = "ep$uniqueId", episodeTitle = title, uniqueId = uniqueId, mediaUrl = null)

    @Test
    fun `numbered title splits into an ordinal and a clean label`() {
        val episode = episode("1 · 初次相遇")
        assertEquals("01", EpisodeAdapter.episodeNumberLabel(episode))
        assertEquals("初次相遇", EpisodeAdapter.episodeTitleLabel(episode))
    }

    @Test
    fun `bare ordinal is used as both ordinal and grid label`() {
        val episode = episode("07")
        assertEquals("07", EpisodeAdapter.episodeNumberLabel(episode))
        assertEquals("07", EpisodeAdapter.cellLabel(episode))
    }

    @Test
    fun `chinese episode prefix is stripped from the row title`() {
        val episode = episode("第12集 雨夜里的电话")
        assertEquals("12", EpisodeAdapter.episodeNumberLabel(episode))
        assertEquals("雨夜里的电话", EpisodeAdapter.episodeTitleLabel(episode))
    }

    @Test
    fun `title without a number falls back to the row position, never the record id`() {
        // 记录 ID 是数据库主键，截断会渲染成「16」「31」这种无意义数字。
        val episode = episode("初次相遇", uniqueId = 5)
        assertEquals("03", EpisodeAdapter.episodeNumberLabel(episode, position = 2))
        assertEquals("—", EpisodeAdapter.episodeNumberLabel(episode))
    }

    @Test
    fun `grid label never grows past the cell width`() {
        val episode = episode("123456789")
        assertEquals("1234", EpisodeAdapter.cellLabel(episode))
    }

    @Test
    fun `blank title still yields a placeholder ordinal`() {
        val episode = episode("", uniqueId = 0)
        assertEquals("—", EpisodeAdapter.episodeNumberLabel(episode))
    }

    @Test
    fun `resolution string is not mistaken for a title or an episode number`() {
        // 电影的上游 episodeTitle 就是画质串：它既不是集号，也不是剧名，两边都不该显示。
        for (label in listOf("576P", "1080p", "4K", "8k", "4 K", "2160K")) {
            val episode = episode(label, uniqueId = 0)
            assertEquals(label, "—", EpisodeAdapter.episodeNumberLabel(episode))
            assertEquals(label, "01", EpisodeAdapter.cellLabel(episode, position = 0))
            assertEquals(label, "", EpisodeAdapter.episodeTitleLabel(episode))
            assertFalse(label, EpisodeTitles.hasTitle(label))
        }
    }
}
