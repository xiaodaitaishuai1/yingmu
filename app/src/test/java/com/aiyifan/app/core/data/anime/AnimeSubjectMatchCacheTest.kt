package com.aiyifan.app.core.data.anime

import java.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

class AnimeSubjectMatchCacheTest {

    @Test
    fun `active waiter takes over after the original caller is cancelled`() = runBlocking {
        val cache = AnimeSubjectMatchCache()
        val owner = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrPut("show", "site", true) { awaitCancellation() }
        }
        val expected = AnimeSubjectMatchCache.MatchedSubject("重新查询", true, emptyList())
        val waiter = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrPut("show", "site", true) { expected }
        }
        owner.cancelAndJoin()
        assertEquals(expected, withTimeout(2_000) { waiter.await() })
        assertEquals(expected, cache.getOrPut("show", "site", true) { error("应复用接手方的结果") })
    }

    @Test
    fun `reuses cached matched subject within ttl and expires after ttl`() = runBlocking {
        var now = 1_000L
        val cache = AnimeSubjectMatchCache(ttlMs = 30 * 60 * 1_000L, clock = { now })
        var calls = 0
        val sample = AnimeSubjectMatchCache.MatchedSubject(
            matchedTitle = "葬送的芙莉莲",
            exactMatch = true,
            episodes = listOf(ProviderEpisode("ep-1", "第1集", "1", "主线路")),
        )

        val first = cache.getOrPut("bangumi:400602", "site-a", allowFuzzy = true) {
            calls++
            sample
        }
        now += 10 * 60 * 1_000L
        val second = cache.getOrPut("bangumi:400602", "site-a", allowFuzzy = true) {
            calls++
            sample.copy(matchedTitle = "不应重新请求")
        }
        assertEquals(sample, first)
        assertEquals(sample, second)
        assertEquals(1, calls)

        now += 25 * 60 * 1_000L
        val afterExpiry = cache.getOrPut("bangumi:400602", "site-a", allowFuzzy = true) {
            calls++
            sample.copy(matchedTitle = "过期后重查")
        }
        assertEquals("过期后重查", afterExpiry?.matchedTitle)
        assertEquals(2, calls)
    }

    @Test
    fun `caches null match result within ttl but never caches thrown exceptions`() = runBlocking {
        val now = 5_000L
        val cache = AnimeSubjectMatchCache(ttlMs = 60_000L, clock = { now })
        var emptyCalls = 0
        assertNull(cache.getOrPut("bangumi:1", "empty-site", allowFuzzy = true) {
            emptyCalls++
            null
        })
        assertNull(cache.getOrPut("bangumi:1", "empty-site", allowFuzzy = true) {
            emptyCalls++
            null
        })
        assertEquals(1, emptyCalls)

        var flakyCalls = 0
        try {
            cache.getOrPut("bangumi:1", "flaky-site", allowFuzzy = true) {
                flakyCalls++
                throw IOException("timeout")
            }
            fail("Expected IOException")
        } catch (_: IOException) {
            // expected
        }
        val recovered = cache.getOrPut("bangumi:1", "flaky-site", allowFuzzy = true) {
            flakyCalls++
            AnimeSubjectMatchCache.MatchedSubject("恢复成功", true, emptyList())
        }
        assertEquals("恢复成功", recovered?.matchedTitle)
        assertEquals(2, flakyCalls)
    }

    @Test
    fun `coalesces concurrent requests and reuses exact match across fuzzy flag`() = runBlocking {
        val cache = AnimeSubjectMatchCache()
        val gate = CompletableDeferred<AnimeSubjectMatchCache.MatchedSubject?>()
        var loaderCalls = 0
        val d1 = async {
            cache.getOrPut("bangumi:9", "site-x", allowFuzzy = true) {
                loaderCalls++
                gate.await()
            }
        }
        val d2 = async {
            cache.getOrPut("bangumi:9", "site-x", allowFuzzy = true) {
                loaderCalls++
                gate.await()
            }
        }
        val exact = AnimeSubjectMatchCache.MatchedSubject("精确标题", exactMatch = true, episodes = emptyList())
        gate.complete(exact)
        assertEquals(exact, d1.await())
        assertEquals(exact, d2.await())
        assertEquals(1, loaderCalls)

        val nonFuzzy = cache.getOrPut("bangumi:9", "site-x", allowFuzzy = false) {
            loaderCalls++
            null
        }
        assertEquals(exact, nonFuzzy)
        assertEquals(1, loaderCalls)
    }

    @Test
    fun `single site invalidation evicts only target site`() = runBlocking {
        val cache = AnimeSubjectMatchCache()
        var siteACalls = 0
        var siteBCalls = 0
        cache.getOrPut("bangumi:7", "site-a", allowFuzzy = true) {
            siteACalls++
            AnimeSubjectMatchCache.MatchedSubject("A", true, emptyList())
        }
        cache.getOrPut("bangumi:7", "site-b", allowFuzzy = true) {
            siteBCalls++
            AnimeSubjectMatchCache.MatchedSubject("B", true, emptyList())
        }

        cache.invalidate("bangumi:7", "site-a")

        cache.getOrPut("bangumi:7", "site-a", allowFuzzy = true) {
            siteACalls++
            AnimeSubjectMatchCache.MatchedSubject("A2", true, emptyList())
        }
        cache.getOrPut("bangumi:7", "site-b", allowFuzzy = true) {
            siteBCalls++
            AnimeSubjectMatchCache.MatchedSubject("B2", true, emptyList())
        }
        assertEquals(2, siteACalls)
        assertEquals(1, siteBCalls)
    }

    @Test
    fun `invalidation while loader is in flight prevents stale result from entering cache`() = runBlocking {
        val cache = AnimeSubjectMatchCache()
        val gate = CompletableDeferred<AnimeSubjectMatchCache.MatchedSubject?>()
        val inFlight = async {
            cache.getOrPut("bangumi:12", "site-race", allowFuzzy = true) {
                gate.await()
            }
        }
        // 确保首次请求已进入 inFlight，再在完成前触发单站失效
        kotlinx.coroutines.yield()
        cache.invalidate("bangumi:12", "site-race")
        gate.complete(AnimeSubjectMatchCache.MatchedSubject("过期旧结果", true, emptyList()))
        assertEquals("过期旧结果", inFlight.await()?.matchedTitle)

        var freshCalls = 0
        val fresh = cache.getOrPut("bangumi:12", "site-race", allowFuzzy = true) {
            freshCalls++
            AnimeSubjectMatchCache.MatchedSubject("失效后新结果", true, emptyList())
        }
        assertEquals(1, freshCalls)
        assertEquals("失效后新结果", fresh?.matchedTitle)
    }
}
