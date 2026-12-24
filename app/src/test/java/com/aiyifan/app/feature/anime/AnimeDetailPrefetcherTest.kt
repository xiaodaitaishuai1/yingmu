package com.aiyifan.app.feature.anime

import com.aiyifan.app.core.data.anime.AnimeExploreSubject
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

class AnimeDetailPrefetcherTest {
    @Test
    fun `preloads at most three per feed and skips duplicates after failure`() = runBlocking {
        val requested = mutableListOf<String>()
        val finished = CompletableDeferred<Unit>()
        val prefetch = AnimeDetailPrefetcher(this) { key ->
            requested += key
            if (key == "bangumi:1") throw IOException("unavailable")
            if (key == "bangumi:6") finished.complete(Unit)
        }

        prefetch.update(subjects(1, 2, 3, 4), subjects(2, 5, 6, 7))
        finished.await()
        assertEquals(listOf(1, 2, 3, 5, 6).map { "bangumi:$it" }, requested)
    }

    @Test
    fun `leaving the page lets the active request finish and stops the queue`() = runBlocking {
        val requests = mutableListOf<String>()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val prefetch = AnimeDetailPrefetcher(this) { key ->
            requests += key
            started.complete(Unit)
            release.await()
        }

        prefetch.update(subjects(1, 2, 3), subjects(4, 5, 6))
        started.await()
        assertEquals(listOf("bangumi:1"), requests)
        prefetch.pause()
        release.complete(Unit)
        yield()
        assertEquals(listOf("bangumi:1"), requests)
    }

    private fun subjects(vararg ids: Int) = ids.map { AnimeExploreSubject("bangumi:$it", "Title $it", null) }
}
