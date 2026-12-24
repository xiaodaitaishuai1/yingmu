package com.aiyifan.app.core.data

import com.aiyifan.app.core.data.anime.isAnimeKey
import com.aiyifan.app.core.data.remote.SHORT_DRAMA_CHANNEL_ID
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.model.VideoSummary
import com.aiyifan.app.feature.video.PlayerMediaKind
import kotlin.math.abs

/**
 * 影视与短剧相关推荐的纯函数打分、品类识别、同系列拆分与确定性打散器。
 */
internal object CatalogRelatedScorer {
    private const val SCORE_BUCKET_STEP = 12.0
    private val MULTI_EPISODE_STATUS = Regex("""(?:[2-9]|\d{2,})\s*集""")

    data class ScoredCandidate(
        val bucket: Int,
        val tieHash: Int,
        val rawScore: Double,
        val summary: VideoSummary,
    )

    fun extractSeriesFromCandidates(
        currentTitle: String,
        currentYear: Int?,
        candidates: List<VideoSummary>,
        excludedKeys: Set<String>,
    ): List<VideoSummary> {
        data class RankedSeries(val priority: Int, val year: Int, val summary: VideoSummary)
        return candidates
            .filter { it.mediaKey.isNotBlank() && it.mediaKey !in excludedKeys }
            .mapNotNull { candidate ->
                val candidateYear = SeriesTitleExtractor.extractYearInt(candidate.releaseDate ?: candidate.year)
                val relation = SeriesTitleExtractor.matchSeriesRelation(
                    currentTitle = currentTitle,
                    currentYear = currentYear,
                    candidateTitle = candidate.title,
                    candidateYear = candidateYear,
                ) ?: return@mapNotNull null
                RankedSeries(
                    priority = SeriesTitleExtractor.seriesRelationPriority(relation),
                    year = candidateYear ?: Int.MAX_VALUE,
                    summary = candidate.copy(updateStatus = relation),
                )
            }
            .sortedWith(compareByDescending<RankedSeries> { it.priority }.thenBy { it.year })
            .map(RankedSeries::summary)
            .distinctBy(VideoSummary::mediaKey)
    }

    fun rankCatalogCandidates(
        detail: VideoDetail,
        kind: PlayerMediaKind,
        currentYear: Int?,
        targetGenres: Set<String>,
        creators: Set<String>,
        creatorHitKeys: Set<String>,
        stemHitKeys: Set<String>,
        candidates: Collection<VideoSummary>,
        limit: Int,
    ): List<VideoSummary> = candidates
        .map { candidate ->
            val raw = scoreCandidate(
                detail = detail,
                kind = kind,
                currentYear = currentYear,
                targetGenres = targetGenres,
                creators = creators,
                fromCreatorSearch = candidate.mediaKey in creatorHitKeys,
                fromStemSearch = candidate.mediaKey in stemHitKeys,
                candidate = candidate,
            )
            ScoredCandidate(
                bucket = (raw / SCORE_BUCKET_STEP).toInt(),
                tieHash = mixHash(detail.mediaKey, candidate.mediaKey),
                rawScore = raw,
                summary = candidate,
            )
        }
        .sortedWith(
            compareByDescending<ScoredCandidate> { it.bucket }
                .thenBy { it.tieHash }
                .thenByDescending { it.rawScore },
        )
        .take(limit)
        .map(ScoredCandidate::summary)

    fun scoreCandidate(
        detail: VideoDetail,
        kind: PlayerMediaKind,
        currentYear: Int?,
        targetGenres: Set<String>,
        creators: Set<String>,
        fromCreatorSearch: Boolean,
        fromStemSearch: Boolean,
        candidate: VideoSummary,
    ): Double {
        var score = 0.0
        if (candidate.videoType == 3 && kind != PlayerMediaKind.SHORT_DRAMA) {
            score -= 40.0
        } else {
            when (val candidateKind = classifyCandidateMediaKind(candidate)) {
                kind -> score += 30.0
                null -> Unit
                else -> if (candidateKind != kind) score -= 30.0
            }
        }

        val creatorMatched = fromCreatorSearch || creators.any { person ->
            candidate.director?.contains(person) == true || candidate.actor?.contains(person) == true
        }
        if (creatorMatched) score += 42.0
        if (fromStemSearch) score += 18.0

        val candidateTokens = buildSet {
            candidate.contentType?.split('·', '・', '/', '|', ',', ' ')
                ?.map(String::trim)?.filter(String::isNotEmpty)?.let(::addAll)
            candidate.mediaType?.trim()?.takeIf(String::isNotEmpty)?.let(::add)
        }
        val genreOverlap = targetGenres.count { genre ->
            candidateTokens.any { token -> token == genre || token.contains(genre) || genre.contains(token) }
        }
        score += genreOverlap * 24.0

        if (!detail.region.isNullOrBlank() && detail.region == candidate.area) {
            score += 14.0
        }
        val candidateYear = SeriesTitleExtractor.extractYearInt(candidate.releaseDate ?: candidate.year)
        if (currentYear != null && candidateYear != null) {
            val diff = abs(currentYear - candidateYear)
            if (diff <= 2) score += 8.0 else if (diff <= 5) score += 4.0
        }
        val rating = candidate.score?.toDoubleOrNull()?.takeIf { it in 0.1..10.0 } ?: 0.0
        score += rating * 1.2
        return score
    }

    fun classifyCandidateMediaKind(candidate: VideoSummary): PlayerMediaKind? {
        val media = candidate.mediaType.orEmpty()
        val content = candidate.contentType.orEmpty()
        // 目录电视剧也会返回 videoType=2，只有来源标识或明确的分类标签能确认番剧。
        if (candidate.mediaKey.isAnimeKey() ||
            media.contains("番剧") || media.contains("动漫") || media == "动画" || content.contains("番剧")
        ) {
            return PlayerMediaKind.ANIME
        }
        if (ShortDramaDiscovery.isShortDramaType(candidate.mediaType) ||
            ShortDramaDiscovery.isShortDramaType(candidate.contentType)
        ) {
            return PlayerMediaKind.SHORT_DRAMA
        }
        if (media.contains("电影") || content.contains("电影")) {
            return PlayerMediaKind.MOVIE
        }
        val status = candidate.updateStatus.orEmpty()
        val hasMultiEpisodeHint = candidate.episodePreviews.size > 1 ||
            status.contains("更新") ||
            MULTI_EPISODE_STATUS.containsMatchIn(status)
        val type = media.ifBlank { content }
        if (type.contains("电视剧") || type.contains("连续剧") || type.contains("网剧") ||
            type.contains("综艺") || hasMultiEpisodeHint
        ) {
            return PlayerMediaKind.TV
        }
        return null
    }

    fun channelMediaTypeLabel(channelId: String): String? = when (channelId) {
        SHORT_DRAMA_CHANNEL_ID -> "短剧"
        "3" -> "电影"
        "4" -> "电视剧"
        "5" -> "综艺"
        "6" -> "动漫"
        else -> null
    }

    fun VideoSummary.withDefaultMediaType(fallbackMediaType: String?): VideoSummary =
        if (!mediaType.isNullOrBlank() || fallbackMediaType.isNullOrBlank()) this else copy(mediaType = fallbackMediaType)

    fun deterministicOrder(seedKey: String, items: List<VideoSummary>): List<VideoSummary> =
        items.sortedBy { mixHash(seedKey, it.mediaKey) }

    fun mixHash(seedKey: String, candidateKey: String): Int {
        var h = seedKey.hashCode() * 31 + candidateKey.hashCode()
        h = h xor (h ushr 16)
        h *= -0x7a143595
        h = h xor (h ushr 13)
        return h
    }
}
