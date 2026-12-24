package com.aiyifan.app.core.data.anime

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimeExploreRepositoryTest {
    @Test
    fun `browse combines fourth quarter title tags and rating in one server page`() = runBlocking {
        val query = AnimeBrowseQuery(2025, 4, 8, AnimeBrowseSort.SCORE, "奇幻")
        val result = browseBangumi(query, 2) { path, body ->
            assertEquals("/search/subjects?limit=24&offset=24", path)
            val request = requireNotNull(body)
            assertEquals("score", request.getString("sort"))
            val filters = request.getJSONObject("filter")
            assertEquals(">=2025-10-01", filters.getJSONArray("air_date").getString(0))
            assertEquals("<2026-01-01", filters.getJSONArray("air_date").getString(1))
            assertEquals(">=8", filters.getJSONArray("rating").getString(0))
            assertEquals("奇幻", filters.getJSONArray("meta_tags").getString(0))
            org.json.JSONObject("""{"total":28,"data":[{"id":13,"name":"番剧","date":"2025-10-01","rating":{"score":8.4}}]}""")
        }
        assertTrue(result.hasMore)
        assertEquals("bangumi:13", result.videos.single().mediaKey)
        assertEquals("8.4", result.videos.single().score)
    }

    @Test
    fun `trending keeps upstream order and returns at most ten unique titles`() = runBlocking {
        val rows = (1..11).joinToString(",") { """{"bangumiId":$it,"nameCn":"番剧$it"}""" }
        val repository = repository("/v1/trends", """{"trendingSubjects":[null,{"bangumiId":1},$rows]}""")

        assertEquals((1..10).map { "bangumi:$it" }, repository.trending().map { it.mediaKey })
    }

    @Test
    fun `recommendation advances by raw page length even with duplicate and malformed rows`() = runBlocking {
        val repository = repository(
            "/v2/home/recommendations?limit=24&offset=24",
            """{"total":28,"items":[{"subjectId":32,"subjectName":"原名","desc2":"8.4 分"},
                {"subjectId":32,"subjectName":"重复"},null]}""",
        )
        val page = repository.recommendations(24)

        assertEquals(27, page.nextOffset)
        assertEquals("bangumi:32", page.items.single().mediaKey)
        assertEquals("原名", page.items.single().title)
        assertEquals("8.4 分", page.items.single().metadata)
        assertEquals("8.4", page.items.single().score)
    }

    @Test
    fun `ranking preserves rank and treats an empty page as terminal`() = runBlocking {
        val repository = repository(
            "/v2/trends/subjects?limit=24&offset=0",
            """{"total":1,"items":[{"trendingRank":1,"subject":{"id":9,"nameCn":"热门","score":"9.1"}}]}""",
        )
        val page = repository.ranking(0)

        assertEquals(1, page.items.single().rank)
        assertNull(page.nextOffset)
        val empty = repository("/v2/trends/subjects?limit=24&offset=24", """{"total":80,"items":[]}""")
        assertNull(empty.ranking(24).nextOffset)
    }

    @Test
    fun `airing keeps local dates and playable Bangumi subjects without inventing unknown times`() = runBlocking {
        val repository = repository(
            "/v1/schedule/airing?today=2026-11-23&timeZone=Asia%2FShanghai",
            """{"list":[{"date":"2026-11-24","list":[{"subject":{"subjectId":9,"name":"番剧"},
                "episode":{"episodeId":31,"type":0,"ep":"4","nameCn":"更新"},
                "airingTime":"2026-11-24T16:00:00Z","timeKnown":false}]},
                {"date":"2026-11-23","list":[]}]}""",
        )
        val days = repository.schedule("2026-11-23", "Asia/Shanghai")

        assertEquals(listOf("2026-11-23", "2026-11-24"), days.map { it.date })
        assertTrue(days.first().items.isEmpty())
        val episode = days.last().items.single()
        assertEquals("bangumi:9", episode.subject.mediaKey)
        assertEquals("4", episode.episodeNumber)
        assertNull(episode.airingTime)
    }

    @Test
    fun `ranking parses AniTag object genre, score, and mainEpisodeCount`() = runBlocking {
        val repository = repository(
            "/v2/trends/subjects?limit=24&offset=0",
            """{"total":1,"items":[{"trendingRank":1,"subject":{"id":400602,"nameCn":"葬送的芙莉莲","airDate":"2023-09-29","score":"9.4","mainEpisodeCount":28,"tags":[{"name":"2023年10月","count":900},{"name":"TV","count":800},{"name":"奇幻","count":750},{"name":"治愈","count":620}]}}]}""",
        )
        val item = repository.ranking(0).items.single()
        assertEquals("9.4", item.score)
        assertEquals("奇幻", item.genre)
        assertEquals(28, item.episodeCount)
    }

    @Test
    fun `bangumi client animeko title populates score, genres, director, typeName, and totalEpisodes`() = runBlocking {
        val client = BangumiClient(
            AnimeTransport { url, _, _ ->
                assertEquals("https://api.animeko.org/v2/subjects/400602", url)
                """{"id":400602,"type":"ANIME","name":"葬送のフリーレン","nameCn":"葬送的芙莉莲","summary":"简介","airDate":"2023-09-29","imageLarge":"https://img/cover.jpg","score":"9.4","metaTags":["TV","日本","奇幻","冒险"],"tags":[{"name":"治愈","count":500}],"infobox":{"template":"动画","fields":[{"key":"导演","values":[{"v":"斋藤圭一郎"}]}]},"episodes":[{"episodeId":1,"type":"MAIN","ep":"1","nameCn":"冒险的终点"}]}"""
            },
        )
        val detail = client.title(400602).detail
        assertEquals("番剧", detail.typeName)
        assertEquals("9.4", detail.score)
        assertEquals("斋藤圭一郎", detail.director)
        assertEquals(1, detail.totalEpisodes)
        assertTrue(detail.genres.containsAll(listOf("奇幻", "冒险", "治愈")))
    }

    @Test
    fun `missing feed schema is an error and a real empty feed is not`() = runBlocking {
        assertTrue(repository("/v1/trends", """{"trendingSubjects":[]}""").trending().isEmpty())
        assertTrue(runCatching { repository("/v1/trends", "{}").trending() }.isFailure)
    }

    private fun repository(path: String, response: String) = AnimeExploreRepository(
        AnimeTransport { url, body, headers ->
            assertEquals("https://api.animeko.org$path", url)
            assertNull(body)
            assertTrue(headers.getValue("User-Agent").startsWith("Aiyifan/"))
            response
        },
    )
}
