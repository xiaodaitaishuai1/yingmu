package com.aiyifan.app.feature.tv

import com.aiyifan.app.core.data.CatalogRepository
import com.aiyifan.app.core.data.FakeCatalogRepository
import com.aiyifan.app.core.data.HomeVideoPage
import com.aiyifan.app.core.data.remote.CatalogRegionException
import com.aiyifan.app.core.data.remote.HttpFetcher
import com.aiyifan.app.core.data.remote.HttpResponse
import com.aiyifan.app.core.data.remote.RemoteCatalogRepository
import com.aiyifan.app.core.model.Category
import com.aiyifan.app.core.model.VideoSummary
import com.aiyifan.app.core.model.WatchHistory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TvBrowseCatalogTest {
    private val video = VideoSummary("film", null, "远方", "poster", 2)

    @Test fun `only movie and series channels are navigable`() {
        val movies = Category("3", "电影", 1, 0)
        assertTrue(TvBrowseSection.MOVIES.matches(movies))
        assertTrue(TvBrowseSection.SERIES.matches(movies.copy(id = "4", name = "电视剧")))
        assertFalse(TvBrowseSection.MOVIES.matches(movies.copy(name = "电影短剧")))
        assertFalse(TvBrowseSection.SERIES.matches(movies.copy(name = "短剧", type = 2)))
    }

    @Test fun `exclude anime and short content even when playback types overlap`() {
        assertTrue(video.copy(mediaType = "电视剧").visibleOnTv())
        assertFalse(video.copy(mediaKey = "bangumi:12").visibleOnTv())
        assertFalse(video.copy(mediaKey = "anime-source:local:1").visibleOnTv())
        assertFalse(video.copy(mediaType = "短劇").visibleOnTv())
        assertFalse(video.copy(contentType = "微短剧").visibleOnTv())
        assertFalse(video.copy(videoType = 3).visibleOnTv())
        assertFalse(video.copy(mediaType = "综艺").visibleOnTv())
    }

    @Test fun `restore by key after sync and clamp deleted selection to nearest column`() {
        val cards = listOf("new", "film", "other").map { TvBrowseCard(video.copy(mediaKey = it)) }
        assertEquals(1, cards.restoreColumn("film", 0))
        assertEquals(2, cards.restoreColumn("deleted", 7))
        assertEquals(0, cards.restoreColumn(null, -1))
        assertEquals(-1, emptyList<TvBrowseCard>().restoreColumn(null, 0))
    }

    @Test fun `only explicit region refusals trigger the region notice`() = runBlocking {
        suspend fun navigationError(status: Int, body: String): Throwable? {
            val repo = RemoteCatalogRepository(fetcher = object : HttpFetcher {
                override suspend fun get(url: String) = HttpResponse(200, """{"api":"https://catalog.example/"}""")
                override suspend fun postJson(url: String, body: String) = result
                private val result = HttpResponse(status, body)
            })
            return runCatching { repo.getCategories() }.exceptionOrNull()
        }
        val blocked = """{"error_code":1009}"""
        val failure = navigationError(403, blocked)
        assertTrue(failure is CatalogRegionException)
        assertEquals("Navigation request failed: 403", failure?.message)
        assertFalse(navigationError(500, blocked) is CatalogRegionException)
        assertFalse(navigationError(403, "Forbidden") is CatalogRegionException)
        assertFalse(navigationError(403, """{"error_code":1000}""") is CatalogRegionException)
    }

    @Test fun `history confirmation snapshots only listed records even when sync adds another title`() {
        val record = WatchHistory("film", "1", "远方", "poster", 2, 5, 10, 100)
        val cards = mutableListOf(TvBrowseCard(video, record), TvBrowseCard(video.copy(mediaKey = "other")))
        val confirmed = cards.historyKeys()
        cards += TvBrowseCard(video.copy(mediaKey = "new"), record.copy(mediaKey = "new"))
        assertEquals(setOf("film"), confirmed)
        assertEquals(setOf("film", "new"), cards.historyKeys())
    }

    @Test fun `history removal waits for readback and reports silent failures`() = runBlocking {
        val record = WatchHistory("film", "1", "远方", "poster", 2, 5, 10, 100)
        val calls = mutableListOf<String>()
        var persists = true
        val catalog = TvBrowseCatalog(object : CatalogRepository by FakeCatalogRepository() {
            override fun removeHistory(mediaKeys: Set<String>) {
                calls += "delete:" + mediaKeys.single()
            }
            override suspend fun latestHistory(mediaKeys: Set<String>): Map<String, WatchHistory> {
                calls += "read:" + mediaKeys.single()
                return if (persists) mapOf(record.mediaKey to record) else emptyMap()
            }
        })
        assertFalse(catalog.removeHistory(emptySet()))
        assertFalse(catalog.removeHistory(setOf(record.mediaKey)))
        persists = false
        assertTrue(catalog.removeHistory(setOf(record.mediaKey)))
        assertEquals(listOf("delete:film", "read:film", "delete:film", "read:film"), calls)
    }

    @Test fun `filtered and duplicate pages are skipped without dropping the next valid card`() = runBlocking {
        val other = video.copy(mediaKey = "new")
        val catalog = pages { page ->
            when (page) {
                2 -> HomeVideoPage(listOf(video.copy(mediaKey = "bangumi:123")), true)
                3 -> HomeVideoPage(listOf(video), true)
                4 -> HomeVideoPage(listOf(video, other, other), false)
                else -> error("Unexpected page $page")
            }
        }
        val result = catalog.page(TvBrowseSection.MOVIES, 2, setOf(video.mediaKey))
        assertEquals(4, result.number)
        assertEquals(listOf(other), result.content.videos)
        assertFalse(result.content.hasMore)
    }

    @Test fun `bounded empty pages preserve continuation until the server reports the end`() = runBlocking {
        val requests = mutableListOf<Int>()
        val catalog = pages { page ->
            requests += page
            HomeVideoPage(listOf(video.copy(videoType = 3)), hasMore = page < 4)
        }
        val first = catalog.page(TvBrowseSection.MOVIES, 1)
        assertEquals(listOf(1, 2, 3), requests)
        assertTrue(first.content.videos.isEmpty())
        assertTrue(first.content.hasMore)
        val last = catalog.page(TvBrowseSection.MOVIES, first.number + 1)
        assertEquals(listOf(1, 2, 3, 4), requests)
        assertTrue(last.content.videos.isEmpty())
        assertFalse(last.content.hasMore)
    }

    private fun pages(load: (Int) -> HomeVideoPage) = TvBrowseCatalog(
        object : CatalogRepository by FakeCatalogRepository() {
            override suspend fun getHomeVideoPage(category: Category, page: Int, size: Int) = load(page)
        },
    )

    @Test fun `progress bar handles missing duration and stale overshoot`() {
        val record = WatchHistory("film", "1", "远方", "poster", 2, 5, 10, 100)
        assertEquals(.5f, TvBrowseCard(video, record).progress)
        assertNull(TvBrowseCard(video, record.copy(durationMs = 0)).progress)
        assertEquals(1f, TvBrowseCard(video, record.copy(progressMs = 12)).progress)
    }
}
