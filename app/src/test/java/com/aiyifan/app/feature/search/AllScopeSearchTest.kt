package com.aiyifan.app.feature.search

import com.aiyifan.app.core.data.anime.AnimeConfigMissing
import com.aiyifan.app.core.data.anime.AnimeSearchResult
import com.aiyifan.app.core.data.anime.AnimeSearchSource
import com.aiyifan.app.core.model.VideoSummary
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class AllScopeSearchTest {

    @Test
    fun `returns anime results when catalog search fails without proxy`() = runBlocking {
        val animeSource = AnimeSearchSource("bangumi", "Bangumi")
        val animeItem = video("anime:101", "冰菓")

        val snapshot = searchAllSources(
            includeAnime = true,
            searchCatalog = { throw IOException("proxy required") },
            searchAnime = { AnimeSearchResult(animeSource, listOf(animeItem)) },
        )

        assertTrue(snapshot.completed)
        assertEquals(listOf("anime:101"), snapshot.results.map { it.mediaKey })
        assertEquals(animeSource, snapshot.animeSource)
    }

    @Test
    fun `emits fast source immediately and appends slower source without reordering`() = runBlocking {
        val catalogGate = CompletableDeferred<List<VideoSummary>>()
        val partials = mutableListOf<List<String>>()
        val animeSource = AnimeSearchSource("bangumi", "Bangumi")

        val snapshot = searchAllSources(
            includeAnime = true,
            searchCatalog = { catalogGate.await() },
            searchAnime = {
                AnimeSearchResult(animeSource, listOf(video("anime:1", "番剧A")))
            },
            onProgress = { partial ->
                partials.add(partial.results.map { it.mediaKey })
                catalogGate.complete(listOf(video("vod:2", "电影B"), video("anime:1", "重复项")))
            },
        )

        assertEquals(listOf(listOf("anime:1")), partials)
        assertEquals(listOf("anime:1", "vod:2"), snapshot.results.map { it.mediaKey })
    }

    @Test(expected = IOException::class)
    fun `throws when every enabled source fails`() = runBlocking {
        searchAllSources(
            includeAnime = true,
            searchCatalog = { throw IOException("catalog down") },
            searchAnime = { throw IOException("anime down") },
        )
        Unit
    }

    @Test
    fun `records partner failure when surviving source returns empty results`() = runBlocking {
        val snapshot = searchAllSources(
            includeAnime = true,
            searchCatalog = { emptyList() },
            searchAnime = { throw IOException("anime timeout") },
        )

        assertTrue(snapshot.completed)
        assertTrue(snapshot.results.isEmpty())
        assertTrue(snapshot.failure is IOException)
    }

    @Test
    fun `ignores unconfigured anime fallback when catalog succeeds with empty results`() = runBlocking {
        val snapshot = searchAllSources(
            includeAnime = true,
            searchCatalog = { emptyList() },
            searchAnime = { throw AnimeConfigMissing() },
        )

        assertTrue(snapshot.completed)
        assertTrue(snapshot.results.isEmpty())
        assertNull(snapshot.failure)
    }

    private fun video(key: String, title: String) = VideoSummary(
        mediaKey = key,
        title = title,
        coverUrl = "",
        videoType = 0,
    )
}
