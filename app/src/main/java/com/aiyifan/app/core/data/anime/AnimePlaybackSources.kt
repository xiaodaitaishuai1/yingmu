package com.aiyifan.app.core.data.anime

import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import kotlinx.coroutines.flow.StateFlow

internal data class AnimeLineKey(val siteId: String, val channel: String?)

internal data class AnimePlaybackLine(
    val key: AnimeLineKey,
    val entryId: String,
    val exactMatch: Boolean = true,
    val matchedTitle: String? = null,
)

internal data class AnimePlaybackSite(
    val id: String,
    val name: String,
    val iconUrl: String? = null,
    val tier: Long = 2,
    val channelTiers: Map<String, Long> = emptyMap(),
) {
    fun tierOf(channel: String?): Long = channelTiers[channel] ?: tier
}

internal data class AnimeBrowseHit(
    val siteId: String,
    val entryId: String,
    val title: String,
    val coverUrl: String? = null,
    val year: String? = null,
)

internal data class AnimeBrowseEpisode(
    val id: String,
    val title: String,
    val number: String?,
    val channel: String?,
)

internal data class AnimeBrowseChannel(
    val name: String?,
    val episodes: List<AnimeBrowseEpisode>,
)

internal data class AnimeBrowseDetail(
    val hit: AnimeBrowseHit,
    val channels: List<AnimeBrowseChannel>,
)

internal data class AnimeBrowseMemory(
    val siteId: String,
    val entryId: String,
    val entryTitle: String,
    val channel: String?,
    val channelIndex: Int,
    val episodeIndex: Int,
    val anchorEpisodeKey: String,
    val anchorOrderIndex: Int,
)

internal interface AnimePlaybackSources {
    val revision: StateFlow<Long>? get() = null

    suspend fun sites(): List<AnimePlaybackSite>
    suspend fun lines(detail: VideoDetail, episode: Episode, siteId: String): List<AnimePlaybackLine>
    suspend fun stream(line: AnimePlaybackLine): AnimeStream?
    fun rememberedLine(mediaKey: String): AnimeLineKey?
    fun rememberLine(mediaKey: String, key: AnimeLineKey)
    fun playedLine(mediaKey: String, episodeKey: String): AnimePlaybackLine? = null
    fun savePlayedLine(mediaKey: String, episodeKey: String, line: AnimePlaybackLine) = Unit
    fun savePlayedLine(mediaKey: String, episodeKey: String, line: AnimePlaybackLine, explicit: Boolean) =
        savePlayedLine(mediaKey, episodeKey, line)
    fun forgetPlayedLine(mediaKey: String, episodeKey: String, line: AnimePlaybackLine) = Unit
    fun clearPlayedLine(mediaKey: String, episodeKey: String, line: AnimePlaybackLine) =
        forgetPlayedLine(mediaKey, episodeKey, line)
    fun recordPlaybackResult(siteId: String, succeeded: Boolean, explicit: Boolean = false) = Unit

    fun invalidateSiteCache(mediaKey: String, siteId: String? = null) = Unit

    suspend fun episodeLines(
        detail: VideoDetail,
        siteId: String,
        channel: String?,
    ): Map<String, AnimePlaybackLine> {
        val mapped = LinkedHashMap<String, AnimePlaybackLine>()
        for (episode in detail.episodes) {
            val match = lines(detail, episode, siteId).firstOrNull { it.key.channel == channel }
            if (match != null) mapped[episode.episodeKey] = match
        }
        return mapped
    }

    suspend fun searchSite(siteId: String, keyword: String, forceRefresh: Boolean = false): List<AnimeBrowseHit> =
        emptyList()

    suspend fun browseSiteTitle(siteId: String, entryId: String, hint: AnimeBrowseHit? = null): AnimeBrowseDetail? =
        null

    fun browseMemory(mediaKey: String): AnimeBrowseMemory? = null
    fun saveBrowseMemory(mediaKey: String, memory: AnimeBrowseMemory) = Unit
    fun clearBrowseMemory(mediaKey: String) = Unit
    fun rememberBrowseSelectionEnabled(): Boolean = true
    fun setRememberBrowseSelectionEnabled(enabled: Boolean) = Unit
    suspend fun replayBrowseMemory(detail: VideoDetail, episode: Episode): AnimePlaybackLine? = null
}
