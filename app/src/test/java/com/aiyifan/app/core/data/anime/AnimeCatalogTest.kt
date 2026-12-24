package com.aiyifan.app.core.data.anime

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException

class AnimeCatalogTest {
    @Test
    fun `search requests animated subjects and keeps Bangumi identity`() = runBlocking {
        val catalog = catalog { url, body, headers ->
            assertTrue(url.endsWith("/v0/search/subjects?limit=30&offset=0"))
            assertEquals("葬送的芙莉莲", body!!.getString("keyword"))
            assertEquals(2, body.getJSONObject("filter").getJSONArray("type").getInt(0))
            assertTrue(headers.getValue("User-Agent").startsWith("Aiyifan/"))
            """{"data":[{"id":14,"type":2,"name":"原名","name_cn":"中文","date":"2023-09-29"},
                         {"id":23,"type":1,"name":"同名书籍"}]}"""
        }
        val result = catalog.search("  葬送的芙莉莲  ").single()
        assertEquals("bangumi:14", result.mediaKey)
        assertEquals("中文", result.title)
        assertEquals("2023", result.year)
        assertEquals("动漫", result.mediaType)
        assertNull(result.contentType)
        assertNull(result.director)
        assertNull(result.actor)
    }

    @Test
    fun `search reads up to three distinct tags and explicitly labelled credits in result order`() = runBlocking {
        val catalog = catalog { _, _, _ ->
            """{"data":[
                {"id":14,"type":2,"name":"上半季","meta_tags":[" 科幻 ","",null,"战斗","科幻","原创","WEB"],
                 "infobox":[{"key":"总导演","value":"导演甲"},
                            {"key":"主演","value":[{"v":"演员甲"},{"v":"演员乙"},{"v":"演员甲"}]}]},
                {"id":15,"type":2,"name":"下半季",
                 "infobox":[{"key":"导演","value":"导演乙"},{"key":"配音监督","value":"演员丙"}]}
            ]}"""
        }

        val results = catalog.search("示例")

        assertEquals(listOf("bangumi:14", "bangumi:15"), results.map { it.mediaKey })
        assertEquals("科幻 / 战斗 / 原创", results[0].contentType)
        assertEquals("导演甲", results[0].director)
        assertEquals("演员甲、演员乙", results[0].actor)
        assertEquals("导演乙", results[1].director)
        assertNull(results[1].actor)
    }

    @Test
    fun `empty results are distinct from rate limiting`() = runBlocking {
        var attempts = 0
        val limited = catalog { _, _, _ ->
            if (++attempts == 1) throw AnimeHttpException(429)
            """{"data":[]}"""
        }
        assertEquals(429, (runCatching { limited.search("葬送的芙莉莲") }
            .exceptionOrNull() as AnimeHttpException).status)
        assertTrue(limited.search("葬送的芙莉莲").isEmpty())
        assertEquals(2, attempts)
    }

    @Test
    fun `repeated anime search reuses successful results even when empty`() = runBlocking {
        var now = 100L
        val requested = mutableListOf<String>()
        val catalog = catalog(clock = { now }) { _, body, _ ->
            val query = body!!.getString("keyword")
            requested += query
            if (query == "示例") """{"data":[{"id":14,"type":2,"name":"示例"}]}"""
            else """{"data":[]}"""
        }

        assertEquals("bangumi:14", catalog.search(" 示例 ").single().mediaKey)
        assertEquals("bangumi:14", catalog.search("示例").single().mediaKey)
        assertTrue(catalog.search("空结果").isEmpty())
        assertTrue(catalog.search("空结果").isEmpty())
        now += 120_000
        assertEquals("bangumi:14", catalog.search("示例").single().mediaKey)
        assertTrue(catalog.search("空结果").isEmpty())
        assertEquals(listOf("示例", "空结果", "示例", "空结果"), requested)
    }

    @Test
    fun `matching checks year and rejects ambiguous same season candidates`() {
        val subject = AnimeSubjectNames("作品 第二季", "作品 2nd Season", "2024")
        val wrongYear = SourceTitle(1, "作品 第二季", null, "2023")
        val wrongSeason = SourceTitle(2, "作品", null, "2024")
        val exact = SourceTitle(3, "作品　第二季", null, "2024")
        assertEquals(exact, matchSourceTitle(subject, listOf(wrongYear, wrongSeason, exact)))
        assertNull(matchSourceTitle(subject, listOf(exact, exact.copy(id = 4))))
    }

    @Test
    fun `split seasons use local decimal numbers and exclude specials and duplicates`() {
        val first = SourceEpisode(2, "1.00", "main")
        val decimal = SourceEpisode(3, "1.50", "main")
        val remapped = SourceEpisode(4, "13", "main")
        val special = SourceEpisode(5, "1.5", "sp")
        assertEquals(decimal, matchSourceEpisode("1.5", listOf(first, decimal, remapped, special)))
        assertNull(matchSourceEpisode("1.5", listOf(decimal, decimal.copy(id = 6))))
        assertNull(matchSourceEpisode("2", listOf(first, decimal)))
    }

    @Test
    fun `Animeko detail preserves Bangumi identity and caches sorted main episodes`() = runBlocking {
        var requests = 0
        val catalog = catalog { url, body, _ ->
            assertEquals(ANIMEKO_DETAIL_URL, url)
            assertNull(body)
            requests++
            """{"id":14,"type":"ANIME","name":"Animeko original","nameCn":"测试","summary":"介绍",
                "airDate":"2024-01-01","imageLarge":"https://example.com/cover.jpg","episodes":[
                    {"episodeId":81,"type":"MAIN","ep":"1.50","sort":"13","nameCn":"正片"},
                    {"episodeId":82,"type":"SPECIAL","ep":"0.5","sort":"1","nameCn":"特典"},
                    {"episodeId":80,"type":"MAIN","sort":"1","name":"第一集"},
                    {"episodeId":83,"type":"MAIN","ep":"0","sort":"2"}
                ]}"""
        }

        val detail = catalog.detail("bangumi:14")
        assertEquals("bangumi:14", detail.mediaKey)
        assertEquals("测试", detail.title)
        assertEquals("介绍", detail.introduce)
        assertEquals("2024-01-01", detail.publishTime)
        assertEquals("https://example.com/cover.jpg", detail.coverUrl)
        assertEquals(listOf("bangumi:80", "bangumi:81"), detail.episodes.map { it.episodeKey })
        assertEquals(listOf("1 · 第一集", "1.5 · 正片"), detail.episodes.map { it.episodeTitle })
        assertSame(detail, catalog.detail("bangumi:14"))
        assertEquals(1, requests)
        assertEquals(detail, catalog.detail("bangumi:14", refresh = true))
        assertEquals(2, requests)
    }

    @Test
    fun `Animeko can return a detail with no episodes`() = runBlocking {
        val catalog = catalog { url, _, _ ->
            assertEquals(ANIMEKO_DETAIL_URL, url)
            """{"id":14,"type":"ANIME","name":"即将播出","episodes":[]}"""
        }
        val detail = catalog.detail("bangumi:14")
        assertEquals("即将播出", detail.title)
        assertTrue(detail.episodes.isEmpty())
    }

    @Test
    fun `click joins an in flight detail and another title can load independently`() = runBlocking {
        val release = CompletableDeferred<Unit>()
        val requested = mutableListOf<Int>()
        val catalog = catalog { url, _, _ ->
            val id = url.substringAfterLast('/').toInt()
            requested += id
            if (id == 14) release.await()
            animekoResponse(id)
        }
        val prefetch = async(start = CoroutineStart.UNDISPATCHED) { catalog.detail("bangumi:14") }
        val click = async(start = CoroutineStart.UNDISPATCHED) { catalog.detail("bangumi:14") }
        try {
            assertEquals("bangumi:15", catalog.detail("bangumi:15").mediaKey)
            assertEquals(listOf(14, 15), requested)
            release.complete(Unit)
            assertSame(prefetch.await(), click.await())
            assertSame(click.await(), catalog.detail("bangumi:14"))
        } finally {
            release.complete(Unit)
        }
    }

    @Test
    fun `detail expires five minutes after its last successful load`() = runBlocking {
        var now = 100L
        var requests = 0
        val catalog = catalog(clock = { now }) { _, _, _ ->
            animekoResponse(14, "Title ${++requests}")
        }
        assertEquals("Title 1", catalog.detail("bangumi:14").title)
        now += 299_999L
        assertEquals("Title 1", catalog.detail("bangumi:14").title)
        now++
        assertEquals("Title 2", catalog.detail("bangumi:14").title)
    }

    @Test
    fun `cancelling the request owner lets an active caller load the detail`() = runBlocking {
        val release = CompletableDeferred<Unit>()
        var requests = 0
        val catalog = catalog { _, _, _ ->
            if (++requests == 1) release.await()
            animekoResponse(14)
        }
        val prefetch = async(start = CoroutineStart.UNDISPATCHED) { catalog.detail("bangumi:14") }
        val click = async(start = CoroutineStart.UNDISPATCHED) { catalog.detail("bangumi:14") }
        try {
            assertEquals(1, requests)
            prefetch.cancelAndJoin()
            assertEquals("bangumi:14", click.await().mediaKey)
            assertEquals(2, requests)
        } finally {
            release.complete(Unit)
        }
    }

    @Test
    fun `Animeko failures fall back to Bangumi in order on initial load and refresh`() = runBlocking {
        val failedResponses: List<() -> String> = listOf(
            { throw SocketTimeoutException() },
            { throw AnimeHttpException(404) },
            { "invalid JSON" },
            { """{"id":15,"type":"ANIME","name":"其他作品","episodes":[]}""" },
            { """{"id":14,"type":"BOOK","name":"同名书籍","episodes":[]}""" },
            { """{"id":14,"type":"ANIME","name":"缺少剧集列表"}""" },
            { """{"id":14,"type":"ANIME","name":"剧集格式异常","episodes":[null]}""" },
            { """{"id":14,"type":"ANIME","name":{"unexpected":"value"},"episodes":[]}""" },
        )
        for (failedResponse in failedResponses) {
            val requests = mutableListOf<String>()
            val catalog = catalog { url, _, _ ->
                requests += url
                when (url) {
                    ANIMEKO_DETAIL_URL -> failedResponse()
                    BANGUMI_DETAIL_URL -> """{"id":14,"type":2,"name":"Bangumi detail"}"""
                    BANGUMI_EPISODES_URL -> """{"data":[{"id":81,"type":0,"ep":1}]}"""
                    else -> error("Unexpected endpoint: $url")
                }
            }
            val detail = catalog.detail("bangumi:14")
            assertEquals("Bangumi detail", detail.title)
            assertEquals("bangumi:81", detail.episodes.single().episodeKey)

            val expectedOrder = listOf(ANIMEKO_DETAIL_URL, BANGUMI_DETAIL_URL, BANGUMI_EPISODES_URL)
            assertSame(detail, catalog.detail("bangumi:14"))
            assertEquals(expectedOrder, requests)
            assertEquals(detail, catalog.detail("bangumi:14", refresh = true))
            assertEquals(expectedOrder + expectedOrder, requests)
        }
    }

    @Test
    fun `failure from both detail sources can be retried`() = runBlocking {
        val bangumiFailure = AnimeHttpException(503)
        val requests = mutableListOf<String>()
        val catalog = catalog { url, _, _ ->
            requests += url
            when (url) {
                ANIMEKO_DETAIL_URL -> if (requests.size == 1) throw SocketTimeoutException() else
                    """{"id":14,"type":"ANIME","name":"已恢复","episodes":[]}"""
                BANGUMI_DETAIL_URL -> throw bangumiFailure
                else -> error("Unexpected endpoint: $url")
            }
        }
        assertSame(bangumiFailure, runCatching { catalog.detail("bangumi:14") }.exceptionOrNull())
        assertEquals("已恢复", catalog.detail("bangumi:14").title)
        assertEquals(listOf(ANIMEKO_DETAIL_URL, BANGUMI_DETAIL_URL, ANIMEKO_DETAIL_URL), requests)
    }

    @Test
    fun `cancelling Animeko detail skips Bangumi fallback`() = runBlocking {
        val cancelled = CancellationException("detail closed")
        val catalog = catalog { url, _, _ ->
            assertEquals(ANIMEKO_DETAIL_URL, url)
            throw cancelled
        }
        assertSame(cancelled, runCatching { catalog.detail("bangumi:14") }.exceptionOrNull())
    }

    @Test
    fun `playback matches the line and obtains a fresh URL when retried`() = runBlocking {
        var now = 100L
        var titleRequests = 0
        var playRequests = 0
        var searchRequests = 0
        var sourceDetails = 0
        val catalog = catalog(clock = { now }) { url, body, _ ->
            when {
                url == ANIMEKO_DETAIL_URL -> {
                    titleRequests++
                    """{"id":14,"type":"ANIME","name":"Test","nameCn":"测试","airDate":"2024-01-01",
                        "episodes":[{"episodeId":81,"type":"MAIN","sort":"13","ep":"1.5","nameCn":"正片"}]}"""
                }
                url.endsWith("/search_animes") -> {
                    searchRequests++
                    """[{"id":23,"title":"测试","release_year":2024}]"""
                }
                url.endsWith("/get_anime_detail") -> {
                    sourceDetails++
                    """{"anime":{"id":23,"title":"测试","release_date":"2024-01-01"},
                        "sources":[{"name":"主线","episodes":[{"id":91,"kind":"main","episode_number":"1.50"}]}]}"""
                }
                url.endsWith("/issue-web-playback") -> {
                    assertEquals(91, body!!.getInt("episode_id"))
                    playRequests++
                    val other = """{"source_name":"错误线路","url":"https://example.com/wrong.mp4"}"""
                    if (playRequests == 1) """{"candidates":[$other]}"""
                    else """{"candidates":[$other,{"source_name":"主线","url":"https://example.com/right.mp4?v=$playRequests"}]}"""
                }
                else -> error("Unexpected endpoint: $url")
            }
        }
        val detail = catalog.detail("bangumi:14")
        val episode = detail.episodes.single()
        assertEquals("bangumi:81", episode.episodeKey)
        now += 300_000L
        assertTrue(runCatching { catalog.resolvePlayback(detail, episode) }.exceptionOrNull() is AnimeSourceUnavailable)
        assertEquals("https://example.com/right.mp4?v=2", catalog.resolvePlayback(detail, episode).mediaUrl)
        assertEquals("https://example.com/right.mp4?v=3", catalog.resolvePlayback(detail, episode).mediaUrl)
        assertEquals(2, searchRequests)
        assertEquals(1, sourceDetails)
        assertEquals(1, titleRequests)
    }

    @Test
    fun `download resolves the same stream and rejects non file targets`() = runBlocking {
        var url = "https://example.com/episode.m3u8?token=1"
        val catalog = catalog { request, _, _ ->
            when {
                request == ANIMEKO_DETAIL_URL -> throw AnimeHttpException(404)
                request.endsWith("/v0/subjects/14") ->
                    """{"id":14,"type":2,"name":"Test","name_cn":"测试","date":"2024-01-01"}"""
                request.contains("/v0/episodes?") ->
                    """{"total":1,"data":[{"id":81,"type":0,"sort":1,"ep":1,"name_cn":"正片"}]}"""
                request.contains("css1.json") ->
                    """{"mediaSources":[{"id":"xifan-dongman-next","factoryId":"json-api","arguments":{"searchConfig":{"headers":"apikey: test"}}}]}"""
                request.endsWith("/search_animes") -> """[{"id":23,"title":"测试","release_year":2024}]"""
                request.endsWith("/get_anime_detail") ->
                    """{"anime":{"id":23,"title":"测试","release_date":"2024-01-01"},
                        "sources":[{"name":"主线","episodes":[{"id":91,"kind":"main","episode_number":"1"}]}]}"""
                request.endsWith("/issue-web-playback") -> """{"candidates":[{"source_name":"主线","url":"$url"}]}"""
                else -> error("Unexpected endpoint: $request")
            }
        }
        val detail = catalog.detail("bangumi:14")
        val episode = detail.episodes.single()
        assertEquals(url, catalog.resolveDownload(detail, episode).mediaUrl)
        // The source filter rejects anything that is not an https media file before download validation.
        url = "https://example.com/watch/page.html"
        assertTrue(runCatching { catalog.resolveDownload(detail, episode) }.exceptionOrNull() is AnimeSourceUnavailable)
        url = "http://example.com/episode.mp4"
        assertTrue(runCatching { catalog.resolveDownload(detail, episode) }.exceptionOrNull() is AnimeSourceUnavailable)
    }

    private fun catalog(
        clock: () -> Long = System::currentTimeMillis,
        handler: suspend (String, JSONObject?, Map<String, String>) -> String,
    ): AnimeCatalog {
        val transport = AnimeTransport { url, body, headers -> handler(url, body, headers) }
        return AnimeCatalog(BangumiClient(transport), XifanSource(transport, apiKey = { "test" }, requestIntervalMs = 0), clock)
    }

    private companion object {
        fun animekoResponse(id: Int, name: String = "Title") =
            """{"id":$id,"type":"ANIME","name":"$name","episodes":[]}"""

        const val ANIMEKO_DETAIL_URL = "https://api.animeko.org/v2/subjects/14"
        const val BANGUMI_DETAIL_URL = "https://api.bgm.tv/v0/subjects/14"
        const val BANGUMI_EPISODES_URL = "https://api.bgm.tv/v0/episodes?subject_id=14&type=0&limit=100&offset=0"
    }
}
