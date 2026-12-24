package com.aiyifan.app.feature.home

import android.content.Intent
import android.net.ConnectivityManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.annotation.VisibleForTesting
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.data.HomeVideoPage
import com.aiyifan.app.core.data.anime.isAnimeKey
import com.aiyifan.app.core.model.Category
import com.aiyifan.app.core.model.VideoSummary
import com.aiyifan.app.core.ui.PressFeedbackTier
import com.aiyifan.app.core.ui.applySystemBarsPadding
import com.aiyifan.app.core.ui.attachPressFeedback
import com.aiyifan.app.core.ui.hasValidatedInternet
import com.aiyifan.app.core.ui.replayStaggeredEntrance
import com.aiyifan.app.core.ui.resumedImageRequests
import com.aiyifan.app.core.ui.syncStatusViewportPadding
import com.aiyifan.app.databinding.FragmentHomeBinding
import com.aiyifan.app.feature.history.HistoryActivity
import com.aiyifan.app.feature.navigation.NavigationActivity
import com.aiyifan.app.feature.navigation.NavigationResultsActivity
import com.aiyifan.app.feature.search.SearchActivity
import com.aiyifan.app.feature.video.VideoPlayerActivity
import com.bumptech.glide.RequestManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class HomeFragment : Fragment() {
    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!
    private val repository = AppGraph.catalogRepository
    private val navigationRepository = AppGraph.channelNavigationRepository
    private lateinit var adapter: HomeVideoAdapter
    private lateinit var bannerAdapter: HomeBannerAdapter
    private lateinit var continueAdapter: ContinueWatchingAdapter
    private lateinit var statusAdapter: HomeStatusAdapter
    @VisibleForTesting
    internal lateinit var images: RequestManager
        private set
    private var continueJob: Job? = null
    private lateinit var continueStore: ContinueWatchingStore
    private var removeHistoryListener: (() -> Unit)? = null
    private val pagination = HomeFeedPagination()
    private var selectedCategory: Category? = null
    private var currentFeedStatus: HomeStatus = HomeStatus.LOADING
    private var homeRequestVersion = 0L
    private var isInitialPageLoading = false
    private var homeJob: Job? = null
    private var snapshotJob: Job? = null
    private var navigationJob: Job? = null
    private var navigationRefreshPending = false
    private var pageJob: Job? = null
    private val releaseDateJobs = mutableListOf<Job>()
    private var connectivityCallback: ConnectivityManager.NetworkCallback? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var networkAvailable: Boolean? = null
    private val connectivityManager: ConnectivityManager
        get() = requireContext().getSystemService(ConnectivityManager::class.java)

    private val initialCategoryId: String?
        get() = arguments?.getString(ARG_INITIAL_CATEGORY_ID)

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        images = resumedImageRequests()
        bannerAdapter = HomeBannerAdapter(images) { video ->
            startActivity(VideoPlayerActivity.intent(requireContext(), video.mediaKey, autoPlayAnime = video.mediaKey.isAnimeKey()))
        }
        adapter = HomeVideoAdapter(images) { video ->
            startActivity(VideoPlayerActivity.intent(requireContext(), video.mediaKey, autoPlayAnime = video.mediaKey.isAnimeKey()))
        }
        continueStore = ContinueWatchingStore(requireContext().getSharedPreferences("continue_watching", android.content.Context.MODE_PRIVATE))
        continueAdapter = ContinueWatchingAdapter(
            images = images,
            onOpen = { startActivity(VideoPlayerActivity.intent(requireContext(), it.mediaKey, autoPlayAnime = it.mediaKey.isAnimeKey())) },
            onRemove = { record ->
                continueStore.hide(record)
                repository.removeHistory(setOf(record.mediaKey))
                refreshContinueWatching()
            },
            onAll = { startActivity(Intent(requireContext(), HistoryActivity::class.java)) },
        )
        statusAdapter = HomeStatusAdapter { loadHome(forceRefresh = true) }
        val grid = object : GridLayoutManager(requireContext(), 3) {
            override fun canScrollVertically(): Boolean =
                currentFeedStatus != HomeStatus.LOADING && super.canScrollVertically()
        }
        grid.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int {
                val cardsStart = bannerAdapter.itemCount + continueAdapter.itemCount + statusAdapter.itemCount
                return if (position < cardsStart) grid.spanCount else adapter.spanSizeAt(position - cardsStart, grid.spanCount)
            }
        }
        binding.videoRecycler.applySystemBarsPadding(bottom = true)
        binding.videoRecycler.setRootDockBottomFade(true)
        binding.videoRecycler.layoutManager = grid
        binding.videoRecycler.itemAnimator = null
        binding.videoRecycler.adapter = ConcatAdapter(bannerAdapter, continueAdapter, statusAdapter, adapter)
        refreshContinueWatching()
        binding.homeRefresh.setColorSchemeResources(R.color.accent)
        binding.homeRefresh.setProgressBackgroundColorSchemeResource(R.color.surface)
        binding.videoRecycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                bannerAdapter.updateViewport()
                if (dy <= 0 || recyclerView.canScrollVertically(1) || isInitialPageLoading || networkAvailable != true) return
                val category = selectedCategory ?: return
                val page = pagination.beginNextPage()
                if (page == null) {
                    if (!pagination.hasMore) showToast("没有更多了")
                    return
                }
                val requestVersion = homeRequestVersion
                recyclerView.post {
                    if (isCurrentRequest(requestVersion) && selectedCategory?.id == category.id) {
                        loadNextPage(category, page, requestVersion)
                    }
                }
            }
        })
        binding.homeCatalogActions.catalogSearch.attachPressFeedback(PressFeedbackTier.ICON)
        binding.homeCatalogActions.catalogHistory.attachPressFeedback(PressFeedbackTier.ICON)
        binding.navigationButton.attachPressFeedback(PressFeedbackTier.ICON)
        binding.homeCatalogActions.catalogSearch.setOnClickListener { startActivity(Intent(requireContext(), SearchActivity::class.java)) }
        binding.homeCatalogActions.catalogHistory.setOnClickListener { startActivity(Intent(requireContext(), HistoryActivity::class.java)) }
        binding.navigationButton.setOnClickListener {
            val channels = AppGraph.channelNavigationRepository.cachedChannels()
            startActivity(if (channels.isEmpty()) NavigationActivity.fromHome(requireContext())
                else NavigationResultsActivity.forChannels(requireContext(), channels, selectedCategory?.id))
        }
        binding.homeRefresh.setOnRefreshListener { loadHome(forceRefresh = true) }
        // 仅列表到顶时才允许下拉刷新，避免下拽手势提前被 SwipeRefreshLayout 拦截导致顶栏无法展开
        binding.homeRefresh.setOnChildScrollUpCallback { _, _ ->
            binding.videoRecycler.canScrollVertically(-1)
        }
        binding.homeFullStatusContainer.syncStatusViewportPadding(
            binding.homeAppBar,
            resources.getDimensionPixelSize(R.dimen.floating_dock_clearance),
        )
    }

    private fun observeConnectivity() {
        connectivityCallback = connectivityManager.registerHomeNetworkObserver(
            handler = mainHandler,
            isActiveCallback = { connectivityCallback === it && _binding != null },
            onChanged = ::updateConnectivity,
        )
        updateConnectivity()
    }

    private fun isNetworkAvailable() = requireContext().hasValidatedInternet()

    private fun updateConnectivity() {
        val available = isNetworkAvailable()
        val connectivityChanged = networkAvailable != available
        val wasOffline = networkAvailable == false || currentFeedStatus == HomeStatus.OFFLINE
        val needsInitialLoad = currentFeedStatus == HomeStatus.LOADING && !isInitialPageLoading
        networkAvailable = available
        if (!available) {
            if (connectivityChanged || currentFeedStatus != HomeStatus.OFFLINE) showOffline()
        } else if (connectivityChanged || wasOffline || needsInitialLoad) {
            loadHome(forceRefresh = wasOffline)
        }
    }

    private fun cancelRequests() {
        homeRequestVersion++
        homeJob?.cancel()
        pageJob?.cancel()
        snapshotJob?.cancel()
        homeJob = null
        pageJob = null
        snapshotJob = null
        isInitialPageLoading = false
        pagination.cancelPending()
        adapter.setLoadMoreLoading(false)
        _binding?.homeRefresh?.isRefreshing = false
    }

    private fun clearReleaseDateJobs() {
        releaseDateJobs.forEach { it.cancel() }
        releaseDateJobs.clear()
    }

    private fun showOffline() {
        networkAvailable = false
        cancelRequests()
        clearReleaseDateJobs()
        showStatus(HomeStatus.OFFLINE)
        refreshContinueWatching()
    }

    private fun showStatus(status: HomeStatus) {
        pagination.clear()
        bannerAdapter.submitList(emptyList())
        adapter.submitList(emptyList())
        renderFeedStatus(status)
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && _binding != null) {
            binding.videoRecycler.replayStaggeredEntrance { adapter.isVideoCard(it) }
        }
    }

    override fun onResume() {
        super.onResume()
        observeConnectivity()
        bannerAdapter.setBannerVisible(true)
        refreshContinueWatching()
        val owner = viewLifecycleOwner
        removeHistoryListener = repository.addHistoryListener {
            owner.lifecycleScope.launch { if (isResumed) refreshContinueWatching() }
        }
    }

    override fun onPause() {
        connectivityCallback?.let { connectivityManager.unregisterNetworkCallback(it) }
        connectivityCallback = null
        cancelRequests()
        continueJob?.cancel()
        removeHistoryListener?.invoke()
        removeHistoryListener = null
        bannerAdapter.setBannerVisible(false)
        super.onPause()
    }

    private fun loadHome(forceRefresh: Boolean = false) {
        if (!isNetworkAvailable()) {
            showOffline()
            return
        }
        networkAvailable = true
        homeJob?.cancel()
        pageJob?.cancel()
        clearReleaseDateJobs()
        snapshotJob?.cancel()
        val requestVersion = ++homeRequestVersion
        isInitialPageLoading = true
        pagination.cancelPending()
        adapter.setLoadMoreLoading(false)
        if (!pagination.hasContent) {
            binding.homeRefresh.isRefreshing = false
            // 冷启动先尝试渲染上次快照；下拉刷新与切分类不走快照路径。
            if (!forceRefresh) showSnapshotBeforeNetwork(requestVersion)
            if (!pagination.hasContent) renderFeedStatus(HomeStatus.LOADING)
        }
        homeJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val categories = repository.getCategories()
                if (!isCurrentRequest(requestVersion)) return@launch
                val category = categories.firstOrNull { it.id == selectedCategory?.id }
                    ?: categories.firstOrNull { it.id == initialCategoryId }
                    ?: categories.firstOrNull()
                if (category != null && category.id != selectedCategory?.id && pagination.hasContent) {
                    showStatus(HomeStatus.LOADING)
                }
                selectedCategory = category
                renderCategories(categories)
                if (category == null) {
                    navigationJob?.cancel()
                    navigationRefreshPending = false
                    binding.navigationButton.isVisible = false
                    showStatus(HomeStatus.EMPTY)
                    return@launch
                }
                prepareNavigation(forceRefresh)
                submitHomeFeed(category, requestVersion, forceRefresh)
            } catch (exception: Throwable) {
                if (exception is CancellationException) throw exception
                if (isCurrentRequest(requestVersion)) {
                    when {
                        !isNetworkAvailable() -> showOffline()
                        pagination.hasContent -> showToast(getString(R.string.home_refresh_failed))
                        else -> showStatus(HomeStatus.ERROR)
                    }
                }
            } finally {
                if (isCurrentRequest(requestVersion)) {
                    snapshotJob?.cancel()
                    isInitialPageLoading = false
                    _binding?.homeRefresh?.isRefreshing = false
                }
            }
        }
    }

    private fun prepareNavigation(refresh: Boolean) {
        val button = binding.navigationButton
        if (!refresh && button.isVisible) return
        if (navigationJob?.isActive == true) {
            if (refresh) navigationRefreshPending = true
            return
        }
        button.isVisible = false
        navigationJob = viewLifecycleOwner.lifecycleScope.launch {
            do {
                navigationRefreshPending = false
                button.isVisible = hasNavigationChannelsSafely(navigationRepository)
            } while (!button.isVisible && navigationRefreshPending)
        }
    }

    private fun refreshContinueWatching() {
        continueJob?.cancel()
        continueJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val hiddenAt = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    continueStore.hiddenAt()
                }
                val visible = repository.recentHistory(limit = 5, hiddenAt = hiddenAt)
                if (isResumed) {
                    continueAdapter.submitRecords(visible)
                    if (currentFeedStatus != HomeStatus.CONTENT && currentFeedStatus != HomeStatus.LOADING) {
                        renderFeedStatus(currentFeedStatus)
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w("HomeFragment", "Continue watching unavailable: ${error.javaClass.simpleName}")
            }
        }
    }

    private fun submitFeed(videos: List<VideoSummary>) {
        val sections = HomeFeedSections.from(videos, pagination.banners)
        bannerAdapter.submitList(sections.banner)
        adapter.submitList(sections.cards)
        renderFeedStatus(if (pagination.hasContent) HomeStatus.CONTENT else HomeStatus.EMPTY)
    }

    private fun renderFeedStatus(status: HomeStatus) {
        val wasLoading = currentFeedStatus == HomeStatus.LOADING
        currentFeedStatus = status
        binding.applyHomeFeedStatus(status, wasLoading, continueAdapter.itemCount > 0, bannerAdapter, statusAdapter) {
            loadHome(forceRefresh = true)
        }
    }

    private fun renderCategories(categories: List<Category>) {
        binding.populateHomeCategoryChips(requireContext(), categories, selectedCategory?.id, ::selectCategory)
    }

    private fun selectCategory(category: Category): Boolean {
        if (!isNetworkAvailable()) {
            showOffline()
            return false
        }
        homeJob?.cancel()
        pageJob?.cancel()
        clearReleaseDateJobs()
        val requestVersion = ++homeRequestVersion
        selectedCategory = category
        isInitialPageLoading = true
        binding.categoryContainer.children.forEach { tab ->
            tab.isSelected = tab.tag == category.id
        }
        pagination.clear()
        binding.homeRefresh.isRefreshing = false
        binding.resetHomeScrollToTop()
        bannerAdapter.submitList(emptyList())
        adapter.submitList(emptyList())
        renderFeedStatus(HomeStatus.LOADING)
        homeJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                submitHomeFeed(category, requestVersion)
            } catch (exception: Throwable) {
                if (exception is CancellationException) throw exception
                if (isCurrentRequest(requestVersion)) {
                    if (!isNetworkAvailable()) showOffline() else showStatus(HomeStatus.ERROR)
                }
            } finally {
                if (isCurrentRequest(requestVersion)) {
                    isInitialPageLoading = false
                    _binding?.homeRefresh?.isRefreshing = false
                }
            }
        }
        return true
    }

    private suspend fun submitHomeFeed(category: Category, requestVersion: Long, forceRefresh: Boolean = false) {
        val response = if (forceRefresh) repository.refreshHomeVideoPage(category)
            else repository.getHomeVideoPage(category, page = 1)
        if (isCurrentRequest(requestVersion) && selectedCategory?.id == category.id) {
            submitFeed(pagination.reset(response))
            // 空结果不写快照：一次抖动不该让下次启动展示空首页。
            if (pagination.hasContent) {
                val categories = repository.getCategories()
                repository.rememberHomeFeedSnapshot(categories, category.id, response)
                loadReleaseDates(category, 1, response, requestVersion, categories)
            }
        }
    }

    private fun loadReleaseDates(
        category: Category,
        page: Int,
        response: HomeVideoPage,
        requestVersion: Long,
        snapshotCategories: List<Category>? = null,
    ) {
        if (category.type != 1 || !isCurrentRequest(requestVersion)) return
        releaseDateJobs.removeAll { !it.isActive }
        releaseDateJobs += viewLifecycleOwner.lifecycleScope.launch {
            fetchAndApplyHomeReleaseDates(repository, category.id, page, response, pagination, adapter, snapshotCategories)
        }
    }

    private fun showSnapshotBeforeNetwork(requestVersion: Long) {
        snapshotJob = viewLifecycleOwner.lifecycleScope.launch {
            val snapshot = runCatching { repository.peekHomeFeedSnapshot() }.getOrNull() ?: return@launch
            if (pagination.hasContent || !isResumed || !isCurrentRequest(requestVersion)) return@launch
            if (selectedCategory != null && selectedCategory?.id != snapshot.categoryId) return@launch
            // 必须按快照记录的分类复原，避免标签与首屏内容错位。
            val categories = snapshot.categories.filterNot { it.type == 0 }
            val category = categories.firstOrNull { it.id == snapshot.categoryId } ?: return@launch
            selectedCategory = category
            renderCategories(categories)
            submitFeed(pagination.reset(snapshot.page.copy(hasMore = false)))
        }
    }

    private fun loadNextPage(category: Category, page: Int, requestVersion: Long) {
        val categoryId = category.id
        adapter.setLoadMoreLoading(true)
        pageJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val response = repository.getHomeVideoPage(category, page)
                if (isCurrentRequest(requestVersion) && selectedCategory?.id == categoryId) {
                    submitFeed(pagination.append(page, response))
                    loadReleaseDates(category, page, response, requestVersion)
                }
            } catch (exception: Throwable) {
                if (exception is CancellationException) throw exception
                if (isCurrentRequest(requestVersion) && selectedCategory?.id == categoryId) {
                    if (!isNetworkAvailable()) {
                        showOffline()
                        return@launch
                    }
                    pagination.fail(page)
                    adapter.setLoadMoreLoading(false)
                    showToast("加载更多失败")
                }
            }
        }
    }

    private fun isCurrentRequest(requestVersion: Long): Boolean =
        _binding != null && connectivityCallback != null && networkAvailable == true && requestVersion == homeRequestVersion

    private fun showToast(message: String) {
        context?.let { Toast.makeText(it, message, Toast.LENGTH_SHORT).show() }
    }

    override fun onDestroyView() {
        cancelRequests()
        clearReleaseDateJobs()
        navigationJob?.cancel()
        navigationJob = null
        navigationRefreshPending = false
        binding.videoRecycler.adapter = null
        _binding = null
        super.onDestroyView()
    }

    companion object {
        private const val ARG_INITIAL_CATEGORY_ID = "initialCategoryId"

        fun newInstance(categoryId: String?): HomeFragment = HomeFragment().apply {
            arguments = Bundle().apply { putString(ARG_INITIAL_CATEGORY_ID, categoryId) }
        }
    }
}
