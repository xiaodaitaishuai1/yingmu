package com.aiyifan.app.core.data.anime

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * 条目级站点匹配与全集列表缓存（对齐 Animeko 的 SelectorMediaSourceEpisodeCacheRepository）。
 *
 * 按 `(mediaKey, siteId, allowFuzzy)` 缓存已匹配的源站条目及该条目的完整剧集列表：
 * - 同一番剧切集、短暂退出到主页后重进、打开换源面板或批量下载选集时，未过期条目直接复用，不再重复全网查源；
 * - 源站明确无匹配结果时同样在 TTL 内缓存空结果，避免切集反复请求无资源站点；
 * - 网络异常或限流抛错时不写入缓存，确保单站重试或下次重进会自动补查。
 */
internal class AnimeSubjectMatchCache(
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    internal data class Key(
        val mediaKey: String,
        val siteId: String,
        val allowFuzzy: Boolean,
    )

    internal data class MatchedSubject(
        val matchedTitle: String?,
        val exactMatch: Boolean,
        val episodes: List<ProviderEpisode>,
    )

    private data class CachedEntry(
        val value: MatchedSubject?,
        val expiresAtMs: Long,
    )

    private val lock = Any()
    private val entries = object : LinkedHashMap<Key, CachedEntry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, CachedEntry>?): Boolean =
            size > maxEntries
    }
    private val inFlight = HashMap<Key, CompletableDeferred<MatchedSubject?>>()

    suspend fun getOrPut(
        mediaKey: String,
        siteId: String,
        allowFuzzy: Boolean,
        loader: suspend () -> MatchedSubject?,
    ): MatchedSubject? {
        val key = Key(mediaKey, siteId, allowFuzzy)
        while (true) {
            currentCoroutineContext().ensureActive()
            var owner = false
            val deferred = synchronized(lock) {
                purgeExpiredLocked(clock())
                entries[key]?.let { return it.value }
                if (!allowFuzzy) {
                    val fuzzy = entries[key.copy(allowFuzzy = true)]?.value
                    if (fuzzy?.exactMatch == true) return fuzzy
                }
                inFlight.getOrPut(key) {
                    owner = true
                    CompletableDeferred()
                }
            }
            if (owner) return loadAndPublish(key, deferred, loader)
            try {
                return deferred.await()
            } catch (_: CancellationException) {
                // 查询发起方可能已离开页面，仍在等待的调用方重新竞争加载。
                currentCoroutineContext().ensureActive()
            }
        }
    }

    private suspend fun loadAndPublish(
        key: Key,
        deferred: CompletableDeferred<MatchedSubject?>,
        loader: suspend () -> MatchedSubject?,
    ): MatchedSubject? {
        val loaded = try {
            loader().also { currentCoroutineContext().ensureActive() }
        } catch (error: Throwable) {
            synchronized(lock) {
                if (inFlight[key] === deferred) inFlight.remove(key)
            }
            deferred.completeExceptionally(error)
            throw error
        }
        synchronized(lock) {
            if (inFlight[key] === deferred) {
                val entry = CachedEntry(loaded, clock() + ttlMs)
                entries[key] = entry
                if (!key.allowFuzzy && loaded?.exactMatch == true) {
                    entries[key.copy(allowFuzzy = true)] = entry
                }
                inFlight.remove(key)
            }
        }
        deferred.complete(loaded)
        return loaded
    }

    fun invalidate(mediaKey: String, siteId: String? = null) {
        fun matches(key: Key) = key.mediaKey == mediaKey && (siteId == null || key.siteId == siteId)
        synchronized(lock) {
            entries.keys.removeAll(::matches)
            inFlight.keys.removeAll(::matches)
        }
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
            inFlight.clear()
        }
    }

    private fun purgeExpiredLocked(now: Long) {
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            if (iterator.next().value.expiresAtMs <= now) {
                iterator.remove()
            }
        }
    }

    companion object {
        const val DEFAULT_TTL_MS = 30L * 60L * 1_000L
        private const val DEFAULT_MAX_ENTRIES = 256
    }
}
