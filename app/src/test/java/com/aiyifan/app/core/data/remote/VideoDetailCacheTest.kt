package com.aiyifan.app.core.data.remote

import com.aiyifan.app.core.model.VideoDetail
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class VideoDetailCacheTest {
    @Test fun hundredTitlesRetainOnly64MostRecentlyUsedUntilExpiry() {
        var now = 123L
        val cache = VideoDetailCache { now }
        val titles = List(100) { VideoDetail("m$it", "Title", "", 1) }
        titles.take(64).forEach(cache::put)
        assertSame(titles[0], cache.get("m0"))
        titles.drop(64).forEach(cache::put)
        assertEquals(listOf(0) + (37..99), titles.indices.filter { cache.get("m$it") != null })
        assertFalse(cache.isCurrent(titles[99].copy()))
        now += 899_999
        assertSame(titles[99], cache.get("m99"))
        now++
        assertNull(cache.get("m99"))
        cache.put(titles[0])
        now--
        assertNull(cache.get("m0"))
    }

    @Test fun unrelatedTitlesRunIndependentlyAndSameKeySharesFetch() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val calls = mutableListOf<String>()
        val repo = RemoteCatalogRepository(fetcher = object : HttpFetcher {
            override suspend fun get(url: String): HttpResponse {
                if (url.endsWith("rawApp.json")) return HttpResponse(200, """{"api":"https://catalog.example"}""")
                val key = url.substringAfter("mediaKey=").substringBefore('&')
                calls += key
                if (key == "a") gate.await()
                return HttpResponse(200, """{"data":{"detailInfo":{"mediaKey":"$key","title":"Title","episodes":[]}}}""")
            }
        })
        withTimeout(3_000L) {
            val a = async(start = CoroutineStart.UNDISPATCHED) { repo.getVideoDetail("a") }
            val other = async(start = CoroutineStart.UNDISPATCHED) { repo.getVideoDetail("a") }
            assertEquals("b", repo.getVideoDetail("b").mediaKey)
            gate.complete(Unit)
            assertSame(a.await(), other.await())
            assertNotSame(a.await(), repo.refreshVideoDetail("a"))
            assertEquals(listOf("a", "b", "a"), calls)
        }
    }
}
