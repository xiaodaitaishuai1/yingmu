package com.aiyifan.app.core.data

import com.aiyifan.app.core.model.VideoSummary
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchResultCacheTest {
    @Test
    fun `separate caches can hold different results for the same keyword`() = runBlocking {
        val ordinary = SearchResultCache { 0L }
        val anime = SearchResultCache { 0L }

        ordinary.get("same") { results("ordinary") }
        anime.get("same") { results("anime") }

        assertEquals(results("ordinary"), ordinary.get("same") { error("Unexpected reload") })
        assertEquals(results("anime"), anime.get("same") { error("Unexpected reload") })
    }

    @Test
    fun `capacity evicts the least recently used keyword`() = runBlocking {
        val cache = SearchResultCache { 0L }
        repeat(32) { index -> cache.get("query-$index") { results("$index") } }

        assertEquals(results("0"), cache.get("query-0") { error("Unexpected reload") })
        cache.get("query-32") { results("32") }

        assertEquals(results("0"), cache.get("query-0") { error("Recently used result was evicted") })
        assertEquals(results("reloaded"), cache.get("query-1") { results("reloaded") })
    }

    @Test
    fun `parallel successful requests use the first fresh result`() = runBlocking {
        withTimeout(5_000) {
            val cache = SearchResultCache { 0L }
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val slower = async {
                cache.get("same") {
                    started.complete(Unit)
                    finish.await()
                    results("slower")
                }
            }

            started.await()
            assertEquals(results("other"), cache.get("other") { results("other") })
            assertEquals(results("first"), cache.get("same") { results("first") })
            finish.complete(Unit)

            assertEquals(results("first"), slower.await())
            assertEquals(results("first"), cache.get("same") { error("Unexpected reload") })
        }
    }

    @Test
    fun `a cancelled request returning late leaves its keyword uncached`() = runBlocking {
        withTimeout(5_000) {
            val cache = SearchResultCache { 0L }
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val oldSearch = launch {
                cache.get("old") {
                    withContext(NonCancellable) {
                        started.complete(Unit)
                        finish.await()
                    }
                    results("cancelled")
                }
            }

            started.await()
            oldSearch.cancel()
            finish.complete(Unit)
            oldSearch.cancelAndJoin()

            assertEquals(results("new"), cache.get("new") { results("new") })
            assertEquals(results("reloaded"), cache.get("old") { results("reloaded") })
        }
    }

    private fun results(id: String): List<VideoSummary> =
        listOf(VideoSummary(mediaKey = id, title = id, coverUrl = "", videoType = 1))
}
