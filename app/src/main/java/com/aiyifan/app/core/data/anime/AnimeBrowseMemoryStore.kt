package com.aiyifan.app.core.data.anime

import android.content.SharedPreferences
import androidx.core.content.edit
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import java.math.BigDecimal
import org.json.JSONObject

/**
 * 手动查找的浏览记忆与位置换算（对齐 Animeko 的 ManualBrowseMemoryRepository 与 BrowseEpisodeIndex）。
 *
 * 用户在「手动查找」开启「记住选择」点选某条线路的第 `k` 项作为当前番剧第 `p` 集播放时，
 * 后续切到第 `t` 集按位置偏移 `k + (t - p)` 在同一源站条目与线路中取对应剧集，不依赖源站混乱的集号文本。
 * 用户在自动匹配页手动切换其他线路或点击自动重选时清除该番剧的浏览记忆。
 */
internal class AnimeBrowseMemoryStore(
    private val preferences: SharedPreferences,
) {
    fun get(mediaKey: String): AnimeBrowseMemory? = synchronized(preferences) {
        val raw = preferences.getString(memoryKey(mediaKey), null) ?: return null
        runCatching {
            val json = JSONObject(raw)
            val siteId = json.getString("siteId")
            val entryId = json.getString("entryId")
            require(siteId.isNotBlank() && entryId.isNotBlank())
            AnimeBrowseMemory(
                siteId = siteId,
                entryId = entryId,
                entryTitle = json.optString("entryTitle", ""),
                channel = json.optString("channel", "").takeIf { !json.isNull("channel") && it.isNotEmpty() },
                channelIndex = json.optInt("channelIndex", 0),
                episodeIndex = json.getInt("episodeIndex"),
                anchorEpisodeKey = json.getString("anchorEpisodeKey"),
                anchorOrderIndex = json.getInt("anchorOrderIndex"),
            )
        }.getOrNull()
    }

    fun save(mediaKey: String, memory: AnimeBrowseMemory) {
        val payload = JSONObject().apply {
            put("siteId", memory.siteId)
            put("entryId", memory.entryId)
            put("entryTitle", memory.entryTitle)
            put("channel", memory.channel ?: JSONObject.NULL)
            put("channelIndex", memory.channelIndex)
            put("episodeIndex", memory.episodeIndex)
            put("anchorEpisodeKey", memory.anchorEpisodeKey)
            put("anchorOrderIndex", memory.anchorOrderIndex)
        }.toString()
        synchronized(preferences) {
            preferences.edit { putString(memoryKey(mediaKey), payload) }
        }
    }

    fun remove(mediaKey: String) {
        synchronized(preferences) {
            preferences.edit { remove(memoryKey(mediaKey)) }
        }
    }

    fun clearAll() {
        synchronized(preferences) {
            preferences.edit {
                preferences.all.keys.filter { it.startsWith(MEMORY_PREFIX) }.forEach(this::remove)
            }
        }
    }

    fun rememberSelectionEnabled(): Boolean = synchronized(preferences) {
        preferences.getBoolean(KEY_REMEMBER_SELECTION, true)
    }

    fun setRememberSelectionEnabled(enabled: Boolean) {
        synchronized(preferences) {
            preferences.edit { putBoolean(KEY_REMEMBER_SELECTION, enabled) }
        }
    }

    private fun memoryKey(mediaKey: String): String = "$MEMORY_PREFIX$mediaKey"

    companion object {
        private const val MEMORY_PREFIX = "browse_memory:"
        private const val KEY_REMEMBER_SELECTION = "browse_remember_selection_enabled"

        fun groupChannels(episodes: List<ProviderEpisode>): List<AnimeBrowseChannel> {
            if (episodes.isEmpty()) return emptyList()
            val grouped = LinkedHashMap<String?, MutableList<AnimeBrowseEpisode>>()
            for (episode in episodes) {
                grouped.getOrPut(episode.channel) { mutableListOf() }.add(
                    AnimeBrowseEpisode(
                        id = episode.id,
                        title = episode.name,
                        number = episode.number,
                        channel = episode.channel,
                    ),
                )
            }
            return grouped.map { (channel, items) -> AnimeBrowseChannel(channel, items) }
        }

        fun findChannel(
            channels: List<AnimeBrowseChannel>,
            channelIndex: Int,
            channelName: String?,
        ): AnimeBrowseChannel? =
            channels.getOrNull(channelIndex)?.takeIf { it.name == channelName }
                ?: channels.firstOrNull { it.name == channelName }

        fun resolveTargetEpisodeIndex(
            detail: VideoDetail,
            memory: AnimeBrowseMemory,
            target: Episode,
            channelEpisodeCount: Int,
        ): Int? {
            if (channelEpisodeCount <= 0) return null
            if (target.episodeKey == memory.anchorEpisodeKey) {
                return memory.episodeIndex.takeIf { it in 0 until channelEpisodeCount }
            }
            val anchorPos = detail.episodes.indexOfFirst { it.episodeKey == memory.anchorEpisodeKey }
                .takeIf { it >= 0 } ?: memory.anchorOrderIndex.takeIf { it >= 0 } ?: return null
            val targetPos = detail.episodes.indexOfFirst { it.episodeKey == target.episodeKey }
                .takeIf { it >= 0 } ?: return null
            val resolved = memory.episodeIndex + (targetPos - anchorPos)
            return resolved.takeIf { it in 0 until channelEpisodeCount }
        }

        fun preselectEpisodeIndex(
            channel: AnimeBrowseChannel,
            detail: VideoDetail,
            target: Episode,
            expectedNumber: String? = null,
        ): Int? {
            if (channel.episodes.isEmpty()) return null
            val wanted = (expectedNumber ?: target.sourceEpisodeNumber ?: target.uniqueId.takeIf { it > 0 }?.toString())
                .positiveDecimal()
            if (wanted != null) {
                val byNumber = channel.episodes.indexOfFirst { it.number.positiveDecimal() == wanted }
                if (byNumber >= 0) return byNumber
            }
            val orderIndex = detail.episodes.indexOfFirst { it.episodeKey == target.episodeKey }
            return orderIndex.takeIf { it in channel.episodes.indices }
        }

        fun planBatchLines(
            detail: VideoDetail,
            siteId: String,
            entryTitle: String,
            channel: AnimeBrowseChannel,
            anchorEpisodeKey: String,
            anchorOrderIndex: Int,
            anchorChannelEpisodeIndex: Int,
        ): Map<String, AnimePlaybackLine> {
            val memory = AnimeBrowseMemory(
                siteId = siteId,
                entryId = "",
                entryTitle = entryTitle,
                channel = channel.name,
                channelIndex = 0,
                episodeIndex = anchorChannelEpisodeIndex,
                anchorEpisodeKey = anchorEpisodeKey,
                anchorOrderIndex = anchorOrderIndex,
            )
            val result = LinkedHashMap<String, AnimePlaybackLine>()
            val lineKey = AnimeLineKey(siteId, channel.name)
            for (episode in detail.episodes) {
                val index = resolveTargetEpisodeIndex(detail, memory, episode, channel.episodes.size) ?: continue
                val picked = channel.episodes[index]
                result[episode.episodeKey] = AnimePlaybackLine(
                    key = lineKey,
                    entryId = picked.id,
                    exactMatch = false,
                    matchedTitle = entryTitle.takeIf { it.isNotBlank() },
                )
            }
            return result
        }

        private fun String?.positiveDecimal(): BigDecimal? =
            this?.trim()?.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }?.stripTrailingZeros()
    }
}
