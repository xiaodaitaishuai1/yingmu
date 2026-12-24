package com.aiyifan.app.feature.video

import com.aiyifan.app.core.data.ShortDramaDiscovery
import com.aiyifan.app.core.data.anime.isAnimeKey
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.EpisodeTitles
import com.aiyifan.app.core.model.VideoDetail
import java.util.Locale

internal enum class PlayerMediaKind {
    ANIME,
    MOVIE,
    TV,
    SHORT_DRAMA,
}

internal data class IntroFact(
    val label: String,
    val value: String,
    val accent: Boolean = false,
)

/**
 * 播放详情页 4 类内容（番剧 / 电影 / 电视剧 / 短剧）的差异化展示归类与文案格式化。
 */
internal object PlayerDetailPresentation {
    fun classify(detail: VideoDetail): PlayerMediaKind {
        if (detail.mediaKey.isAnimeKey()) return PlayerMediaKind.ANIME
        if (detail.videoType == 3 ||
            ShortDramaDiscovery.isShortDramaType(detail.typeName) ||
            detail.genres.any(ShortDramaDiscovery::isShortDramaType)
        ) {
            return PlayerMediaKind.SHORT_DRAMA
        }
        val type = detail.typeName.orEmpty()
        val total = detail.totalEpisodes.takeIf { it > 0 } ?: detail.episodes.size
        if (type.contains("电影") || (total <= 1 && detail.episodes.size <= 1)) {
            return PlayerMediaKind.MOVIE
        }
        return PlayerMediaKind.TV
    }

    fun formatScore(raw: String?): String? {
        val text = raw?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val numeric = text.toDoubleOrNull()
        if (numeric != null && numeric <= 0.0) return null
        return text
    }

    fun formatPlayCount(playCount: Int): String? {
        if (playCount <= 0) return null
        return if (playCount >= 10_000) {
            val wan = playCount / 10_000.0
            val formatted = String.format(Locale.US, "%.1f", wan).removeSuffix(".0")
            "${formatted}万次播放"
        } else {
            String.format(Locale.US, "%,d次播放", playCount)
        }
    }

    fun statusText(detail: VideoDetail, kind: PlayerMediaKind): String? {
        val update = detail.updateMsg?.trim()?.takeIf(String::isNotEmpty)
        val year = extractYear(detail.publishTime)
        val total = detail.totalEpisodes.takeIf { it > 0 } ?: detail.episodes.size
        return when (kind) {
            PlayerMediaKind.MOVIE -> year ?: update
            PlayerMediaKind.ANIME -> when {
                update != null -> update
                total > 0 -> "共 ${total} 集"
                else -> year
            }
            PlayerMediaKind.TV, PlayerMediaKind.SHORT_DRAMA -> when {
                update != null -> update
                total > 0 -> "共 ${total} 集"
                else -> year
            }
        }
    }

    fun buildTags(detail: VideoDetail): List<String> = buildList {
        detail.typeName?.trim()?.takeIf(String::isNotEmpty)?.let(::add)
        detail.genres.map(String::trim)
            .filter { it.isNotEmpty() && it !in this }
            .forEach(::add)
    }

    /**
     * 简介 / 详情弹窗的资料卡行：按 4 类内容只渲染有值的字段，且不重复展示播放量。
     */
    fun buildIntroFacts(detail: VideoDetail, kind: PlayerMediaKind): List<IntroFact> = buildList {
        formatScore(detail.score)?.let { add(IntroFact(label = "评分", value = "★ $it", accent = true)) }
        val total = detail.totalEpisodes.takeIf { it > 0 } ?: detail.episodes.size
        val episodeSummary = detail.updateMsg?.trim()?.takeIf(String::isNotEmpty)
            ?: total.takeIf { it > 0 }?.let { "共 ${it} 集" }
        val publishDate = detail.publishTime?.trim()?.takeIf(String::isNotEmpty)?.take(10)
        val publishYear = extractYear(detail.publishTime) ?: publishDate

        when (kind) {
            PlayerMediaKind.ANIME -> {
                detail.sourceOriginalTitle?.trim()?.takeIf { it.isNotEmpty() && it != detail.title }
                    ?.let { add(IntroFact("原名", it)) }
                episodeSummary?.let { add(IntroFact("集数", it)) }
                publishDate?.let { add(IntroFact("开播", it)) }
                detail.director?.trim()?.takeIf(String::isNotEmpty)?.let { add(IntroFact("导演", it)) }
                detail.actor?.trim()?.takeIf(String::isNotEmpty)?.let { add(IntroFact("主演", it)) }
            }
            PlayerMediaKind.MOVIE -> {
                detail.region?.trim()?.takeIf(String::isNotEmpty)?.let { add(IntroFact("地区", it)) }
                detail.language?.trim()?.takeIf(String::isNotEmpty)?.let { add(IntroFact("语言", it)) }
                publishDate?.let { add(IntroFact("上映", it)) }
                detail.director?.trim()?.takeIf(String::isNotEmpty)?.let { add(IntroFact("导演", it)) }
                detail.actor?.trim()?.takeIf(String::isNotEmpty)?.let { add(IntroFact("主演", it)) }
            }
            PlayerMediaKind.TV -> {
                episodeSummary?.let { add(IntroFact("集数", it)) }
                detail.region?.trim()?.takeIf(String::isNotEmpty)?.let { add(IntroFact("地区", it)) }
                detail.language?.trim()?.takeIf(String::isNotEmpty)?.let { add(IntroFact("语言", it)) }
                publishDate?.let { add(IntroFact("首播", it)) }
                detail.director?.trim()?.takeIf(String::isNotEmpty)?.let { add(IntroFact("导演", it)) }
                detail.actor?.trim()?.takeIf(String::isNotEmpty)?.let { add(IntroFact("主演", it)) }
            }
            PlayerMediaKind.SHORT_DRAMA -> {
                episodeSummary?.let { add(IntroFact("集数", it)) }
                detail.region?.trim()?.takeIf(String::isNotEmpty)?.let { add(IntroFact("地区", it)) }
                publishYear?.let { add(IntroFact("年份", it)) }
            }
        }
    }

    fun compactEpisodeNumberLabel(episode: Episode, position: Int): String {
        val rawNumber = EpisodeTitles.number(episode.episodeTitle, position)?.trim()
            ?.takeIf(String::isNotEmpty)
            ?: (position + 1).toString()
        val numeric = rawNumber.toIntOrNull()
        return if (numeric != null && numeric in 1..9) "0$numeric" else rawNumber
    }

    private fun extractYear(publishTime: String?): String? {
        val text = publishTime?.trim() ?: return null
        return Regex("""\b(19|20)\d{2}\b""").find(text)?.value
    }
}
