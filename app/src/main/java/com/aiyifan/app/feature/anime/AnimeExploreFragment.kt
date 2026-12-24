package com.aiyifan.app.feature.anime

import android.os.Bundle
import android.view.View
import androidx.annotation.VisibleForTesting
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.GridLayoutManager
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.data.readHistoryOrNull
import com.aiyifan.app.core.data.anime.ANIME_GENRE_CATEGORIES
import com.aiyifan.app.core.data.anime.AnimeExploreSubject
import com.aiyifan.app.core.data.anime.AnimePage
import com.aiyifan.app.core.data.HistoryKind
import com.aiyifan.app.core.ui.ContentStatusKind
import com.aiyifan.app.core.ui.PressFeedbackTier
import com.aiyifan.app.core.ui.applySystemBarsPadding
import com.aiyifan.app.core.ui.attachPressFeedback
import com.aiyifan.app.core.ui.catalogChip
import com.aiyifan.app.core.ui.renderContentStatus
import com.aiyifan.app.core.ui.replayStaggeredEntrance
import com.aiyifan.app.core.ui.resumedImageRequests
import com.aiyifan.app.core.ui.setCollapsingEnabled
import com.aiyifan.app.core.ui.syncStatusViewportPadding
import com.aiyifan.app.databinding.FragmentAnimeExploreBinding
import com.aiyifan.app.feature.search.SearchActivity
import com.aiyifan.app.feature.history.HistoryActivity
import com.aiyifan.app.feature.navigation.NavigationResultsActivity
import com.aiyifan.app.feature.video.VideoPlayerActivity
import com.bumptech.glide.RequestManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal class AnimeExploreFragment : Fragment(R.layout.fragment_anime_explore) {
    private val model by lazy { ViewModelProvider(this)[AnimeExploreViewModel::class.java] }
    @VisibleForTesting
    internal lateinit var images: RequestManager
        private set

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = FragmentAnimeExploreBinding.bind(view)
        images = resumedImageRequests()
        lateinit var sections: AnimeExploreHeaderAdapter
        suspend fun refreshAnimeHistory() {
            val history = readHistoryOrNull {
                AppGraph.catalogRepository.recentHistory(limit = 10, kind = HistoryKind.ANIME)
            } ?: return
            sections.renderHistory(history)
        }
        sections = AnimeExploreHeaderAdapter(
            images = images,
            onOpen = ::openAnime,
            onRemoveHistory = { record ->
                AppGraph.catalogRepository.removeHistory(setOf(record.mediaKey))
                viewLifecycleOwner.lifecycleScope.launch { refreshAnimeHistory() }
            },
            onSchedule = { startActivity(AnimeBrowseActivity.intent(requireContext(), schedule = true)) },
            onRanking = { startActivity(AnimeBrowseActivity.intent(requireContext(), schedule = false)) },
            onRetry = model::loadTrending,
        )
        val posters = AnimePosterAdapter(images, onOpen = ::openAnime)
        val skeleton = AnimeRecommendationSkeletonAdapter()
        val footer = AnimeLoadAdapter(model::loadRecommendations)
        val adapter = ConcatAdapter(sections, posters, skeleton, footer)
        var isInitialSkeleton = true
        val grid = object : GridLayoutManager(requireContext(), 1) {
            override fun canScrollVertically(): Boolean = !isInitialSkeleton && super.canScrollVertically()
        }
        grid.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int =
                if (position in sections.itemCount until sections.itemCount + posters.itemCount) 1 else grid.spanCount
        }

        binding.animeCatalogActions.catalogSearch.attachPressFeedback(PressFeedbackTier.ICON)
        binding.animeCatalogActions.catalogHistory.attachPressFeedback(PressFeedbackTier.ICON)
        binding.animeCatalogActions.catalogSearch.setOnClickListener { startActivity(SearchActivity.animeIntent(requireContext())) }
        binding.animeCatalogActions.catalogHistory.setOnClickListener {
            startActivity(HistoryActivity.forAnime(requireContext()))
        }
        binding.animeNavigation.attachPressFeedback(PressFeedbackTier.ICON)
        binding.animeNavigation.setOnClickListener {
            startActivity(NavigationResultsActivity.forAnime(requireContext()))
        }
        val animeTabs: List<Pair<String, String?>> = listOf(getString(R.string.anime_recommended) to null) +
            ANIME_GENRE_CATEGORIES.map { it to it }
        binding.animeCategoryContainer.removeAllViews()
        animeTabs.forEachIndexed { index, (label, genre) ->
            val chip = requireContext().catalogChip(label) { clicked ->
                if (genre == null) {
                    binding.animeCategoryScroll.smoothCenterChild(clicked)
                    binding.animeExploreList.smoothScrollToPosition(0)
                } else {
                    startActivity(NavigationResultsActivity.forAnime(requireContext(), genre = genre))
                }
            }
            chip.isSelected = index == 0
            binding.animeCategoryContainer.addView(chip)
        }
        binding.animeFullStatusContainer.syncStatusViewportPadding(
            binding.animeAppBar,
            resources.getDimensionPixelSize(R.dimen.floating_dock_clearance),
        )
        binding.animeExploreList.apply {
            applySystemBarsPadding(bottom = true)
            setRootDockBottomFade(true)
            layoutManager = grid
            itemAnimator = null
            this.adapter = adapter
            configureColumns(R.dimen.home_video_card_min_width, minColumns = 3, maxColumns = 6)
            appendOnScroll(
                itemCount = { adapter.itemCount },
                hasMore = { model.recommended.value.canAppend() },
                load = model::loadRecommendations,
            )
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                launch { model.trending.collect(sections::renderTrending) }
                launch {
                    model.recommended.collect { state ->
                        posters.submitList(state.items)
                        val loading = state.showInitialSkeleton()
                        skeleton.show(loading)
                        footer.show(if (loading) null else state.notice(empty = R.string.anime_recommendations_empty, canAppend = true))
                    }
                }
                launch {
                    combine(model.trending, model.recommended) { trending, recommended ->
                        trending to recommended
                    }.collect { (trending, recommended) ->
                        val allFailed = trending.items.isEmpty() && recommended.items.isEmpty() &&
                            trending.status == AnimeLoadStatus.FAILED && recommended.status == AnimeLoadStatus.FAILED
                        val initialSkeleton = trending.showInitialSkeleton() && recommended.showInitialSkeleton()
                        isInitialSkeleton = initialSkeleton
                        if (initialSkeleton) {
                            binding.animeExploreList.stopScroll()
                            binding.animeExploreList.scrollToPosition(0)
                            binding.animeAppBar.setExpanded(true, false)
                        }
                        binding.animeFullStatusContainer.isVisible = allFailed
                        binding.animeExploreList.isVisible = !allFailed
                        binding.animeExploreList.isNestedScrollingEnabled = !initialSkeleton
                        binding.animeAppBar.setCollapsingEnabled(!allFailed && !initialSkeleton)
                        if (allFailed) {
                            binding.animeFullNotice.renderContentStatus(
                                R.string.content_load_failed,
                                actionLabel = R.string.home_status_retry,
                                kind = ContentStatusKind.ERROR,
                                onAction = {
                                    model.loadTrending()
                                    model.loadRecommendations()
                                },
                            )
                        }
                    }
                }
                launch {
                    try {
                        combine(model.trending, model.recommended) { trending, recommended ->
                            trending.items to recommended.items
                        }.collect { (trending, recommended) ->
                            model.detailPrefetcher.update(trending, recommended)
                        }
                    } finally {
                        model.detailPrefetcher.pause()
                    }
                }
                launch {
                    refreshAnimeHistory()
                    val removeListener = AppGraph.catalogRepository.addHistoryListener {
                        launch { refreshAnimeHistory() }
                    }
                    try {
                        awaitCancellation()
                    } finally {
                        removeListener()
                    }
                }
            }
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden) {
            view?.let { root ->
                val list = FragmentAnimeExploreBinding.bind(root).animeExploreList
                list.replayStaggeredEntrance { it is AnimePosterAdapter.Holder }
                for (i in 0 until list.childCount) {
                    val holder = list.getChildViewHolder(list.getChildAt(i))
                    if (holder is AnimeExploreHeaderAdapter.Holder) {
                        holder.binding.animeTrendingList.replayStaggeredEntrance()
                        holder.binding.animeContinueList.replayStaggeredEntrance()
                    }
                }
            }
        }
    }

    override fun onDestroyView() {
        view?.let { FragmentAnimeExploreBinding.bind(it).animeExploreList.adapter = null }
        super.onDestroyView()
    }

    private fun openAnime(mediaKey: String) {
        startActivity(VideoPlayerActivity.intent(requireContext(), mediaKey, autoPlayAnime = true))
    }
}

internal class AnimeExploreViewModel : ViewModel() {
    private val repository = AppGraph.animeExplore
    private val enrichedMetadata = MutableStateFlow<Map<String, AnimeCardMeta>>(emptyMap())
    private val enrichingKeys = mutableSetOf<String>()
    private val enrichSemaphore = Semaphore(4)

    private val trendingLoader = AnimePageLoader(AnimeExploreSubject::mediaKey) {
        val ranked = try {
            repository.ranking(0).items
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            emptyList()
        }
        if (ranked.isNotEmpty()) {
            recordRankingMetadata(ranked)
            AnimePage(ranked.take(10), null)
        } else {
            AnimePage(repository.trending(), null)
        }
    }
    private val recommendationsLoader = AnimePageLoader(AnimeExploreSubject::mediaKey, repository::recommendations)
    val trending = trendingLoader.state
    val recommended = combine(recommendationsLoader.state, enrichedMetadata) { state, meta ->
        if (meta.isEmpty() || state.items.isEmpty()) {
            state
        } else {
            state.copy(items = state.items.map { item -> meta[item.mediaKey]?.applyTo(item) ?: item })
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, AnimePageState())

    val detailPrefetcher = AnimeDetailPrefetcher(viewModelScope) { mediaKey ->
        val detail = AppGraph.animeCatalog.detail(mediaKey)
        recordDetailMetadata(detail.mediaKey, detail.score, detail.genres.firstOrNull(), detail.publishTime, detail.totalEpisodes)
    }

    init {
        loadTrending()
        loadRecommendations()
        viewModelScope.launch {
            recommendationsLoader.state.collect { state ->
                enrichMissingRecommendations(state.items)
            }
        }
    }

    fun loadTrending() {
        viewModelScope.launch { trendingLoader.loadNext() }
    }

    fun loadRecommendations() {
        viewModelScope.launch { recommendationsLoader.loadNext() }
    }

    private fun recordRankingMetadata(items: List<AnimeExploreSubject>) {
        enrichedMetadata.update { current ->
            val updated = current.toMutableMap()
            items.forEach { item ->
                updated[item.mediaKey] = AnimeCardMeta(
                    score = item.score,
                    genre = item.genre,
                    releaseDate = item.releaseDate,
                    episodeCount = item.episodeCount,
                )
            }
            updated
        }
    }

    private fun recordDetailMetadata(
        mediaKey: String,
        score: String?,
        genre: String?,
        releaseDate: String?,
        episodeCount: Int,
    ) {
        enrichedMetadata.update { current ->
            current + (mediaKey to AnimeCardMeta(
                score = score,
                genre = genre,
                releaseDate = releaseDate,
                episodeCount = episodeCount.takeIf { it > 0 },
            ))
        }
    }

    private fun enrichMissingRecommendations(items: List<AnimeExploreSubject>) {
        val currentMeta = enrichedMetadata.value
        val targets = items.filter { item ->
            item.score.isNullOrBlank() &&
                item.mediaKey !in currentMeta &&
                enrichingKeys.add(item.mediaKey)
        }
        if (targets.isEmpty()) return
        targets.forEach { item ->
            viewModelScope.launch {
                enrichSemaphore.withPermit {
                    try {
                        val detail = AppGraph.animeCatalog.detail(item.mediaKey)
                        recordDetailMetadata(
                            mediaKey = detail.mediaKey,
                            score = detail.score,
                            genre = detail.genres.firstOrNull(),
                            releaseDate = detail.publishTime,
                            episodeCount = detail.totalEpisodes,
                        )
                    } catch (error: CancellationException) {
                        enrichingKeys.remove(item.mediaKey)
                        throw error
                    } catch (_: Exception) {
                        enrichingKeys.remove(item.mediaKey)
                    }
                }
            }
        }
    }

    private data class AnimeCardMeta(
        val score: String?,
        val genre: String?,
        val releaseDate: String?,
        val episodeCount: Int?,
    ) {
        fun applyTo(subject: AnimeExploreSubject): AnimeExploreSubject = subject.copy(
            score = subject.score ?: score,
            genre = subject.genre ?: genre,
            releaseDate = subject.releaseDate ?: releaseDate,
            episodeCount = subject.episodeCount ?: episodeCount,
        )
    }
}

internal fun AnimePageState<*>.canAppend(): Boolean =
    nextOffset != null && nextOffset > 0 && status == AnimeLoadStatus.IDLE
