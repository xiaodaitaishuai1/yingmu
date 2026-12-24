package com.aiyifan.app.core.data.remote

import com.aiyifan.app.core.model.Episode

/**
 * 播放地址的短期复用，只服务于「详情页预取 → 用户点集」这一小段时间。
 *
 * 这不是内容缓存，边界必须守住：
 * - `forceRefresh` 完全绕过，永不被命中（401/403/404/410 的强刷依赖它）。
 * - 只在内存里、只保留极短时间、条数有上限、不落盘。
 * - 过期后不返回旧值，宁可再请求一次。
 *
 * 上游地址带 `vendtime`（实测约 48 小时），60 秒的复用窗口远小于它，
 * 因此不会因为复用而拿到已失效的直链。
 */
internal class PlaybackUrlCache(
    private val clock: () -> Long,
    private val ttlMs: Long = 60_000L,
    private val maxEntries: Int = 8,
) {
    private data class Key(
        val mediaKey: String,
        val episodeKey: String,
        val uniqueId: Int,
        val resolution: String?,
    )

    private data class Entry(val episode: Episode, val savedAt: Long)

    private val entries = object : LinkedHashMap<Key, Entry>(maxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Entry>?): Boolean =
            size > maxEntries
    }

    fun get(detail: com.aiyifan.app.core.model.VideoDetail, episode: Episode): Episode? {
        val key = keyOf(detail, episode)
        synchronized(entries) {
            val entry = entries[key] ?: return null
            if (clock() - entry.savedAt !in 0 until ttlMs) {
                entries.remove(key)
                return null
            }
            // 命中的地址必须仍然可用，空地址不入缓存。
            return entry.episode.takeIf { !it.mediaUrl.isNullOrBlank() }
        }
    }

    fun put(detail: com.aiyifan.app.core.model.VideoDetail, requested: Episode, resolved: Episode) {
        if (resolved.mediaUrl.isNullOrBlank()) return
        synchronized(entries) { entries[keyOf(detail, requested)] = Entry(resolved, clock()) }
    }

    fun remove(detail: com.aiyifan.app.core.model.VideoDetail, episode: Episode) {
        synchronized(entries) { entries.remove(keyOf(detail, episode)) }
    }

    private fun keyOf(detail: com.aiyifan.app.core.model.VideoDetail, episode: Episode) = Key(
        mediaKey = detail.mediaKey,
        episodeKey = episode.episodeKey,
        uniqueId = episode.uniqueId,
        resolution = episode.resolution,
    )
}
