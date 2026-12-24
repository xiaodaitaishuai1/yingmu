package com.aiyifan.app.core.model

data class Category(
    val id: String,
    val name: String,
    val type: Int,
    val styleType: Int,
    val url: String? = null,
)

data class VideoSummary(
    val mediaKey: String,
    val episodeKey: String? = null,
    val title: String,
    val coverUrl: String,
    val videoType: Int,
    val contentType: String? = null,
    val mediaType: String? = null,
    val score: String? = null,
    val playCount: Int = 0,
    val updateStatus: String? = null,
    val duration: String? = null,
    val year: String? = null,
    val area: String? = null,
    val actor: String? = null,
    val director: String? = null,
    val episodePreviews: List<Episode> = emptyList(),
    val releaseDate: String? = null,
    val language: String? = null,
)

data class SearchSuggestion(
    val keyword: String,
)

data class Episode(
    val episodeKey: String,
    val episodeTitle: String,
    val uniqueId: Int,
    val mediaUrl: String?,
    val resolution: String? = null,
    val lang: String? = null,
    val duration: String? = null,
    val watchProgressMs: Long = 0L,
    val opSecond: Long? = null,
    val epSecond: Long? = null,
    val playbackHeaders: Map<String, String> = emptyMap(),
    val playbackMimeType: String? = null,
    val playbackSourceId: String? = null,
    val playbackChannel: String? = null,
    val playbackEntryId: String? = null,
    val sourceEpisodeNumber: String? = null,
)

data class PlaybackLanguage(
    val mediaKey: String,
    val name: String,
)


data class VideoDetail(
    val mediaKey: String,
    val title: String,
    val coverUrl: String,
    val videoType: Int,
    val typeName: String? = null,
    val genres: List<String> = emptyList(),
    val region: String? = null,
    val language: String? = null,
    val score: String? = null,
    val totalEpisodes: Int = 0,
    val director: String? = null,
    val actor: String? = null,
    val introduce: String? = null,
    val playCount: Int = 0,
    val comments: Int = 0,
    val shareCount: Int = 0,
    val publishTime: String? = null,
    val updateMsg: String? = null,
    val commentEnabled: Boolean = true,
    val episodes: List<Episode> = emptyList(),
    val languages: List<PlaybackLanguage> = emptyList(),
    val sourceOriginalTitle: String? = null,
) {
    val defaultEpisode: Episode?
        get() = episodes.firstOrNull()

    /**
     * 剧集是否带可用标题。
     *
     * 番剧源自 Bangumi，episodeTitle 形如「1 · 初次相遇」；tripdata 的影视与短剧只给
     * 「01」「02」这样的序号。选集界面用这一属性分配标题的空间。
     */
    val hasTitledEpisodes: Boolean
        get() = episodes.any { EpisodeTitles.hasTitle(it.episodeTitle) }
}

data class WatchHistory(
    val mediaKey: String,
    val episodeKey: String,
    val title: String,
    val coverUrl: String,
    val videoType: Int,
    val progressMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
    val episodeTitle: String? = null,
)

data class FavoriteVideo(
    val mediaKey: String,
    val title: String,
    val coverUrl: String,
    val videoType: Int,
    val createdAt: Long,
)

/** Latest successful check and the stable episode keys actually acknowledged by the viewer. */
data class FavoriteTracking(
    val knownEpisodeKeys: Set<String>,
    val latestEpisodeKeys: Set<String>,
    val latestEpisodeTitle: String?,
    val checkedAt: Long,
) {
    val hasUpdates: Boolean get() = !knownEpisodeKeys.containsAll(latestEpisodeKeys)
}
