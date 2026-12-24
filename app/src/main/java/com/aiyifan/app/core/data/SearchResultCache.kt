package com.aiyifan.app.core.data

import com.aiyifan.app.core.model.VideoSummary
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class SearchResultCache(private val clock: () -> Long = System::currentTimeMillis) {
    private data class Entry(val results: List<VideoSummary>, val savedAt: Long)

    private val entries = LinkedHashMap<String, Entry>(MAX_ENTRIES, 0.75f, true)

    suspend fun get(query: String, load: suspend () -> List<VideoSummary>): List<VideoSummary> {
        val context = currentCoroutineContext()
        context.ensureActive()
        synchronized(entries) { freshResults(query, clock()) }?.let { return it }

        val results = load()
        return synchronized(entries) {
            context.ensureActive()
            val now = clock()
            freshResults(query, now)?.let { return@synchronized it }
            entries[query] = Entry(results, now)
            if (entries.size > MAX_ENTRIES) entries.remove(entries.keys.first())
            results
        }
    }

    private fun freshResults(query: String, now: Long): List<VideoSummary>? =
        entries[query]?.takeIf { now - it.savedAt in 0 until TTL_MS }?.results

    private companion object {
        const val MAX_ENTRIES = 32
        const val TTL_MS = 120_000L
    }
}
