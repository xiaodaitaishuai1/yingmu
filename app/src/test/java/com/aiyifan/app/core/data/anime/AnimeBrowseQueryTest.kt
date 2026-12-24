package com.aiyifan.app.core.data.anime

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class AnimeBrowseQueryTest {
    @Test
    fun browseAnimekoDateSortAppliesTodayUpperBoundAndParsesFields() = runBlocking {
        var requestedPath = ""
        val page = browseAnimeko(
            query = AnimeBrowseQuery(sort = AnimeBrowseSort.DATE),
            page = 1,
            today = "2026-04-20",
        ) { path ->
            requestedPath = path
            JSONObject(
                """
                {
                  "items": [
                    {
                      "id": 400602,
                      "name": "葬送のフリーレン",
                      "nameCn": "葬送的芙莉莲",
                      "imageLarge": "https://static.myani.org/subjects/400602/cover/thumb",
                      "nsfw": false,
                      "airDate": "2023-09-29",
                      "score": "8.6",
                      "mainEpisodeCount": 28,
                      "tags": [{"name": "TV", "count": 500}, {"name": "奇幻", "count": 420}]
                    },
                    {
                      "id": 999999,
                      "name": "NSFW Entry",
                      "imageLarge": "https://static.myani.org/subjects/999999/cover/thumb",
                      "nsfw": true,
                      "airDate": "2026-01-01",
                      "score": "7.0"
                    }
                  ]
                }
                """.trimIndent(),
            )
        }

        assertTrue(requestedPath.contains("sortBy=airDateDesc"))
        assertTrue(requestedPath.contains("airDates=%3C%3D2026-04-20"))
        assertEquals(1, page.videos.size)
        val item = page.videos.first()
        assertEquals("bangumi:400602", item.mediaKey)
        assertEquals("葬送的芙莉莲", item.title)
        assertEquals("8.6", item.score)
        assertEquals("奇幻", item.contentType)
        assertEquals("共 28 集", item.updateStatus)
        assertEquals("2023", item.year)
        assertFalse(page.hasMore)
    }

    @Test
    fun browseAnimekoCombinesGenreSeasonAndScoreFilters() = runBlocking {
        var requestedPath = ""
        val page = browseAnimeko(
            query = AnimeBrowseQuery(
                year = 2024,
                season = 4,
                minimumScore = 8,
                sort = AnimeBrowseSort.SCORE,
                genre = "奇幻",
            ),
            page = 2,
            today = "2026-04-20",
        ) { path ->
            requestedPath = path
            JSONObject("""{"items":[]}""")
        }

        assertTrue(requestedPath.contains("offset=24"))
        assertTrue(requestedPath.contains("sortBy=ratingDesc"))
        assertTrue(requestedPath.contains("tags=%E5%A5%87%E5%B9%BB"))
        assertTrue(requestedPath.contains("airDates=%3E%3D2024-10-01%2C%3C2025-01-01"))
        assertTrue(requestedPath.contains("ratings=%3E%3D8"))
        assertTrue(requestedPath.contains("ranks=%3E%3D1"))
        assertTrue(page.videos.isEmpty())
    }

    @Test
    fun bangumiClientBrowsePrefersAnimekoAndFallsBackToBangumi() = runBlocking {
        val urls = mutableListOf<String>()
        val client = BangumiClient { url, _, _ ->
            urls += url
            if (url.startsWith("https://api.animeko.org")) {
                throw IOException("Animeko unavailable")
            }
            """
            {
              "total": 1,
              "data": [
                {
                  "id": 123,
                  "name": "Fallback",
                  "name_cn": "回退番剧",
                  "date": "2025-04-01",
                  "rating": {"score": 8.1},
                  "meta_tags": ["奇幻"],
                  "images": {"large": "https://lain.bgm.tv/pic/cover/l/123.jpg"}
                }
              ]
            }
            """.trimIndent()
        }

        val page = client.browse(AnimeBrowseQuery(sort = AnimeBrowseSort.RANK), page = 1)
        assertEquals(2, urls.size)
        assertTrue(urls[0].startsWith("https://api.animeko.org/v2/subjects/search?"))
        assertTrue(urls[1].startsWith("https://api.bgm.tv/v0/subjects?"))
        assertEquals(1, page.videos.size)
        assertEquals("回退番剧", page.videos.first().title)
        assertEquals("8.1", page.videos.first().score)
    }
}
