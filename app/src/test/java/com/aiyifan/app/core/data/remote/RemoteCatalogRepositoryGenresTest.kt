package com.aiyifan.app.core.data.remote

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** `cidMapper` 是上游的题材串，用全角中点分隔；其中「横屏 / 竖屏」不属于题材。 */
class RemoteCatalogRepositoryGenresTest {

    @Test
    fun `cidMapper splits into genre tags and drops the screen orientation`() = runBlocking {
        val detail = repository("剧情·悬疑·横屏").getVideoDetail("media-1")
        assertEquals(listOf("剧情", "悬疑"), detail.genres)
    }

    @Test
    fun `short drama genres survive with a single trailing orientation`() = runBlocking {
        val detail = repository("言情·都市·横屏").getVideoDetail("media-1")
        assertEquals(listOf("言情", "都市"), detail.genres)
    }

    @Test
    fun `missing mapper yields no genres instead of an empty label`() = runBlocking {
        val detail = repository(mapper = null).getVideoDetail("media-1")
        assertEquals(emptyList<String>(), detail.genres)
    }

    @Test
    fun `duplicate genres collapse to one tag`() = runBlocking {
        val detail = repository("剧情·剧情·惊悚").getVideoDetail("media-1")
        assertEquals(listOf("剧情", "惊悚"), detail.genres)
    }

    @Test
    fun `detail surfaces region language score and upstream total`() = runBlocking {
        val detail = repository("热血·冒险").getVideoDetail("media-1")
        assertEquals("大陆", detail.region)
        assertEquals("国语", detail.language)
        assertEquals("9.7", detail.score)
        assertEquals(24, detail.totalEpisodes)
    }

    @Test
    fun `blank score stays null so the fact row is skipped`() = runBlocking {
        val detail = repository("言情·都市", score = "").getVideoDetail("media-1")
        assertNull(detail.score)
    }

    private fun repository(mapper: String?, score: String = "9.7"): RemoteCatalogRepository {
        val fetcher = DetailFetcher(mapper, score)
        return RemoteCatalogRepository(
            configResolver = RemoteConfigResolver(fetcher),
            fetcher = fetcher,
        )
    }

    private class DetailFetcher(
        private val mapper: String?,
        private val score: String,
    ) : HttpFetcher {
        override suspend fun get(url: String): HttpResponse = when {
            url == CONFIG_URL -> HttpResponse(200, """{"api":"$BASE_URL"}""")
            url.startsWith("$BASE_URL/api/Video/VideoDetails") -> HttpResponse(200, payload())
            else -> HttpResponse(404, "missing")
        }

        private fun payload(): String = """
            {"data":{"detailInfo":{
              "mediaKey":"media-1","title":"Sample","coverImgUrl":"","videoType":1,
              "typeName":"动漫","regional":"大陆","lang":"国语","score":"$score",
              "serialCount":24,
              ${if (mapper == null) "" else "\"cidMapper\":\"$mapper\","}
              "episodes":[{"episodeKey":"episode-1","episodeTitle":"01","episodeId":1}]
            }}}
        """.trimIndent()
    }

    private companion object {
        const val CONFIG_URL = "https://dataexbbff.github.io/rawApp.json"
        const val BASE_URL = "https://catalog.example"
    }
}
