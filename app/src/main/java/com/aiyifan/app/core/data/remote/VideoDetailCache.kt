package com.aiyifan.app.core.data.remote

import com.aiyifan.app.core.model.VideoDetail

internal class VideoDetailCache(private val clock: () -> Long) {
    private data class Entry(val detail: VideoDetail, val savedAt: Long)

    private val entries = object : LinkedHashMap<String, Entry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > 64
    }

    @Synchronized
    fun get(key: String): VideoDetail? {
        val entry = entries[key] ?: return null
        if (clock() - entry.savedAt in 0 until 15 * 60_000L) return entry.detail
        entries.remove(key)
        return null
    }

    @Synchronized
    fun put(detail: VideoDetail) {
        entries[detail.mediaKey] = Entry(detail, clock())
    }

    // 只有实际展示过的最新网络详情可以清除收藏更新提示，离线快照不能覆盖它。
    fun isCurrent(detail: VideoDetail): Boolean = get(detail.mediaKey) === detail
}
