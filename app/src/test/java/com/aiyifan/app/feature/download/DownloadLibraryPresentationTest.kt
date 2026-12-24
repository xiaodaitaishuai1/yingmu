package com.aiyifan.app.feature.download

import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import org.junit.Assert.*
import org.junit.Test

class DownloadLibraryPresentationTest {
    @Test fun `watch percentage clamps valid progress and omits unknown duration`() {
        assertEquals(0, watchPercentage(0, 100))
        assertEquals(65, watchPercentage(650, 1000))
        assertEquals(100, watchPercentage(1200, 1000))
        assertNull(watchPercentage(500, 0))
        assertNull(watchPercentage(-1, 1000))
    }

    @Test fun `byte progress uses measured length not segment percentage`() {
        assertEquals(25, downloadPercent(250, 1000, 80f))
    }

    @Test fun `unknown length uses available progress and hides unknown percentage`() {
        assertEquals(38, downloadPercent(250, -1, 38.9f))
        assertNull(downloadPercent(0, -1, -1f))
        assertNull(downloadPercent(0, -1, Float.NaN))
    }

    @Test fun `snapshot enriches film metadata without adding undownloaded episodes`() {
        val snapshot = detail(listOf(episode("a"), episode("b"), episode("c"))).copy(title = "合集标题")
        val film = downloadFilms(listOf(entry("c", 2, 300), entry("a", 0, 100))) { snapshot }.single()
        assertEquals("合集标题", film.detail.title)
        assertEquals(listOf("a", "c"), film.completed.map { it.episode.episodeKey })
        assertEquals(400L, film.totalBytes)
    }

    @Test fun `legacy groups expose only known episodes and prefer downloaded history`() {
        val film = downloadFilms(listOf(entry("c", 2, 300), entry("a", 0, 100))) { null }.single()
        assertEquals(listOf("a", "c"), film.completed.map { it.episode.episodeKey })
        assertEquals("task-c", film.playId("c"))
        assertEquals("task-a", film.playId("not-downloaded"))
    }

    private fun episode(key: String) = Episode(key, "第 $key 集", 1, null)
    private fun detail(episodes: List<Episode>) = VideoDetail("film", "影片", "", 2, episodes = episodes)
    private fun entry(key: String, order: Int, bytes: Long) =
        LibraryDownload("task-$key", detail(listOf(episode(key))), episode(key), order, bytes)
}
