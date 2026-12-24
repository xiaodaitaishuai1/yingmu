package com.aiyifan.app.core.data.remote

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteCatalogRepositorySearchTest {

    @Test
    fun `search uses original app endpoint and parses its nested video list`() = runBlocking {
        val fetcher = object : HttpFetcher {
            override suspend fun get(url: String): HttpResponse = when (url) {
                CONFIG_URL -> HttpResponse(200, """{"api":"$BASE_URL"}""")
                else -> HttpResponse(404, "")
            }

            override suspend fun postForm(url: String, params: Map<String, String>): HttpResponse {
                assertEquals("$BASE_URL/api/List/GetTitleGetData", url)
                assertEquals(mapOf("SearchCriteria" to "真人快打2"), params)
                return HttpResponse(
                    200,
                    """
                        {
                          "ret": 200,
                          "data": {
                            "list": [
                              {
                                "mediaKey": "mortal-kombat-2",
                                "episodeKey": "episode-1",
                                "title": "真人快打2",
                                "coverImgUrl": "https://example.com/mk2.jpg",
                                "videoType": 0,
                                "mediaType": "电影",
                                "contentType": "动作",
                                "postTime": "2026-06-08T12:17:00Z"
                              }
                            ]
                          }
                        }
                    """.trimIndent(),
                )
            }
        }
        val repository = RemoteCatalogRepository(
            configResolver = RemoteConfigResolver(fetcher),
            fetcher = fetcher,
        )

        val results = repository.searchVideos("真人快打2")

        assertEquals(listOf("mortal-kombat-2"), results.map { it.mediaKey })
        assertEquals("电影", results.single().mediaType)
    }

    @Test
    fun `remote results are reused for two minutes per trimmed keyword`() = runBlocking {
        var now = 100L
        val requested = mutableListOf<String>()
        val repository = repository(clock = { now }) { query ->
            requested += query
            val mediaKey = "$query-${requested.size}"
            HttpResponse(200, """{"data":[{"mediaKey":"$mediaKey","title":"标题"}]}""")
        }

        assertEquals("迷城-1", repository.searchVideos(" 迷城 ").single().mediaKey)
        now += 119_999
        assertEquals("迷城-1", repository.searchVideos("迷城").single().mediaKey)
        assertEquals("电影-2", repository.searchVideos("电影").single().mediaKey)
        now++
        assertEquals("迷城-3", repository.searchVideos("迷城").single().mediaKey)
        assertEquals(listOf("迷城", "电影", "迷城"), requested)
    }

    @Test
    fun `search uses real cached home catalog when remote search returns business error`() = runBlocking {
        var attempts = 0
        val repository = repository(
            homeResponse = """
                {
                  "ret": 200,
                  "data": {
                    "list": [
                      {
                        "name": "首页",
                        "list": [
                          {
                            "mediaKey": "catalog-movie",
                            "title": "目录影片",
                            "coverImgUrl": "https://example.com/catalog.jpg",
                            "videoType": 1,
                            "mediaType": "电影",
                            "contentType": "剧情"
                          }
                        ]
                      }
                    ]
                  }
                }
            """.trimIndent(),
        ) {
            if (++attempts == 1) HttpResponse(200, """{"ret":202,"data":null}""")
            else HttpResponse(200, """{"data":[{"mediaKey":"remote-movie","title":"远程影片"}]}""")
        }

        repository.getHotVideos()
        val results = repository.searchVideos("电影")

        assertEquals(listOf("catalog-movie"), results.map { it.mediaKey })
        assertEquals("remote-movie", repository.searchVideos("电影").single().mediaKey)
        assertEquals("remote-movie", repository.searchVideos("电影").single().mediaKey)
        assertEquals(2, attempts)
    }

    @Test
    fun `search prefers remote results when remote search succeeds`() = runBlocking {
        val repository = repository(
            searchResponse = """
                {
                  "ret": 200,
                  "data": [
                    {
                      "mediaKey": "remote-movie",
                      "title": "远程命中",
                      "coverImgUrl": "https://example.com/remote.jpg",
                      "videoType": 1,
                      "mediaType": "电影",
                      "episodes": [
                        {"episodeKey": "episode-1", "episodeTitle": "01", "episodeId": 1},
                        {"episodeKey": "episode-2", "episodeTitle": "02", "episodeId": 2},
                        {"episodeKey": "episode-3", "episodeTitle": "03", "episodeId": 3},
                        {"episodeKey": "episode-4", "episodeTitle": "04", "episodeId": 4},
                        {"episodeKey": "episode-5", "episodeTitle": "05", "episodeId": 5},
                        {"episodeKey": "episode-6", "episodeTitle": "06", "episodeId": 6},
                        {"episodeKey": "episode-7", "episodeTitle": "07", "episodeId": 7}
                      ]
                    }
                  ]
                }
            """.trimIndent(),
        )

        val results = repository.searchVideos("远程")

        assertEquals(listOf("remote-movie"), results.map { it.mediaKey })
        assertEquals(
            listOf("01", "02", "03", "04", "05", "06"),
            results.single().episodePreviews.map { it.episodeTitle },
        )
    }

    @Test
    fun `search converts remote null text fields to missing metadata`() = runBlocking {
        val repository = repository(
            searchResponse =
                """
                {
                  "ret": 200,
                  "data": [
                    {
                      "mediaKey": "remote-null-metadata",
                      "title": "字段清理测试",
                      "coverImgUrl": "null",
                      "videoType": 1,
                      "contentType": " null ",
                      "mediaType": "电影",
                      "regional": "NULL",
                      "actor": "null",
                      "director": "  null  ",
                      "updateStatus": "null"
                    }
                  ]
                }
                """.trimIndent(),
        )

        val result = repository.searchVideos("字段")

        assertEquals("电影", result.single().mediaType)
        assertEquals("", result.single().coverUrl)
        assertNull(result.single().contentType)
        assertNull(result.single().area)
        assertNull(result.single().actor)
        assertNull(result.single().director)
        assertNull(result.single().updateStatus)
    }

    @Test
    fun `search reports failure when no real cached matches exist`() = runBlocking {
        val repository = repository(searchResponse = """{"ret":202,"data":null}""")

        assertTrue(runCatching { repository.searchVideos("迷城") }.isFailure)
    }

    private fun repository(
        searchResponse: String,
        homeResponse: String? = null,
    ): RemoteCatalogRepository = repository(homeResponse) { HttpResponse(200, searchResponse) }

    private fun repository(
        homeResponse: String? = null,
        clock: () -> Long = System::currentTimeMillis,
        search: suspend (String) -> HttpResponse,
    ): RemoteCatalogRepository {
        val fetcher = object : HttpFetcher {
            override suspend fun get(url: String): HttpResponse = when (url) {
                CONFIG_URL -> HttpResponse(200, """{"api":"$BASE_URL"}""")
                HOME_URL -> homeResponse?.let { HttpResponse(200, it) } ?: HttpResponse(404, "")
                else -> HttpResponse(404, "")
            }

            override suspend fun postForm(url: String, params: Map<String, String>): HttpResponse {
                assertEquals("$BASE_URL/api/List/GetTitleGetData", url)
                return search(params.getValue("SearchCriteria"))
            }
        }
        return RemoteCatalogRepository(
            configResolver = RemoteConfigResolver(fetcher),
            fetcher = fetcher,
            clock = clock,
        )
    }

    private companion object {
        const val CONFIG_URL = "https://dataexbbff.github.io/rawApp.json"
        const val BASE_URL = "https://api.tripdata.app"
        const val HOME_URL = "https://api.tripdata.app/api/List/Index"
    }
}
