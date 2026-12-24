package com.aiyifan.app.feature.search

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aiyifan.app.BuildConfig
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.data.ShortDramaDiscovery
import com.aiyifan.app.core.data.anime.AnimeConfigMissing
import com.aiyifan.app.core.data.anime.AnimeExploreSubject
import com.aiyifan.app.core.data.anime.AnimeSearchResult
import com.aiyifan.app.core.data.anime.AnimeSearchSource
import com.aiyifan.app.core.data.anime.BANGUMI_SOURCE_ID
import com.aiyifan.app.core.model.VideoSummary
import com.aiyifan.app.core.ui.SearchPageState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal enum class SearchScope {
    ALL,
    VIDEO,
    ANIME,
    SHORT_DRAMA,
}

internal data class AllScopeSearchSnapshot(
    val results: List<VideoSummary>,
    val animeSource: AnimeSearchSource? = null,
    val completed: Boolean = false,
    val failure: Exception? = null,
)

/**
 * 并发聚合「全部」搜索的多数据源：
 * - 任一数据源先返回非空结果时立即通过 [onProgress] 渐进推送，避免被不可达数据源的长超时拖慢；
 * - 按到达顺序去重合并，防止后到达的数据源把顶部结果顶下去造成误点；
 * - 只要至少一个数据源成功即视为成功，仅当全部数据源均抛异常时才向上抛出错误。
 */
internal suspend fun searchAllSources(
    includeAnime: Boolean,
    searchCatalog: suspend () -> List<VideoSummary>,
    searchAnime: suspend () -> AnimeSearchResult?,
    onProgress: (AllScopeSearchSnapshot) -> Unit = {},
): AllScopeSearchSnapshot = coroutineScope {
    if (!includeAnime) {
        val catalog = searchCatalog()
        return@coroutineScope AllScopeSearchSnapshot(results = catalog, completed = true)
    }

    val seenKeys = LinkedHashSet<String>()
    val merged = ArrayList<VideoSummary>()
    var catalogDone = false
    var catalogError: Exception? = null
    var animeDone = false
    var animeError: Exception? = null
    var resolvedAnimeSource: AnimeSearchSource? = null

    fun appendUnique(incoming: List<VideoSummary>): Boolean {
        var added = false
        for (item in incoming) {
            if (seenKeys.add(item.mediaKey)) {
                merged.add(item)
                added = true
            }
        }
        return added
    }

    fun emitIfPartialResults(added: Boolean) {
        if (added && merged.isNotEmpty() && !(catalogDone && animeDone)) {
            onProgress(
                AllScopeSearchSnapshot(
                    results = merged.toList(),
                    animeSource = resolvedAnimeSource,
                    completed = false,
                ),
            )
        }
    }

    val catalogJob = launch {
        try {
            val found = searchCatalog()
            ensureActive()
            catalogDone = true
            val added = appendUnique(found)
            emitIfPartialResults(added)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            ensureActive()
            catalogDone = true
            catalogError = error
        }
    }

    val animeJob = launch {
        try {
            val hit = searchAnime()
            ensureActive()
            animeDone = true
            resolvedAnimeSource = hit?.source
            val added = appendUnique(hit?.videos.orEmpty())
            emitIfPartialResults(added)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            ensureActive()
            animeDone = true
            animeError = error
        }
    }

    catalogJob.join()
    animeJob.join()
    ensureActive()

    val catalogFailure = catalogError
    val animeFailure = animeError
    if (catalogFailure != null && animeFailure != null) {
        throw catalogFailure
    }
    val effectiveAnimeFailure = animeFailure?.takeUnless { catalogFailure == null && it is AnimeConfigMissing }
    AllScopeSearchSnapshot(
        results = merged.toList(),
        animeSource = resolvedAnimeSource,
        completed = true,
        failure = catalogFailure ?: effectiveAnimeFailure,
    )
}

internal class SearchViewModel(
    initialScope: SearchScope,
    private val bangumiName: String,
    private val application: Application,
) : ViewModel() {
    data class State(
        val scope: SearchScope,
        val submission: Submission? = null,
        val recommendations: List<VideoSummary> = emptyList(),
        val recommendationsLoading: Boolean = false,
    )

    data class Submission(
        val id: Long,
        val keyword: String,
        val page: SearchPageState,
        val results: List<VideoSummary> = emptyList(),
        val failure: Int = R.string.search_results_failed,
    )

    private val defaultAnimeSource = AnimeSearchSource(BANGUMI_SOURCE_ID, bangumiName)
    private val mutableState = MutableStateFlow(State(initialScope))
    val state = mutableState.asStateFlow()
    private var searchJob: Job? = null
    private var recommendationJob: Job? = null
    private var nextSubmissionId = 0L
    private val recommendationCache = mutableMapOf<SearchScope, List<VideoSummary>>()

    init {
        loadRecommendations(initialScope)
    }

    fun historyForCurrentScope(): SearchHistory {
        val current = state.value.scope
        return SearchHistory(
            application,
            anime = current == SearchScope.ANIME,
            shortDrama = current == SearchScope.SHORT_DRAMA,
        )
    }

    fun editQuery() {
        searchJob?.cancel()
        val current = state.value
        mutableState.value = current.copy(submission = null)
    }

    fun selectScope(scope: SearchScope, keyword: String) {
        val current = state.value
        if (current.scope == scope) return
        searchJob?.cancel()
        val cached = recommendationCache[scope].orEmpty()
        mutableState.value = current.copy(
            scope = scope,
            submission = null,
            recommendations = cached,
            recommendationsLoading = cached.isEmpty(),
        )
        loadRecommendations(scope)
        if (keyword.isNotEmpty()) search(keyword)
    }

    fun retry() {
        val failed = state.value.submission?.takeIf { it.page == SearchPageState.Failure } ?: return
        search(failed.keyword, retrySourceInitialization = true)
    }

    fun search(keyword: String, retrySourceInitialization: Boolean = false) {
        searchJob?.cancel()
        val current = state.value
        val scope = current.scope
        val loading = Submission(++nextSubmissionId, keyword, SearchPageState.Loading)
        mutableState.value = current.copy(submission = loading)
        searchJob = viewModelScope.launch {
            var historySaved = false
            fun saveHistoryOnce() {
                if (!historySaved) {
                    historySaved = true
                    historyForCurrentScope().save(keyword)
                }
            }
            try {
                when (scope) {
                    SearchScope.ALL -> {
                        var lastEmittedResults: List<VideoSummary>? = null
                        val finalSnapshot = searchAllSources(
                            includeAnime = BuildConfig.ANIME_ENABLED,
                            searchCatalog = { AppGraph.catalogRepository.searchVideos(keyword) },
                            searchAnime = {
                                AppGraph.animeCatalog.searchWithFallback(
                                    keyword,
                                    defaultAnimeSource,
                                    bangumiName,
                                    retrySourceInitialization,
                                )
                            },
                            onProgress = { partial ->
                                saveHistoryOnce()
                                lastEmittedResults = partial.results
                                mutableState.value = state.value.copy(
                                    submission = loading.copy(page = SearchPageState.Success, results = partial.results),
                                )
                            },
                        )
                        ensureActive()
                        if (finalSnapshot.results.isEmpty() && finalSnapshot.failure != null) {
                            throw finalSnapshot.failure
                        }
                        saveHistoryOnce()
                        if (lastEmittedResults != finalSnapshot.results || finalSnapshot.results.isEmpty()) {
                            val page = if (finalSnapshot.results.isEmpty()) SearchPageState.Empty else SearchPageState.Success
                            mutableState.value = state.value.copy(
                                submission = loading.copy(page = page, results = finalSnapshot.results),
                            )
                        }
                    }
                    SearchScope.ANIME -> {
                        val hit = AppGraph.animeCatalog.searchWithFallback(
                            keyword,
                            defaultAnimeSource,
                            bangumiName,
                            retrySourceInitialization,
                        )
                        val results = hit?.videos.orEmpty()
                        ensureActive()
                        saveHistoryOnce()
                        val page = if (results.isEmpty()) SearchPageState.Empty else SearchPageState.Success
                        mutableState.value = state.value.copy(
                            submission = loading.copy(page = page, results = results),
                        )
                    }
                    SearchScope.VIDEO, SearchScope.SHORT_DRAMA -> {
                        val found = AppGraph.catalogRepository.searchVideos(keyword)
                        val results = if (scope == SearchScope.SHORT_DRAMA) {
                            found.filter { ShortDramaDiscovery.matches(application, it) }
                        } else {
                            found
                        }
                        ensureActive()
                        saveHistoryOnce()
                        val page = if (results.isEmpty()) SearchPageState.Empty else SearchPageState.Success
                        mutableState.value = state.value.copy(
                            submission = loading.copy(page = page, results = results),
                        )
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                ensureActive()
                val message = if (error is AnimeConfigMissing) R.string.anime_source_missing else R.string.search_results_failed
                mutableState.value = state.value.copy(
                    submission = loading.copy(page = SearchPageState.Failure, failure = message),
                )
            }
        }
    }

    private fun loadRecommendations(scope: SearchScope) {
        recommendationJob?.cancel()
        recommendationCache[scope]?.let { cached ->
            mutableState.value = state.value.copy(recommendations = cached, recommendationsLoading = false)
            return
        }
        mutableState.value = state.value.copy(recommendations = emptyList(), recommendationsLoading = true)
        recommendationJob = viewModelScope.launch {
            try {
                if (scope == SearchScope.ALL || scope == SearchScope.VIDEO) {
                    val snapshot = runCatching { AppGraph.catalogRepository.peekHomeFeedSnapshot()?.page?.videos.orEmpty() }
                        .getOrDefault(emptyList())
                        .distinctBy(VideoSummary::mediaKey)
                        .take(RECOMMENDATION_LIMIT)
                    ensureActive()
                    if (snapshot.isNotEmpty() && state.value.scope == scope) {
                        mutableState.value = state.value.copy(
                            recommendations = snapshot,
                            recommendationsLoading = false,
                        )
                    }
                }
                val fetched = when (scope) {
                    SearchScope.ALL -> fetchAllScopeRecommendations()
                    SearchScope.VIDEO -> AppGraph.catalogRepository.getHotVideos()
                    SearchScope.ANIME -> AppGraph.animeExplore.trending().map { it.toVideoSummary() }
                    SearchScope.SHORT_DRAMA -> AppGraph.catalogRepository.getShortDramaPage(1, RECOMMENDATION_LIMIT).videos
                }.distinctBy(VideoSummary::mediaKey).take(RECOMMENDATION_LIMIT)
                ensureActive()
                if (fetched.isNotEmpty()) {
                    recommendationCache[scope] = fetched
                    if (state.value.scope == scope) {
                        mutableState.value = state.value.copy(
                            recommendations = fetched,
                            recommendationsLoading = false,
                        )
                    }
                } else if (state.value.scope == scope) {
                    mutableState.value = state.value.copy(recommendationsLoading = false)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (state.value.scope == scope) {
                    mutableState.value = state.value.copy(recommendationsLoading = false)
                }
            }
        }
    }

    private suspend fun fetchAllScopeRecommendations(): List<VideoSummary> = coroutineScope {
        val catalogDeferred = async {
            try {
                AppGraph.catalogRepository.getHotVideos()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                emptyList()
            }
        }
        val animeDeferred = if (BuildConfig.ANIME_ENABLED) {
            async {
                try {
                    AppGraph.animeExplore.trending().map { it.toVideoSummary() }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    emptyList()
                }
            }
        } else {
            null
        }
        val catalog = catalogDeferred.await()
        val anime = animeDeferred?.await().orEmpty()
        (catalog + anime).distinctBy(VideoSummary::mediaKey)
    }

    private fun AnimeExploreSubject.toVideoSummary(): VideoSummary = VideoSummary(
        mediaKey = mediaKey,
        title = title,
        coverUrl = coverUrl.orEmpty(),
        videoType = 0,
        score = score,
        year = releaseDate?.take(4),
        mediaType = application.getString(R.string.search_scope_anime),
        contentType = genre,
        updateStatus = rank?.let { "TOP $it" },
    )

    companion object {
        private const val RECOMMENDATION_LIMIT = 12
    }
}
