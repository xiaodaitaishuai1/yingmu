package com.aiyifan.app.core.data.anime

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimeSubscriptionTest {
    /**
     * 这个类只验证「配置解析与接收」，不触达网络与 WebView。
     * 因此用最小提供者集合：accept 的规则与生产实现一致（web 校验选择器、
     * json-api 只认 Xifan 且要求 apikey），但不构造需要 Context 的 WebAnimeSource。
     */
    private val providers = AnimeSourceProviders(
        listOf(
            object : AnimeSourceProvider {
                override val factoryId = "web-selector"
                override fun accept(id: String, config: AnimeSourceConfigDraft): Boolean {
                    WebAnimeRules.validate(config.search)
                    return true
                }
                override suspend fun search(config: AnimeSourceConfig, keyword: String) = emptyList<ProviderHit>()
                override suspend fun title(config: AnimeSourceConfig, id: String, hint: ProviderHit?) =
                    throw AnimeSourceUnavailable()
                override suspend fun stream(config: AnimeSourceConfig, episode: ProviderEpisode) = null
            },
            XifanAnimeSourceProvider(XifanSource(AnimeTransport { _, _, _ -> "" }, apiKey = { null })),
        ),
    )

    @Test
    fun `reading never fetches and invalid updates keep the saved subscription`() = runBlocking {
        var saved: String? = null
        var requests = 0
        val valid = """{"schemaVersion":2,"mediaSources":[{"id":"sample","factoryId":"web-selector","arguments":{"name":"Sample","searchConfig":{"searchUrl":"https://example.com/?q={keyword}","subjectFormatId":"a","selectorSubjectFormatA":{"selectLists":"a"},"channelFormatId":"no-channel","selectorChannelFormatNoChannel":{"selectEpisodes":"a"},"matchVideo":{"matchVideoUrl":"mp4"}}}}]}"""
        // 用真实的提供者集合，保证「哪些源被接受」与生产一致。
        fun open() = AnimeSubscription(
            AnimeTransport { _, _, _ -> if (++requests == 1) valid else "{}" },
            readCache = { saved },
            writeCache = { saved = it },
            providers = { providers },
        )
        val subscription = open()
        assertTrue(subscription.current().sources.isEmpty())
        assertEquals(0, requests)
        subscription.update()
        assertEquals(valid, saved)
        assertTrue(runCatching { subscription.update() }.isFailure)
        assertEquals(listOf("sample"), open().current().sources.map { it.id })
        assertEquals(2, requests)
    }

    @Test
    fun `an unknown factory is skipped instead of failing the whole subscription`() = runBlocking {
        // 上游新增一类源时，其 arguments 结构可能与已知类型完全不同。
        // 先解析再判断类型会让整份订阅失败，用户看到的是「片源全没了」。
        var saved: String? = null
        val mixed = """{"schemaVersion":2,"mediaSources":[
            {"id":"future","factoryId":"rss-feed","arguments":{"feed":"https://example.com/rss"}},
            {"id":"sample","factoryId":"web-selector","arguments":{"name":"Sample","searchConfig":{
              "searchUrl":"https://example.com/?q={keyword}","subjectFormatId":"a",
              "selectorSubjectFormatA":{"selectLists":"a"},"channelFormatId":"no-channel",
              "selectorChannelFormatNoChannel":{"selectEpisodes":"a"},"matchVideo":{"matchVideoUrl":"mp4"}}}}]}"""
        val subscription = AnimeSubscription(
            AnimeTransport { _, _, _ -> mixed },
            readCache = { saved },
            writeCache = { saved = it },
            providers = { providers },
        )
        val snapshot = subscription.update()
        assertEquals("未知类型应被跳过，已知类型仍要保留", listOf("sample"), snapshot.sources.map { it.id })
    }

    @Test
    fun `source identities distinguish equal entries and survive round trips`() {
        val id = "https://example.com/动画/8?q=a:b"
        val key = AnimeSourceKey("sample", id).encode()
        assertTrue(key.isAnimeKey())
        assertEquals(AnimeSourceKey("sample", id), AnimeSourceKey.parse(key))
        assertEquals(null, AnimeSourceKey.parse("bangumi:42"))
    }
}
