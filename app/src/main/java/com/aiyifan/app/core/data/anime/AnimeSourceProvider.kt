package com.aiyifan.app.core.data.anime

/**
 * 一个「片源提供者」——按 `factoryId` 分派的实现。
 *
 * 此前 `AnimeSourceConfig.factory` 名义上是插件标识，实际只放行两个硬编码值
 * （`web-selector` 与 `json-api` + 特定 id），下游又用 5 处 `source.isWeb`
 * 二元分支来决定走哪条实现。加第三类源就要改这几处分支，而这正是
 * 「新增源约 500 行」的来源。
 *
 * 这里把「哪条实现」从 if/else 变成查表：新增一类源 = 新增一个提供者 +
 * 在 [AnimeSourceProviders] 注册，不需要触碰 `AnimeOnlineSources` 的分支。
 *
 * 注意：这里**不**抽象「配置怎么解析」。各类型的 searchConfig 结构本就不同
 * （web 是选择器规则，json-api 是 RPC 名与鉴权头），强行统一成一套 schema
 * 只会把复杂度从代码搬到配置里，且会破坏已有订阅文件。校验仍由各自提供者负责。
 */
internal interface AnimeSourceProvider {
    /** 与订阅配置里的 `factoryId` 对应。 */
    val factoryId: String

    /**
     * 校验并接管一条配置。
     * - 返回 false：这条配置不由本提供者处理（例如 `json-api` 只服务特定 id），
     *   解析方会跳过它。
     * - 抛异常：配置属于本提供者但内容非法，让整份订阅失败，
     *   而不是静默跳过——否则用户只会看到「源消失了」。
     */
    fun accept(id: String, config: AnimeSourceConfigDraft): Boolean

    suspend fun search(config: AnimeSourceConfig, keyword: String): List<ProviderHit>

    suspend fun title(config: AnimeSourceConfig, id: String, hint: ProviderHit?): ProviderTitle

    suspend fun stream(config: AnimeSourceConfig, episode: ProviderEpisode): AnimeStream?

    /**
     * 能否直接用 Bangumi 条目号批量匹配剧集（Xifan 支持的捷径）。
     * 走这条路径时不需要先搜索+逐条核对标题。
     */
    val supportsBangumiEpisodeMatching: Boolean get() = false

    /** 允许模糊标题匹配。网页源可退一步按相似标题匹配，JSON API 源不允许。 */
    val allowsFuzzyTitleMatch: Boolean get() = false

    /** 一次标题匹配最多用几个候选查询词；null 表示不限制。 */
    fun queryLimit(config: AnimeSourceConfig, defaultLimit: Int): Int = defaultLimit

    /** 订阅变化时丢弃本提供者的匹配缓存。无状态实现可保持默认空实现。 */
    fun invalidateCaches() = Unit

    /**
     * 直接用 Bangumi 条目批量匹配剧集。只有 [supportsBangumiEpisodeMatching] 为 true 的
     * 提供者需要实现；其余实现抛异常即表示「不该走到这里」。
     */
    suspend fun bangumiEpisodes(names: AnimeSubjectNames, number: String): List<ProviderEpisode> =
        throw AnimeSourceUnavailable()
}

/**
 * 解析阶段的中间结构：此时只知道 factoryId 与 arguments，尚未决定用哪个提供者。
 */
internal data class AnimeSourceConfigDraft(
    val id: String,
    val factoryId: String,
    val name: String,
    val search: org.json.JSONObject,
    val iconUrl: String?,
    val tier: Long,
    val channelTiers: Map<String, Long>,
)

/**
 * `factoryId` → 提供者。
 *
 * 注册是显式的、在构造时完成的：没有反射、没有服务发现。
 * 这样「支持哪些源类型」在代码里一眼可数，不会出现运行时才发现的隐式插件。
 */
internal class AnimeSourceProviders(private val providers: List<AnimeSourceProvider>) {
    private val byFactory = providers.associateBy { it.factoryId }

    /** 找不到对应提供者时返回 null——供「未知类型应当跳过」的解析路径使用。 */
    fun of(factoryId: String): AnimeSourceProvider? = byFactory[factoryId]

    /**
     * 取已解析配置对应的提供者。
     * 配置来自本进程解析过的快照，找不到说明代码与快照不一致（例如降级安装），
     * 这是配置缺失，不是「该跳过」。
     */
    fun require(factoryId: String): AnimeSourceProvider =
        of(factoryId) ?: throw AnimeConfigMissing()

    /** 返回第一个接受该 draft 的提供者；都不接受时返回 null（跳过这条源）。 */
    fun accepting(draft: AnimeSourceConfigDraft): AnimeSourceProvider? =
        byFactory[draft.factoryId]?.takeIf { it.accept(draft.id, draft) }

    /** 订阅变化后让所有提供者丢弃各自缓存。新增提供者时在此处一并处理。 */
    fun invalidateCaches() {
        providers.forEach { it.invalidateCaches() }
    }
}
