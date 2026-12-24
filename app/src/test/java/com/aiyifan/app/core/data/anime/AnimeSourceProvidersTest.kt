package com.aiyifan.app.core.data.anime

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 插件化的验收标准：新增一类源只需「实现一个提供者 + 注册」，
 * 不需要修改 AnimeOnlineSources 里的任何分支。
 *
 * 这里用一个虚构的第三类源来证明这一点——如果它必须改调用方才能工作，
 * 这次重构就没有达到目的。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AnimeSourceProvidersTest {

    private fun webConfig(id: String = "site") = AnimeSourceConfig(
        id = id, name = "站点", factory = WebSelectorAnimeSourceProvider.WEB_SELECTOR_FACTORY,
        search = JSONObject(
            """{"searchUrl":"https://example.com/?q={keyword}","subjectFormatId":"a",
               "selectorSubjectFormatA":{"selectLists":"a"},"channelFormatId":"no-channel",
               "selectorChannelFormatNoChannel":{"selectEpisodes":"a"},"matchVideo":{"matchVideoUrl":"mp4"}}""",
        ),
    )

    private fun xifanConfig() = AnimeSourceConfig(
        id = XIFAN_SOURCE_ID, name = "Xifan", factory = XifanAnimeSourceProvider.JSON_API_FACTORY,
        search = JSONObject("""{"headers":"apikey: secret"}"""),
    )

    @Test
    fun `factory id selects the provider without any isWeb branch`() {
        val web = RecordingProvider("web-selector")
        val json = RecordingProvider("json-api")
        val providers = AnimeSourceProviders(listOf(web, json))

        assertTrue(providers.of("web-selector") === web)
        assertTrue(providers.of("json-api") === json)
    }

    @Test
    fun `a third source type needs only a new provider and registration`() = runBlocking {
        val calls = mutableListOf<String>()
        val thirdParty = object : AnimeSourceProvider {
            override val factoryId = "rss-feed"
            override fun accept(id: String, config: AnimeSourceConfigDraft) = id.startsWith("rss-")
            override suspend fun search(config: AnimeSourceConfig, keyword: String): List<ProviderHit> {
                calls += "search:$keyword"
                return listOf(ProviderHit("1", "命中", null, "2026"))
            }
            override suspend fun title(config: AnimeSourceConfig, id: String, hint: ProviderHit?) =
                ProviderTitle(ProviderHit(id, "标题", null, "2026"), null, emptyList())
            override suspend fun stream(config: AnimeSourceConfig, episode: ProviderEpisode) = null
        }
        val providers = AnimeSourceProviders(listOf(thirdParty))

        // 调用方只按 factoryId 取提供者，不认识任何具体类型。
        val config = AnimeSourceConfig(
            id = "rss-1", name = "RSS", factory = "rss-feed", search = JSONObject(),
        )
        val hits = providers.require(config.factory).search(config, "关键词")
        assertEquals(listOf("search:关键词"), calls)
        assertEquals("命中", hits.single().name)
    }

    @Test
    fun `unknown factory is skipped by the parser and rejected by playback paths`() {
        val providers = AnimeSourceProviders(listOf(RecordingProvider("web-selector")))
        // 解析订阅时：未知类型应被跳过，而不是让整份订阅失败。
        assertNull(providers.of("nope"))
        // 播放路径拿到未知类型：说明代码与已存配置不一致，必须明确失败。
        val failure = runCatching { providers.require("nope") }.exceptionOrNull()
        assertTrue(failure is AnimeConfigMissing)
    }

    @Test
    fun `accept can reject a config so the parser skips it`() {
        val providers = AnimeSourceProviders(listOf(RecordingProvider("rss-feed") { it.startsWith("rss-") }))
        val accepted = AnimeSourceConfigDraft(
            id = "rss-1", factoryId = "rss-feed", name = "RSS", search = JSONObject(),
            iconUrl = null, tier = 2, channelTiers = emptyMap(),
        )
        val rejected = accepted.copy(id = "other")
        assertTrue(providers.accepting(accepted) != null)
        assertNull("不接受的配置应被跳过，而不是报错", providers.accepting(rejected))
    }

    @Test
    fun `xifan provider only accepts its own id`() {
        val provider = XifanAnimeSourceProvider(XifanSource(AnimeTransport { _, _, _ -> "" }, apiKey = { null }))
        fun draft(id: String, search: String) = AnimeSourceConfigDraft(
            id = id, factoryId = XifanAnimeSourceProvider.JSON_API_FACTORY, name = "X",
            search = JSONObject(search), iconUrl = null, tier = 2, channelTiers = emptyMap(),
        )
        assertTrue(provider.accept(XIFAN_SOURCE_ID, draft(XIFAN_SOURCE_ID, """{"headers":"apikey: k"}""")))
        assertTrue(
            "json-api 目前只服务 Xifan，别的 id 必须返回 false（被跳过），不能被误当成 Xifan 解析",
            !provider.accept("another-json-api", draft("another-json-api", """{"headers":"apikey: k"}""")),
        )
    }

    @Test
    fun `web provider rejects an invalid selector config loudly`() {
        val provider = WebSelectorAnimeSourceProvider(
            WebAnimeSource(WebAnimeStreamExtractor(org.robolectric.RuntimeEnvironment.getApplication())),
        )
        val draft = AnimeSourceConfigDraft(
            id = "site", factoryId = WebSelectorAnimeSourceProvider.WEB_SELECTOR_FACTORY, name = "s",
            search = JSONObject("{}"), iconUrl = null, tier = 2, channelTiers = emptyMap(),
        )
        assertTrue("非法选择器必须抛异常让整份订阅失败，不能静默跳过", runCatching { provider.accept("site", draft) }.isFailure)
    }

    @Test
    fun `capabilities differ per provider instead of a shared isWeb flag`() {
        val xifan = XifanAnimeSourceProvider(XifanSource(AnimeTransport { _, _, _ -> "" }, apiKey = { null }))
        assertTrue("JSON API 源支持 Bangumi 条目直配", xifan.supportsBangumiEpisodeMatching)
        assertTrue("JSON API 源不允许模糊匹配", !xifan.allowsFuzzyTitleMatch)
        assertEquals(
            "JSON API 源的查询数不受配置限制",
            xifan.queryLimit(xifanConfig(), 5),
            5,
        )
    }

    private class RecordingProvider(
        override val factoryId: String,
        private val predicate: (String) -> Boolean = { true },
    ) : AnimeSourceProvider {
        override fun accept(id: String, config: AnimeSourceConfigDraft) = predicate(id)
        override suspend fun search(config: AnimeSourceConfig, keyword: String) = emptyList<ProviderHit>()
        override suspend fun title(config: AnimeSourceConfig, id: String, hint: ProviderHit?) =
            throw AnimeSourceUnavailable()
        override suspend fun stream(config: AnimeSourceConfig, episode: ProviderEpisode) = null
    }
}
