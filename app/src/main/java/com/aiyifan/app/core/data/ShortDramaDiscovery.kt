package com.aiyifan.app.core.data

import android.content.Context
import androidx.core.content.edit
import com.aiyifan.app.core.model.VideoSummary

/** The short-drama channel shares playback types with films and series. Keep verified membership by media key. */
internal object ShortDramaDiscovery {
    private fun preferences(context: Context) =
        context.getSharedPreferences("short_drama_catalog", Context.MODE_PRIVATE)

    fun remember(context: Context, keys: List<String>) {
        val preferences = preferences(context)
        val missing = keys.filterNot(preferences::contains)
        if (missing.isEmpty()) return
        preferences.edit { missing.forEach { putBoolean(it, true) } }
    }

    fun contains(context: Context, key: String) = preferences(context).contains(key)

    fun matches(context: Context, summary: VideoSummary): Boolean =
        isShortDramaType(summary.mediaType) || isShortDramaType(summary.contentType) || contains(context, summary.mediaKey)

    fun isShortDramaType(type: String?): Boolean =
        type?.split('·', '/', ',', '，')?.any { it.trim() in dramaTypes } == true

    private val dramaTypes = setOf("短剧", "短劇", "微短剧", "微短劇")
}
