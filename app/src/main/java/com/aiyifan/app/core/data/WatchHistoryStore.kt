package com.aiyifan.app.core.data

import com.aiyifan.app.core.data.anime.isAnimeKey
import com.aiyifan.app.core.model.WatchHistory

enum class HistoryKind {
    ALL, ANIME, NON_ANIME;

    internal fun accepts(key: String) = when (this) {
        ALL -> true
        ANIME -> key.isAnimeKey()
        NON_ANIME -> !key.isAnimeKey()
    }
}

internal fun List<WatchHistory>.recent(
    limit: Int,
    kind: HistoryKind,
    hiddenAt: Map<String, Long>,
): List<WatchHistory> = asSequence()
    .filter { kind.accepts(it.mediaKey) && it.updatedAt > (hiddenAt[it.mediaKey] ?: -1L) }
    .take(limit)
    .toList()

interface WatchHistoryStore {
    fun save(history: WatchHistory)
    fun getHistory(): List<WatchHistory>
    fun historyCount(kind: HistoryKind = HistoryKind.ALL): Int =
        getHistory().count { kind.accepts(it.mediaKey) }

    fun recentHistory(
        limit: Int,
        kind: HistoryKind = HistoryKind.ALL,
        hiddenAt: Map<String, Long> = emptyMap(),
    ): List<WatchHistory> = getHistory().recent(limit, kind, hiddenAt)

    fun latestHistory(mediaKeys: Set<String>): Map<String, WatchHistory> =
        getHistory().filter { it.mediaKey in mediaKeys }.associateBy { it.mediaKey }

    fun episodeHistories(mediaKey: String): List<WatchHistory> = getHistory().filter { it.mediaKey == mediaKey }

    fun episodeHistories(mediaKeys: Set<String>): List<WatchHistory> = mediaKeys.flatMap(::episodeHistories)

    fun getEpisodeHistory(mediaKey: String, episodeKey: String): WatchHistory?
    fun remove(mediaKeys: Set<String>)
    fun clear()
}

class InMemoryWatchHistoryStore : WatchHistoryStore {
    private val records = linkedMapOf<String, WatchHistory>()

    @Synchronized
    override fun save(history: WatchHistory) {
        if (!history.isValid()) return
        val previous = records[recordKey(history.mediaKey, history.episodeKey)]
        if (previous == null || history.updatedAt >= previous.updatedAt) {
            records[recordKey(history.mediaKey, history.episodeKey)] = history
        }
    }

    @Synchronized
    override fun getHistory(): List<WatchHistory> = records.values
        .groupBy { it.mediaKey }
        .values
        .mapNotNull { records -> records.maxByOrNull { it.updatedAt } }
        .sortedByDescending { it.updatedAt }

    @Synchronized
    override fun episodeHistories(mediaKey: String): List<WatchHistory> = records.values.filter { it.mediaKey == mediaKey }

    @Synchronized
    override fun episodeHistories(mediaKeys: Set<String>): List<WatchHistory> =
        if (mediaKeys.isEmpty()) emptyList() else records.values.filter { it.mediaKey in mediaKeys }

    @Synchronized
    override fun getEpisodeHistory(mediaKey: String, episodeKey: String): WatchHistory? =
        records[recordKey(mediaKey, episodeKey)]

    @Synchronized
    override fun remove(mediaKeys: Set<String>) {
        records.entries.removeIf { it.value.mediaKey in mediaKeys }
    }

    @Synchronized
    override fun clear() {
        records.clear()
    }
}

internal fun recordKey(mediaKey: String, episodeKey: String): String = "$mediaKey\u0000$episodeKey"

internal fun WatchHistory.isValid(): Boolean =
    mediaKey.isNotBlank() && episodeKey.isNotBlank() &&
        progressMs >= 0 && durationMs >= 0 && updatedAt >= 0
