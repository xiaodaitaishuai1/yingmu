package com.aiyifan.app.core.data.anime

import android.app.Application
import android.content.Context
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class AnimeOnlineSourcesTest {
    private val first = Episode("first", "第1集", 1, null, sourceEpisodeNumber = "1")
    private val second = Episode("second", "第2集", 2, null, sourceEpisodeNumber = "2")
    private val detail = VideoDetail(
        "bangumi:1", "示例", "", 2, publishTime = "2026", episodes = listOf(first, second),
    )
    private var now = 0L
    private var episodeCount = 1
    private var titleRequests = 0

    private val provider = object : AnimeSourceProvider {
        override val factoryId = "test"
        override fun accept(id: String, config: AnimeSourceConfigDraft) = true
        override suspend fun search(config: AnimeSourceConfig, keyword: String) =
            listOf(ProviderHit("auto", detail.title, null, "2026"))

        override suspend fun title(config: AnimeSourceConfig, id: String, hint: ProviderHit?): ProviderTitle {
            titleRequests++
            val episodes = (1..episodeCount).map {
                ProviderEpisode("$id-$it", "第${it}集", it.toString(), "主线")
            }
            return ProviderTitle(ProviderHit(id, detail.title, null, "2026"), null, episodes)
        }

        override suspend fun stream(config: AnimeSourceConfig, episode: ProviderEpisode) = null
    }

    private fun sources(): AnimeOnlineSources {
        val providers = AnimeSourceProviders(listOf(provider))
        val subscription = AnimeSubscription(
            AnimeTransport { _, _, _ -> error("Unexpected network request") },
            { """{"schemaVersion":2,"mediaSources":[{"id":"site","factoryId":"test",
                "arguments":{"name":"示例站","searchConfig":{}}}]}""" },
            {},
            { providers },
        )
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("sources", Context.MODE_PRIVATE)
        return AnimeOnlineSources(subscription, { providers }, prefs) { now }
    }

    @Test
    fun `refreshes the same title and discovers new episodes after expiry`() = runBlocking {
        val sources = sources()
        assertEquals("auto-1", sources.lines(detail, first, null, "site").single().entryId)
        episodeCount = 2
        now = AnimeSubjectMatchCache.DEFAULT_TTL_MS - 1
        assertTrue(sources.lines(detail, second, null, "site").isEmpty())
        assertEquals(1, titleRequests)
        now++
        assertEquals("auto-2", sources.lines(detail, second, null, "site").single().entryId)
        assertEquals(2, titleRequests)
    }

    @Test
    fun `automatic downloads ignore manual offset on the same site and channel`() = runBlocking {
        val sources = sources()
        episodeCount = 2
        sources.saveBrowseMemory(detail.mediaKey, AnimeBrowseMemory(
            "site", "manual", detail.title, "主线", 0, 1, first.episodeKey, 0,
        ))
        assertEquals("manual-2", sources.replayBrowseMemory(detail, first)?.entryId)
        val mapping = sources.episodeLines(detail, null, "site", "主线")
        assertEquals("auto-1", mapping.getValue(first.episodeKey).entryId)
        assertEquals("auto-2", mapping.getValue(second.episodeKey).entryId)
        assertEquals("manual-2", sources.replayBrowseMemory(detail, first)?.entryId)
    }
}
