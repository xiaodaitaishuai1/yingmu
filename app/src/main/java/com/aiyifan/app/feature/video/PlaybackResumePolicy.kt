package com.aiyifan.app.feature.video

import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.EpisodeTitles
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.model.WatchHistory

data class PlaybackResumeTarget(val episode: Episode, val positionMs: Long)

object PlaybackResumePolicy {
    fun target(detail: VideoDetail, history: WatchHistory?): PlaybackResumeTarget? {
        val saved = history?.takeIf { it.mediaKey == detail.mediaKey }
        val episode = detail.episodes.firstOrNull { it.episodeKey == saved?.episodeKey }
        if (episode == null) return detail.defaultEpisode?.let { PlaybackResumeTarget(it, 0L) }
        return PlaybackResumeTarget(episode, resumePositionMs(saved!!))
    }

    fun explicitTarget(
        detail: VideoDetail,
        episodeNumber: Int,
        episodeHistory: WatchHistory?,
    ): PlaybackResumeTarget? {
        val episode = episodeForNumber(detail, episodeNumber) ?: return null
        val saved = episodeHistory?.takeIf {
            it.mediaKey == detail.mediaKey && it.episodeKey == episode.episodeKey
        }
        val position = if (saved != null) resumePositionMs(saved) else 0L
        return PlaybackResumeTarget(episode, position)
    }

    fun episodeForNumber(detail: VideoDetail, episodeNumber: Int?): Episode? {
        if (episodeNumber == null || episodeNumber <= 0 || detail.episodes.isEmpty()) return null
        val firstOrdinal = EpisodeTitles.number(detail.episodes.first().episodeTitle)?.toIntOrNull()
        val lastOrdinal = EpisodeTitles.number(detail.episodes.last().episodeTitle)?.toIntOrNull()
        val isDescending = firstOrdinal != null && lastOrdinal != null && firstOrdinal > lastOrdinal
        if (isDescending) {
            detail.episodes.firstOrNull {
                EpisodeTitles.number(it.episodeTitle)?.toIntOrNull() == episodeNumber
            }?.let { return it }
        }
        return detail.episodes.getOrNull(episodeNumber - 1)
            ?: detail.episodes.firstOrNull {
                EpisodeTitles.number(it.episodeTitle)?.toIntOrNull() == episodeNumber
            }
    }

    private fun resumePositionMs(saved: WatchHistory): Long =
        saved.progressMs.coerceAtLeast(0L).let {
            if (saved.durationMs > 0 && it >= saved.durationMs) 0L else it
        }
}
