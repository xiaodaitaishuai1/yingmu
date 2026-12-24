package com.aiyifan.app.feature.shortdrama

import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.VisibleForTesting
import androidx.core.view.children
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.R
import com.aiyifan.app.feature.search.SearchActivity
import com.aiyifan.app.feature.history.HistoryActivity
import com.aiyifan.app.feature.navigation.NavigationActivity
import com.aiyifan.app.feature.navigation.NavigationResultsActivity
import com.aiyifan.app.core.data.remote.SHORT_DRAMA_CHANNEL_ID
import com.aiyifan.app.core.data.ShortDramaDiscovery
import com.aiyifan.app.core.model.VideoSummary
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.data.HomeVideoPage
import com.aiyifan.app.core.model.ShortDramaCategory
import com.aiyifan.app.core.ui.PressFeedbackTier
import com.aiyifan.app.core.ui.applySystemBarsPadding
import com.aiyifan.app.core.ui.attachPressFeedback
import com.aiyifan.app.core.ui.catalogChip
import com.aiyifan.app.core.ui.VideoPosterAdapter
import com.aiyifan.app.core.ui.ContentStatusKind
import com.aiyifan.app.core.ui.renderContentStatus
import com.aiyifan.app.core.ui.replayStaggeredEntrance
import com.aiyifan.app.core.ui.resumedImageRequests
import com.aiyifan.app.core.ui.setCollapsingEnabled
import com.aiyifan.app.core.ui.syncStatusViewportPadding
import com.aiyifan.app.databinding.FragmentShortDramaBinding
import com.aiyifan.app.feature.video.VideoPlayerActivity
import com.bumptech.glide.RequestManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

class ShortDramaFragment : Fragment() {
    private var binding: FragmentShortDramaBinding? = null
    private var pagination = ShortDramaPagination()
    private lateinit var adapter: VideoPosterAdapter
    @VisibleForTesting
    internal lateinit var images: RequestManager
        private set
    private var requestJob: Job? = null
    private lateinit var releaseDateJobs: Job
    private var loadingCategories = false
    private var categoryRefreshPending = false
    private var failed = false
    private var failedPage: Int? = null
    private var refreshRequired = false
    private var selectedCategory: ShortDramaCategory? = null
    private var categories: List<ShortDramaCategory> = emptyList()
    private var requestVersion = 0L
    private var scrollToFirstPage = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        FragmentShortDramaBinding.inflate(inflater, container, false).also { binding = it }.root

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val ui = requireNotNull(binding)
        releaseDateJobs = Job(viewLifecycleOwner.lifecycleScope.coroutineContext[Job])
        pagination = ShortDramaPagination()
        images = resumedImageRequests()
        adapter = VideoPosterAdapter(images, getString(R.string.tab_short_drama)) { video ->
            startActivity(VideoPlayerActivity.intent(requireContext(), video.mediaKey))
        }
        ui.dramaCatalogActions.catalogSearch.attachPressFeedback(PressFeedbackTier.ICON)
        ui.dramaCatalogActions.catalogHistory.attachPressFeedback(PressFeedbackTier.ICON)
        ui.dramaNavigation.attachPressFeedback(PressFeedbackTier.ICON)
        ui.dramaCatalogActions.catalogSearch.setOnClickListener {
            startActivity(SearchActivity.shortDramaIntent(requireContext()))
        }
        ui.dramaCatalogActions.catalogHistory.setOnClickListener {
            startActivity(HistoryActivity.forShortDrama(requireContext()))
        }
        ui.dramaNavigation.setOnClickListener {
            val channels = AppGraph.channelNavigationRepository.cachedChannels().filter { it.id == SHORT_DRAMA_CHANNEL_ID }
            startActivity(if (channels.isEmpty()) NavigationActivity.fromShortDrama(requireContext())
                else NavigationResultsActivity.forChannels(requireContext(), channels, SHORT_DRAMA_CHANNEL_ID))
        }
        val layout = GridLayoutManager(requireContext(), 3)
        ui.dramaRecycler.applySystemBarsPadding(bottom = true)
        ui.dramaSkeletonGrid.applySystemBarsPadding(bottom = true)
        ui.dramaRecycler.setRootDockBottomFade(true)
        ui.dramaRecycler.layoutManager = layout
        ui.dramaRecycler.itemAnimator = null
        ui.dramaRecycler.adapter = adapter
        ui.dramaSkeletonGrid.showSkeletonGrid()
        ui.dramaRecycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy > 0 && !failed && layout.findLastVisibleItemPosition() >= adapter.itemCount - 6) load()
            }
        })
        ui.dramaRefresh.setOnRefreshListener { reload() }
        // 只有列表真正到顶才允许下拉刷新，否则手势会先被刷新容器吃掉，顶部栏收不回去
        ui.dramaRefresh.setOnChildScrollUpCallback { _, _ -> ui.dramaRecycler.canScrollVertically(-1) }
        ui.dramaStatusContainer.syncStatusViewportPadding(
            ui.dramaAppBar,
            resources.getDimensionPixelSize(R.dimen.floating_dock_clearance),
        )
        renderCategories()
        loadCategories()
        load(refresh = true)
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden) {
            binding?.dramaRecycler?.replayStaggeredEntrance()
        }
    }

    private fun loadCategories(refresh: Boolean = false) {
        val ui = binding ?: return
        if (categories.isNotEmpty()) return
        if (loadingCategories) {
            if (refresh) categoryRefreshPending = true
            return
        }
        loadingCategories = true
        renderCategoryRow(ui)
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                var revalidate = refresh
                do {
                    categoryRefreshPending = false
                    try {
                        val result = AppGraph.catalogRepository.getShortDramaCategories(refresh = revalidate)
                        if (binding !== ui) return@launch
                        categories = result
                        renderCategories()
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Log.w("ShortDramaFragment", "Category request failed: ${error.javaClass.simpleName}")
                    }
                    revalidate = true
                } while (binding === ui && categories.isEmpty() && categoryRefreshPending)
            } finally {
                if (binding === ui) {
                    loadingCategories = false
                    renderCategoryRow(ui)
                }
            }
        }
    }

    private fun renderCategories() {
        val ui = binding ?: return
        ui.dramaCategoryContainer.removeAllViews()
        ui.dramaCategoryContainer.addView(requireContext().catalogChip(getString(R.string.short_drama_all)) {
            ui.dramaCategoryScroll.smoothCenterChild(it)
            selectCategory(null)
        })
        categories.forEach { category ->
            ui.dramaCategoryContainer.addView(requireContext().catalogChip(category.name) {
                ui.dramaCategoryScroll.smoothCenterChild(it)
                selectCategory(category)
            }.apply { tag = category.id })
        }
        updateCategoryAppearance()
    }

    private fun renderCategoryRow(ui: FragmentShortDramaBinding) {
        val allContentFailed = failedPage == 1 && selectedCategory == null && pagination.videos.isEmpty()
        ui.dramaCategoryContainer.isInvisible = categories.isEmpty()
        ui.dramaCategorySkeleton.root.isVisible = loadingCategories
        ui.dramaCategoryScroll.isVisible = !allContentFailed && (loadingCategories || categories.isNotEmpty())
    }

    private fun reload() {
        refreshRequired = true
        load(refresh = true)
        loadCategories(refresh = true)
    }

    private fun updateCategoryAppearance() {
        binding?.dramaCategoryContainer?.children?.forEach { view ->
            view.isSelected = view.tag == selectedCategory?.id
        }
    }

    private fun selectCategory(category: ShortDramaCategory?) {
        if (selectedCategory?.id == category?.id && pagination.videos.isNotEmpty()) return
        selectedCategory = category
        requestJob?.cancel()
        pagination = ShortDramaPagination()
        adapter.submitList(null)
        binding?.let { ui ->
            ui.dramaRecycler.stopScroll()
            ui.dramaRecycler.scrollToPosition(0)
            ui.dramaAppBar.setExpanded(true, false)
        }
        updateCategoryAppearance()
        load(refresh = true)
    }

    private fun load(refresh: Boolean = false) {
        val ui = binding ?: return
        val request = pagination.begin(refresh) ?: return
        if (request.page == 1) {
            requestVersion++
            releaseDateJobs.cancelChildren()
            scrollToFirstPage = false
        }
        val category = selectedCategory
        val categoryId = category?.id
        val version = requestVersion
        if (refresh) requestJob?.cancel()
        failed = false
        failedPage = null
        render()
        requestJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val response = if (category == null && request.page == 1 && refreshRequired) {
                    AppGraph.catalogRepository.refreshShortDramaPage()
                } else if (category != null && request.page == 1 && (refresh || refreshRequired)) {
                    AppGraph.catalogRepository.refreshShortDramaPage(category)
                } else if (category != null) {
                    AppGraph.catalogRepository.getShortDramaPage(category, request.page)
                } else {
                    AppGraph.catalogRepository.getShortDramaPage(request.page)
                }
                if (version == requestVersion && selectedCategory?.id == categoryId && pagination.complete(request, response)) {
                    ShortDramaDiscovery.remember(requireContext(), response.videos.map(VideoSummary::mediaKey))
                    if (request.page == 1) {
                        refreshRequired = false
                        scrollToFirstPage = true
                    }
                    submitVideos(ui, version)
                    if (category == null) loadReleaseDates(request.page, response, version)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (version == requestVersion && pagination.fail(request)) {
                    failed = true
                    failedPage = request.page
                    Log.w("ShortDramaFragment", "Page ${request.page} failed: ${error.javaClass.simpleName}")
                }
            } finally {
                if (binding === ui && version == requestVersion) render()
            }
        }
    }

    private fun loadReleaseDates(page: Int, response: HomeVideoPage, version: Long) {
        viewLifecycleOwner.lifecycleScope.launch(releaseDateJobs) {
            val dates = AppGraph.catalogRepository.loadCardReleaseDates(SHORT_DRAMA_CHANNEL_ID, page, response.videos)
            ensureActive()
            if (dates.isEmpty() || version != requestVersion) return@launch
            pagination.updateReleaseDates(dates)
            binding?.let { submitVideos(it, version) }
        }
    }

    private fun submitVideos(ui: FragmentShortDramaBinding, version: Long) {
        adapter.submitList(pagination.videos.ifEmpty { null }) {
            if (binding !== ui || version != requestVersion) return@submitList
            if (scrollToFirstPage) {
                scrollToFirstPage = false
                ui.dramaRecycler.scrollToPosition(0)
            }
            ui.dramaRecycler.post {
                if (binding === ui && version == requestVersion) loadIfViewportHasRoom()
            }
        }
    }

    private fun loadIfViewportHasRoom() {
        val ui = binding ?: return
        if (!failed && !pagination.loading && pagination.hasMore && !ui.dramaRecycler.canScrollVertically(1)) load()
    }

    private fun render() {
        val ui = binding ?: return
        val empty = pagination.videos.isEmpty()
        val showSkeleton = pagination.loading && empty
        val refreshing = pagination.loading && !empty && ui.dramaRefresh.isRefreshing
        ui.dramaSkeleton.isVisible = showSkeleton
        ui.dramaRecycler.isInvisible = showSkeleton
        ui.dramaRefresh.isEnabled = !showSkeleton
        ui.dramaRefresh.isRefreshing = refreshing
        renderCategoryRow(ui)
        val bodyMessage = when {
            showSkeleton || !empty -> null
            failed -> R.string.content_load_failed
            else -> R.string.short_drama_empty
        }
        val showingFullStatus = bodyMessage != null
        ui.dramaStatusContainer.isVisible = showingFullStatus
        ui.dramaRefresh.isVisible = !showingFullStatus
        ui.dramaAppBar.setCollapsingEnabled(!showingFullStatus && !showSkeleton)
        ui.dramaNotice.renderContentStatus(
            bodyMessage,
            actionLabel = if (failed) R.string.home_status_retry else R.string.content_refresh_action,
            kind = if (failed) ContentStatusKind.ERROR else ContentStatusKind.EMPTY,
            onAction = if (bodyMessage == null) null else {
                {
                    if (failed) {
                        load()
                        loadCategories(refresh = true)
                    } else {
                        reload()
                    }
                }
            },
        )
        val footerError = if (!empty && failed) {
            if (failedPage == 1) R.string.content_refresh_failed else R.string.content_append_failed
        } else null
        ui.dramaFooterError.renderContentStatus(
            footerError,
            kind = ContentStatusKind.ERROR,
            compact = true,
            onAction = if (footerError != null) ({ load() }) else null,
        )
        ui.dramaStatus.isVisible = !empty && !failed && !refreshing && (pagination.loading || !pagination.hasMore)
        ui.dramaFooter.isVisible = footerError != null || ui.dramaStatus.isVisible
        ui.dramaStatus.setText(when {
            pagination.loading -> R.string.short_drama_loading
            else -> R.string.short_drama_end
        })
    }

    override fun onDestroyView() {
        requestJob?.cancel()
        loadingCategories = false
        categoryRefreshPending = false
        binding?.dramaRecycler?.adapter = null
        binding = null
        super.onDestroyView()
    }
}
