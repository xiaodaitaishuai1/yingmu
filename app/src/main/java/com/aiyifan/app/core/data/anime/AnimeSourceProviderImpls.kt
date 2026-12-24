package com.aiyifan.app.core.data.anime

/**
 * 网页选择器类源（配置里 `factoryId = "web-selector"`）。
 *
 * 行为与重构前完全一致，只是把「走 web 实现」这件事从调用方的
 * `if (source.isWeb)` 变成了类型分派。
 */
internal class WebSelectorAnimeSourceProvider(
    private val web: WebAnimeSource,
) : AnimeSourceProvider {
    override val factoryId = WEB_SELECTOR_FACTORY

    override fun accept(id: String, config: AnimeSourceConfigDraft): Boolean {
        // 校验失败会抛异常，让整份订阅失败——这是原有行为，不能静默跳过。
        WebAnimeRules.validate(config.search)
        return true
    }

    override suspend fun search(config: AnimeSourceConfig, keyword: String): List<ProviderHit> =
        web.search(config, keyword)

    override suspend fun title(config: AnimeSourceConfig, id: String, hint: ProviderHit?): ProviderTitle =
        web.title(config, id, hint)

    override suspend fun stream(config: AnimeSourceConfig, episode: ProviderEpisode): AnimeStream? =
        web.stream(config, episode)

    override val allowsFuzzyTitleMatch = true

    override fun queryLimit(config: AnimeSourceConfig, defaultLimit: Int): Int =
        config.search.optInt("searchUseSubjectNamesCount", defaultLimit)

    companion object {
        const val WEB_SELECTOR_FACTORY = "web-selector"
    }
}

/**
 * JSON API 类源。当前只有一个实现（Xifan），其 host / RPC 名 / 鉴权头都是写死的，
 * 由配置只提供 apikey。
 *
 * 这里**不**假装它支持任意 JSON API：`accept` 只认 [XIFAN_SOURCE_ID]。
 * 若将来要接第二个 JSON API，应新增一个提供者（各自定义请求形状），
 * 而不是给这个类加分支——抽象的收益在于「新增类型不改这里」。
 */
internal class XifanAnimeSourceProvider(
    private val xifan: XifanSource,
) : AnimeSourceProvider {
    override val factoryId = JSON_API_FACTORY

    override fun accept(id: String, config: AnimeSourceConfigDraft): Boolean {
        if (id != XIFAN_SOURCE_ID) return false
        require(config.search.xifanApiKey() != null) { "Missing Xifan API configuration" }
        return true
    }

    override suspend fun search(config: AnimeSourceConfig, keyword: String): List<ProviderHit> =
        xifan.titles(keyword)

    override suspend fun title(config: AnimeSourceConfig, id: String, hint: ProviderHit?): ProviderTitle =
        xifan.title(id.toIntOrNull() ?: throw AnimeSourceUnavailable())

    override suspend fun stream(config: AnimeSourceConfig, episode: ProviderEpisode): AnimeStream? =
        xifan.stream(episode)

    override val supportsBangumiEpisodeMatching = true

    override fun invalidateCaches() = xifan.invalidateMatches()

    override suspend fun bangumiEpisodes(names: AnimeSubjectNames, number: String): List<ProviderEpisode> =
        xifan.matchEpisodes(names, number)

    companion object {
        const val JSON_API_FACTORY = "json-api"
    }
}
