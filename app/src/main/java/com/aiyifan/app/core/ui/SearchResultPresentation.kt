package com.aiyifan.app.core.ui

import com.aiyifan.app.core.data.anime.isAnimeKey
import com.aiyifan.app.core.model.EpisodeTitles
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.model.VideoSummary
import com.aiyifan.app.core.model.WatchHistory

enum class SearchPageState(
    val showResults: Boolean,
    val showMessage: Boolean,
    val showRetry: Boolean,
) {
    Loading(showResults = true, showMessage = false, showRetry = false),
    Success(showResults = true, showMessage = false, showRetry = false),
    Empty(showResults = true, showMessage = true, showRetry = false),
    Failure(showResults = true, showMessage = true, showRetry = true),
}

sealed interface SearchEpisodeSlot {
    data class Episode(
        val number: Int,
        val current: Boolean = false,
        val isNew: Boolean = false,
    ) : SearchEpisodeSlot

    data object Ellipsis : SearchEpisodeSlot
}

data class SearchResultPresentation(
    val posterPill: String?,
    val score: String?,
    val category: String?,
    val metaLine: String,
    val description: String,
    val watchedEpisodeNumber: Int,
    val episodeCount: Int?,
    val episodeSlots: List<SearchEpisodeSlot>,
) {
    val showEpisodeGrid: Boolean
        get() = episodeSlots.isNotEmpty()

    companion object {
        private val EPISODE_COUNT_REGEX = Regex("""(\d+)\s*[集期话話]""")
        private val WATCHED_NUMBER_REGEX = Regex("""(\d+)""")
        private val HTML_TAG_REGEX = Regex("""<[^>]+>""")
        private val WHITESPACE_REGEX = Regex("""\s+""")

        fun from(
            video: VideoSummary,
            detail: VideoDetail? = null,
            history: WatchHistory? = null,
        ): SearchResultPresentation {
            val titleText = video.title.trim()
            val cleanMediaType = video.mediaType?.trim()
                ?.takeIf { it.isNotBlank() && !it.equals(titleText, ignoreCase = true) }
            val cleanDetailType = detail?.typeName?.trim()
                ?.takeIf { it.isNotBlank() && !it.equals(titleText, ignoreCase = true) }
            val cleanContentType = video.contentType?.trim()
                ?.takeIf { it.isNotBlank() && !it.equals(titleText, ignoreCase = true) }

            val category = cleanMediaType
                ?: cleanDetailType
                ?: cleanContentType?.substringBefore('·')?.substringBefore('/')?.trim()
                    ?.takeIf { it.isNotBlank() }
                ?: if (video.mediaKey.isAnimeKey()) "番剧" else null

            val rawScore = (detail?.score ?: video.score)?.trim()
            val score = rawScore?.takeIf {
                it.isNotBlank() && it != "0" && it != "0.0" && !it.equals("null", ignoreCase = true)
            }

            val year = video.year?.trim()?.takeIf(String::isNotBlank)
                ?: video.releaseDate?.trim()?.take(4)?.takeIf { it.length == 4 && it.all(Char::isDigit) }
                ?: detail?.publishTime?.trim()?.take(4)?.takeIf { it.length == 4 && it.all(Char::isDigit) }
            val region = (video.area ?: detail?.region)?.trim()?.takeIf(String::isNotBlank)
            val genre = cleanContentType?.takeIf { !it.equals(category, ignoreCase = true) }
                ?: detail?.genres?.filter { it.isNotBlank() }?.take(2)?.joinToString(" / ")
                    ?.takeIf { it.isNotBlank() && !it.equals(category, ignoreCase = true) }

            val metaLine = listOfNotNull(year, region, genre).joinToString(" · ")

            val statusText = (detail?.updateMsg ?: video.updateStatus)?.trim()?.takeIf(String::isNotBlank)
            val detailEpisodeCount = detail?.episodes?.size?.takeIf { it > 0 }
                ?: detail?.totalEpisodes?.takeIf { it > 0 }
            val parsedStatusCount = parseEpisodeCount(statusText)
            val previewCount = video.episodePreviews.size.takeIf { it > 0 }
            val totalEpisodes = detailEpisodeCount ?: maxOf(parsedStatusCount, previewCount ?: 0)

            val posterPill = statusText
                ?: video.duration?.trim()?.takeIf(String::isNotBlank)
                ?: totalEpisodes.takeIf { it > 1 }?.let { "全${it}集" }

            val isMulti = totalEpisodes > 1
            val isUpdating = statusText?.contains("更新") == true || statusText?.contains("连载") == true
            val watchedEpisode = if (isMulti) {
                parseWatchedEpisodeNumber(history, detail).coerceIn(0, totalEpisodes)
            } else {
                0
            }
            val slots = if (isMulti) buildSearchEpisodeSlots(totalEpisodes, watchedEpisode, isUpdating) else emptyList()

            val introduce = detail?.introduce
                ?.replace(HTML_TAG_REGEX, "")
                ?.replace(WHITESPACE_REGEX, " ")
                ?.trim()
                ?.takeIf(String::isNotBlank)
            val credits = listOfNotNull(
                (detail?.director ?: video.director)?.trim()?.takeIf(String::isNotBlank)?.let { "导演：$it" },
                (detail?.actor ?: video.actor)?.trim()?.takeIf(String::isNotBlank)?.let { "主演：$it" },
            ).joinToString(" · ")
            val description = introduce ?: credits

            return SearchResultPresentation(
                posterPill = posterPill,
                score = score,
                category = category,
                metaLine = metaLine,
                description = description,
                watchedEpisodeNumber = watchedEpisode,
                episodeCount = totalEpisodes.takeIf { it > 0 },
                episodeSlots = slots,
            )
        }

        fun parseEpisodeCount(statusText: String?): Int {
            if (statusText.isNullOrBlank()) return 0
            return EPISODE_COUNT_REGEX.find(statusText)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        }

        fun parseWatchedEpisodeNumber(history: WatchHistory?, detail: VideoDetail?): Int {
            if (history == null) return 0
            val episodes = detail?.episodes.orEmpty()
            if (episodes.isNotEmpty()) {
                val index = episodes.indexOfFirst { it.episodeKey == history.episodeKey }
                if (index >= 0) {
                    val firstOrdinal = EpisodeTitles.number(episodes.first().episodeTitle)?.toIntOrNull()
                    val lastOrdinal = EpisodeTitles.number(episodes.last().episodeTitle)?.toIntOrNull()
                    val isDescending = firstOrdinal != null && lastOrdinal != null && firstOrdinal > lastOrdinal
                    if (isDescending) {
                        EpisodeTitles.number(episodes[index].episodeTitle)?.toIntOrNull()?.let { return it }
                    }
                    return index + 1
                }
            }
            val title = history.episodeTitle.orEmpty()
            return WATCHED_NUMBER_REGEX.find(title)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        }

        /**
         * 严格对齐预览 `buildSearchEpSlots(totalEps, watchedEp, isUpdating)` 的 6 格选集算法。
         */
        fun buildSearchEpisodeSlots(
            totalEpisodes: Int,
            watchedEpisode: Int,
            isUpdating: Boolean,
        ): List<SearchEpisodeSlot> {
            if (totalEpisodes <= 1) return emptyList()
            if (totalEpisodes <= 6) {
                return (1..totalEpisodes).map { num ->
                    SearchEpisodeSlot.Episode(
                        number = num,
                        current = watchedEpisode == num,
                        isNew = isUpdating && num == totalEpisodes,
                    )
                }
            }
            if (watchedEpisode in 3..(totalEpisodes - 1)) {
                if (watchedEpisode + 1 == totalEpisodes) {
                    return listOf(
                        SearchEpisodeSlot.Episode(1),
                        SearchEpisodeSlot.Episode(2),
                        SearchEpisodeSlot.Episode(3),
                        SearchEpisodeSlot.Ellipsis,
                        SearchEpisodeSlot.Episode(watchedEpisode, current = true),
                        SearchEpisodeSlot.Episode(totalEpisodes, isNew = isUpdating),
                    )
                }
                return listOf(
                    SearchEpisodeSlot.Episode(1),
                    SearchEpisodeSlot.Episode(2),
                    SearchEpisodeSlot.Ellipsis,
                    SearchEpisodeSlot.Episode(watchedEpisode, current = true),
                    SearchEpisodeSlot.Episode(watchedEpisode + 1),
                    SearchEpisodeSlot.Episode(totalEpisodes, isNew = isUpdating),
                )
            }
            return listOf(
                SearchEpisodeSlot.Episode(1, current = watchedEpisode == 1),
                SearchEpisodeSlot.Episode(2, current = watchedEpisode == 2),
                SearchEpisodeSlot.Episode(3),
                SearchEpisodeSlot.Episode(4),
                SearchEpisodeSlot.Ellipsis,
                SearchEpisodeSlot.Episode(
                    number = totalEpisodes,
                    current = watchedEpisode == totalEpisodes,
                    isNew = isUpdating,
                ),
            )
        }
    }
}
