package com.aiyifan.app.core.data.remote

import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackUrlCacheTest {
    private val detail = VideoDetail(mediaKey = "mc", title = "T", coverUrl = "", videoType = 1)
    private val episode = Episode("ep-1", "1", 7, mediaUrl = null, resolution = "1080")

    @Test
    fun `reuses a resolved url within the ttl`() {
        var now = 1_000L
        val cache = PlaybackUrlCache({ now }, ttlMs = 60_000L)
        cache.put(detail, episode, episode.copy(mediaUrl = "https://a/1.m3u8"))
        assertEquals("https://a/1.m3u8", cache.get(detail, episode)?.mediaUrl)

        now += 59_999L
        assertEquals("https://a/1.m3u8", cache.get(detail, episode)?.mediaUrl)
    }

    @Test
    fun `expired entries are never returned`() {
        var now = 0L
        val cache = PlaybackUrlCache({ now }, ttlMs = 1_000L)
        cache.put(detail, episode, episode.copy(mediaUrl = "https://a/1.m3u8"))
        now = 1_000L
        assertNull("过期必须重取，不能拿旧直链", cache.get(detail, episode))
    }

    @Test
    fun `unresolved episodes are not cached`() {
        val cache = PlaybackUrlCache({ 0L })
        cache.put(detail, episode, episode.copy(mediaUrl = null))
        assertNull(cache.get(detail, episode))
        cache.put(detail, episode, episode.copy(mediaUrl = "   "))
        assertNull(cache.get(detail, episode))
    }

    @Test
    fun `keys separate episode identity and resolution`() {
        val cache = PlaybackUrlCache({ 0L })
        cache.put(detail, episode, episode.copy(mediaUrl = "https://a/1080.m3u8"))
        assertNull(cache.get(detail, episode.copy(resolution = "720")))
        assertNull(cache.get(detail, episode.copy(episodeKey = "ep-2")))
        assertNull(cache.get(detail.copy(mediaKey = "other"), episode))
        assertEquals("https://a/1080.m3u8", cache.get(detail, episode.copy(mediaUrl = null))?.mediaUrl)
    }

    @Test
    fun `oldest entry is evicted beyond the limit`() {
        val cache = PlaybackUrlCache({ 0L }, maxEntries = 2)
        val first = episode.copy(episodeKey = "a", mediaUrl = "https://a/a.m3u8")
        val second = episode.copy(episodeKey = "b", mediaUrl = "https://a/b.m3u8")
        val third = episode.copy(episodeKey = "c", mediaUrl = "https://a/c.m3u8")
        cache.put(detail, first, first)
        cache.put(detail, second, second)
        cache.put(detail, third, third)
        assertNull(cache.get(detail, first))
        assertEquals("https://a/c.m3u8", cache.get(detail, third)?.mediaUrl)
    }
}

class InFlightRequestsTest {
    @Test
    fun `concurrent callers share one execution`() = runBlocking {
        val inFlight = InFlightRequests<String, Int>()
        var runs = 0
        val results = (1..5).map {
            async {
                inFlight.run("same") {
                    runs++
                    delay(50)
                    42
                }
            }
        }.awaitAll()
        assertEquals(listOf(42, 42, 42, 42, 42), results)
        assertEquals("同 key 并发只能执行一次", 1, runs)
    }

    @Test
    fun `different keys run independently`() = runBlocking {
        val inFlight = InFlightRequests<String, Int>()
        var runs = 0
        val a = async { inFlight.run("a") { runs++; 1 } }
        val b = async { inFlight.run("b") { runs++; 2 } }
        assertEquals(listOf(1, 2), listOf(a.await(), b.await()))
        assertEquals(2, runs)
    }

    @Test
    fun `a cancelled owner lets the waiter run instead of failing it`() = runBlocking {
        // 预取协程被取消时，正在等待同一 key 的点集请求必须接手执行，
        // 否则用户点集会在没有任何提示的情况下「什么都不发生」。
        val inFlight = InFlightRequests<String, Int>()
        var runs = 0
        val owner = launch {
            inFlight.run("k") {
                runs++
                awaitCancellation()
            }
        }
        // 让 owner 先登记。
        while (runs == 0) delay(5)
        val waiter = async {
            inFlight.run("k") {
                runs++
                42
            }
        }
        delay(20)
        owner.cancelAndJoin()
        assertEquals(42, withTimeout(2_000) { waiter.await() })
        assertEquals("等待方应自己执行一次", 2, runs)
    }

    @Test
    fun `failures propagate and are not cached`() = runBlocking {
        val inFlight = InFlightRequests<String, Int>()
        var runs = 0
        assertTrue(runCatching { inFlight.run("k") { runs++; error("boom") } }.isFailure)
        assertEquals("失败调用本身应执行过一次", 1, runs)
        assertEquals(7, inFlight.run("k") { runs++; 7 })
        assertEquals("失败不应被记住，下一次必须重跑", 2, runs)
    }
}
