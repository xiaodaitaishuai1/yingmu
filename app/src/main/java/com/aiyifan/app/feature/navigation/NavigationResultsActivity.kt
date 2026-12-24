package com.aiyifan.app.feature.navigation

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Button
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.os.BundleCompat
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.BuildConfig
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.data.ShortDramaDiscovery
import com.aiyifan.app.core.data.anime.ANIME_GENRE_CATEGORIES
import com.aiyifan.app.core.data.anime.AnimeBrowseQuery
import com.aiyifan.app.core.data.anime.AnimeBrowseSort
import com.aiyifan.app.core.data.remote.NavigationChannel
import com.aiyifan.app.core.data.remote.ChannelSort
import com.aiyifan.app.core.data.remote.NavigationTag
import com.aiyifan.app.core.data.remote.SHORT_DRAMA_CHANNEL_ID
import com.aiyifan.app.core.model.VideoSummary
import com.aiyifan.app.core.startup.AppMode
import com.aiyifan.app.core.startup.StartupSession
import com.aiyifan.app.core.ui.PressFeedbackTier
import com.aiyifan.app.core.ui.VideoPosterAdapter
import com.aiyifan.app.core.ui.applySystemBarsPadding
import com.aiyifan.app.core.ui.attachPressFeedback
import com.aiyifan.app.core.ui.catalogChip
import com.aiyifan.app.core.ui.createOptionsSheet
import com.aiyifan.app.core.ui.setupEdgeToEdge
import com.aiyifan.app.databinding.ActivityNavigationResultsBinding
import com.aiyifan.app.databinding.ItemCatalogResultActionBinding
import com.aiyifan.app.feature.search.SearchActivity
import com.aiyifan.app.feature.startup.StartupActivity
import com.aiyifan.app.feature.video.VideoPlayerActivity
import com.bumptech.glide.Glide
import java.util.Calendar
import com.aiyifan.app.core.ui.ContentStatusKind
import com.aiyifan.app.core.ui.renderContentStatus
import com.aiyifan.app.core.ui.setCollapsingEnabled
import com.aiyifan.app.core.ui.syncStatusViewportPadding
import com.google.android.material.appbar.AppBarLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

class NavigationResultsActivity : AppCompatActivity() {
    private lateinit var binding: ActivityNavigationResultsBinding
    private lateinit var adapter: VideoPosterAdapter
    private val repository get() = AppGraph.channelNavigationRepository
    private val videos = linkedMapOf<String, VideoSummary>()
    private var page = 1
    private var hasMore = true
    private var failed = false
    private var loadJob: Job? = null
    private var animeQuery = AnimeBrowseQuery()
    private var channelSort = ChannelSort.DEFAULT
    private val anime by lazy { BuildConfig.ANIME_ENABLED && intent.getBooleanExtra("anime", false) }
    private var channelId = ""
    private var channelName = ""
    private var channels = emptyList<NavigationChannel>()
    private var openWithAll = false
    private var filters = VideoFilters()
    private var channelTags = emptyList<NavigationTag>()
    private val regions = sortedSetOf<String>()
    private val languages = sortedSetOf<String>()
    private var filtersExpanded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        if (StartupSession.mode != AppMode.ONLINE) {
            super.onCreate(null)
            StartupActivity.restart(this)
            return
        }
        super.onCreate(savedInstanceState)
        setupEdgeToEdge()
        binding = ActivityNavigationResultsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarsPadding(left = true, right = true, bottom = true)
        binding.topBar.applySystemBarsPadding(top = true, growHeight = true)
        binding.backButton.attachPressFeedback(PressFeedbackTier.ICON)
        binding.backButton.setOnClickListener { finish() }
        binding.searchButton.attachPressFeedback(PressFeedbackTier.ICON)
        binding.searchButton.setOnClickListener {
            val searchIntent = when {
                anime -> SearchActivity.animeIntent(this)
                channelId == SHORT_DRAMA_CHANNEL_ID -> SearchActivity.shortDramaIntent(this)
                else -> Intent(this, SearchActivity::class.java)
            }
            startActivity(searchIntent)
        }
        binding.resultStatusContainer.syncStatusViewportPadding(binding.navigationAppBar)
        listOf(binding.sortAction.root, binding.filterAction.root).forEach { action ->
            ViewCompat.setAccessibilityDelegate(action, object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = Button::class.java.name
                }
            })
        }
        binding.resultSkeletonGrid.showSkeletonGrid(extraRowHeight = resources.getDimensionPixelSize(R.dimen.dp_34))

        val initialTag = NavigationTag(intent.getStringExtra("tagId").orEmpty(), intent.getStringExtra("tagName").orEmpty(),
            intent.getIntExtra("classType", 1), intent.getIntExtra("index", 1), intent.getStringExtra("subId").orEmpty())
        if (anime) {
            animeQuery = AnimeBrowseQuery(
                year = savedInstanceState?.getInt("year")?.takeIf { it > 0 },
                season = savedInstanceState?.getInt("season")?.takeIf { it in 1..4 },
                minimumScore = savedInstanceState?.getInt("minimumScore")?.takeIf { it > 0 },
                genre = if (savedInstanceState != null && savedInstanceState.containsKey("genre")) {
                    savedInstanceState.getString("genre")?.takeIf(String::isNotBlank)
                } else {
                    intent.getStringExtra("genre")?.takeIf(String::isNotBlank)
                },
                sort = AnimeBrowseSort.entries.firstOrNull { it.name == savedInstanceState?.getString("sort") }
                    ?: AnimeBrowseSort.DATE,
            )
        }
        openWithAll = intent.getBooleanExtra("openWithAll", false)
        channelId = savedInstanceState?.getString("activeChannel") ?: intent.getStringExtra("channelId").orEmpty()
        channelName = intent.getStringExtra("channelName").orEmpty()
        channels = intent.extras?.readChannels().orEmpty()
        channels.firstOrNull { it.id == channelId }?.let(::setChannel)
        if (!openWithAll) {
            channelTags = intent.extras?.readTags("channelTags").orEmpty().ifEmpty { listOf(initialTag) }
            filters = VideoFilters(tags = listOf(initialTag))
        }
        savedInstanceState?.readTags("selectedTags")?.let { tags ->
            filters = VideoFilters(
                tags = tags,
                year = savedInstanceState.getInt("videoYear").takeIf { it > 0 },
                minimumScore = savedInstanceState.getInt("videoMinimumScore").takeIf { it > 0 },
                region = savedInstanceState.getString("videoRegion"),
                language = savedInstanceState.getString("videoLanguage"),
            )
        }
        regions.addAll(savedInstanceState?.getStringArrayList("regions").orEmpty())
        languages.addAll(savedInstanceState?.getStringArrayList("languages").orEmpty())
        channelSort = ChannelSort.entries.firstOrNull { it.name == savedInstanceState?.getString("channelSort") }
            ?: ChannelSort.DEFAULT
        adapter = VideoPosterAdapter(Glide.with(this)) { video ->
            startActivity(VideoPlayerActivity.intent(this, video.mediaKey, autoPlayAnime = anime))
        }
        binding.recycler.layoutManager = GridLayoutManager(this, 3)
        binding.recycler.adapter = adapter
        binding.recycler.itemAnimator = null
        binding.recycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy > 0 && !recyclerView.canScrollVertically(1) && !failed) loadNext()
            }
        })
        binding.toggleFiltersButton.attachPressFeedback(PressFeedbackTier.LINK)
        binding.toggleFiltersButton.setOnClickListener {
            androidx.transition.TransitionManager.beginDelayedTransition(binding.root)
            filtersExpanded = !filtersExpanded
            updateInlineFilterToggle()
        }
        renderChannels()
        renderTools()
        loadNext()
    }

    private fun renderTools() {
        binding.title.text = when {
            anime -> getString(R.string.catalog_anime)
            openWithAll && channels.size > 1 -> getString(R.string.catalog_navigation)
            openWithAll && channelId == SHORT_DRAMA_CHANNEL_ID -> getString(R.string.catalog_short_drama)
            else -> channelName
        }
        binding.sortAction.root.isVisible = anime || channelId == MOVIE_CHANNEL_ID
        if (anime) {
            val label = when (animeQuery.sort) {
                AnimeBrowseSort.DATE -> R.string.catalog_sort
                AnimeBrowseSort.RANK -> R.string.catalog_sort_rank_short
                AnimeBrowseSort.SCORE -> R.string.catalog_sort_score_short
                AnimeBrowseSort.HEAT -> R.string.catalog_sort_heat_short
            }
            addSortAction(label, sortLabel(animeQuery.sort), ::showSort)
            addFilterAction(animeQuery.activeFilterCount, ::showFilters)
        } else {
            if (channelId == MOVIE_CHANNEL_ID) {
                val label = when (channelSort) {
                    ChannelSort.DEFAULT -> R.string.catalog_sort
                    ChannelSort.PLAY_COUNT -> R.string.catalog_sort_plays_short
                    ChannelSort.SCORE -> R.string.catalog_sort_score_short
                }
                addSortAction(label, movieSortLabel(channelSort), ::showMovieSort)
            }
            addFilterAction(filters.activeFilterCount(defaultFilters()), ::showChannelFilters)
        }
        renderInlineFilterRows()
    }

    private fun renderInlineFilterRows() {
        binding.primaryFilterRows.removeAllViews()
        binding.extraFilterRows.removeAllViews()
        val rows = mutableListOf<Pair<List<Pair<String, Boolean>>, (Int) -> Unit>>()
        if (anime) {
            val genreItems = listOf(getString(R.string.catalog_all_option) to (animeQuery.genre == null)) +
                ANIME_GENRE_CATEGORIES.map { it to (animeQuery.genre == it) }
            rows += genreItems to { idx ->
                val target = if (idx == 0) null else ANIME_GENRE_CATEGORIES[idx - 1]
                if (target != animeQuery.genre) {
                    animeQuery = animeQuery.copy(genre = target)
                    restart()
                }
            }
            val sorts = AnimeBrowseSort.entries
            rows += sorts.map { getString(sortLabel(it)) to (it == animeQuery.sort) } to { idx ->
                val target = sorts[idx]
                if (target != animeQuery.sort) {
                    animeQuery = animeQuery.copy(sort = target)
                    restart()
                }
            }
            val currentYear = Calendar.getInstance().get(Calendar.YEAR)
            val yearList = (currentYear downTo 2016).toList()
            val yearItems = listOf(getString(R.string.catalog_all_option) to (animeQuery.year == null)) +
                yearList.map { it.toString() to (animeQuery.year == it) }
            rows += yearItems to { idx ->
                val target = if (idx == 0) null else yearList[idx - 1]
                if (target != animeQuery.year) {
                    animeQuery = animeQuery.copy(year = target, season = animeQuery.season?.takeIf { target != null })
                    restart()
                }
            }
            val seasonOptions = listOf(null, 1, 2, 3, 4)
            val seasonItems = seasonOptions.map { season ->
                val label = when (season) {
                    1 -> "1月冬番"
                    2 -> "4月春番"
                    3 -> "7月夏番"
                    4 -> "10月秋番"
                    else -> getString(R.string.catalog_all_option)
                }
                label to (animeQuery.season == season)
            }
            rows += seasonItems to { idx ->
                val target = seasonOptions[idx]
                if (target != animeQuery.season) {
                    val effectiveYear = if (target != null) animeQuery.year ?: currentYear else animeQuery.year
                    animeQuery = animeQuery.copy(year = effectiveYear, season = target)
                    restart()
                }
            }
            val scoreOptions = listOf(null, 8, 7, 6)
            val scoreItems = scoreOptions.map { score ->
                (if (score == null) getString(R.string.catalog_all_option) else "${score}分以上") to (animeQuery.minimumScore == score)
            }
            rows += scoreItems to { idx ->
                val target = scoreOptions[idx]
                if (target != animeQuery.minimumScore) {
                    animeQuery = animeQuery.copy(minimumScore = target)
                    restart()
                }
            }
        } else {
            if (channelId == MOVIE_CHANNEL_ID) {
                val sorts = ChannelSort.entries
                rows += sorts.map { getString(movieSortLabel(it)) to (it == channelSort) } to { idx ->
                    val target = sorts[idx]
                    if (target != channelSort) {
                        channelSort = target
                        restart()
                    }
                }
            }
            val special = filters.tags.singleOrNull()?.classType == 2
            val relevant = channelTags.filter { it.classType == if (special) 2 else 1 }
            val groups = if (special) mapOf(1 to relevant) else relevant.groupBy(NavigationTag::index).toSortedMap()
            groups.values.forEach { tags ->
                if (tags.isNotEmpty()) {
                    val activeTag = filters.tags.firstOrNull { selected -> tags.any { it.id == selected.id } }
                    val items = if (special) {
                        tags.map { it.name to (it.id == activeTag?.id) }
                    } else {
                        listOf(getString(R.string.catalog_all_option) to (activeTag == null)) +
                            tags.map { it.name to (it.id == activeTag?.id) }
                    }
                    rows += items to { idx ->
                        val others = filters.tags.filterNot { selected -> tags.any { it.id == selected.id } }
                        val nextTags = when {
                            special -> others + tags[idx]
                            idx == 0 -> others
                            else -> others + tags[idx - 1]
                        }
                        if (nextTags != filters.tags) {
                            filters = filters.copy(tags = nextTags)
                            restart()
                        }
                    }
                }
            }
            val yearList = (Calendar.getInstance().get(Calendar.YEAR) downTo 2016).toList()
            val yearItems = listOf(getString(R.string.catalog_all_option) to (filters.year == null)) +
                yearList.map { it.toString() to (filters.year == it) }
            rows += yearItems to { idx ->
                val target = if (idx == 0) null else yearList[idx - 1]
                if (target != filters.year) {
                    filters = filters.copy(year = target)
                    restart()
                }
            }
            if (2 !in groups && regions.isNotEmpty()) {
                val regionList = regions.toList()
                val regionItems = listOf(getString(R.string.catalog_all_option) to (filters.region == null)) +
                    regionList.map { it to (filters.region == it) }
                rows += regionItems to { idx ->
                    val target = if (idx == 0) null else regionList[idx - 1]
                    if (target != filters.region) {
                        filters = filters.copy(region = target)
                        restart()
                    }
                }
            }
            if (languages.isNotEmpty()) {
                val langList = languages.toList()
                val langItems = listOf(getString(R.string.catalog_all_option) to (filters.language == null)) +
                    langList.map { it to (filters.language == it) }
                rows += langItems to { idx ->
                    val target = if (idx == 0) null else langList[idx - 1]
                    if (target != filters.language) {
                        filters = filters.copy(language = target)
                        restart()
                    }
                }
            }
        }

        val visibleLimit = if (channels.size > 1) 2 else 3
        rows.forEachIndexed { rowIndex, (items, onSelect) ->
            val container = if (rowIndex < visibleLimit) binding.primaryFilterRows else binding.extraFilterRows
            container.addView(buildInlineFilterRow(items, onSelect))
        }
        binding.toggleFiltersButton.isVisible = rows.size > visibleLimit
        updateInlineFilterToggle()
    }

    private fun updateInlineFilterToggle() {
        binding.extraFilterRows.isVisible = filtersExpanded && binding.extraFilterRows.childCount > 0
        binding.toggleFiltersButton.text = if (filtersExpanded) "收起筛选 ▴" else "展开更多筛选 ▾"
    }

    private fun buildInlineFilterRow(
        items: List<Pair<String, Boolean>>,
        onSelect: (Int) -> Unit,
    ): View {
        val scroll = com.aiyifan.app.core.ui.FadingHorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val row = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            val inset = resources.getDimensionPixelSize(R.dimen.page_content_inset)
            setPadding(inset, 0, inset, 0)
        }
        var selectedChip: View? = null
        items.forEachIndexed { idx, (label, selected) ->
            val chip = catalogChip(label) { clicked ->
                scroll.smoothCenterChild(clicked)
                onSelect(idx)
            }.apply {
                isSelected = selected
            }
            if (selected) selectedChip = chip
            row.addView(chip)
        }
        scroll.addView(row)
        selectedChip?.let { scroll.smoothCenterChild(it) }
        return scroll
    }

    private fun addSortAction(label: Int, selected: Int, action: () -> Unit) {
        renderResultAction(binding.sortAction, R.drawable.ic_catalog_sort, label, label != R.string.catalog_sort,
            getString(R.string.catalog_sort_description, getString(selected)), action = action)
    }

    private fun addFilterAction(count: Int, action: () -> Unit) {
        val description = if (count > 0) getString(R.string.catalog_filter_description, count)
            else getString(R.string.catalog_filter)
        renderResultAction(binding.filterAction, R.drawable.ic_catalog_filter, R.string.catalog_filter,
            count > 0, description, count, action)
    }

    private fun renderResultAction(
        item: ItemCatalogResultActionBinding,
        icon: Int,
        label: Int,
        active: Boolean,
        description: String,
        count: Int = 0,
        action: () -> Unit,
    ) {
        item.icon.setImageResource(icon)
        item.label.setText(label)
        item.count.isVisible = count > 0
        if (count > 0) item.count.text = getString(R.string.catalog_filter_count, count)
        item.root.apply {
            isSelected = active
            contentDescription = description
            setOnClickListener { action() }
        }
    }

    private fun renderChannels() {
        binding.resultChannelsScroll.isVisible = channels.size > 1
        channels.forEach { channel ->
            binding.resultChannels.addView(catalogChip(channel.name) { chip ->
                if (channel.id != channelId) {
                    setChannel(channel)
                    for (index in 0 until binding.resultChannels.childCount) {
                        binding.resultChannels.getChildAt(index).apply { isSelected = tag == channelId }
                    }
                    binding.resultChannelsScroll.smoothCenterChild(chip)
                    restart()
                }
            }.apply {
                tag = channel.id
                isSelected = channel.id == channelId
            })
        }
    }

    private fun defaultFilters() =
        VideoFilters(tags = if (channelTags.any { it.classType == 1 }) emptyList() else channelTags.take(1))

    private fun setChannel(channel: NavigationChannel) {
        channelId = channel.id
        channelName = channel.name
        channelSort = ChannelSort.DEFAULT
        channelTags = channel.tags
        regions.clear()
        languages.clear()
        filters = defaultFilters()
    }

    private fun showMovieSort() {
        val options = ChannelSort.entries
        val labels = options.map { getString(movieSortLabel(it)) }
        createOptionsSheet(getString(R.string.catalog_sort), labels, channelSort.ordinal) { index ->
            val sort = options[index]
            if (sort != channelSort) {
                channelSort = sort
                restart()
            }
        }.show()
    }

    private fun showChannelFilters() {
        val special = filters.tags.singleOrNull()?.classType == 2
        val relevant = channelTags.filter { it.classType == if (special) 2 else 1 }
        val sheet = CatalogFilterSheet(this, filters, defaultFilters()) { selection ->
            if (selection != filters) {
                filters = selection
                restart()
            }
        }
        val groups = if (special) mapOf(1 to relevant) else relevant.groupBy(NavigationTag::index).toSortedMap()
        groups.forEach { (slot, tags) ->
            val label = when (slot) {
                1 -> R.string.catalog_genre
                2 -> R.string.catalog_region
                else -> R.string.catalog_filter
            }
            val options: List<Pair<NavigationTag?, String>> =
                (if (special) emptyList() else listOf(null to getString(R.string.catalog_all))) + tags.map { it to it.name }
            sheet.row(label, options,
                { state -> state.tags.firstOrNull { special || it.index == slot } },
                { state, tag -> state.copy(tags = state.tags.filterNot { special || it.index == slot } + listOfNotNull(tag)) })
        }
        if (2 !in groups && (regions.isNotEmpty() || filters.region != null)) {
            sheet.row(R.string.catalog_region, metadataChoices(regions, filters.region),
                VideoFilters::region, { state, region -> state.copy(region = region) })
        }
        if (languages.isNotEmpty() || filters.language != null) {
            sheet.row(R.string.catalog_language, metadataChoices(languages, filters.language),
                VideoFilters::language, { state, language -> state.copy(language = language) })
        }
        val currentYear = Calendar.getInstance().get(Calendar.YEAR)
        sheet.row(R.string.catalog_year, numberChoices(currentYear + 1 downTo 1960, R.string.catalog_year_value),
            VideoFilters::year, { state, year -> state.copy(year = year) })
        sheet.row(R.string.catalog_minimum_score, numberChoices(7..9, R.string.catalog_minimum_score_value),
            VideoFilters::minimumScore, { state, rating -> state.copy(minimumScore = rating) })
        sheet.show()
    }

    private fun metadataChoices(values: Set<String>, selected: String?): List<Pair<String?, String>> =
        listOf(null to getString(R.string.catalog_all)) +
            (values + listOfNotNull(selected)).sorted().map { it to it }

    private fun showSort() {
        val options = AnimeBrowseSort.entries
        createOptionsSheet(getString(R.string.catalog_sort), options.map { getString(sortLabel(it)) }, options.indexOf(animeQuery.sort)) {
            applyQuery(animeQuery.copy(sort = options[it]))
        }.show()
    }

    private fun showFilters() = showAnimeBrowseFilters(animeQuery, ::applyQuery)

    private fun applyQuery(query: AnimeBrowseQuery) {
        if (query == animeQuery) return
        animeQuery = query
        restart()
    }

    private fun restart() {
        loadJob?.cancel()
        loadJob = null
        videos.clear()
        adapter.submitList(emptyList())
        binding.recycler.scrollToPosition(0)
        page = 1
        hasMore = true
        failed = false
        renderTools()
        loadNext()
    }

    private fun loadNext() {
        if (loadJob?.isActive == true || !hasMore) return
        failed = false
        binding.resultStatusContainer.isVisible = false
        binding.resultContentContainer.isVisible = true
        binding.navigationAppBar.setCollapsingEnabled(true, AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL)
        binding.resultStatus.renderContentStatus(null)
        binding.resultSkeleton.isVisible = videos.isEmpty()
        binding.pageStatus.renderContentStatus(R.string.video_loading.takeUnless { videos.isEmpty() }, compact = true)
        val requestedFilters = filters
        val requestedQuery = animeQuery
        val requestedSort = channelSort
        val requestedChannel = channelId
        val type = if (anime) getString(R.string.anime_entry) else channelName
        loadJob = lifecycleScope.launch {
            try {
                var checked = 0
                val initialCount = videos.size
                val initialRegions = regions.size
                val initialLanguages = languages.size
                do {
                    val result = if (anime) AppGraph.bangumiClient.browse(requestedQuery, page)
                        else repository.loadVideos(requestedChannel, requestedFilters.tags, page, sort = requestedSort)
                    ensureActive()
                    if (!anime) result.videos.forEach {
                        it.area?.let(regions::add)
                        it.language?.let(languages::add)
                    }
                    if (requestedChannel == SHORT_DRAMA_CHANNEL_ID) ShortDramaDiscovery.remember(
                        this@NavigationResultsActivity, result.videos.map(VideoSummary::mediaKey),
                    )
                    result.videos.filter(requestedFilters::matches).forEach {
                        val video = if (it.contentType.isNullOrBlank() && it.mediaType.isNullOrBlank()) it.copy(mediaType = type) else it
                        videos.putIfAbsent(video.mediaKey, video)
                    }
                    hasMore = result.hasMore
                    page++
                    checked++
                } while (hasMore && videos.size == initialCount && requestedFilters.requiresLocalFiltering && checked < MAX_FILTER_PAGES)
                if (!anime && (regions.size != initialRegions || languages.size != initialLanguages)) {
                    renderInlineFilterRows()
                }
                val foundMore = videos.size > initialCount
                adapter.submitList(videos.values.toList()) {
                    if (foundMore && hasMore && !binding.recycler.canScrollVertically(1)) {
                        binding.recycler.post { loadNext() }
                    }
                }
                renderResultsStatus(allowContinuation = !foundMore)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                ensureActive()
                Log.w("NavigationResults", "Catalog request failed", error)
                failed = true
                adapter.submitList(videos.values.toList())
                renderResultsStatus()
            }
        }
    }

    private fun renderResultsStatus(allowContinuation: Boolean = false) {
        binding.resultSkeleton.isVisible = false
        val status = when {
            failed -> R.string.navigation_load_failed
            videos.isEmpty() && hasMore && allowContinuation -> R.string.catalog_filtered_partial
            videos.isEmpty() && !hasMore -> R.string.navigation_results_empty
            else -> null
        }
        val action = when {
            failed -> R.string.navigation_retry
            hasMore && (allowContinuation || videos.isEmpty()) -> R.string.catalog_continue_search
            else -> null
        }
        val kind = if (failed) ContentStatusKind.ERROR else ContentStatusKind.EMPTY
        val retry: (() -> Unit)? = if (action == null) null else ::loadNext
        val showingEmpty = videos.isEmpty()
        val showFullStatus = showingEmpty && status != null
        binding.resultStatusContainer.isVisible = showFullStatus
        binding.resultContentContainer.isVisible = !showFullStatus
        binding.navigationAppBar.setCollapsingEnabled(!showFullStatus, AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL)
        binding.resultStatus.renderContentStatus(status.takeIf { showingEmpty }, action ?: R.string.navigation_retry,
            kind, onAction = retry.takeIf { showingEmpty })
        binding.pageStatus.renderContentStatus(
            R.string.content_append_failed.takeIf { failed && !showingEmpty },
            action ?: R.string.navigation_retry, kind, compact = true, onAction = retry.takeUnless { showingEmpty },
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::binding.isInitialized) {
            outState.putInt("year", animeQuery.year ?: 0)
            outState.putInt("season", animeQuery.season ?: 0)
            outState.putInt("minimumScore", animeQuery.minimumScore ?: 0)
            outState.putString("genre", animeQuery.genre)
            outState.putString("sort", animeQuery.sort.name)
            outState.putString("channelSort", channelSort.name)
            outState.putString("activeChannel", channelId)
            outState.putParcelableArrayList("selectedTags", ArrayList(filters.tags.map(NavigationTag::toBundle)))
            outState.putInt("videoYear", filters.year ?: 0)
            outState.putInt("videoMinimumScore", filters.minimumScore ?: 0)
            outState.putString("videoRegion", filters.region)
            outState.putString("videoLanguage", filters.language)
            outState.putStringArrayList("regions", ArrayList(regions))
            outState.putStringArrayList("languages", ArrayList(languages))
        }
        super.onSaveInstanceState(outState)
    }

    private fun sortLabel(sort: AnimeBrowseSort) = when (sort) {
        AnimeBrowseSort.DATE -> R.string.catalog_anime_date
        AnimeBrowseSort.RANK -> R.string.catalog_anime_rank
        AnimeBrowseSort.SCORE -> R.string.catalog_anime_score
        AnimeBrowseSort.HEAT -> R.string.catalog_anime_heat
    }

    private fun movieSortLabel(sort: ChannelSort) = when (sort) {
        ChannelSort.DEFAULT -> R.string.catalog_sort_default
        ChannelSort.PLAY_COUNT -> R.string.catalog_sort_plays
        ChannelSort.SCORE -> R.string.catalog_anime_score
    }

    companion object {
        private const val MOVIE_CHANNEL_ID = "3"
        private const val MAX_FILTER_PAGES = 4

        fun intent(context: Context, channel: NavigationChannel, tag: NavigationTag): Intent =
            Intent(context, NavigationResultsActivity::class.java)
                .putExtra("channelId", channel.id).putExtra("channelName", channel.name)
                .putExtra("tagId", tag.id).putExtra("tagName", tag.name)
                .putExtra("classType", tag.classType).putExtra("index", tag.index).putExtra("subId", tag.subId)
                .putParcelableArrayListExtra("channelTags", ArrayList(channel.tags.map(NavigationTag::toBundle)))

        internal fun forAnime(context: Context, genre: String? = null) =
            Intent(context, NavigationResultsActivity::class.java)
                .putExtra("anime", true)
                .apply { if (!genre.isNullOrBlank()) putExtra("genre", genre) }

        internal fun forChannels(context: Context, channels: List<NavigationChannel>, requestedId: String?): Intent {
            val initial = channels.firstOrNull { it.id == requestedId } ?: channels.first()
            return Intent(context, NavigationResultsActivity::class.java)
                .putExtra("openWithAll", true)
                .putExtra("channelId", initial.id)
                .putParcelableArrayListExtra("channels", ArrayList(channels.map {
                    bundleOf("id" to it.id, "name" to it.name, "tags" to ArrayList(it.tags.map(NavigationTag::toBundle)))
                }))
        }
    }
}

private fun NavigationTag.toBundle() = bundleOf("id" to id, "name" to name, "type" to classType, "slot" to index, "subId" to subId)

private fun Bundle.readTags(key: String): List<NavigationTag>? =
    BundleCompat.getParcelableArrayList(this, key, Bundle::class.java)?.map {
        NavigationTag(it.getString("id").orEmpty(), it.getString("name").orEmpty(), it.getInt("type"),
            it.getInt("slot"), it.getString("subId").orEmpty())
    }

private fun Bundle.readChannels(): List<NavigationChannel>? =
    BundleCompat.getParcelableArrayList(this, "channels", Bundle::class.java)?.map {
        NavigationChannel(it.getString("id").orEmpty(), it.getString("name").orEmpty(), it.readTags("tags").orEmpty())
    }


internal data class VideoFilters(
    val tags: List<NavigationTag> = emptyList(),
    val year: Int? = null,
    val minimumScore: Int? = null,
    val region: String? = null,
    val language: String? = null,
) {
    val requiresLocalFiltering get() = localFilterCount > 0
    private val localFilterCount get() = listOfNotNull(year, minimumScore, region, language).size

    fun activeFilterCount(defaults: VideoFilters): Int = tags.count { it !in defaults.tags } + localFilterCount

    fun matches(video: VideoSummary): Boolean {
        if (region != null && video.area != region) return false
        if (language != null && video.language != language) return false
        val publishedYear = video.releaseDate?.take(4)?.toIntOrNull() ?: video.year?.toIntOrNull()
        if (year != null && publishedYear != year) return false
        val score = video.score?.trim()?.toDoubleOrNull()
        return minimumScore == null || (score != null && score >= minimumScore && score <= 10)
    }
}
