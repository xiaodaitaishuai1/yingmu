package com.aiyifan.app.core.data

import com.aiyifan.app.core.model.Category
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.FavoriteVideo
import com.aiyifan.app.core.model.SearchSuggestion
import com.aiyifan.app.core.model.ShortDramaCategory
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.model.VideoSummary
import com.aiyifan.app.core.model.WatchHistory

interface CatalogRepository {
    /**
     * 首屏的落盘快照：分类与第一页卡片。用于冷启动先展示上次内容、再静默换新。
     * 实现未提供快照时返回 null，调用方按原有加载流程处理。
     */
    suspend fun peekHomeFeedSnapshot(): HomeFeedSnapshot? = null

    /** 首屏内容就绪后写入快照；失败或空结果不应调用。 */
    suspend fun rememberHomeFeedSnapshot(categories: List<Category>, categoryId: String, page: HomeVideoPage) = Unit

    suspend fun getShortDramaPage(page: Int, size: Int = 30): HomeVideoPage =
        throw UnsupportedOperationException("Short drama is unavailable")

    suspend fun getShortDramaCategories(refresh: Boolean = false): List<ShortDramaCategory> = emptyList()

    suspend fun getShortDramaPage(category: ShortDramaCategory, page: Int, size: Int = 30): HomeVideoPage =
        getShortDramaPage(page, size)

    suspend fun refreshShortDramaPage(category: ShortDramaCategory, size: Int = 30): HomeVideoPage =
        getShortDramaPage(category, 1, size)

    suspend fun refreshShortDramaPage(size: Int = 30): HomeVideoPage = getShortDramaPage(1, size)

    suspend fun refreshHomeVideoPage(category: Category, size: Int = 30): HomeVideoPage =
        getHomeVideoPage(category, 1, size)

    suspend fun getCategories(): List<Category>

    suspend fun getHomeVideos(categoryId: String): List<VideoSummary>

    suspend fun getHomeVideoPage(
        category: Category,
        page: Int,
        size: Int = 30,
    ): HomeVideoPage

    /** Optional metadata for a page already delivered to the caller. */
    suspend fun loadCardReleaseDates(
        channelId: String,
        page: Int,
        videos: List<VideoSummary>,
        size: Int = 30,
    ): Map<String, String> = emptyMap()

    suspend fun refreshHome()

    suspend fun getHotVideos(refresh: Boolean = false): List<VideoSummary>

    suspend fun searchVideos(keyword: String): List<VideoSummary>

    suspend fun searchSuggestions(keyword: String): List<SearchSuggestion>

    suspend fun refreshVideoDetail(mediaKey: String): VideoDetail =
        throw UnsupportedOperationException("Strict refresh is unavailable")

    suspend fun checkFavoriteUpdates(mediaKey: String, force: Boolean = false) = Unit
    fun getFavoriteTracking(mediaKey: String): com.aiyifan.app.core.model.FavoriteTracking? = null
    fun markFavoriteEpisodesKnown(detail: VideoDetail) = Unit
    fun removeFavorite(mediaKey: String) = Unit
    fun removeFavorites(mediaKeys: Set<String>) = mediaKeys.forEach(::removeFavorite)
    fun removeHistory(mediaKeys: Set<String>) = Unit
    fun addHistoryListener(listener: (Set<String>?) -> Unit): () -> Unit = {}

    suspend fun getVideoDetail(mediaKey: String): VideoDetail

    /** Resolves a fresh remote source for offline use without sample or stale-source fallback. */
    suspend fun resolveDownload(detail: VideoDetail, episode: Episode): Episode =
        throw UnsupportedOperationException("Download source resolution is unavailable")

    suspend fun resolvePlayback(
        detail: VideoDetail,
        episode: Episode,
        forceRefresh: Boolean = false,
    ): Episode

    fun saveHistory(detail: VideoDetail, episode: Episode, progressMs: Long, durationMs: Long)

    suspend fun getHistory(): List<WatchHistory>
    suspend fun historyCount(kind: HistoryKind = HistoryKind.ALL): Int =
        getHistory().count { kind.accepts(it.mediaKey) }

    suspend fun recentHistory(
        limit: Int,
        kind: HistoryKind = HistoryKind.ALL,
        hiddenAt: Map<String, Long> = emptyMap(),
    ): List<WatchHistory> = getHistory().recent(limit, kind, hiddenAt)


    suspend fun latestHistory(mediaKeys: Set<String>): Map<String, WatchHistory> =
        getHistory().filter { it.mediaKey in mediaKeys }.associateBy { it.mediaKey }

    suspend fun episodeHistories(mediaKey: String): List<WatchHistory> = getHistory().filter { it.mediaKey == mediaKey }

    suspend fun episodeHistories(mediaKeys: Set<String>): List<WatchHistory> =
        mediaKeys.flatMap { episodeHistories(it) }

    suspend fun getEpisodeHistory(mediaKey: String, episodeKey: String): WatchHistory? =
        getHistory().firstOrNull { it.mediaKey == mediaKey && it.episodeKey == episodeKey }

    fun clearHistory()

    fun toggleFavorite(detail: VideoDetail): Boolean

    fun isFavorite(mediaKey: String): Boolean

    fun getFavorites(): List<FavoriteVideo>
}
