package com.aiyifan.app.feature.search

import com.aiyifan.app.core.model.VideoDetail
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchResultDetailsLoaderTest {
    @Test
    fun `loads each visible id once and continues after a failed detail request`() = runBlocking {
        val requests = mutableListOf<String>()
        val loaded = mutableListOf<String>()
        val loader = SearchResultDetailsLoader { key ->
            requests += key
            if (key == "unavailable") throw IOException()
            detail(key)
        }

        loader.loadVisible({ listOf("unavailable", "first", "first") }) { loaded += it.mediaKey }
        loader.loadVisible({ listOf("first", "second") }) { loaded += it.mediaKey }

        assertEquals(listOf("unavailable", "first", "second"), requests)
        assertEquals(listOf("first", "second"), loaded)
    }

    @Test
    fun `does not publish an old detail after the search is cancelled`() = runBlocking {
        val requested = CompletableDeferred<Unit>()
        val finishRequest = CompletableDeferred<Unit>()
        val loaded = mutableListOf<String>()
        val loader = SearchResultDetailsLoader { key ->
            withContext(NonCancellable) {
                requested.complete(Unit)
                finishRequest.await()
            }
            detail(key)
        }
        val job = launch { loader.loadVisible({ listOf("old") }) { loaded += it.mediaKey } }

        requested.await()
        job.cancel()
        finishRequest.complete(Unit)
        job.cancelAndJoin()
        SearchResultDetailsLoader(::detail).loadVisible({ listOf("current") }) { loaded += it.mediaKey }

        assertEquals(listOf("current"), loaded)
    }

    private fun detail(key: String) = VideoDetail(key, key, "", 1)
}
