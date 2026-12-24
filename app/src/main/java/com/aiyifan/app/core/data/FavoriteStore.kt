package com.aiyifan.app.core.data

import com.aiyifan.app.core.model.FavoriteTracking
import com.aiyifan.app.core.model.FavoriteVideo
import com.aiyifan.app.core.model.VideoDetail
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

interface FavoriteStore {
    fun favorites(): List<FavoriteVideo>
    fun tracking(mediaKey: String): FavoriteTracking?
    fun generation(mediaKey: String): String?
    fun toggle(detail: VideoDetail, now: Long): Boolean
    fun pendingRemovals(): Map<String, Long> = emptyMap()
    fun acknowledgeRemovals(batch: Map<String, Long>) = Unit
    fun remove(mediaKey: String)
    fun removeAll(mediaKeys: Set<String>) = mediaKeys.forEach(::remove)
    fun update(detail: VideoDetail, now: Long, generation: String)
    fun applySyncedFavorites(expected: Map<String, FavoriteVideo>, updates: Map<String, FavoriteVideo?>) =
        check(updates.isEmpty()) { "Sync not supported" }
    fun markKnown(detail: VideoDetail)
}

class InMemoryFavoriteStore(
    payload: String? = null,
    private val journal: android.content.SharedPreferences? = null,
    private val persist: (String) -> Unit = {},
) : FavoriteStore {
    private data class Entry(
        val favorite: FavoriteVideo,
        val tracking: FavoriteTracking?,
        val generation: String,
    )

    private val entries = linkedMapOf<String, Entry>()

    private val removals = mutableMapOf<String, Long>()
    private var trackingRemovals = journal?.getBoolean("tv_tracking", false) ?: false

    init {
        if (trackingRemovals) journal?.all?.forEach { (key, value) ->
            if (key.startsWith("tv_removed:") && value is Long) removals[key.substringAfter(':')] = value
        }
        val array = runCatching { JSONArray(payload ?: "[]") }.getOrNull() ?: JSONArray()
        for (index in 0 until array.length()) {
            runCatching {
                val item = array.getJSONObject(index)
                val favorite = FavoriteVideo(
                    mediaKey = item.getString("mediaKey"),
                    title = item.getString("title"),
                    coverUrl = item.getString("coverUrl"),
                    videoType = item.getInt("videoType"),
                    createdAt = item.getLong("createdAt"),
                )
                require(favorite.mediaKey.isNotBlank() && favorite.createdAt >= 0)
                val snapshot = item.optJSONObject("tracking")?.let {
                    FavoriteTracking(
                        knownEpisodeKeys = it.getJSONArray("known").keys(),
                        latestEpisodeKeys = it.getJSONArray("latest").keys(),
                        latestEpisodeTitle = it.opt("latestTitle") as? String,
                        checkedAt = it.getLong("checkedAt"),
                    ).also { value -> require(value.checkedAt >= 0) }
                }
                entries[favorite.mediaKey] = Entry(favorite, snapshot, UUID.randomUUID().toString())
            }
        }
    }

    @Synchronized
    override fun favorites(): List<FavoriteVideo> =
        entries.values.map { it.favorite }.sortedByDescending { it.createdAt }

    @Synchronized
    override fun tracking(mediaKey: String): FavoriteTracking? = entries[mediaKey]?.tracking

    @Synchronized
    override fun generation(mediaKey: String): String? = entries[mediaKey]?.generation

    @Synchronized
    override fun toggle(detail: VideoDetail, now: Long): Boolean {
        require(detail.mediaKey.isNotBlank())
        if (entries.containsKey(detail.mediaKey)) {
            removeKeys(setOf(detail.mediaKey), now)
            return false
        }
        val keys = detail.keys()
        entries[detail.mediaKey] = Entry(
            favorite = FavoriteVideo(detail.mediaKey, detail.title, detail.coverUrl, detail.videoType, now),
            tracking = FavoriteTracking(keys, keys, detail.episodes.lastOrNull()?.episodeTitle, now),
            generation = UUID.randomUUID().toString(),
        )
        save(added = setOf(detail.mediaKey))
        return true
    }

    @Synchronized
    override fun remove(mediaKey: String) = removeKeys(setOf(mediaKey), System.currentTimeMillis())

    @Synchronized
    override fun removeAll(mediaKeys: Set<String>) = removeKeys(mediaKeys, System.currentTimeMillis())

    private fun removeKeys(keys: Set<String>, now: Long) {
        val removed = keys.filter { key ->
            val item = entries.remove(key) ?: return@filter false
            if (trackingRemovals && item.favorite.videoType != 3) removals[key] = now
            true
        }
        if (removed.isNotEmpty()) save(removed = removed)
    }

    @Synchronized
    override fun pendingRemovals(): Map<String, Long> {
        if (!trackingRemovals) {
            trackingRemovals = true
            journal?.edit()?.putBoolean("tv_tracking", true)?.apply()
        }
        return removals.toMap()
    }

    @Synchronized
    override fun acknowledgeRemovals(batch: Map<String, Long>) {
        if (batch.isEmpty()) return
        val editor = journal?.edit()
        for ((key, time) in batch) if (removals[key] == time) {
            removals.remove(key)
            editor?.remove("tv_removed:$key")
        }
        editor?.apply()
    }

    @Synchronized
    override fun update(detail: VideoDetail, now: Long, generation: String) {
        val entry = entries[detail.mediaKey] ?: return
        if (entry.generation != generation) return
        val keys = detail.keys()
        entries[detail.mediaKey] = entry.copy(
            tracking = FavoriteTracking(
                knownEpisodeKeys = entry.tracking?.knownEpisodeKeys ?: keys,
                latestEpisodeKeys = keys,
                latestEpisodeTitle = detail.episodes.lastOrNull()?.episodeTitle,
                checkedAt = now,
            ),
        )
        save()
    }

    @Synchronized
    override fun markKnown(detail: VideoDetail) {
        val entry = entries[detail.mediaKey] ?: return
        val snapshot = entry.tracking ?: return
        val keys = detail.keys()
        if (snapshot.knownEpisodeKeys.containsAll(keys)) return
        entries[detail.mediaKey] = entry.copy(
            tracking = snapshot.copy(knownEpisodeKeys = snapshot.knownEpisodeKeys + keys),
        )
        save()
    }

    @Synchronized
    override fun applySyncedFavorites(expected: Map<String, FavoriteVideo>, updates: Map<String, FavoriteVideo?>) {
        // Retry the exchange if a local tap raced the incoming batch.
        check(updates.keys.all { entries[it]?.favorite == expected[it] })
        updates.forEach { (key, value) ->
            if (value == null) entries.remove(key)
            else entries[key] = Entry(value, entries[key]?.tracking, UUID.randomUUID().toString())
        }
        if (updates.isNotEmpty()) save(added = updates.keys)
    }

    private fun save(added: Set<String> = emptySet(), removed: List<String> = emptyList()) {
        val array = JSONArray()
        entries.values.forEach { entry ->
            val item = JSONObject()
                .put("mediaKey", entry.favorite.mediaKey)
                .put("title", entry.favorite.title)
                .put("coverUrl", entry.favorite.coverUrl)
                .put("videoType", entry.favorite.videoType)
                .put("createdAt", entry.favorite.createdAt)
            entry.tracking?.let {
                item.put(
                    "tracking",
                    JSONObject()
                        .put("known", JSONArray(it.knownEpisodeKeys.toList()))
                        .put("latest", JSONArray(it.latestEpisodeKeys.toList()))
                        .put("latestTitle", it.latestEpisodeTitle)
                        .put("checkedAt", it.checkedAt),
                )
            }
            array.put(item)
        }
        added.forEach(removals::remove)
        if (journal == null) persist(array.toString())
        else journal.edit().apply {
            putString("favorites", array.toString())
            for (key in added) remove("tv_removed:$key")
            for (key in removed) removals[key]?.let { putLong("tv_removed:$key", it) }
        }.apply()
    }

    private fun VideoDetail.keys(): Set<String> =
        episodes.map { it.episodeKey }.filter { it.isNotBlank() }.toSet()

    private fun JSONArray.keys(): Set<String> =
        (0 until length()).map { getString(it) }.filter { it.isNotBlank() }.toSet()
}
