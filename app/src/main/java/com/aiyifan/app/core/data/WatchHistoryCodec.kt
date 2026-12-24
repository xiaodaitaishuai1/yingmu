package com.aiyifan.app.core.data

import com.aiyifan.app.core.model.WatchHistory
import org.json.JSONArray
import org.json.JSONObject

internal object WatchHistoryCodec {
    fun encode(records: List<WatchHistory>): String {
        val items = JSONArray()
        records.filter { it.isValid() }.forEach { record ->
            items.put(encodeRecord(record))
        }
        return items.toString()
    }

    internal fun encodeRecord(record: WatchHistory) = JSONObject()
        .put("mediaKey", record.mediaKey)
        .put("episodeKey", record.episodeKey)
        .put("title", record.title)
        .put("coverUrl", record.coverUrl)
        .put("videoType", record.videoType)
        .put("progressMs", record.progressMs)
        .put("durationMs", record.durationMs)
        .put("episodeTitle", record.episodeTitle)
        .put("updatedAt", record.updatedAt)

    fun decode(payload: String?): List<WatchHistory> {
        return InMemoryWatchHistoryStore().also { store ->
            decodeAll(payload).forEach(store::save)
        }.getHistory()
    }

    internal fun decodeAll(payload: String?): List<WatchHistory> {
        if (payload.isNullOrBlank()) return emptyList()
        val items = runCatching { JSONArray(payload) }.getOrNull() ?: return emptyList()
        val records = mutableListOf<WatchHistory>()
        for (index in 0 until items.length()) {
            val item = items.optJSONObject(index) ?: continue
            val record = decodeRecord(item) ?: continue
            records += record
        }
        return records
    }

    internal fun decodeRecord(item: JSONObject): WatchHistory? {
        val videoType = item.longValue("videoType") ?: return null
        if (videoType !in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) return null
        return WatchHistory(
            mediaKey = item.opt("mediaKey") as? String ?: return null,
            episodeKey = item.opt("episodeKey") as? String ?: return null,
            title = item.opt("title") as? String ?: return null,
            coverUrl = item.opt("coverUrl") as? String ?: return null,
            videoType = videoType.toInt(),
            progressMs = item.longValue("progressMs") ?: return null,
            durationMs = item.longValue("durationMs") ?: return null,
            updatedAt = item.longValue("updatedAt") ?: return null,
            episodeTitle = item.opt("episodeTitle") as? String,
        ).takeIf { it.isValid() }
    }

    private fun JSONObject.longValue(key: String): Long? = when (val value = opt(key)) {
        is Int -> value.toLong()
        is Long -> value
        else -> null
    }
}
