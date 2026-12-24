package com.aiyifan.app.core.data

import com.aiyifan.app.core.data.CatalogRelatedScorer.withDefaultMediaType
import com.aiyifan.app.core.data.anime.ANIME_KEY_PREFIX
import com.aiyifan.app.core.data.anime.AnimeBrowseQuery
import com.aiyifan.app.core.data.anime.AnimeBrowseSort
import com.aiyifan.app.core.data.anime.AnimeExploreRepository
import com.aiyifan.app.core.data.anime.AnimeExploreSubject
import com.aiyifan.app.core.data.anime.AnimeSubjectRelationsClient
import com.aiyifan.app.core.data.anime.BangumiClient
import com.aiyifan.app.core.data.remote.ChannelNavigationRepository
import com.aiyifan.app.core.data.remote.InFlightRequests
import com.aiyifan.app.core.data.remote.NavigationTag
import com.aiyifan.app.core.data.remote.SHORT_DRAMA_CHANNEL_ID
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.model.VideoSummary
import com.aiyifan.app.feature.video.PlayerMediaKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.util.logging.Logger

internal data class RelatedContentFeed(
    val seriesItems: List<VideoSummary> = emptyList(),
    val recommendations: List<VideoSummary> = emptyList(),
) {
    val isEmpty: Boolean get() = seriesItems.isEmpty() && recommendations.isEmpty()
}

/**
 * 播放详情页四类内容（番剧 / 电影 / 电视剧 / 短剧）统一的在线关联与推荐仓库：
 * - 拆分「系列作品」（前传/续集/番外/衍生/同系列）与「相关推荐」两个互不重复的区块；
 * - 按 `mediaKey` 提供内存 LRU + TTL 缓存与并发合并，空结果不落缓存以便网络恢复后自动重试。
 */
internal class RelatedVideosRepository(
    private val catalogRepository: CatalogRepository,
    private val channelNavigation: ChannelNavigationRepository,
    private val animeRelations: AnimeSubjectRelationsClient,
    private val animeExplore: AnimeExploreRepository,
    private val bangumiClient: BangumiClient,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private data class CachedFeed(val feed: RelatedContentFeed, val savedAt: Long)

    private val inFlight = InFlightRequests<String, RelatedContentFeed>()
    private val cache = object : LinkedHashMap<String, CachedFeed>(MAX_CACHE_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedFeed>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    suspend fun load(
        detail: VideoDetail,
        kind: PlayerMediaKind,
        maxRecommendations: Int = DEFAULT_RECOMMENDATION_LIMIT,
    ): RelatedContentFeed {
        val cacheKey = "${detail.mediaKey}:${kind.name}:$maxRecommendations"
        synchronized(cache) {
            val hit = cache[cacheKey]
            if (hit != null && clock() - hit.savedAt in 0 until CACHE_TTL_MS) {
                return hit.feed
            }
        }
        return inFlight.run(cacheKey) {
            synchronized(cache) {
                val hit = cache[cacheKey]
                if (hit != null && clock() - hit.savedAt in 0 until CACHE_TTL_MS) {
                    return@run hit.feed
                }
            }
            val loaded = when (kind) {
                PlayerMediaKind.ANIME -> loadAnimeFeed(detail, maxRecommendations)
                PlayerMediaKind.MOVIE, PlayerMediaKind.TV, PlayerMediaKind.SHORT_DRAMA ->
                    loadCatalogFeed(detail, kind, maxRecommendations)
            }
            if (!loaded.isEmpty) {
                synchronized(cache) {
                    cache[cacheKey] = CachedFeed(loaded, clock())
                }
            }
            loaded
        }
    }

    private suspend fun loadAnimeFeed(detail: VideoDetail, maxRecommendations: Int): RelatedContentFeed = coroutineScope {
        val directSubjectId = parseBangumiSubjectId(detail.mediaKey)
        val stem = SeriesTitleExtractor.extractStem(detail.title) ?: SeriesTitleExtractor.cleanTitle(detail.title)
        val resolvedSubjectId = directSubjectId ?: resolveBangumiSubjectIdByTitle(detail.title, stem)

        val relatedDeferred = async {
            if (resolvedSubjectId != null) {
                safeList("anime.relatedSubjects", detail.mediaKey) { animeRelations.relatedSubjects(resolvedSubjectId) }
            } else {
                emptyList()
            }
        }
        val recsDeferred = async {
            if (resolvedSubjectId != null) {
                safeList("anime.recommendations", detail.mediaKey) {
                    animeRelations.subjectRecommendations(resolvedSubjectId, limit = maxOf(18, maxRecommendations + 6))
                }
            } else {
                emptyList()
            }
        }
        val stemSearchDeferred = async {
            if (resolvedSubjectId == null && stem.isNotBlank()) {
                safeList("anime.stemSearch", detail.mediaKey) { bangumiClient.search(stem) }
            } else {
                emptyList()
            }
        }

        val excluded = mutableSetOf(detail.mediaKey)
        resolvedSubjectId?.let { excluded += "$ANIME_KEY_PREFIX$it" }

        val currentYear = SeriesTitleExtractor.extractYearInt(detail.publishTime)
        val rawSeries = relatedDeferred.await().ifEmpty {
            CatalogRelatedScorer.extractSeriesFromCandidates(detail.title, currentYear, stemSearchDeferred.await(), excluded)
        }
        val seriesItems = rawSeries
            .filter { it.mediaKey.isNotBlank() && excluded.add(it.mediaKey) }
            .take(MAX_SERIES_ITEMS)

        val recommendationList = mutableListOf<VideoSummary>()
        fun appendUnique(items: Iterable<VideoSummary>) {
            for (item in items) {
                if (recommendationList.size >= maxRecommendations) break
                if (item.mediaKey.isNotBlank() && excluded.add(item.mediaKey)) {
                    recommendationList += item
                }
            }
        }

        appendUnique(recsDeferred.await())
        appendUnique(stemSearchDeferred.await())

        if (recommendationList.size < maxRecommendations) {
            for (genre in detail.genres.take(2)) {
                if (recommendationList.size >= maxRecommendations) break
                val browsed = safeList("anime.browseGenre($genre)", detail.mediaKey) {
                    bangumiClient.browse(
                        AnimeBrowseQuery(genre = genre, sort = AnimeBrowseSort.HEAT),
                        page = 1,
                    ).videos
                }
                appendUnique(CatalogRelatedScorer.deterministicOrder(detail.mediaKey, browsed))
            }
        }

        if (recommendationList.size < maxRecommendations) {
            val exploreFallback = safeList("anime.exploreRecommendations", detail.mediaKey) {
                animeExplore.recommendations(0).items.map(::exploreToSummary)
            }.ifEmpty {
                safeList("anime.exploreRanking", detail.mediaKey) {
                    animeExplore.ranking(0).items.map(::exploreToSummary)
                }
            }
            appendUnique(CatalogRelatedScorer.deterministicOrder(detail.mediaKey, exploreFallback))
        }

        RelatedContentFeed(seriesItems = seriesItems, recommendations = recommendationList)
    }

    private suspend fun loadCatalogFeed(
        detail: VideoDetail,
        kind: PlayerMediaKind,
        maxRecommendations: Int,
    ): RelatedContentFeed = coroutineScope {
        val excluded = mutableSetOf(detail.mediaKey)
        detail.languages.mapTo(excluded) { it.mediaKey }

        val currentYear = SeriesTitleExtractor.extractYearInt(detail.publishTime)
        val stem = SeriesTitleExtractor.extractStem(detail.title)
        val creators = SeriesTitleExtractor.extractPrimaryCreators(detail.director, detail.actor, maxTotal = 2)
        val channelId = resolveChannelId(detail, kind)

        val stemDeferred = async {
            if (stem != null) safeList("catalog.stemSearch", detail.mediaKey) { catalogRepository.searchVideos(stem) } else emptyList()
        }
        val creatorDeferred = async {
            if (creators.isNotEmpty()) {
                safeList("catalog.creatorSearch", detail.mediaKey) { catalogRepository.searchVideos(creators.first()) }
            } else {
                emptyList()
            }
        }
        val channelTagsDeferred = async {
            recallByChannelTags(channelId, detail, kind)
        }

        val stemHits = stemDeferred.await()
        val creatorHits = creatorDeferred.await()
        val tagHits = channelTagsDeferred.await()

        val allInitialCandidates = (stemHits + creatorHits + tagHits).distinctBy(VideoSummary::mediaKey)
        val seriesItems = CatalogRelatedScorer.extractSeriesFromCandidates(
            currentTitle = detail.title,
            currentYear = currentYear,
            candidates = allInitialCandidates,
            excludedKeys = excluded,
        ).take(MAX_SERIES_ITEMS)
        seriesItems.mapTo(excluded, VideoSummary::mediaKey)

        val creatorHitKeys = creatorHits.mapTo(hashSetOf(), VideoSummary::mediaKey)
        val stemHitKeys = stemHits.mapTo(hashSetOf(), VideoSummary::mediaKey)
        val pool = LinkedHashMap<String, VideoSummary>()
        for (item in allInitialCandidates) {
            if (item.mediaKey.isNotBlank() && item.mediaKey !in excluded) {
                pool.putIfAbsent(item.mediaKey, item)
            }
        }

        if (pool.size < maxRecommendations) {
            val fallbackPool = when (kind) {
                PlayerMediaKind.SHORT_DRAMA ->
                    safeList("catalog.shortDramaFallback", detail.mediaKey) { catalogRepository.getShortDramaPage(1, 24).videos }
                        .map { it.withDefaultMediaType("短剧") }
                PlayerMediaKind.MOVIE, PlayerMediaKind.TV, PlayerMediaKind.ANIME ->
                    safeList("catalog.hotFallback", detail.mediaKey) { catalogRepository.getHotVideos(refresh = false) }
            }
            for (item in fallbackPool) {
                if (item.mediaKey.isNotBlank() && item.mediaKey !in excluded) {
                    pool.putIfAbsent(item.mediaKey, item)
                }
            }
        }

        val targetGenres = detail.genres.map(String::trim).filter(String::isNotEmpty).toSet()
        val recommendations = CatalogRelatedScorer.rankCatalogCandidates(
            detail = detail,
            kind = kind,
            currentYear = currentYear,
            targetGenres = targetGenres,
            creators = creators.toSet(),
            creatorHitKeys = creatorHitKeys,
            stemHitKeys = stemHitKeys,
            candidates = pool.values,
            limit = maxRecommendations,
        )

        RelatedContentFeed(seriesItems = seriesItems, recommendations = recommendations)
    }

    private suspend fun recallByChannelTags(
        channelId: String,
        detail: VideoDetail,
        kind: PlayerMediaKind,
    ): List<VideoSummary> = coroutineScope {
        val defaultChannelMediaType = CatalogRelatedScorer.channelMediaTypeLabel(channelId)
        val channels = safeList("catalog.loadChannels", detail.mediaKey) { channelNavigation.loadChannels() }
        val channel = channels.firstOrNull { it.id == channelId }
        if (channel == null) {
            if (kind == PlayerMediaKind.SHORT_DRAMA) {
                val categories = safeList("catalog.shortDramaCategories", detail.mediaKey) {
                    catalogRepository.getShortDramaCategories()
                }
                val matched = categories.firstOrNull { cat -> detail.genres.any { it == cat.name } }
                if (matched != null) {
                    return@coroutineScope safeList("catalog.shortDramaCategoryPage", detail.mediaKey) {
                        catalogRepository.getShortDramaPage(matched, 1, 24).videos
                    }.map { it.withDefaultMediaType("短剧") }
                }
            }
            return@coroutineScope emptyList()
        }

        val usableTags = channel.tags.filter { it.classType == 1 && it.index in 0..5 }
        val matchedGenres = detail.genres.mapNotNull { genre ->
            usableTags.firstOrNull { it.name == genre || it.name.contains(genre) || genre.contains(it.name) }
        }.distinctBy(NavigationTag::id)
        val regionTag = detail.region?.trim()?.takeIf(String::isNotEmpty)?.let { region ->
            usableTags.firstOrNull { it.name == region }
        }

        val primaryGenre = matchedGenres.firstOrNull()
        val secondaryGenre = matchedGenres.getOrNull(1)
        val preciseTags = buildList {
            primaryGenre?.let(::add)
            if (regionTag != null && none { it.index == regionTag.index }) add(regionTag)
        }

        val primaryDeferred = async {
            if (preciseTags.isNotEmpty()) {
                safeList("catalog.filterPrimary", detail.mediaKey) {
                    channelNavigation.loadVideos(channelId, preciseTags, page = 1, size = 24).videos
                }
            } else if (regionTag != null) {
                safeList("catalog.filterRegion", detail.mediaKey) {
                    channelNavigation.loadVideos(channelId, listOf(regionTag), page = 1, size = 24).videos
                }
            } else {
                emptyList()
            }
        }
        val secondaryDeferred = async {
            when {
                secondaryGenre != null ->
                    safeList("catalog.filterSecondary", detail.mediaKey) {
                        channelNavigation.loadVideos(channelId, listOf(secondaryGenre), page = 1, size = 18).videos
                    }
                primaryGenre != null && preciseTags.size > 1 ->
                    safeList("catalog.filterBroadGenre", detail.mediaKey) {
                        channelNavigation.loadVideos(channelId, listOf(primaryGenre), page = 1, size = 18).videos
                    }
                else -> emptyList()
            }
        }
        (primaryDeferred.await() + secondaryDeferred.await())
            .distinctBy(VideoSummary::mediaKey)
            .map { it.withDefaultMediaType(defaultChannelMediaType) }
    }

    private suspend fun resolveBangumiSubjectIdByTitle(title: String, stem: String): Int? {
        val cleanTarget = SeriesTitleExtractor.cleanTitle(title)
        val hits = safeList("anime.resolveIdByTitle", title) { bangumiClient.search(cleanTarget) }
            .ifEmpty { safeList("anime.resolveIdByStem", title) { bangumiClient.search(stem) } }
        val matched = hits.firstOrNull { SeriesTitleExtractor.cleanTitle(it.title).equals(cleanTarget, ignoreCase = true) }
            ?: hits.firstOrNull()
        return matched?.mediaKey?.let(::parseBangumiSubjectId)
    }

    private fun resolveChannelId(detail: VideoDetail, kind: PlayerMediaKind): String {
        val type = detail.typeName.orEmpty()
        return when {
            kind == PlayerMediaKind.SHORT_DRAMA -> SHORT_DRAMA_CHANNEL_ID
            type.contains("综艺") -> "5"
            type.contains("动漫") || type.contains("动画") -> "6"
            kind == PlayerMediaKind.MOVIE -> "3"
            else -> "4"
        }
    }

    private fun parseBangumiSubjectId(mediaKey: String): Int? =
        mediaKey.takeIf { it.startsWith(ANIME_KEY_PREFIX) }
            ?.removePrefix(ANIME_KEY_PREFIX)
            ?.toIntOrNull()
            ?.takeIf { it > 0 }

    private fun exploreToSummary(subject: AnimeExploreSubject): VideoSummary = VideoSummary(
        mediaKey = subject.mediaKey,
        title = subject.title,
        coverUrl = AnimeSubjectRelationsClient.upgradeCoverToPortrait(subject.coverUrl),
        videoType = 2,
        score = subject.score,
        contentType = subject.genre,
        mediaType = "番剧",
        releaseDate = subject.releaseDate,
        year = subject.releaseDate?.take(4),
        updateStatus = subject.episodeCount?.takeIf { it > 0 }?.let { "共 ${it} 集" },
    )

    private suspend inline fun <T> safeList(stage: String, mediaKey: String, block: () -> List<T>): List<T> = try {
        block()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        logger.warning("Related recall stage '$stage' failed for '$mediaKey': ${error.javaClass.simpleName}")
        emptyList()
    }

    companion object {
        private val logger = Logger.getLogger(RelatedVideosRepository::class.java.name)
        const val DEFAULT_RECOMMENDATION_LIMIT = 12
        const val MAX_SERIES_ITEMS = 16
        private const val MAX_CACHE_ENTRIES = 48
        private const val CACHE_TTL_MS = 15 * 60_000L
    }
}
