package com.aiyifan.app.feature.search

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.children
import androidx.core.view.doOnNextLayout
import androidx.core.view.isEmpty
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.BuildConfig
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.data.anime.AnimeSourceKey
import com.aiyifan.app.core.data.anime.isAnimeKey
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.model.VideoSummary
import com.aiyifan.app.feature.download.DownloadSelectionDialog
import com.aiyifan.app.core.startup.AppMode
import com.aiyifan.app.core.startup.StartupSession
import com.aiyifan.app.core.ui.ContentStatusKind
import com.aiyifan.app.core.ui.SearchPageState
import com.aiyifan.app.core.ui.SearchResultAdapter
import com.aiyifan.app.core.ui.SearchSuggestionAdapter
import com.aiyifan.app.core.ui.applySystemBarsPadding
import com.aiyifan.app.core.ui.PressFeedbackTier
import com.aiyifan.app.core.ui.attachPressFeedback
import com.aiyifan.app.core.ui.catalogChip
import com.aiyifan.app.core.ui.renderContentStatus
import com.aiyifan.app.core.ui.setupEdgeToEdge
import com.aiyifan.app.core.ui.showDestructiveConfirmation
import com.aiyifan.app.databinding.ActivitySearchBinding
import com.aiyifan.app.feature.startup.StartupActivity
import com.aiyifan.app.feature.video.VideoPlayerActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

class SearchActivity : AppCompatActivity() {
    private lateinit var binding: ActivitySearchBinding
    private lateinit var resultAdapter: SearchResultAdapter
    private lateinit var guessAdapter: SearchResultAdapter
    private lateinit var suggestionAdapter: SearchSuggestionAdapter
    private lateinit var model: SearchViewModel
    private var suggestionJob: Job? = null
    private var resultDetailsJob: Job? = null
    private var resultDetailsLoader: SearchResultDetailsLoader? = null
    private var guessDetailsJob: Job? = null
    private var guessDetailsLoader: SearchResultDetailsLoader? = null
    private var resultHistoryJob: Job? = null
    private var guessHistoryJob: Job? = null
    private var downloadDetailJob: Job? = null
    private var restoringInput = false
    private var renderedSubmission: SearchViewModel.Submission? = null
    private var renderedScope: SearchScope? = null
    private var renderedRecommendations: List<VideoSummary>? = null
    private var renderedRecommendationsLoading: Boolean? = null

    private val currentScope: SearchScope
        get() = model.state.value.scope

    private val isAnimeScope: Boolean
        get() = currentScope == SearchScope.ANIME

    override fun onCreate(savedInstanceState: Bundle?) {
        if (StartupSession.mode != AppMode.ONLINE) {
            super.onCreate(null)
            StartupActivity.restart(this)
            return
        }
        super.onCreate(savedInstanceState)
        val bangumiName = getString(R.string.anime_source_bangumi)
        val initialScope = resolveInitialScope(savedInstanceState)
        model = ViewModelProvider(this, viewModelFactory {
            initializer {
                SearchViewModel(
                    initialScope = initialScope,
                    bangumiName = bangumiName,
                    application = application,
                )
            }
        })[SearchViewModel::class.java]
        setupEdgeToEdge()
        binding = ActivitySearchBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarsPadding(left = true, right = true, bottom = true)
        binding.topBar.applySystemBarsPadding(top = true, growHeight = true)

        setupScopeChips()
        setupLists()
        model.state.value.submission?.let { binding.searchEdit.setText(it.keyword) }
        setupInteractions()
        renderInitialState()
        renderState(model.state.value)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.state.collect { renderState(it) }
            }
        }
    }

    private fun resolveInitialScope(savedInstanceState: Bundle?): SearchScope {
        val restored = savedInstanceState?.getString(STATE_SCOPE)?.let { name ->
            SearchScope.entries.firstOrNull { it.name == name }
        }
        if (restored != null) return restored
        return when {
            BuildConfig.ANIME_ENABLED && intent.getBooleanExtra(EXTRA_ANIME, false) -> SearchScope.ANIME
            intent.getBooleanExtra(EXTRA_SHORT_DRAMA, false) -> SearchScope.SHORT_DRAMA
            else -> SearchScope.ALL
        }
    }

    private fun setupScopeChips() {
        val scopes = buildList {
            add(SearchScope.ALL to R.string.search_scope_all)
            add(SearchScope.VIDEO to R.string.search_scope_video)
            if (BuildConfig.ANIME_ENABLED) add(SearchScope.ANIME to R.string.search_scope_anime)
            add(SearchScope.SHORT_DRAMA to R.string.search_scope_short_drama)
        }
        binding.scopeContainer.removeAllViews()
        scopes.forEach { (scope, labelRes) ->
            val chip = catalogChip(getString(labelRes)) { clicked ->
                binding.scopeScroll.smoothCenterChild(clicked)
                suggestionJob?.cancel()
                model.selectScope(scope, binding.searchEdit.text.toString().trim())
            }.apply {
                tag = scope
            }
            binding.scopeContainer.addView(chip)
        }
    }

    private fun renderState(state: SearchViewModel.State) {
        if (renderedScope != state.scope) {
            renderedScope = state.scope
            updateScopeAppearance(state.scope)
            resultAdapter.setAnimeMode(state.scope == SearchScope.ANIME)
            guessAdapter.setAnimeMode(state.scope == SearchScope.ANIME)
            renderHistory()
        }
        renderRecommendations(state.recommendations, state.recommendationsLoading)

        val submission = state.submission
        if (submission === renderedSubmission) return
        renderedSubmission = submission
        clearResultDetails()
        if (submission == null) {
            if (binding.searchEdit.text.isNullOrBlank()) {
                renderInitialState()
            }
            return
        }
        binding.initialScroll.isVisible = false
        binding.suggestionRecycler.isVisible = false
        renderSearchState(submission.keyword, submission.page, submission.results, submission.failure)
    }

    private fun updateScopeAppearance(scope: SearchScope) {
        binding.scopeContainer.children.forEach { chip ->
            chip.isSelected = chip.tag == scope
        }
        binding.searchEdit.setHint(
            when (scope) {
                SearchScope.ANIME -> R.string.anime_search_hint
                SearchScope.SHORT_DRAMA -> R.string.catalog_search_short
                SearchScope.ALL, SearchScope.VIDEO -> R.string.search_input_hint
            },
        )
    }

    private fun renderRecommendations(items: List<VideoSummary>, loading: Boolean) {
        if (items == renderedRecommendations && loading == renderedRecommendationsLoading) return
        val itemsChanged = items != renderedRecommendations
        renderedRecommendations = items
        renderedRecommendationsLoading = loading
        if (loading && items.isEmpty()) {
            if (binding.guessSkeleton.isEmpty()) {
                repeat(GUESS_SKELETON_COUNT) {
                    layoutInflater.inflate(R.layout.item_search_result_skeleton, binding.guessSkeleton)
                }
            }
            binding.guessSection.isVisible = true
            binding.guessSkeleton.isVisible = true
            binding.guessRecycler.isVisible = false
            binding.guessCount.isVisible = false
            return
        }
        binding.guessSkeleton.isVisible = false
        val hasItems = items.isNotEmpty()
        binding.guessSection.isVisible = hasItems
        binding.guessRecycler.isVisible = hasItems
        binding.guessCount.isVisible = hasItems
        if (hasItems) {
            binding.guessCount.text = getString(R.string.search_results_count, items.size)
            if (itemsChanged) {
                clearGuessDetails()
                guessAdapter.submitList(items)
                loadHistoriesFor(items, isGuess = true)
            }
            if (guessDetailsLoader == null) {
                guessDetailsLoader = SearchResultDetailsLoader(AppGraph.catalogRepository::getVideoDetail)
            }
            binding.guessRecycler.doOnNextLayout { recycler ->
                recycler.post { loadVisibleGuessDetails() }
            }
        } else {
            clearGuessDetails()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!::model.isInitialized) return
        outState.putString(STATE_SCOPE, model.state.value.scope.name)
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        restoringInput = true
        try {
            super.onRestoreInstanceState(savedInstanceState)
        } finally {
            restoringInput = false
        }
        if (::model.isInitialized && model.state.value.submission == null) {
            requestSuggestions(binding.searchEdit.text.toString().trim())
        }
    }

    private fun setupLists() {
        resultAdapter = SearchResultAdapter(
            anime = isAnimeScope,
            onClick = { video -> openResult(video, autoPlay = video.mediaKey.isAnimeKey()) },
            onPlayClick = { video -> openResult(video, autoPlay = isAnimeScope || video.mediaKey.isAnimeKey()) },
            onDownloadClick = ::openDownloadSelection,
            onEpisodeClick = { video, episodeNumber ->
                openResult(video, autoPlay = true, episodeNumber = episodeNumber)
            },
        )
        binding.resultRecycler.layoutManager = LinearLayoutManager(this)
        binding.resultRecycler.adapter = resultAdapter
        binding.resultRecycler.itemAnimator = null
        binding.resultRecycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                recyclerView.post { loadVisibleResultDetails() }
            }
        })

        guessAdapter = SearchResultAdapter(
            anime = isAnimeScope,
            onClick = { video -> openResult(video, autoPlay = video.mediaKey.isAnimeKey()) },
            onPlayClick = { video -> openResult(video, autoPlay = isAnimeScope || video.mediaKey.isAnimeKey()) },
            onDownloadClick = ::openDownloadSelection,
            onEpisodeClick = { video, episodeNumber ->
                openResult(video, autoPlay = true, episodeNumber = episodeNumber)
            },
        )
        binding.guessRecycler.layoutManager = LinearLayoutManager(this)
        binding.guessRecycler.adapter = guessAdapter
        binding.guessRecycler.itemAnimator = null
        binding.initialScroll.setOnScrollChangeListener { _, _, _, _, _ ->
            loadVisibleGuessDetails()
        }

        suggestionAdapter = SearchSuggestionAdapter { suggestion ->
            binding.searchEdit.setText(suggestion.keyword)
            binding.searchEdit.setSelection(suggestion.keyword.length)
            executeSearch()
        }
        binding.suggestionRecycler.layoutManager = LinearLayoutManager(this)
        binding.suggestionRecycler.adapter = suggestionAdapter
    }

    private fun openResult(video: VideoSummary, autoPlay: Boolean, episodeNumber: Int? = null) {
        val source = AnimeSourceKey.parse(video.mediaKey)?.sourceId
        startActivity(
            VideoPlayerActivity.intent(
                this,
                video.mediaKey,
                autoPlayAnime = autoPlay,
                preferredAnimeSource = source,
                episodeNumber = episodeNumber,
            ),
        )
    }

    private fun openDownloadSelection(video: VideoSummary, cachedDetail: VideoDetail?) {
        if (cachedDetail != null) {
            DownloadSelectionDialog.show(this, cachedDetail)
            return
        }
        downloadDetailJob?.cancel()
        Toast.makeText(this, R.string.search_download_loading, Toast.LENGTH_SHORT).show()
        downloadDetailJob = lifecycleScope.launch {
            try {
                val detail = AppGraph.catalogRepository.getVideoDetail(video.mediaKey)
                resultAdapter.updateDetails(detail)
                guessAdapter.updateDetails(detail)
                if (!isFinishing && !isDestroyed) {
                    DownloadSelectionDialog.show(this@SearchActivity, detail)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(this@SearchActivity, R.string.search_download_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun loadHistoriesFor(items: List<VideoSummary>, isGuess: Boolean) {
        val keys = items.mapTo(mutableSetOf()) { it.mediaKey }
        if (keys.isEmpty()) return
        if (isGuess) guessHistoryJob?.cancel() else resultHistoryJob?.cancel()
        val job = lifecycleScope.launch {
            val map = try {
                AppGraph.catalogRepository.latestHistory(keys)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                emptyMap()
            }
            ensureActive()
            if (isGuess) guessAdapter.updateHistories(map) else resultAdapter.updateHistories(map)
        }
        if (isGuess) {
            guessHistoryJob = job
        } else {
            resultHistoryJob = job
        }
    }

    private fun setupInteractions() {
        binding.backButton.attachPressFeedback(PressFeedbackTier.ICON)
        binding.clearQueryButton.attachPressFeedback(PressFeedbackTier.LINK)
        binding.clearHistoryButton.attachPressFeedback(PressFeedbackTier.LINK)
        binding.searchEmptyAction.attachPressFeedback(PressFeedbackTier.BUTTON)
        binding.backButton.setOnClickListener { finish() }
        binding.clearQueryButton.setOnClickListener {
            binding.searchEdit.setText("")
            binding.searchEdit.requestFocus()
        }
        binding.searchEdit.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                executeSearch()
                true
            } else {
                false
            }
        }
        binding.searchEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

            override fun afterTextChanged(editable: Editable?) {
                val query = editable?.toString().orEmpty()
                binding.clearQueryButton.isVisible = query.isNotEmpty()
                if (restoringInput) return
                model.editQuery()
                requestSuggestions(query.trim())
            }
        })
        binding.clearHistoryButton.setOnClickListener { confirmClearHistory() }
    }

    private fun requestSuggestions(keyword: String) {
        suggestionJob?.cancel()
        clearResultDetails()
        if (keyword.isBlank()) {
            renderInitialState()
            return
        }
        binding.initialScroll.isVisible = false
        binding.resultsContainer.isVisible = false
        binding.suggestionRecycler.isVisible = !isAnimeScope
        if (isAnimeScope) return
        suggestionAdapter.submitList(emptyList())
        suggestionJob = lifecycleScope.launch {
            delay(SUGGESTION_DELAY_MS)
            runCatching { AppGraph.catalogRepository.searchSuggestions(keyword) }
                .onSuccess { suggestions ->
                    if (binding.searchEdit.text.toString().trim() == keyword) {
                        suggestionAdapter.submitList(suggestions)
                    }
                }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    if (binding.searchEdit.text.toString().trim() == keyword) {
                        suggestionAdapter.submitList(emptyList())
                    }
                }
        }
    }

    private fun executeSearch() {
        val keyword = binding.searchEdit.text.toString().trim()
        if (keyword.isEmpty()) {
            binding.searchEdit.error = if (isAnimeScope) getString(R.string.anime_search_hint) else "请输入搜索内容"
            binding.searchEdit.requestFocus()
            return
        }
        suggestionJob?.cancel()
        model.search(keyword)
    }

    private fun renderSearchState(
        keyword: String,
        state: SearchPageState,
        results: List<VideoSummary> = emptyList(),
        failure: Int = R.string.search_results_failed,
    ) {
        val loading = state == SearchPageState.Loading
        if (loading && binding.searchSkeleton.isEmpty()) {
            val cardHeight = (128 * resources.displayMetrics.density).toInt()
            repeat(resources.displayMetrics.heightPixels / cardHeight + 1) {
                layoutInflater.inflate(R.layout.item_search_result_skeleton, binding.searchSkeleton)
            }
        }
        binding.resultsContainer.isVisible = state.showResults
        binding.resultsHeader.isVisible = state == SearchPageState.Success
        if (state == SearchPageState.Success) {
            binding.resultsTitle.text = getString(R.string.search_results_title, keyword)
            binding.resultsCount.text = getString(R.string.search_results_count, results.size)
        }
        binding.searchSkeleton.isVisible = loading
        binding.resultRecycler.isVisible = state == SearchPageState.Success
        resultAdapter.setHighlightQuery(keyword)
        resultAdapter.submitList(results)
        if (state == SearchPageState.Success) {
            loadHistoriesFor(results, isGuess = false)
            if (resultDetailsLoader == null) {
                resultDetailsLoader = SearchResultDetailsLoader(AppGraph.catalogRepository::getVideoDetail)
            }
            binding.resultRecycler.doOnNextLayout { recycler ->
                recycler.post { loadVisibleResultDetails() }
            }
            binding.resultRecycler.post { loadVisibleResultDetails() }
        }
        val showEmpty = state == SearchPageState.Empty
        binding.searchEmptyView.isVisible = showEmpty
        if (showEmpty) {
            binding.searchEmptyTitle.text = getString(R.string.search_empty_title, keyword)
            val switchToAll = currentScope != SearchScope.ALL
            binding.searchEmptyAction.setText(
                if (switchToAll) R.string.search_empty_switch_all else R.string.search_empty_clear_query,
            )
            binding.searchEmptyAction.setOnClickListener {
                if (switchToAll) {
                    model.selectScope(SearchScope.ALL, keyword)
                } else {
                    binding.searchEdit.setText("")
                    binding.searchEdit.requestFocus()
                }
            }
        }
        val message = if (state == SearchPageState.Failure) failure else null
        binding.searchStatus.renderContentStatus(
            message,
            kind = if (state == SearchPageState.Failure) ContentStatusKind.ERROR else null,
            detectOffline = failure != R.string.anime_source_missing,
            onAction = if (state.showRetry) model::retry else null,
        )
    }

    private fun loadVisibleResultDetails() {
        val loader = resultDetailsLoader ?: return
        if (resultDetailsJob?.isActive == true ||
            !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        ) return
        val recycler = binding.resultRecycler
        if (!recycler.isShown || recycler.hasPendingAdapterUpdates()) return
        val layout = recycler.layoutManager as LinearLayoutManager
        resultDetailsJob = lifecycleScope.launch {
            loader.loadVisible(
                visibleKeys = {
                    resultAdapter.detailKeysInRange(
                        layout.findFirstVisibleItemPosition(),
                        layout.findLastVisibleItemPosition(),
                    )
                },
                onLoaded = resultAdapter::updateDetails,
            )
        }
    }

    private fun clearResultDetails() {
        resultDetailsJob?.cancel()
        resultDetailsJob = null
        resultDetailsLoader = null
    }

    private fun loadVisibleGuessDetails() {
        val loader = guessDetailsLoader ?: return
        if (guessDetailsJob?.isActive == true ||
            !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        ) return
        val recycler = binding.guessRecycler
        if (!recycler.isShown || recycler.hasPendingAdapterUpdates() || guessAdapter.itemCount == 0) return
        guessDetailsJob = lifecycleScope.launch {
            loader.loadVisible(
                visibleKeys = {
                    val last = (guessAdapter.itemCount - 1).coerceAtMost(GUESS_DETAIL_PREFETCH_LIMIT - 1)
                    guessAdapter.detailKeysInRange(0, last)
                },
                onLoaded = guessAdapter::updateDetails,
            )
        }
    }

    private fun clearGuessDetails() {
        guessDetailsJob?.cancel()
        guessDetailsJob = null
        guessDetailsLoader = null
    }

    private fun renderInitialState() {
        binding.initialScroll.isVisible = true
        binding.suggestionRecycler.isVisible = false
        binding.resultsContainer.isVisible = false
        binding.clearQueryButton.isVisible = !binding.searchEdit.text.isNullOrEmpty()
        renderHistory()
    }

    private fun renderHistory() {
        val history = model.historyForCurrentScope().read()
        renderKeywords(binding.historyContainer, history)
        binding.clearHistoryButton.isVisible = history.isNotEmpty()
    }

    private fun renderKeywords(container: ViewGroup, keywords: List<String>) {
        container.removeAllViews()
        val padH = (12 * resources.displayMetrics.density).toInt()
        val padV = (7 * resources.displayMetrics.density).toInt()
        val marginEndPx = (8 * resources.displayMetrics.density).toInt()
        keywords.forEach { keyword ->
            container.addView(TextView(this).apply {
                text = keyword
                setTextColor(getColor(R.color.text_primary))
                textSize = 12.5f
                setBackgroundResource(R.drawable.bg_chip)
                setPadding(padH, padV, padH, padV)
                isClickable = true
                attachPressFeedback(PressFeedbackTier.BUTTON)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    marginEnd = marginEndPx
                }
                setOnClickListener {
                    binding.searchEdit.setText(keyword)
                    binding.searchEdit.setSelection(keyword.length)
                    executeSearch()
                }
            })
        }
        if (keywords.isEmpty()) {
            container.addView(TextView(this).apply {
                text = "暂无搜索历史"
                setTextColor(getColor(R.color.text_secondary))
                textSize = 13f
            })
        }
    }

    private fun confirmClearHistory() {
        showDestructiveConfirmation(
            R.string.search_history_clear_title,
            getString(R.string.search_history_clear_message),
            R.string.search_history_clear_action,
        ) {
            model.historyForCurrentScope().clear()
            renderHistory()
            Toast.makeText(this, R.string.search_history_cleared, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        loadVisibleResultDetails()
        loadVisibleGuessDetails()
    }

    override fun onStop() {
        resultDetailsJob?.cancel()
        resultDetailsJob = null
        guessDetailsJob?.cancel()
        guessDetailsJob = null
        super.onStop()
    }

    override fun onDestroy() {
        suggestionJob?.cancel()
        resultHistoryJob?.cancel()
        guessHistoryJob?.cancel()
        downloadDetailJob?.cancel()
        clearResultDetails()
        clearGuessDetails()
        super.onDestroy()
    }

    companion object {
        internal fun animeIntent(context: Context): Intent =
            Intent(context, SearchActivity::class.java).putExtra(EXTRA_ANIME, true)

        internal fun shortDramaIntent(context: Context): Intent =
            Intent(context, SearchActivity::class.java).putExtra(EXTRA_SHORT_DRAMA, true)

        private const val EXTRA_ANIME = "anime"
        private const val EXTRA_SHORT_DRAMA = "shortDrama"
        private const val STATE_SCOPE = "search_scope"
        private const val GUESS_SKELETON_COUNT = 3
        private const val GUESS_DETAIL_PREFETCH_LIMIT = 12
        private const val SUGGESTION_DELAY_MS = 300L
    }
}
