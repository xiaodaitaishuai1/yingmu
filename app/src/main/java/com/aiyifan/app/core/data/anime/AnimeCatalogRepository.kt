package com.aiyifan.app.core.data.anime

import com.aiyifan.app.core.data.CatalogRepository
import com.aiyifan.app.core.data.FavoriteStore
import com.aiyifan.app.core.data.HistoryKind
import com.aiyifan.app.core.download.DownloadFailure
import com.aiyifan.app.core.download.DownloadPreparationException
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class AnimeCatalogRepository(
    private val remote: CatalogRepository,
    private val anime: AnimeCatalog,
    private val favorites: FavoriteStore,
    private val enabled: Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
) : CatalogRepository by remote {
    override suspend fun getVideoDetail(mediaKey: String): VideoDetail =
        if (mediaKey.isAnimeKey()) animeDetail(mediaKey) else remote.getVideoDetail(mediaKey)

    override suspend fun refreshVideoDetail(mediaKey: String): VideoDetail =
        if (mediaKey.isAnimeKey()) animeDetail(mediaKey, refresh = true) else remote.refreshVideoDetail(mediaKey)

    override suspend fun resolvePlayback(detail: VideoDetail, episode: Episode, forceRefresh: Boolean): Episode =
        if (!detail.mediaKey.isAnimeKey()) remote.resolvePlayback(detail, episode, forceRefresh)
        else if (enabled) anime.resolvePlayback(detail, episode)
        else throw AnimeSourceUnavailable()

    /** Download failures are classified at this boundary so the sheet and library can name a cause. */
    override suspend fun resolveDownload(detail: VideoDetail, episode: Episode): Episode =
        try {
            if (!detail.mediaKey.isAnimeKey()) remote.resolveDownload(detail, episode)
            else if (enabled) anime.resolveDownload(detail, episode)
            else throw AnimeSourceUnavailable()
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: AnimeStreamNotDownloadable) {
            throw DownloadPreparationException(error, DownloadFailure.FORMAT)
        } catch (error: AnimeSourceUnavailable) {
            throw DownloadPreparationException(error, DownloadFailure.NO_SOURCE)
        }

    override suspend fun checkFavoriteUpdates(mediaKey: String, force: Boolean) {
        if (!mediaKey.isAnimeKey()) {
            remote.checkFavoriteUpdates(mediaKey, force)
            return
        }
        if (!enabled) return
        val generation = favorites.generation(mediaKey) ?: return
        val checkedAt = favorites.tracking(mediaKey)?.checkedAt
        if (!force && checkedAt != null && clock() - checkedAt in 0 until 15 * 60_000L) return
        val detail = refreshVideoDetail(mediaKey)
        currentCoroutineContext().ensureActive()
        favorites.update(detail, clock(), generation)
    }

    override fun markFavoriteEpisodesKnown(detail: VideoDetail) {
        if (!detail.mediaKey.isAnimeKey()) remote.markFavoriteEpisodesKnown(detail)
        else if (enabled) favorites.markKnown(detail)
    }

    override fun getFavorites() = remote.getFavorites().filter { enabled || !it.mediaKey.isAnimeKey() }

    override suspend fun getHistory() = remote.getHistory().filter { enabled || !it.mediaKey.isAnimeKey() }

    override suspend fun historyCount(kind: HistoryKind) = when {
        enabled -> remote.historyCount(kind)
        kind == HistoryKind.ANIME -> 0
        else -> remote.historyCount(HistoryKind.NON_ANIME)
    }

    override suspend fun recentHistory(limit: Int, kind: HistoryKind, hiddenAt: Map<String, Long>) = when {
        enabled -> remote.recentHistory(limit, kind, hiddenAt)
        kind == HistoryKind.ANIME -> emptyList()
        else -> remote.recentHistory(limit, HistoryKind.NON_ANIME, hiddenAt)
    }

    override suspend fun episodeHistories(mediaKey: String) =
        if (!enabled && mediaKey.isAnimeKey()) emptyList() else remote.episodeHistories(mediaKey)

    override suspend fun episodeHistories(mediaKeys: Set<String>) =
        remote.episodeHistories(mediaKeys.filterTo(mutableSetOf()) { enabled || !it.isAnimeKey() })

    override suspend fun getEpisodeHistory(mediaKey: String, episodeKey: String) =
        if (!enabled && mediaKey.isAnimeKey()) null else remote.getEpisodeHistory(mediaKey, episodeKey)

    override suspend fun latestHistory(mediaKeys: Set<String>) =
        remote.latestHistory(mediaKeys.filterTo(mutableSetOf()) { enabled || !it.isAnimeKey() })

    private suspend fun animeDetail(mediaKey: String, refresh: Boolean = false): VideoDetail {
        if (!enabled) throw AnimeHttpException(404)
        return anime.detail(mediaKey, refresh)
    }
}
