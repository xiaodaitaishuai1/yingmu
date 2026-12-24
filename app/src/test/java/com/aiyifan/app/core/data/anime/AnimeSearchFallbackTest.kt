package com.aiyifan.app.core.data.anime

import android.app.Application
import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException
import java.net.SocketTimeoutException

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class AnimeSearchFallbackTest {
    @Test
    fun `preferred hit skips subscription discovery`() = runBlocking {
        val fixture = Fixture(installed = false) { source, _ ->
            check(source == BANGUMI_SOURCE_ID)
            BANGUMI_HIT
        }

        val result = checkNotNull(fixture.search(keyword = " 示例 "))
        assertEquals(bangumi, result.source)
        assertEquals("bangumi:14", result.videos.single().mediaKey)
        assertEquals(listOf(BANGUMI_SOURCE_ID to "示例"), fixture.requests)
    }

    @Test
    fun `first miss initializes the subscription and returns the fallback identity`() = runBlocking {
        val fixture = Fixture(installed = false) { source, _ ->
            if (source == BANGUMI_SOURCE_ID) BANGUMI_EMPTY else XIFAN_HIT
        }

        val result = checkNotNull(fixture.search())
        assertEquals(xifan, result.source)
        assertEquals(AnimeSourceKey(XIFAN_SOURCE_ID, "42"), AnimeSourceKey.parse(result.videos.single().mediaKey))
        assertEquals(listOf(BANGUMI_SOURCE_ID to QUERY, "subscription" to null, XIFAN_SOURCE_ID to QUERY), fixture.requests)
    }

    @Test
    fun `timeout from an explicitly selected source falls through to Bangumi`() = runBlocking {
        val fixture = Fixture { source, _ ->
            if (source == XIFAN_SOURCE_ID) throw SocketTimeoutException("timed out")
            BANGUMI_HIT
        }

        assertEquals(bangumi, fixture.search(xifan)?.source)
        assertEquals(listOf(XIFAN_SOURCE_ID to QUERY, BANGUMI_SOURCE_ID to QUERY), fixture.requests)
    }

    @Test
    fun `all successful empty responses return no result`() = runBlocking {
        val fixture = Fixture { source, _ -> if (source == BANGUMI_SOURCE_ID) BANGUMI_EMPTY else "[]" }

        assertNull(fixture.search())
        assertEquals(listOf(BANGUMI_SOURCE_ID to QUERY, XIFAN_SOURCE_ID to QUERY), fixture.requests)
    }

    @Test
    fun `a failed selected source is attempted once per search and can recover on retry`() = runBlocking {
        val failure = IOException("unavailable")
        var failing = true
        val fixture = Fixture { source, _ ->
            if (source == BANGUMI_SOURCE_ID) BANGUMI_EMPTY
            else if (failing) throw failure
            else XIFAN_HIT
        }

        assertSame(failure, runCatching { fixture.search(xifan) }.exceptionOrNull())
        assertEquals(listOf(XIFAN_SOURCE_ID to QUERY, BANGUMI_SOURCE_ID to QUERY), fixture.requests)

        failing = false
        assertEquals(xifan, fixture.search(xifan)?.source)
        assertEquals(listOf(XIFAN_SOURCE_ID to QUERY, BANGUMI_SOURCE_ID to QUERY, XIFAN_SOURCE_ID to QUERY), fixture.requests)
    }

    @Test
    fun `retry can recover from a failed initial subscription request`() = runBlocking {
        var subscriptionFailure: IOException? = IOException("unavailable")
        val fixture = Fixture(installed = false, subscriptionFailure = { subscriptionFailure }) { source, _ ->
            if (source == BANGUMI_SOURCE_ID) BANGUMI_EMPTY else XIFAN_HIT
        }

        assertEquals(AnimeConfigMissing::class.java, runCatching { fixture.search() }.exceptionOrNull()?.javaClass)
        assertEquals(listOf(BANGUMI_SOURCE_ID to QUERY, "subscription" to null), fixture.requests)

        subscriptionFailure = null
        assertEquals(xifan, fixture.search(retrySourceInitialization = true)?.source)
        assertEquals(listOf(BANGUMI_SOURCE_ID to QUERY, "subscription" to null, "subscription" to null,
            XIFAN_SOURCE_ID to QUERY), fixture.requests)
    }

    @Test
    fun `cancellation does not query the next source`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val fixture = Fixture { _, _ ->
            started.complete(Unit)
            awaitCancellation()
        }

        val job = async { fixture.search() }
        started.await()
        job.cancelAndJoin()
        assertEquals(listOf(BANGUMI_SOURCE_ID to QUERY), fixture.requests)
    }

    private class Fixture(
        installed: Boolean = true,
        subscriptionFailure: () -> IOException? = { null },
        response: suspend (String, String) -> String,
    ) {
        val requests = mutableListOf<Pair<String, String?>>()
        private var saved = SUBSCRIPTION.takeIf { installed }
        private val transport = AnimeTransport { url, body, _ ->
            if (url == AnimeSubscription.URL) {
                requests += "subscription" to null
                subscriptionFailure()?.let { throw it }
                SUBSCRIPTION
            } else {
                val (source, field) = when {
                    url.endsWith("/search_animes") -> XIFAN_SOURCE_ID to "search_term"
                    url.contains("/search/subjects?") -> BANGUMI_SOURCE_ID to "keyword"
                    else -> error("Unexpected URL: $url")
                }
                val keyword = checkNotNull(body).getString(field)
                requests += source to keyword
                response(source, keyword)
            }
        }
        private val catalog: AnimeCatalog

        init {
            val context = RuntimeEnvironment.getApplication()
            val xifan = XifanSource(transport, { "fixture-key" }, requestIntervalMs = 0)
            // 提供者集合需要在订阅解析前就可用（订阅按 factoryId 决定是否接管），
            // 而提供者又持有 xifan/web 实现；这里用可变引用打破环。
            lateinit var providers: AnimeSourceProviders
            val subscription = AnimeSubscription(transport, { saved }, { saved = it }, { providers })
            providers = AnimeSourceProviders(
                listOf(
                    WebSelectorAnimeSourceProvider(WebAnimeSource(WebAnimeStreamExtractor(context))),
                    XifanAnimeSourceProvider(xifan),
                ),
            )
            val online = AnimeOnlineSources(
                subscription,
                { providers },
                context.getSharedPreferences("fallback", Context.MODE_PRIVATE),
            )
            catalog = AnimeCatalog(BangumiClient(transport), xifan, online = online)
        }

        suspend fun search(
            source: AnimeSearchSource = bangumi,
            keyword: String = QUERY,
            retrySourceInitialization: Boolean = false,
        ) = catalog.searchWithFallback(keyword, source, bangumi.name, retrySourceInitialization)
    }

    private companion object {
        const val QUERY = "示例"
        const val BANGUMI_HIT = """{"data":[{"id":14,"type":2,"name":"示例"}]}"""
        const val BANGUMI_EMPTY = """{"data":[]}"""
        const val XIFAN_HIT = """[{"id":42,"title":"示例"}]"""
        const val SUBSCRIPTION = """{"schemaVersion":2,"mediaSources":[
            {"id":"xifan-dongman-next","factoryId":"json-api",
             "arguments":{"name":"稀饭动漫 NEXT","searchConfig":{"headers":"apikey: fixture-key"}}}
        ]}"""
        val bangumi = AnimeSearchSource(BANGUMI_SOURCE_ID, "Bangumi")
        val xifan = AnimeSearchSource(XIFAN_SOURCE_ID, "稀饭动漫 NEXT")
    }
}
