package com.aiyifan.app.feature.search

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray

internal class SearchHistory(context: Context, anime: Boolean, shortDrama: Boolean = false) {
    private val preferences = context.getSharedPreferences(
        when {
            anime -> "anime_search_history"
            shortDrama -> "short_drama_search_history"
            else -> "search_history"
        },
        Context.MODE_PRIVATE,
    )

    fun read(): List<String> {
        val stored = preferences.getString(HISTORY_KEY, null)
        if (stored != null) {
            return runCatching {
                val values = JSONArray(stored)
                List(values.length()) { index -> values.optString(index).trim() }.filter { it.isNotBlank() }
            }.getOrDefault(emptyList())
        }
        val legacy = preferences.getStringSet(LEGACY_HISTORY_KEY, emptySet()).orEmpty().toList()
        if (legacy.isNotEmpty()) write(legacy)
        return legacy
    }

    fun save(keyword: String) {
        write((listOf(keyword) + read().filterNot { it.equals(keyword, ignoreCase = true) }).take(HISTORY_LIMIT))
    }

    fun clear() {
        preferences.edit { remove(HISTORY_KEY).remove(LEGACY_HISTORY_KEY) }
    }

    private fun write(keywords: List<String>) {
        preferences.edit { putString(HISTORY_KEY, JSONArray(keywords).toString()).remove(LEGACY_HISTORY_KEY) }
    }

    private companion object {
        const val HISTORY_KEY = "history_ordered"
        const val LEGACY_HISTORY_KEY = "keywords"
        const val HISTORY_LIMIT = 20
    }
}
