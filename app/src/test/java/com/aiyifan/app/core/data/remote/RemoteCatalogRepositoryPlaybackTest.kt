package com.aiyifan.app.core.data.remote

import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RemoteCatalogRepositoryPlaybackTest {

    @Test
    fun `playback source identifiers do not replace the catalog episode identity`() = runBlocking {
        val source = episode()
        val result = repository(PlaybackFetcher(
            """{"data":{"list":[{"episodeKey":"stream-key","episodeId":999,"resolution":"720P","mediaUrl":"https://example.com/stream.m3u8"}]}}""",
        )).resolvePlayback(detail(), source, forceRefresh = true)

        assertEquals(source.episodeKey, result.episodeKey)
        assertEquals(source.uniqueId, result.uniqueId)
        assertEquals("https://example.com/stream.m3u8", result.mediaUrl)
    }

    @Test
    fun `forced resolution requests and returns matching playback source`() = runBlocking {
        val fetcher = PlaybackFetcher(
            """{"data":{"list":[
                {"resolution":"720P","mediaUrl":"https://example.com/720.m3u8","opSecond":90,"epSecond":2640},
                {"resolution":"1080P","mediaUrl":"https://example.com/1080.m3u8","isDefault":true}
            ]}}""",
        )

        val result = repository(fetcher).resolvePlayback(
            detail(),
            episode(resolution = "720P"),
            forceRefresh = true,
        )

        assertEquals("720P", fetcher.requestedResolution)
        assertEquals("720P", result.resolution)
        assertEquals("https://example.com/720.m3u8", result.mediaUrl)
        assertEquals(90L, result.opSecond)
        assertEquals(2_640L, result.epSecond)
    }

    @Test
    fun `forced resolution does not fall back to stale direct url on request failure`() = runBlocking {
        val result = repository(PlaybackFetcher("{}", responseCode = 500)).resolvePlayback(
            detail(),
            episode(mediaUrl = "https://example.com/old.m3u8"),
            forceRefresh = true,
        )

        assertNull(result.mediaUrl)
    }

    @Test
    fun `forced refresh replaces the requested quality even when the response switches quality`() = runBlocking {
        val requested = episode(resolution = "1080P")
        val fetcher = PlaybackFetcher(playbackResponse("1080P", "old"))
        val repository = repository(fetcher)
        assertEquals("https://example.com/old.m3u8", repository.resolvePlayback(detail(), requested).mediaUrl)

        fetcher.playbackBody = playbackResponse("720P", "refreshed")
        val refreshed = repository.resolvePlayback(detail(), requested, forceRefresh = true)
        assertEquals("720P", refreshed.resolution)
        assertEquals("https://example.com/refreshed.m3u8", refreshed.mediaUrl)

        fetcher.responseCode = 500
        assertEquals(refreshed, repository.resolvePlayback(detail(), requested))
        assertNull(repository.resolvePlayback(detail(), requested, forceRefresh = true).mediaUrl)
        assertNull(repository.resolvePlayback(detail(), requested).mediaUrl)
    }

    @Test
    fun `forced refresh makes a fresh request after an older lookup finishes`() = runBlocking {
        val firstResponse = CompletableDeferred<HttpResponse>()
        var requests = 0
        val repository = repository(object : HttpFetcher {
            override suspend fun get(url: String): HttpResponse {
                if (url == CONFIG_URL) return HttpResponse(200, """{"api":"$BASE_URL"}""")
                return when (++requests) {
                    1 -> firstResponse.await()
                    2 -> HttpResponse(200, playbackResponse("720P", "fresh"))
                    else -> error("Expected only the initial lookup and forced refresh")
                }
            }
        })
        val requested = episode(resolution = "1080P")
        val initial = async(start = CoroutineStart.UNDISPATCHED) {
            repository.resolvePlayback(detail(), requested)
        }
        val refreshed = async(start = CoroutineStart.UNDISPATCHED) {
            repository.resolvePlayback(detail(), requested, forceRefresh = true)
        }
        assertEquals(1, requests)
        firstResponse.complete(HttpResponse(200, playbackResponse("1080P", "old")))

        assertEquals("https://example.com/old.m3u8", initial.await().mediaUrl)
        assertEquals("https://example.com/fresh.m3u8", refreshed.await().mediaUrl)
        assertEquals(refreshed.await(), repository.resolvePlayback(detail(), requested))
        assertEquals(2, requests)
    }

    @Test
    fun `playback response ignores intro and outro values that overflow milliseconds`() = runBlocking {
        val result = repository(
            PlaybackFetcher(
                """{"data":{"list":[{"resolution":"720P","mediaUrl":"https://example.com/720.m3u8","opSecond":9223372036854775807,"epSecond":9223372036854775807}]}}""",
            ),
        ).resolvePlayback(detail(), episode(), forceRefresh = true)

        assertNull(result.opSecond)
        assertNull(result.epSecond)
    }

    private fun repository(fetcher: HttpFetcher) = RemoteCatalogRepository(
        configResolver = RemoteConfigResolver(fetcher),
        fetcher = fetcher,
    )

    private fun detail() = VideoDetail(
        mediaKey = "media-1",
        title = "Sample",
        coverUrl = "",
        videoType = 1,
    )

    private fun episode(
        resolution: String = "720P",
        mediaUrl: String? = null,
    ) = Episode(
        episodeKey = "episode-1",
        episodeTitle = "1",
        uniqueId = 3,
        mediaUrl = mediaUrl,
        resolution = resolution,
    )

    private class PlaybackFetcher(
        var playbackBody: String,
        var responseCode: Int = 200,
    ) : HttpFetcher {
        var requestedResolution: String? = null
            private set

        override suspend fun get(url: String): HttpResponse = when {
            url == CONFIG_URL -> HttpResponse(200, """{"api":"$BASE_URL"}""")
            url.startsWith("$BASE_URL/api/Video/getPlayData") -> {
                requestedResolution = url.substringAfter("resolution=").substringBefore('&')
                HttpResponse(responseCode, playbackBody)
            }
            else -> HttpResponse(404, "missing")
        }
    }

    private companion object {
        const val CONFIG_URL = "https://dataexbbff.github.io/rawApp.json"
        const val BASE_URL = "https://catalog.example"

        fun playbackResponse(resolution: String, stream: String): String =
            """{"data":{"list":[{"resolution":"$resolution","mediaUrl":"https://example.com/$stream.m3u8"}]}}"""
    }
}
