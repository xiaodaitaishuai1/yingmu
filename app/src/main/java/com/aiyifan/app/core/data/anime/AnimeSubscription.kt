package com.aiyifan.app.core.data.anime

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException

internal const val XIFAN_SOURCE_ID = "xifan-dongman-next"
internal const val BANGUMI_SOURCE_ID = "bangumi"

internal data class AnimeSourceConfig(
    val id: String,
    val name: String,
    val factory: String,
    val search: JSONObject,
    val iconUrl: String? = null,
    val tier: Long = 2,
    val channelTiers: Map<String, Long> = emptyMap(),
) {
}

internal data class AnimeSourceSnapshot(val sources: List<AnimeSourceConfig>) {
    fun source(id: String) = sources.firstOrNull { it.id == id }
}

internal class AnimeSubscription(
    private val transport: AnimeTransport,
    private val readCache: () -> String?,
    private val writeCache: (String) -> Unit,
    private val providers: () -> AnimeSourceProviders,
) {
    private val lock = Mutex()
    private var snapshot: AnimeSourceSnapshot? = null

    suspend fun current(): AnimeSourceSnapshot = withContext(Dispatchers.IO) {
        lock.withLock {
            snapshot ?: runCatching { readCache()?.let(::parse) }.getOrNull()
                .orEmptySnapshot().also { snapshot = it }
        }
    }

    suspend fun update(): AnimeSourceSnapshot = withContext(Dispatchers.IO) {
        lock.withLock {
            val raw = transport.request(URL, null, emptyMap())
            val next = parse(raw)
            ensureActive()
            writeCache(raw)
            snapshot = next
            next
        }
    }

    private fun parse(raw: String): AnimeSourceSnapshot {
        val value = JSONObject(raw)
        require(value.optInt("schemaVersion") == 2) { "Unsupported anime subscription schema" }
        val entries = value.getJSONArray("mediaSources")
        val sources = (0 until entries.length()).mapNotNull { index ->
            val entry = entries.getJSONObject(index)
            val factory = entry.getString("factoryId")
            // 当前版本不认识的 factoryId 必须**先跳过**再解析：
            // 上游新增一类源时，其 arguments 结构可能与已知类型完全不同，
            // 先解析会抛异常，让整份订阅失败（用户看到的是「片源全没了」）。
            val provider = providers().of(factory) ?: return@mapNotNull null
            val id = entry.getString("id")
            require(id.matches(Regex("[a-zA-Z0-9_-]+")) && id != BANGUMI_SOURCE_ID)
            val args = entry.getJSONObject("arguments")
            val search = args.getJSONObject("searchConfig")
            val iconUrl = args.text("iconUrl")?.let { webUrl(it, null) }
            val channels = args.optJSONObject("channelTiers")
            val channelTiers = channels?.keys()?.asSequence()?.mapNotNull { channel ->
                channels.sourceTier(channel)?.let { channel to it }
            }?.toMap().orEmpty()
            // 由提供者决定是否接管这条配置；不接管则跳过，接管但非法则抛异常。
            val draft = AnimeSourceConfigDraft(
                id = id,
                factoryId = factory,
                name = args.getString("name").trim().also { require(it.isNotEmpty()) },
                search = search,
                iconUrl = iconUrl,
                tier = args.sourceTier("tier") ?: 2,
                channelTiers = channelTiers,
            )
            if (!provider.accept(draft.id, draft)) return@mapNotNull null
            AnimeSourceConfig(draft.id, draft.name, factory, search, iconUrl, draft.tier, channelTiers)
        }
        require(sources.isNotEmpty() && sources.distinctBy { it.id }.size == sources.size)
        return AnimeSourceSnapshot(sources)
    }

    private fun AnimeSourceSnapshot?.orEmptySnapshot() = this ?: AnimeSourceSnapshot(emptyList())

    companion object {
        const val URL = "https://sub.creamycake.org/v1/css1.json"
    }
}

private fun JSONObject.sourceTier(key: String): Long? =
    text(key)?.toLongOrNull()?.takeIf { it in 0..0xFFFFFFFFL }

internal fun JSONObject.xifanApiKey(): String? = text("headers")?.lineSequence()?.firstNotNullOfOrNull { line ->
    val parts = line.split(':', limit = 2)
    parts.getOrNull(1)?.trim()?.takeIf {
        parts[0].trim().equals("apikey", ignoreCase = true) && it.isNotBlank()
    }
}

internal class AnimeConfigMissing : IOException("Anime source configuration is unavailable")

internal data class AnimeSourceKey(val sourceId: String, val entryId: String) {
    fun encode() = "$PREFIX$sourceId:$entryId"

    companion object {
        const val PREFIX = "anime-source:"

        fun parse(key: String): AnimeSourceKey? {
            if (!key.startsWith(PREFIX)) return null
            val parts = key.removePrefix(PREFIX).split(':', limit = 2)
            if (parts.size != 2 || parts.any(String::isBlank)) return null
            return AnimeSourceKey(parts[0], parts[1])
        }
    }
}
