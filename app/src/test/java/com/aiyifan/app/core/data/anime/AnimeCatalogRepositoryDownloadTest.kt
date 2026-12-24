package com.aiyifan.app.core.data.anime

import com.aiyifan.app.core.data.CatalogRepository
import com.aiyifan.app.core.data.FakeCatalogRepository
import com.aiyifan.app.core.data.InMemoryFavoriteStore
import com.aiyifan.app.core.download.DownloadFailure
import com.aiyifan.app.core.download.DownloadPreparationException
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The download repository only sees [AnimeCatalogRepository]'s output. Both ways an anime stream
 * can be unusable must arrive with a cause, so the sheet can name "no source" or "not a file"
 * instead of the generic preparation failure.
 */
class AnimeCatalogRepositoryDownloadTest {
    @Test
    fun `missing stream is classified as no source`() = runBlocking {
        val failure = runCatching {
            repository(streamUrl = null).resolveDownload(detail(), episode())
        }.exceptionOrNull()

        assertEquals(DownloadFailure.NO_SOURCE, (failure as DownloadPreparationException).failure)
    }

    @Test
    fun `page url is rejected before download classification`() = runBlocking {
        // XifanSource only surfaces https media files, so a page URL never reaches the validator.
        val failure = runCatching {
            repository(streamUrl = "https://example.com/watch/page.html").resolveDownload(detail(), episode())
        }.exceptionOrNull()

        assertEquals(DownloadFailure.NO_SOURCE, (failure as DownloadPreparationException).failure)
    }

    @Test
    fun `download validator still rejects a stream the source filter would let through`() {
        // Defense in depth: if the source filter ever loosens, the downloader names the real cause.
        val failure = runCatching { requireDownloadableStream("https://user:pass@example.com/episode.m3u8") }
            .exceptionOrNull()

        assertTrue(failure is AnimeStreamNotDownloadable)
    }

    @Test
    fun `download validator allows whitelisted cleartext host and rejects arbitrary http streams`() {
        assertEquals(
            "http://www.hc34567.com/stream/12345",
            requireDownloadableStream("http://www.hc34567.com/stream/12345", "application/x-mpegURL"),
        )
        assertEquals(
            "https://cdn.example.com/stream/12345",
            requireDownloadableStream("https://cdn.example.com/stream/12345", "application/x-mpegURL"),
        )
        val arbitraryHttpFailure = runCatching {
            requireDownloadableStream("http://cdn.example.com/stream/12345", "application/x-mpegURL")
        }.exceptionOrNull()
        assertTrue(arbitraryHttpFailure is AnimeStreamNotDownloadable)
        val htmlFailure = runCatching {
            requireDownloadableStream("https://example.com/watch/123.html", null)
        }.exceptionOrNull()
        assertTrue(htmlFailure is AnimeStreamNotDownloadable)
    }

    @Test
    fun `direct media file passes through with its resolved url`() = runBlocking {
        val resolved = repository(streamUrl = "https://example.com/episode.m3u8?token=1")
            .resolveDownload(detail(), episode())

        assertEquals("https://example.com/episode.m3u8?token=1", resolved.mediaUrl)
    }

    @Test
    fun `non anime keys keep delegating to the remote catalog without reclassification`() = runBlocking {
        val remote = object : CatalogRepository by FakeCatalogRepository() {
            override suspend fun resolveDownload(detail: VideoDetail, episode: Episode): Episode = episode
        }
        val repository = AnimeCatalogRepository(remote, catalog("https://example.com/ignored.mp4"),
            InMemoryFavoriteStore(), enabled = true)
        val episode = Episode("ep-1", "第1集", 3, mediaUrl = "https://media.example/stale.mp4")

        val resolved = repository.resolveDownload(VideoDetail("media-1", "Sample", "", 1), episode)

        assertEquals(episode, resolved)
    }

    @Test
    fun `disabled anime source still reports a classified failure`() = runBlocking {
        val repository = AnimeCatalogRepository(object : CatalogRepository by FakeCatalogRepository() {
            override suspend fun resolveDownload(detail: VideoDetail, episode: Episode): Episode = episode
        }, catalog("https://example.com/e.mp4"), InMemoryFavoriteStore(), enabled = false)

        val failure = runCatching { repository.resolveDownload(detail(), episode()) }.exceptionOrNull()

        assertTrue(failure is DownloadPreparationException)
        assertEquals(DownloadFailure.NO_SOURCE, (failure as DownloadPreparationException).failure)
    }

    private fun repository(streamUrl: String?) = AnimeCatalogRepository(
        object : CatalogRepository by FakeCatalogRepository() {
            override suspend fun resolveDownload(detail: VideoDetail, episode: Episode): Episode = episode
        },
        catalog(streamUrl),
        InMemoryFavoriteStore(),
        enabled = true,
    )

    private fun catalog(streamUrl: String?): AnimeCatalog {
        val transport = AnimeTransport { url, _, _ ->
            when {
                url == "https://api.animeko.org/v2/subjects/14" -> throw AnimeHttpException(404)
                url.endsWith("/v0/subjects/14") ->
                    """{"id":14,"type":2,"name":"Test","name_cn":"测试","date":"2024-01-01"}"""
                url.contains("/v0/episodes?") ->
                    """{"total":1,"data":[{"id":81,"type":0,"sort":1,"ep":1,"name_cn":"正片"}]}"""
                url.contains("css1.json") ->
                    """{"mediaSources":[{"id":"xifan-dongman-next","factoryId":"json-api","arguments":{"searchConfig":{"headers":"apikey: test"}}}]}"""
                url.endsWith("/search_animes") -> """[{"id":23,"title":"测试","release_year":2024}]"""
                url.endsWith("/get_anime_detail") ->
                    """{"anime":{"id":23,"title":"测试","release_date":"2024-01-01"},
                        "sources":[{"name":"主线","episodes":[{"id":91,"kind":"main","episode_number":"1"}]}]}"""
                url.endsWith("/issue-web-playback") -> streamUrl
                    ?.let { """{"candidates":[{"source_name":"主线","url":"$it"}]}""" }
                    ?: """{"candidates":[]}"""
                else -> error("Unexpected endpoint: $url")
            }
        }
        return AnimeCatalog(BangumiClient(transport), XifanSource(transport, apiKey = { "test" }, requestIntervalMs = 0))
    }

    private suspend fun detail(): VideoDetail = catalog("https://example.com/e.m3u8").detail("bangumi:14")

    private suspend fun episode(): Episode = detail().episodes.single()
}
