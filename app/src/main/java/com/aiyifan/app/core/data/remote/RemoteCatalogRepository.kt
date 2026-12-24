package com.aiyifan.app.core.data.remote

import com.aiyifan.app.core.data.FavoriteStore
import com.aiyifan.app.core.data.InMemoryFavoriteStore
import com.aiyifan.app.core.data.CatalogRepository
import com.aiyifan.app.core.data.HistoryKind
import com.aiyifan.app.core.data.HomeFeedSnapshot
import com.aiyifan.app.core.data.HomeFeedSnapshotStore
import com.aiyifan.app.core.data.HomeVideoPage
import com.aiyifan.app.core.data.InMemoryWatchHistoryStore
import com.aiyifan.app.core.data.SearchResultCache
import com.aiyifan.app.core.data.WatchHistoryStore
import com.aiyifan.app.core.model.Category
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.FavoriteVideo
import com.aiyifan.app.core.model.PlaybackLanguage
import com.aiyifan.app.core.model.SearchSuggestion
import com.aiyifan.app.core.model.ShortDramaCategory
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.model.VideoSummary
import com.aiyifan.app.core.model.WatchHistory
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

internal class CatalogRegionException(message: String) : IllegalStateException(message)

private fun HttpResponse.catalogFailure(message: String): IllegalStateException =
    if (code == 403 && runCatching { JSONObject(body).optInt("error_code") }.getOrNull() == 1009) {
        CatalogRegionException(message)
    } else {
        IllegalStateException(message)
    }

internal class RemoteCatalogRepository(
    // 默认值必须是全 App 共享的那个 fetcher：漏传参数时也要保持连接复用，
    // 不能让「各建一个实例」悄悄退化成每次重建 TCP+TLS。
    private val fetcher: HttpFetcher = SharedHttpFetcher.get(),
    private val configResolver: RemoteConfigResolver = RemoteConfigResolver(fetcher),
    private val historyStore: WatchHistoryStore = InMemoryWatchHistoryStore(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val favoriteStore: FavoriteStore = InMemoryFavoriteStore(),
    private val channelNavigationRepository: ChannelNavigationRepository =
        ChannelNavigationRepository(fetcher = fetcher, resolver = configResolver, clock = clock),
    private val historyDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
    private val snapshotStore: HomeFeedSnapshotStore? = null,
) : CatalogRepository {
    private val historyWrites = CoroutineScope(historyDispatcher + kotlinx.coroutines.SupervisorJob())

    private val cacheLock = Mutex()
    private val detailRequests = InFlightRequests<String, VideoDetail>()
    private val snapshotLock = Mutex()
    private val pageCache = CatalogPageCache(clock)
    private val searchCache = SearchResultCache(clock)
    private val playbackUrlCache = PlaybackUrlCache(clock)
    private val inFlightPlayback = InFlightRequests<String, Episode>()

    @Volatile
    private var cachedSections: List<TripDataHomeSection>? = null

    @Volatile
    private var cachedCategories: List<Category>? = null

    private val detailCache = VideoDetailCache(clock)
    private val historyListeners = java.util.concurrent.CopyOnWriteArraySet<(Set<String>?) -> Unit>()

    override suspend fun getShortDramaPage(page: Int, size: Int): HomeVideoPage =
        cachedShortDramaPage(page, size, refresh = false)

    override suspend fun refreshShortDramaPage(size: Int): HomeVideoPage =
        cachedShortDramaPage(1, size, refresh = true)

    override suspend fun getShortDramaCategories(refresh: Boolean): List<ShortDramaCategory> =
        channelNavigationRepository.loadChannels(requiredChannelId = SHORT_DRAMA_CHANNEL_ID.takeIf { refresh })
            .firstOrNull { it.id == SHORT_DRAMA_CHANNEL_ID }
            ?.tags
            .orEmpty()
            .distinctBy { it.id }
            .map { ShortDramaCategory(it.id, it.name, it.classType, it.index, it.subId) }

    override suspend fun getShortDramaPage(
        category: ShortDramaCategory,
        page: Int,
        size: Int,
    ): HomeVideoPage {
        require(page > 0 && size > 0)
        return pageCache.get("short-drama:${category.id}", "$page:$size") {
            val tag = NavigationTag(category.id, category.name, category.classType, category.index, category.subId)
            channelNavigationRepository.loadVideos(SHORT_DRAMA_CHANNEL_ID, tag, page, size)
        }
    }

    override suspend fun refreshShortDramaPage(category: ShortDramaCategory, size: Int): HomeVideoPage {
        require(size > 0)
        return pageCache.get("short-drama:${category.id}", "1:$size", refresh = true) {
            val tag = NavigationTag(category.id, category.name, category.classType, category.index, category.subId)
            channelNavigationRepository.loadVideos(SHORT_DRAMA_CHANNEL_ID, tag, 1, size)
        }
    }

    private suspend fun cachedShortDramaPage(page: Int, size: Int, refresh: Boolean): HomeVideoPage {
        require(page > 0 && size > 0)
        return pageCache.get("short-drama", "$page:$size", refresh) { fetchShortDramaPage(page, size) }
    }

    private suspend fun fetchShortDramaPage(page: Int, size: Int): HomeVideoPage {
        val baseUrl = configResolver.resolveBaseUrl()
        val body = JSONObject().put("page", page.toString()).put("size", size.toString()).put("titleid", "8")
        val response = fetcher.postJson("${baseUrl}api/Home/GetRelativeVideos", body.toString())
        check(response.code in 200..299) { "Short drama request failed: ${response.code}" }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        return ShortDramaPageParser.parse(response.body, page)
    }

    override suspend fun refreshVideoDetail(mediaKey: String): VideoDetail =
        detailRequests.run(mediaKey, reuseResult = false) {
            fetchVideoDetail(mediaKey, strictEpisodes = true).also { detailCache.put(it) }
        }

    private suspend fun fetchVideoDetail(mediaKey: String, strictEpisodes: Boolean = false): VideoDetail {
        val baseUrl = configResolver.resolveBaseUrl()
        val response = fetcher.get(buildUrl(baseUrl, "api/Video/VideoDetails", mapOf("mediaKey" to mediaKey)))
        check(response.code in 200..299) { "VideoDetails failed: ${response.code}" }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (strictEpisodes) validateEpisodePayload(response.body)
        return parseVideoDetail(response.body).also {
            check(it.mediaKey == mediaKey && it.title.isNotBlank()) { "Invalid detail response" }
        }
    }

    private fun validateEpisodePayload(payload: String) {
        val detail = JSONObject(payload).optJSONObject("data")?.optJSONObject("detailInfo")
            ?: throw IllegalStateException("Missing detailInfo")
        val episodes = detail.optJSONArray("episodes")
            ?: throw IllegalStateException("Missing episodes array")
        val keys = mutableSetOf<String>()
        for (index in 0 until episodes.length()) {
            val episode = episodes.optJSONObject(index)
                ?: throw IllegalStateException("Invalid episode entry")
            val key = RemoteTextNormalizer.optional(episode.opt("episodeKey") as? String)
            check(key != null && keys.add(key)) { "Invalid episode identity" }
        }
    }

    override suspend fun checkFavoriteUpdates(mediaKey: String, force: Boolean) {
        val generation = favoriteStore.generation(mediaKey) ?: return
        val snapshot = favoriteStore.tracking(mediaKey)
        if (!force && snapshot != null && clock() - snapshot.checkedAt in 0 until 15 * 60_000L) return
        val detail = refreshVideoDetail(mediaKey)
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        favoriteStore.update(detail, clock(), generation)
    }

    internal fun notifyHistoryChanged() = historyListeners.forEach { it(null) }

    override fun getFavoriteTracking(mediaKey: String) = favoriteStore.tracking(mediaKey)
    override fun removeFavorite(mediaKey: String) = favoriteStore.remove(mediaKey)
    override fun removeFavorites(mediaKeys: Set<String>) = favoriteStore.removeAll(mediaKeys)
    override fun markFavoriteEpisodesKnown(detail: VideoDetail) {
        if (detailCache.isCurrent(detail)) favoriteStore.markKnown(detail)
    }
    override fun addHistoryListener(listener: (Set<String>?) -> Unit): () -> Unit {
        historyListeners.add(listener)
        return { historyListeners.remove(listener) }
    }
    override fun removeHistory(mediaKeys: Set<String>) {
        enqueueHistoryWrite(mediaKeys) { historyStore.remove(mediaKeys) }
    }

    override suspend fun getCategories(): List<Category> = ensureCategories()

    override suspend fun getHomeVideos(categoryId: String): List<VideoSummary> =
        ensureSections().let { sections ->
            sections.firstOrNull { it.name == categoryId }?.videos
                ?: sections.firstOrNull()?.videos.orEmpty()
        }

    override suspend fun getHomeVideoPage(
        category: Category,
        page: Int,
        size: Int,
    ): HomeVideoPage {
        require(page > 0) { "Page must be positive" }
        require(size > 0) { "Page size must be positive" }
        return pageCache.get("home:${category.id}", "$page:$size") { fetchHomeVideoPage(category, page, size) }
    }

    override suspend fun refreshHomeVideoPage(category: Category, size: Int): HomeVideoPage {
        require(size > 0)
        return pageCache.get("home:${category.id}", "1:$size", refresh = true) {
            fetchHomeVideoPage(category, 1, size)
        }
    }

    private suspend fun fetchHomeVideoPage(category: Category, page: Int, size: Int): HomeVideoPage {
        if (category.type == 2) return channelNavigationRepository.loadShortVideoChannel(category.id, page, size)
        val baseUrl = configResolver.resolveBaseUrl()
        val payload = JSONObject()
            .put("page", page.toString())
            .put("size", size.toString())
            .put("titleid", category.id)
        val response = fetcher.postJson(
            "${baseUrl}api/Home/GetRelativeVideos",
            payload.toString(),
        )
        if (response.code !in 200..299) {
            throw response.catalogFailure("Home page request failed: ${response.code}")
        }
        val root = JSONObject(response.body)
        check(!root.has("ret") || root.optInt("ret") == 200) { "Home page service rejected request" }
        val sections = checkNotNull(root.optJSONObject("data")?.optJSONArray("list")) { "Missing home page list" }
        val videos = if (category.type == 0) {
            TripDataHomeParser.parse(sections).flatMap(TripDataHomeSection::videos)
                .distinctBy(VideoSummary::mediaKey)
        } else {
            TripDataHomeParser.parseSection(sections, category.name)
        }
        return HomeVideoPage(
            videos = videos,
            hasMore = if (category.type == 0) videos.size >= size else videos.isNotEmpty(),
            banners = if (page == 1) TripDataHomeParser.parseBanners(sections, videos) else emptyList(),
        )
    }

    override suspend fun loadCardReleaseDates(
        channelId: String,
        page: Int,
        videos: List<VideoSummary>,
        size: Int,
    ): Map<String, String> {
        val missing = videos.filter { it.releaseDate.isNullOrBlank() }.mapTo(hashSetOf(), VideoSummary::mediaKey)
        if (missing.isEmpty()) return emptyMap()
        return try {
            channelNavigationRepository.loadVideos(channelId, emptyList(), page, size).videos
                .mapNotNull { video ->
                    video.releaseDate?.takeIf { video.mediaKey in missing }?.let { video.mediaKey to it }
                }.toMap()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            android.util.Log.w("RemoteCatalog", "Could not load card dates for channel $channelId", error)
            emptyMap()
        }
    }
    override suspend fun refreshHome() {
        cacheLock.withLock {
            cachedSections = fetchHomeSections()
            cachedCategories = null
        }
    }

    override suspend fun getHotVideos(refresh: Boolean): List<VideoSummary> = ensureSections(refresh)
        .flatMap { it.videos }
        .distinctBy { it.mediaKey }
        .sortedByDescending { it.playCount }

    override suspend fun searchVideos(keyword: String): List<VideoSummary> {
        val query = keyword.trim()
        if (query.isEmpty()) return emptyList()
        return try {
            searchCache.get(query) { searchRemoteVideos(query) }
        } catch (exception: Exception) {
            if (exception is kotlinx.coroutines.CancellationException) throw exception
            searchCachedVideos(query).ifEmpty { throw exception }
        }
    }

    override suspend fun searchSuggestions(keyword: String): List<SearchSuggestion> {
        val query = keyword.trim()
        if (query.isEmpty()) return emptyList()
        return try {
            val baseUrl = configResolver.resolveBaseUrl()
            val response = fetcher.get(buildUrl(baseUrl, "api/Home/GetKeyWord", mapOf("keyword" to query)))
            if (response.code !in 200..299) throw IllegalStateException("Suggest failed: ${response.code}")
            parseSearchSuggestions(response.body)
        } catch (exception: Exception) {
            if (exception is kotlinx.coroutines.CancellationException) throw exception
            localSuggestionFallback(query).ifEmpty { throw exception }
        }
    }

    override suspend fun getVideoDetail(mediaKey: String): VideoDetail {
        detailCache.get(mediaKey)?.let { return it }
        return detailRequests.run(mediaKey) {
            detailCache.get(mediaKey) ?: fetchVideoDetail(mediaKey).also { detailCache.put(it) }
        }
    }

    override suspend fun resolvePlayback(
        detail: VideoDetail,
        episode: Episode,
        forceRefresh: Boolean,
    ): Episode {
        if (!forceRefresh && !episode.mediaUrl.isNullOrBlank()) {
            return episode
        }
        val requestKey = "${detail.mediaKey}|${episode.episodeKey}|${episode.uniqueId}|${episode.resolution}"
        return inFlightPlayback.run(requestKey, reuseResult = !forceRefresh) {
            if (forceRefresh) {
                // 旧地址已判定失效，强刷失败也不能让后续点集继续命中。
                playbackUrlCache.remove(detail, episode)
            } else {
                playbackUrlCache.get(detail, episode)?.let { return@run it }
            }
            fetchPlayback(detail, episode, episode.resolution, clearUrl = forceRefresh).also { resolved ->
                playbackUrlCache.put(detail, episode, resolved)
            }
        }
    }

    private suspend fun fetchPlayback(
        detail: VideoDetail,
        episode: Episode,
        requestedResolution: String?,
        clearUrl: Boolean = false,
    ): Episode {
        val unresolved = if (clearUrl) episode.copy(mediaUrl = null) else episode
        return try {
            val baseUrl = configResolver.resolveBaseUrl()
            val response = fetcher.get(
                buildUrl(
                    baseUrl,
                    "api/Video/getPlayData",
                    linkedMapOf(
                        "mediaKey" to detail.mediaKey,
                        "videoId" to episode.uniqueId.toString(),
                        "resolution" to episode.resolution.orEmpty(),
                        "liveLine" to "",
                        "subtitlePrefer" to "",
                        "videoType" to detail.videoType.toString(),
                    ),
                ),
            )
            if (response.code !in 200..299) {
                throw IllegalStateException("getPlayData failed: ${response.code}")
            }
            parsePlayableEpisode(response.body, unresolved, requestedResolution)
        } catch (error: Throwable) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            unresolved
        }
    }

    override suspend fun resolveDownload(detail: VideoDetail, episode: Episode): Episode {
        val baseUrl = configResolver.resolveBaseUrl()
        val response = fetcher.get(
            buildUrl(
                baseUrl,
                "api/Video/getPlayData",
                linkedMapOf(
                    "mediaKey" to detail.mediaKey,
                    "videoId" to episode.uniqueId.toString(),
                    "resolution" to episode.resolution.orEmpty(),
                    "liveLine" to "",
                    "subtitlePrefer" to "",
                    "videoType" to detail.videoType.toString(),
                ),
            ),
        )
        if (response.code !in 200..299) throw IllegalStateException("getPlayData failed: ${response.code}")
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        return parsePlayableEpisodeStrict(response.body, episode, episode.resolution)
    }

    override fun saveHistory(detail: VideoDetail, episode: Episode, progressMs: Long, durationMs: Long) {
        val record = WatchHistory(
            mediaKey = detail.mediaKey,
            episodeKey = episode.episodeKey,
            title = detail.title,
            coverUrl = detail.coverUrl,
            videoType = detail.videoType,
            progressMs = progressMs,
            durationMs = durationMs,
            updatedAt = clock(),
            episodeTitle = episode.episodeTitle,
        )
        enqueueHistoryWrite(setOf(detail.mediaKey)) { historyStore.save(record) }
    }

    override suspend fun getHistory(): List<WatchHistory> = withContext(historyDispatcher) { historyStore.getHistory() }

    override suspend fun historyCount(kind: HistoryKind): Int =
        withContext(historyDispatcher) { historyStore.historyCount(kind) }

    override suspend fun recentHistory(limit: Int, kind: HistoryKind, hiddenAt: Map<String, Long>): List<WatchHistory> =
        withContext(historyDispatcher) { historyStore.recentHistory(limit, kind, hiddenAt) }

    override suspend fun episodeHistories(mediaKey: String): List<WatchHistory> =
        withContext(historyDispatcher) { historyStore.episodeHistories(mediaKey) }

    override suspend fun episodeHistories(mediaKeys: Set<String>): List<WatchHistory> =
        withContext(historyDispatcher) { historyStore.episodeHistories(mediaKeys) }

    override suspend fun getEpisodeHistory(mediaKey: String, episodeKey: String): WatchHistory? =
        withContext(historyDispatcher) { historyStore.getEpisodeHistory(mediaKey, episodeKey) }

    override suspend fun latestHistory(mediaKeys: Set<String>): Map<String, WatchHistory> =
        withContext(historyDispatcher) { historyStore.latestHistory(mediaKeys) }

    private fun enqueueHistoryWrite(changedKeys: Set<String>?, write: () -> Unit) {
        historyWrites.launch {
            try {
                write()
                historyListeners.forEach { it(changedKeys) }
            } catch (error: android.database.sqlite.SQLiteException) {
                android.util.Log.e("WatchHistory", "Could not persist watch history", error)
            }
        }
    }

    override fun clearHistory() {
        enqueueHistoryWrite(null) { historyStore.clear() }
    }

    override fun toggleFavorite(detail: VideoDetail): Boolean = favoriteStore.toggle(detail, clock())

    override fun isFavorite(mediaKey: String): Boolean = favoriteStore.generation(mediaKey) != null

    override fun getFavorites(): List<FavoriteVideo> = favoriteStore.favorites()

    private suspend fun ensureSections(refresh: Boolean = false): List<TripDataHomeSection> {
        if (!refresh) cachedSections?.let { return it }
        return cacheLock.withLock {
            if (!refresh) cachedSections?.let { return@withLock it }
            fetchHomeSections().also { parsed ->
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                cachedSections = parsed
            }
        }
    }

    override suspend fun peekHomeFeedSnapshot(): HomeFeedSnapshot? =
        snapshotLock.withLock { withContext(Dispatchers.IO) { snapshotStore?.read() } }

    override suspend fun rememberHomeFeedSnapshot(
        categories: List<Category>,
        categoryId: String,
        page: HomeVideoPage,
    ) {
        val store = snapshotStore ?: return
        snapshotLock.withLock {
            withContext(Dispatchers.IO) {
                try {
                    store.write(categories, categoryId, page, clock())
                } catch (error: java.io.IOException) {
                    android.util.Log.w("RemoteCatalog", "Could not save the home feed snapshot", error)
                }
            }
        }
    }

    private suspend fun ensureCategories(): List<Category> {
        cachedCategories?.let { return it }
        return cacheLock.withLock {
            cachedCategories?.let { return@withLock it }
            fetchCategories().also { parsed ->
                cachedCategories = parsed.takeIf { it.isNotEmpty() }
            }
        }
    }

    private suspend fun fetchCategories(): List<Category> {
        val baseUrl = configResolver.resolveBaseUrl()
        val response = fetcher.postJson("${baseUrl}api/List/NavigationBar", "{}")
        if (response.code !in 200..299) {
            throw response.catalogFailure("Navigation request failed: ${response.code}")
        }
        val root = JSONObject(response.body)
        check(!root.has("ret") || root.optInt("ret") == 200) { "Navigation service rejected request" }
        val items = root.optJSONObject("data")?.optJSONArray("list")
            ?: throw IllegalStateException("Missing navigation list")
        return buildList {
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                val type = item.optInt("type", -1)
                if (type !in 1..2) continue
                val id = item.optionalRemoteText("categoryId") ?: continue
                val name = item.optionalRemoteText("name") ?: continue
                add(
                    Category(
                        id = id,
                        name = name,
                        type = type,
                        styleType = item.optInt("styleType"),
                    ),
                )
            }
        }
    }

    private suspend fun fetchHomeSections(): List<TripDataHomeSection> {
        val baseUrl = configResolver.resolveBaseUrl()
        val response = fetcher.get("${baseUrl}api/List/Index")
        if (response.code !in 200..299) {
            throw IllegalStateException("Home request failed: ${response.code}")
        }
        val root = JSONObject(response.body)
        check(!root.has("ret") || root.optInt("ret") == 200) { "Home service rejected request" }
        check(root.optJSONObject("data")?.optJSONArray("list") != null) { "Missing home list" }
        return TripDataHomeParser.parse(response.body)
    }

    private fun parseVideoDetail(payload: String): VideoDetail {
        val detailInfo = JSONObject(payload)
            .optJSONObject("data")
            ?.optJSONObject("detailInfo")
            ?: throw IllegalStateException("Missing detailInfo")
        val episodes = parseEpisodes(detailInfo.optJSONArray("episodes"))
        val languages = buildList {
            val languageList = JSONObject(payload)
                .optJSONObject("data")
                ?.optJSONArray("languageList")
                ?: JSONArray()
            for (index in 0 until languageList.length()) {
                val item = languageList.optJSONObject(index) ?: continue
                val name = item.optionalRemoteText("name")
                val mediaKey = item.optionalRemoteText("mediaKey")
                if (name != null && mediaKey != null) {
                    add(PlaybackLanguage(mediaKey = mediaKey, name = name))
                }
            }
        }
        return VideoDetail(
            mediaKey = detailInfo.optionalRemoteText("mediaKey").orEmpty(),
            title = detailInfo.optionalRemoteText("title").orEmpty(),
            coverUrl = detailInfo.optionalRemoteText("coverImgUrl").orEmpty(),
            videoType = detailInfo.optInt("videoType"),
            typeName = detailInfo.optionalRemoteText("typeName"),
            genres = detailInfo.parseGenres(),
            region = detailInfo.optionalRemoteText("regional"),
            language = detailInfo.optionalRemoteText("lang"),
            score = detailInfo.optionalRemoteText("score"),
            totalEpisodes = detailInfo.optInt("serialCount").takeIf { it > 0 } ?: episodes.size,
            director = detailInfo.optionalRemoteText("director"),
            actor = detailInfo.optionalRemoteText("actor") ?: detailInfo.optionalRemoteText("starring"),
            introduce = detailInfo.optionalRemoteText("introduce"),
            playCount = detailInfo.optInt("playCount"),
            comments = detailInfo.optInt("comments"),
            shareCount = detailInfo.optInt("shareCount"),
            publishTime = detailInfo.optionalRemoteText("publishTime"),
            updateMsg = detailInfo.optionalRemoteText("updateStatus"),
            commentEnabled = detailInfo.optInt("commentStatus", 0) == 0,
            episodes = episodes,
            languages = languages,
        )
    }

    /**
     * `cidMapper` 是上游的题材串，用全角中点分隔，例如「剧情·悬疑·横屏」。
     * 其中「横屏 / 竖屏」描述画面方向而不是题材，展示前需要剔除。
     */
    private fun JSONObject.parseGenres(): List<String> =
        optionalRemoteText("cidMapper")
            .orEmpty()
            .split('·', '・', '|', '/')
            .map(String::trim)
            .filter { it.isNotEmpty() && it !in SCREEN_ORIENTATION_TAGS }
            .distinct()

    private fun parseEpisodes(items: JSONArray?): List<Episode> =
        buildList {
            if (items == null) return@buildList
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                val episodeKey = item.optionalRemoteText("episodeKey").orEmpty()
                if (episodeKey.isBlank()) continue
                add(
                    Episode(
                        episodeKey = episodeKey,
                        episodeTitle = item.optionalRemoteText("episodeTitle") ?: "${index + 1}",
                        uniqueId = item.optInt("episodeId"),
                        mediaUrl = item.optionalRemoteText("mediaUrl"),
                        resolution = item.optionalRemoteText("resolution"),
                        lang = item.optionalRemoteText("lang"),
                        duration = null,
                        opSecond = item.optionalRemoteSecond("opSecond"),
                        epSecond = item.optionalRemoteSecond("epSecond"),
                    ),
                )
            }
        }

    private fun parsePlayableEpisode(
        payload: String,
        fallbackEpisode: Episode,
        requestedResolution: String?,
    ): Episode {
        val items = JSONObject(payload)
            .optJSONObject("data")
            ?.optJSONArray("list")
            ?: JSONArray()
        val playable = mutableListOf<JSONObject>()
        for (index in 0 until items.length()) {
            val item = items.optJSONObject(index) ?: continue
            if (item.optionalRemoteText("resolution") != null && item.optionalRemoteText("mediaUrl") != null) {
                playable += item
            }
        }
        val chosen = playable.firstOrNull { it.optionalRemoteText("resolution") == requestedResolution }
            ?: playable.firstOrNull { it.optBoolean("isDefault") }
            ?: playable.firstOrNull()
            ?: return fallbackEpisode
        return fallbackEpisode.copy(
            mediaUrl = chosen.optionalRemoteText("mediaUrl"),
            resolution = chosen.optionalRemoteText("resolution"),
            lang = chosen.optionalRemoteText("lang") ?: fallbackEpisode.lang,
            opSecond = chosen.optionalRemoteSecond("opSecond") ?: fallbackEpisode.opSecond,
            epSecond = chosen.optionalRemoteSecond("epSecond") ?: fallbackEpisode.epSecond,
        )
    }

    private fun parsePlayableEpisodeStrict(payload: String, fallbackEpisode: Episode, requestedResolution: String?): Episode {
        val root = JSONObject(payload)
        check(!root.has("ret") || root.optInt("ret") == 200) { "Playback service rejected request" }
        val items = root.optJSONObject("data")?.optJSONArray("list")
            ?: throw IllegalStateException("Missing playback list")
        val playable = buildList {
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                val url = item.optionalRemoteText("mediaUrl")?.trim().orEmpty()
                val resolution = item.optionalRemoteText("resolution")?.trim()
                val uri = runCatching { java.net.URI(url) }.getOrNull()
                val scheme = uri?.scheme?.lowercase()
                if (resolution != null && url.isNotBlank() && (scheme == "https" || scheme == "http") && !uri.host.isNullOrBlank()) {
                    add(item)
                }
            }
        }
        val httpsPlayable = playable.filter {
            runCatching { java.net.URI(it.getString("mediaUrl").trim()).scheme?.lowercase() == "https" }.getOrDefault(false)
        }
        val candidates = httpsPlayable.ifEmpty {
            playable.filter { item ->
                val host = runCatching { java.net.URI(item.getString("mediaUrl").trim()).host }.getOrNull()
                !host.isNullOrBlank() && isCleartextPermitted(host)
            }
        }
        val chosen = candidates.firstOrNull { it.optionalRemoteText("resolution") == requestedResolution }
            ?: candidates.firstOrNull { it.optBoolean("isDefault") }
            ?: candidates.firstOrNull()
            ?: throw IllegalStateException("No playable download source")
        return fallbackEpisode.copy(
            mediaUrl = chosen.getString("mediaUrl").trim(),
            resolution = chosen.optionalRemoteText("resolution"),
            lang = chosen.optionalRemoteText("lang") ?: fallbackEpisode.lang,
            opSecond = chosen.optionalRemoteSecond("opSecond") ?: fallbackEpisode.opSecond,
            epSecond = chosen.optionalRemoteSecond("epSecond") ?: fallbackEpisode.epSecond,
        )
    }

    private fun isCleartextPermitted(host: String): Boolean = runCatching {
        android.security.NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(host)
    }.getOrDefault(true)

    private suspend fun searchRemoteVideos(query: String): List<VideoSummary> {
        val baseUrl = configResolver.resolveBaseUrl()
        val response = fetcher.postForm(
            "${baseUrl}api/List/GetTitleGetData",
            mapOf("SearchCriteria" to query),
        )
        if (response.code !in 200..299) throw response.catalogFailure("Search failed: ${response.code}")
        val payload = JSONObject(response.body)
        if (payload.optInt("ret", 200) != 200) throw IllegalStateException("Search service returned an error")
        return parseSearchVideos(payload)
    }

    private fun searchCachedVideos(query: String): List<VideoSummary> = cachedSections.orEmpty()
        .flatMap { it.videos }
        .distinctBy { it.mediaKey }
        .filter { video -> video.matchesSearch(query) }

    private fun parseSearchVideos(payload: JSONObject): List<VideoSummary> {
        val data = payload.opt("data")
        val items = when (data) {
            is JSONArray -> data
            is JSONObject -> data.optJSONArray("list")
                ?: data.optJSONArray("videoList")
                ?: data.optJSONArray("items")
                ?: throw IllegalStateException("Missing search list")
            else -> throw IllegalStateException("Missing search data")
        }
        return buildList {
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                val mediaKey = item.optionalRemoteText("mediaKey").orEmpty().ifBlank {
                    item.optionalRemoteText("videoKey").orEmpty()
                }
                if (mediaKey.isBlank()) continue
                val publishTime = item.optionalRemoteText("publishTime").orEmpty()
                add(
                    VideoSummary(
                        mediaKey = mediaKey,
                        episodeKey = item.optionalRemoteText("episodeKey"),
                        title = item.optionalRemoteText("title").orEmpty(),
                        coverUrl = item.optionalRemoteText("coverImgUrl").orEmpty(),
                        videoType = item.optInt("videoType", item.optInt("type", 0)),
                        contentType = item.optionalRemoteText("contentType") ?: item.optionalRemoteText("typeName"),
                        mediaType = item.optionalRemoteText("mediaType"),
                        score = item.optionalRemoteText("score"),
                        playCount = item.optInt("playCount"),
                        updateStatus = item.optionalRemoteText("updateStatus"),
                        year = publishTime.takeIf { it.length >= 4 }?.take(4),
                        releaseDate = publishTime.takeIf(String::isNotBlank),
                        area = item.optionalRemoteText("regional"),
                        actor = item.optionalRemoteText("actor"),
                        director = item.optionalRemoteText("director"),
                        episodePreviews = parseEpisodePreviews(item.optJSONArray("episodes")),
                    ),
                )
            }
        }
    }

    private fun parseEpisodePreviews(items: JSONArray?): List<Episode> =
        parseEpisodes(items).take(6)

    private fun JSONObject.optionalRemoteText(key: String): String? =
        RemoteTextNormalizer.optional(optString(key))

    private fun JSONObject.optionalRemoteSecond(key: String): Long? =
        opt(key)?.toString()?.toLongOrNull()?.takeIf { it in 0L..MAX_PLAYBACK_SECOND }

    private fun parseSearchSuggestions(payload: String): List<SearchSuggestion> {
        val root = JSONObject(payload)
        check(!root.has("ret") || root.optInt("ret") == 200) { "Suggestion service rejected request" }
        val data = root.opt("data")
        val items = when (data) {
            is JSONArray -> data
            is JSONObject -> data.optJSONArray("list") ?: data.optJSONArray("items")
                ?: throw IllegalStateException("Missing suggestion list")
            else -> throw IllegalStateException("Missing suggestion data")
        }
        return buildList {
            for (index in 0 until items.length()) {
                val item = items.opt(index)
                val value = when (item) {
                    is String -> item
                    is JSONObject -> item.optString("keyword")
                        .ifBlank { item.optString("name") }
                        .ifBlank { item.optString("title") }
                    else -> ""
                }.trim()
                if (value.isNotBlank()) add(SearchSuggestion(value))
            }
        }.distinctBy { it.keyword }.take(8)
    }

    private fun localSuggestionFallback(query: String): List<SearchSuggestion> =
        cachedSections.orEmpty()
            .flatMap { it.videos }
            .flatMap { video -> listOf(video.title, video.actor.orEmpty(), video.director.orEmpty()) }
            .filter { value -> value.contains(query, ignoreCase = true) }
            .distinct()
            .take(8)
            .map(::SearchSuggestion)

    private fun VideoSummary.matchesSearch(query: String): Boolean =
        title.contains(query, ignoreCase = true) ||
            contentType.orEmpty().contains(query, ignoreCase = true) ||
            mediaType.orEmpty().contains(query, ignoreCase = true) ||
            area.orEmpty().contains(query, ignoreCase = true) ||
            year.orEmpty().contains(query, ignoreCase = true) ||
            actor.orEmpty().contains(query, ignoreCase = true) ||
            director.orEmpty().contains(query, ignoreCase = true)

    private fun buildUrl(baseUrl: String, path: String, params: Map<String, String>): String {
        if (params.isEmpty()) return "$baseUrl$path"
        val query = params.entries.joinToString("&") { (key, value) ->
            "${encode(key)}=${encode(value)}"
        }
        return "$baseUrl$path?$query"
    }

    private fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())

    private companion object {
        const val DEFAULT_REGION = "cn"
        const val MAX_PLAYBACK_SECOND = Long.MAX_VALUE / 1_000L

        /** `cidMapper` 里描述画面方向的项，不属于题材。 */
        val SCREEN_ORIENTATION_TAGS = setOf("横屏", "竖屏", "横版", "竖版")
    }
}
