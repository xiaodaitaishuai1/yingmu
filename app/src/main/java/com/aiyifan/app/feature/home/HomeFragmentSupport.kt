package com.aiyifan.app.feature.home

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.view.View
import androidx.core.view.isNotEmpty
import androidx.core.view.isVisible
import com.aiyifan.app.R
import com.aiyifan.app.core.data.CatalogRepository
import com.aiyifan.app.core.data.remote.ChannelNavigationRepository
import com.aiyifan.app.core.data.HomeVideoPage
import com.aiyifan.app.core.data.withReleaseDate
import com.aiyifan.app.core.model.Category
import com.aiyifan.app.core.ui.ContentStatusKind
import com.aiyifan.app.core.ui.catalogChip
import com.aiyifan.app.core.ui.renderContentStatus
import com.aiyifan.app.core.ui.setCollapsingEnabled
import com.aiyifan.app.databinding.FragmentHomeBinding
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

internal fun ConnectivityManager.registerHomeNetworkObserver(
    handler: Handler,
    isActiveCallback: (ConnectivityManager.NetworkCallback) -> Boolean,
    onChanged: () -> Unit,
): ConnectivityManager.NetworkCallback {
    val callback = object : ConnectivityManager.NetworkCallback() {
        private fun refresh() {
            handler.post {
                if (isActiveCallback(this)) onChanged()
            }
        }

        override fun onAvailable(network: Network) = refresh()
        override fun onLost(network: Network) = refresh()
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = refresh()
    }
    registerDefaultNetworkCallback(callback)
    return callback
}

internal fun FragmentHomeBinding.applyHomeFeedStatus(
    status: HomeStatus,
    wasLoading: Boolean,
    hasContinueRecords: Boolean,
    bannerAdapter: HomeBannerAdapter,
    statusAdapter: HomeStatusAdapter,
    onRetry: () -> Unit,
) {
    val showSkeleton = status == HomeStatus.LOADING
    val isFullNotice = status == HomeStatus.OFFLINE || status == HomeStatus.ERROR || status == HomeStatus.EMPTY
    val useCenteredOverlay = isFullNotice && !hasContinueRecords
    if (showSkeleton && !wasLoading) {
        resetHomeScrollToTop()
    }
    videoRecycler.isNestedScrollingEnabled = !showSkeleton
    videoRecycler.overScrollMode = if (showSkeleton) View.OVER_SCROLL_NEVER else View.OVER_SCROLL_ALWAYS
    homeRefresh.isEnabled = !showSkeleton && !useCenteredOverlay
    homeRefresh.isVisible = !useCenteredOverlay
    homeFullStatusContainer.isVisible = useCenteredOverlay
    homeAppBar.setCollapsingEnabled(!isFullNotice && !showSkeleton)
    bannerAdapter.showSkeleton(showSkeleton)
    if (useCenteredOverlay) {
        statusAdapter.submitStatus(HomeStatus.CONTENT)
        val message = when (status) {
            HomeStatus.OFFLINE -> R.string.home_status_offline
            HomeStatus.EMPTY -> R.string.home_status_empty
            HomeStatus.ERROR -> R.string.content_load_failed
            HomeStatus.CONTENT, HomeStatus.LOADING -> null
        }
        homeFullNotice.renderContentStatus(
            message,
            kind = when (status) {
                HomeStatus.OFFLINE -> ContentStatusKind.OFFLINE
                HomeStatus.ERROR -> ContentStatusKind.ERROR
                HomeStatus.EMPTY -> ContentStatusKind.EMPTY
                HomeStatus.CONTENT, HomeStatus.LOADING -> null
            },
            detectOffline = false,
            onAction = onRetry.takeIf { status == HomeStatus.OFFLINE || status == HomeStatus.ERROR },
        )
    } else {
        statusAdapter.submitStatus(status)
    }
    updateHomeCategoryRow(showSkeleton)
}

internal fun FragmentHomeBinding.resetHomeScrollToTop() {
    videoRecycler.stopScroll()
    videoRecycler.scrollToPosition(0)
    homeAppBar.setExpanded(true, false)
}

internal fun FragmentHomeBinding.updateHomeCategoryRow(loading: Boolean) {
    val hasCategories = categoryContainer.isNotEmpty()
    homeCategorySkeleton.root.isVisible = loading && !hasCategories
    homeCategoryRow.isVisible = loading || hasCategories
}

internal fun FragmentHomeBinding.populateHomeCategoryChips(
    context: Context,
    categories: List<Category>,
    selectedId: String?,
    onSelect: (Category) -> Boolean,
) {
    categoryContainer.removeAllViews()
    categories.forEach { category ->
        val tab = context.catalogChip(category.name) {
            if (onSelect(category)) categoryScroll.smoothCenterChild(it)
        }.apply {
            tag = category.id
            isSelected = category.id == selectedId
        }
        categoryContainer.addView(tab)
    }
    updateHomeCategoryRow(loading = false)
}

internal suspend fun fetchAndApplyHomeReleaseDates(
    repository: CatalogRepository,
    categoryId: String,
    page: Int,
    response: HomeVideoPage,
    pagination: HomeFeedPagination,
    adapter: HomeVideoAdapter,
    snapshotCategories: List<Category>?,
) {
    val dates = repository.loadCardReleaseDates(categoryId, page, response.videos)
    coroutineContext.ensureActive()
    if (dates.isEmpty()) return
    pagination.updateReleaseDates(dates)
    adapter.updateReleaseDates(dates)
    if (snapshotCategories != null) {
        val updated = response.copy(videos = response.videos.map { it.withReleaseDate(dates) })
        repository.rememberHomeFeedSnapshot(snapshotCategories, categoryId, updated)
    }
}

internal suspend fun hasNavigationChannelsSafely(repository: ChannelNavigationRepository): Boolean = try {
    repository.loadChannels().isNotEmpty()
} catch (error: CancellationException) {
    throw error
} catch (error: Exception) {
    Log.w("HomeFragment", "Navigation categories failed to load: ${error.javaClass.simpleName}")
    false
}
