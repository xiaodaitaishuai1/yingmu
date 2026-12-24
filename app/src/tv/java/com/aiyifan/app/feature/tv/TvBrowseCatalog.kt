package com.aiyifan.app.feature.tv

import com.aiyifan.app.core.data.CatalogRepository
import com.aiyifan.app.core.data.HistoryKind
import com.aiyifan.app.core.data.HomeVideoPage
import com.aiyifan.app.core.data.ShortDramaDiscovery
import com.aiyifan.app.core.data.anime.isAnimeKey
import com.aiyifan.app.core.model.Category
import com.aiyifan.app.core.model.VideoSummary
import com.aiyifan.app.core.model.WatchHistory

internal const val TV_COLUMNS = 6

internal enum class TvBrowseSection {
    HOME, SEARCH, MOVIES, SERIES, FAVORITES, HISTORY, SETTINGS;

    fun matches(category: Category): Boolean = category.type == 1 && when (this) {
        MOVIES -> category.name.trim() in setOf("电影", "電影", "影片")
        SERIES -> category.name.trim() in setOf("电视剧", "電視劇", "连续剧", "連續劇", "剧集", "劇集", "电视", "剧场")
        else -> false
    }
}

internal data class TvBrowseCard(val video: VideoSummary, val history: WatchHistory? = null) {
    val key get() = video.mediaKey
    val progress get() = history?.takeIf { it.durationMs > 0 }?.let {
        (it.progressMs.toDouble() / it.durationMs).coerceIn(0.0, 1.0).toFloat()
    }
}

internal fun List<TvBrowseCard>.restoreColumn(key: String?, column: Int): Int {
    val match = indexOfFirst { it.key == key }
    return if (match >= 0) match else column.coerceAtLeast(0).coerceAtMost(lastIndex)
}

internal fun List<TvBrowseCard>.historyKeys(): Set<String> =
    mapNotNullTo(linkedSetOf()) { it.history?.mediaKey }

internal fun VideoSummary.visibleOnTv(): Boolean {
    if (mediaKey.isBlank() || mediaKey.isAnimeKey() || videoType == 3 || mediaType == "动画") return false
    return listOf(mediaType, contentType).none { type ->
        ShortDramaDiscovery.isShortDramaType(type) ||
            listOf("短剧", "短劇", "动漫", "動漫", "番剧", "番劇", "综艺", "綜藝", "体育", "新闻", "短视频", "纪录片", "紀錄片").any {
                type?.contains(it) == true
            }
    }
}

internal data class TvBrowsePage(val number: Int, val content: HomeVideoPage)

internal class TvBrowseCatalog(private val repository: CatalogRepository) {
    suspend fun page(
        section: TvBrowseSection,
        number: Int,
        displayed: Set<String> = emptySet(),
    ): TvBrowsePage {
        val category = repository.getCategories().firstOrNull(section::matches)
            ?: error("Missing category: $section")
        // 远端可能连续返回重复数据，限制单次请求次数，仍由用户决定是否继续翻页。
        val seen = displayed.toMutableSet()
        var current = number
        while (true) {
            val page = repository.getHomeVideoPage(category, current)
            val videos = page.videos.filter { it.visibleOnTv() && seen.add(it.mediaKey) }
            if (videos.isNotEmpty() || !page.hasMore || current - number >= 2) {
                return TvBrowsePage(current, page.copy(videos = videos))
            }
            current++
        }
    }

    suspend fun history(recent: Boolean): List<TvBrowseCard> {
        val records = if (recent) repository.recentHistory(24, HistoryKind.NON_ANIME) else repository.getHistory()
        return records.distinctBy { it.mediaKey }.mapNotNull {
            val video = VideoSummary(it.mediaKey, it.episodeKey, it.title, it.coverUrl, it.videoType)
            if (video.visibleOnTv()) TvBrowseCard(video, it) else null
        }
    }

    suspend fun removeHistory(keys: Set<String>): Boolean {
        if (keys.isEmpty()) return false
        repository.removeHistory(keys)
        // 写入异步排队，随后在同一个历史记录工作线程读取，核对删除是否生效。
        return repository.latestHistory(keys).isEmpty()
    }

    fun favorites() = repository.getFavorites().mapNotNull {
        val video = VideoSummary(it.mediaKey, null, it.title, it.coverUrl, it.videoType)
        if (video.visibleOnTv()) TvBrowseCard(video) else null
    }
}
