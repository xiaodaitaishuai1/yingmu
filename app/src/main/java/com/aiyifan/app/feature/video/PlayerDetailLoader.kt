package com.aiyifan.app.feature.video

import com.aiyifan.app.core.data.CatalogRepository
import com.aiyifan.app.core.data.anime.isAnimeKey
import com.aiyifan.app.core.data.readHistoryOrNull
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.model.WatchHistory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 仅计算加载结果，页面检查播放选择令牌后再提交到播放器。 */
internal class PlayerDetailLoader(
    private val catalog: CatalogRepository,
    private val offline: OfflinePlaybackCatalog,
    private val awaitDownloads: suspend () -> Unit,
) {
    data class Result(
        val detail: VideoDetail,
        val localFallback: Boolean,
        val target: PlaybackResumeTarget?,
        val explicit: Boolean,
        val cached: Boolean,
        val durationMs: Long,
    )

    suspend fun offlineHistory(mediaKey: String, downloadId: String): WatchHistory? {
        awaitDownloads()
        val entry = offline.get(downloadId)?.takeIf { it.detail.mediaKey == mediaKey } ?: return null
        return readHistoryOrNull { catalog.getEpisodeHistory(mediaKey, entry.episode.episodeKey) }
    }

    suspend fun load(mediaKey: String, episodeNumber: Int?, autoPlay: Boolean): Result = coroutineScope {
        val downloads = async { awaitDownloads() }
        val online = try {
            catalog.getVideoDetail(mediaKey)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            ensureActive()
            downloads.await()
            val first = offline.completed(mediaKey).firstOrNull() ?: throw error
            return@coroutineScope resolve(offline.snapshot(mediaKey) ?: first.detail, true, episodeNumber, autoPlay)
        }
        downloads.await()
        resolve(online, false, episodeNumber, autoPlay)
    }

    private suspend fun resolve(
        detail: VideoDetail,
        localFallback: Boolean,
        episodeNumber: Int?,
        autoPlay: Boolean,
    ): Result {
        if (playbackTraceOn()) playbackTraceMark("detailLoaded")
        val key = detail.mediaKey
        val explicit = PlaybackResumePolicy.episodeForNumber(detail, episodeNumber)
        val history = readHistoryOrNull {
            if (explicit == null) catalog.latestHistory(setOf(key))[key]
            else catalog.getEpisodeHistory(key, explicit.episodeKey)
        }
        currentCoroutineContext().ensureActive()
        if (playbackTraceOn()) playbackTraceMark("historyLoaded")
        val cachedKeys = offline.completed(key).mapTo(mutableSetOf()) { it.episode.episodeKey }
        val target = when {
            explicit != null && episodeNumber != null -> PlaybackResumePolicy.explicitTarget(detail, episodeNumber, history)
            autoPlay || !key.isAnimeKey() || history != null -> PlaybackResumePolicy.target(detail, history)
            else -> detail.episodes.firstOrNull { it.episodeKey in cachedKeys }?.let { PlaybackResumeTarget(it, 0L) }
        }
        return Result(
            detail = detail,
            localFallback = localFallback,
            target = target,
            explicit = explicit != null,
            cached = target != null && target.episode.episodeKey in cachedKeys,
            durationMs = history?.takeIf { it.episodeKey == target?.episode?.episodeKey }?.durationMs ?: 0L,
        )
    }
}
