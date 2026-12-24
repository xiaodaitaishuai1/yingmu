package com.aiyifan.app.core.ui

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.annotation.IdRes
import androidx.core.view.children
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.data.HistoryKind
import com.aiyifan.app.core.data.recent
import com.aiyifan.app.core.data.CatalogRepository
import com.aiyifan.app.core.data.FakeCatalogRepository
import com.aiyifan.app.core.data.HomeFeedSnapshot
import com.aiyifan.app.core.data.HomeVideoPage
import com.aiyifan.app.core.data.remote.ChannelNavigationRepository
import com.aiyifan.app.core.data.remote.HttpFetcher
import com.aiyifan.app.core.data.remote.HttpResponse
import com.aiyifan.app.core.data.remote.RemoteCatalogRepository
import com.aiyifan.app.core.data.remote.RemoteConfigResolver
import com.aiyifan.app.core.model.Category
import com.aiyifan.app.core.model.SearchSuggestion
import com.aiyifan.app.core.model.ShortDramaCategory
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.model.VideoSummary
import com.aiyifan.app.core.model.WatchHistory
import com.aiyifan.app.core.startup.AppMode
import com.aiyifan.app.core.startup.StartupSession
import com.aiyifan.app.feature.main.MainActivity
import com.aiyifan.app.feature.hot.HotActivity
import com.aiyifan.app.feature.navigation.NavigationActivity
import com.aiyifan.app.feature.navigation.NavigationResultsActivity
import com.aiyifan.app.feature.search.SearchActivity
import com.aiyifan.app.feature.video.VideoPlayerActivity
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class LoadingSkeletonDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun homeKeepsVisibleSnapshotWhenFirstNetworkPageFails() = withFixture { fixture ->
        val snapshotPage = HomeVideoPage(fixture.videos(1..12), true)
        val recommendation = Category("0", "推荐", 0, 0)
        fixture.homeSnapshot = HomeFeedSnapshot(listOf(recommendation, fixture.homeCategory), fixture.homeCategory.id, snapshotPage)
        fixture.homeCategories.complete(listOf(fixture.homeCategory))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.await("snapshot is visible before the network response") { it.shows(R.id.cardFrame) }
            scenario.onActivity { activity ->
                val tabs = activity.findViewById<android.widget.LinearLayout>(R.id.categoryContainer)
                assertEquals(1, tabs.childCount)
                assertEquals(fixture.homeCategory.name, (tabs.getChildAt(0) as TextView).text)
            }
            fixture.homePage.completeExceptionally(IOException("fixture"))
            instrumentation.waitForIdleSync()
            scenario.onActivity {
                assertTrue(it.shows(R.id.cardFrame))
                assertFalse(it.shows(R.id.statusIcon))
            }
            shot("home-snapshot-after-refresh-failure")
            pullToRefresh(scenario, R.id.homeRefresh)
            scenario.await("snapshot still allows retry") { fixture.homeRefreshStarted.isCompleted }
            fixture.homeRefresh.complete(snapshotPage)
        }
    }

    @Test fun homeNavigationOpensFromCacheAfterCategoryRetry() = withFixture { fixture ->
        val firstResponse = CompletableDeferred<HttpResponse>()
        val retryResponse = CompletableDeferred<HttpResponse>()
        var navigationRequests = 0
        var now = 0L
        val fetcher = object : HttpFetcher {
            override suspend fun get(url: String) = HttpResponse(200, """{"api":"https://example.test/"}""")
            override suspend fun postJson(url: String, body: String): HttpResponse {
                if (url.endsWith("GetConditionFilterData")) {
                    return HttpResponse(200, """{"ret":200,"data":{"list":[{"mediaKey":"category-video","title":"分类视频"}]}}""")
                }
                return when (++navigationRequests) {
                    1 -> firstResponse.await()
                    2 -> retryResponse.await()
                    3 -> HttpResponse(200, """{"ret":200,"data":{"list":[]}}""")
                    else -> error("Opening prefetched navigation must not reload categories")
                }
            }
        }
        val navigation = ChannelNavigationRepository(fetcher, RemoteConfigResolver(fetcher), clock = { now })
        val catalog = RemoteCatalogRepository(channelNavigationRepository = navigation)
        fixture.loadShortDramaCategories = catalog::getShortDramaCategories
        withNavigationRepository(navigation) {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.await("initial home skeleton") { it.shows(R.id.homeCategorySkeleton) && !it.shows(R.id.navigationButton) }
                fixture.homeCategories.complete(listOf(fixture.homeCategory))
                fixture.homePage.complete(HomeVideoPage(fixture.videos(1..30), true))
                scenario.await("home content while navigation waits") {
                    navigationRequests == 1 && it.shows(R.id.cardFrame) && !it.shows(R.id.navigationButton)
                }
                pullToRefresh(scenario, R.id.homeRefresh)
                scenario.await("home refresh proceeds during navigation prefetch") {
                    fixture.homeRefreshStarted.isCompleted && navigationRequests == 1 && !it.shows(R.id.navigationButton)
                }
                fixture.homeRefresh.complete(HomeVideoPage(fixture.videos(1..30), true))
                firstResponse.complete(HttpResponse(503, "{}"))
                scenario.await("navigation retried after its in-flight request failed") {
                    navigationRequests == 2 && it.shows(R.id.cardFrame) && !it.shows(R.id.navigationButton)
                }
                shot("home-navigation-hidden")
                retryResponse.complete(HttpResponse(200, """{"ret":200,"data":{"list":[{"categoryId":3,"name":"电影","list":[{"classifyId":19,"classifyName":"喜剧","classType":1,"index":1}]}]}}"""))
                scenario.await("categories available") { it.shows(R.id.navigationButton) }
                scenario.onActivity {
                    now = 300_001L
                    it.selectDestination(MainActivity.Destination.SHORT_DRAMA)
                }
                scenario.await("empty short drama categories after the navigation cache expires") {
                    navigationRequests == 3 && !it.shows(R.id.dramaCategoryScroll) && it.shows(R.id.dramaSkeleton)
                }
                scenario.onActivity { it.selectDestination(MainActivity.Destination.HOME) }
                scenario.await("navigation entry remains ready") { it.shows(R.id.navigationButton) }
                scenario.onActivity {
                    assertTrue(it.findViewById<View>(R.id.navigationButton).performClick())
                }
                val deadline = SystemClock.elapsedRealtime() + 10_000
                var ready = false
                while (!ready && SystemClock.elapsedRealtime() < deadline) {
                    instrumentation.runOnMainSync {
                        val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                            .filterIsInstance<NavigationResultsActivity>().singleOrNull()
                        val filter = activity?.findViewById<View>(R.id.filterAction)
                        ready = activity?.hasWindowFocus() == true &&
                            filter?.contentDescription == activity.getString(R.string.catalog_filter) &&
                            activity.shows(R.id.cardFrame)
                        if (ready) {
                            assertEquals(3, navigationRequests)
                        }
                    }
                    if (!ready) SystemClock.sleep(40)
                }
                assertTrue("Shows cached tags after expiry", ready)
                instrumentation.uiAutomation.waitForIdle(500L, 5_000L)
                shot("home-navigation-cached")
                instrumentation.runOnMainSync {
                    ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                        .filterIsInstance<NavigationResultsActivity>().single().finish()
                }
            }
        }
    }

    @Test fun homeCategoryFailureMovesContinueWatchingUp() = withFixture { fixture ->
        fixture.history = listOf(WatchHistory("home-layout-fixture", "episode", "已观看影片", "", 1, 1000, 9000, 1))
        val recovery = CompletableDeferred<List<Category>>()
        fixture.homeCategoryRecovery = recovery
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.await("history and category skeleton") { it.shows(R.id.records) && it.shows(R.id.homeCategoryRow) }
            val heightWithCategories = read(scenario) { it.findViewById<View>(R.id.homeAppBar).height }
            fixture.homeCategories.completeExceptionally(IOException("fixture"))
            scenario.await("home category row collapsed") {
                it.shows(R.id.statusIcon) && it.shows(R.id.records) &&
                    !it.shows(R.id.homeCategoryRow) && !it.shows(R.id.navigationButton)
            }
            scenario.onActivity {
                val appBar = it.findViewById<View>(R.id.homeAppBar)
                val feed = it.findViewById<View>(R.id.videoRecycler)
                assertEquals(it.resources.getDimensionPixelSize(R.dimen.dp_48), heightWithCategories - appBar.height)
                assertEquals(appBar.boundsOnScreen().bottom, feed.boundsOnScreen().top)
            }
            shot("home-category-failure")
            scenario.onActivity { assertTrue(it.findViewById<View>(R.id.retryButton).performClick()) }
            scenario.await("home category skeleton restored") { it.shows(R.id.homeCategorySkeleton) }
            recovery.complete(listOf(fixture.homeCategory))
            fixture.homeRefresh.complete(HomeVideoPage(fixture.videos(1..6), false))
            scenario.await("home categories recovered") {
                it.shows(R.id.homeCategoryRow) && it.shows(R.id.categoryContainer) && !it.shows(R.id.homeCategorySkeleton)
            }
        }
    }

    @Test fun uncachedNavigationUsesSkeletonOnFirstLoadAndRetry() = withFixture {
        val failure = CompletableDeferred<HttpResponse>()
        val retry = CompletableDeferred<HttpResponse>()
        var requests = 0
        val fetcher = object : HttpFetcher {
            override suspend fun get(url: String) = HttpResponse(200, """{"api":"https://example.test/"}""")
            override suspend fun postJson(url: String, body: String) = if (++requests == 1) failure.await() else retry.await()
        }
        withNavigationRepository(ChannelNavigationRepository(fetcher, RemoteConfigResolver(fetcher))) {
            ActivityScenario.launch(NavigationActivity::class.java).use { scenario ->
                scenario.await("navigation skeleton lays out both columns") {
                    it.shows(R.id.navigationSkeleton) &&
                        it.findViewById<RecyclerView>(R.id.navigationRailSkeleton).childCount > 0 &&
                        it.findViewById<RecyclerView>(R.id.navigationTagSkeleton).childCount > 0
                }
                scenario.onActivity {
                    val tags = it.findViewById<RecyclerView>(R.id.navigationTagSkeleton)
                    val expected = gridSpansFor(
                        tags.width, it.resources.getDimensionPixelSize(R.dimen.navigation_tag_min_width), 2, 6,
                    )
                    val firstRowTop = tags.getChildAt(0).top
                    assertEquals(expected, tags.children.takeWhile { tile -> tile.top == firstRowTop }.count())
                }
                shot("navigation-loading")
                failure.complete(HttpResponse(503, "{}"))
                scenario.await("navigation error can be retried") { it.shows(R.id.retryButton) && !it.shows(R.id.navigationSkeleton) }
                shot("navigation-failure")
                scenario.onActivity { assertTrue(it.findViewById<View>(R.id.retryButton).performClick()) }
                scenario.await("navigation retry restores skeleton") { requests == 2 && it.shows(R.id.navigationSkeleton) }
                shot("navigation-retry-loading")
                retry.complete(HttpResponse(200, """{"ret":200,"data":{"list":[]}}"""))
                scenario.await("navigation reaches empty state") {
                    !it.shows(R.id.navigationSkeleton) &&
                        it.findViewById<TextView>(R.id.statusMessage).text == it.getString(R.string.navigation_empty)
                }
            }
        }
    }

    private fun withNavigationRepository(repository: ChannelNavigationRepository, block: () -> Unit) {
        val original = AppGraph.channelNavigationRepository
        val delegate = AppGraph.javaClass.getDeclaredField("channelNavigationRepository\$delegate")
            .apply { isAccessible = true }.get(AppGraph)
        val value = delegate.javaClass.getDeclaredField("_value").apply { isAccessible = true }
        instrumentation.runOnMainSync { value.set(delegate, repository) }
        try {
            block()
        } finally {
            instrumentation.runOnMainSync { value.set(delegate, original) }
        }
    }

    @Test fun categoryResultsUsePosterSkeletonForFirstPageAndRetry() = withFixture {
        val first = CompletableDeferred<HttpResponse>()
        val retry = CompletableDeferred<HttpResponse>()
        var requests = 0
        val fetcher = object : HttpFetcher {
            override suspend fun get(url: String) = HttpResponse(200, """{"api":"https://example.test/"}""")
            override suspend fun postJson(url: String, body: String) = if (++requests == 1) first.await() else retry.await()
        }
        val tag = com.aiyifan.app.core.data.remote.NavigationTag("19", "喜剧", 1, 1, "")
        val channel = com.aiyifan.app.core.data.remote.NavigationChannel("3", "电影", listOf(tag))
        val intent = NavigationResultsActivity.intent(instrumentation.targetContext, channel, tag)
        withNavigationRepository(ChannelNavigationRepository(fetcher, RemoteConfigResolver(fetcher))) {
            ActivityScenario.launch<NavigationResultsActivity>(intent).use { scenario ->
                scenario.await("result grid displays a poster skeleton") {
                    it.shows(R.id.resultSkeleton) && it.shows(R.id.skeletonPoster)
                }
                if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
                    var initialAlpha = 1f
                    scenario.onActivity { initialAlpha = it.findViewById<View>(R.id.resultSkeleton).alpha }
                    scenario.await("poster skeleton opacity animates") {
                        kotlin.math.abs(it.findViewById<View>(R.id.resultSkeleton).alpha - initialAlpha) > 0.08f
                    }
                }
                shot("category-result-loading")
                first.complete(HttpResponse(503, "{}"))
                scenario.await("skeleton is replaced by retry") {
                    !it.shows(R.id.resultSkeleton) && it.shows(R.id.retryButton)
                }
                scenario.onActivity {
                    assertTrue(it.findViewById<View>(R.id.resultStatus).findViewById<View>(R.id.retryButton).performClick())
                }
                scenario.await("retry restores the poster skeleton") { it.shows(R.id.resultSkeleton) }
                retry.complete(HttpResponse(200, """{"ret":200,"data":{"list":[{"mediaKey":"film","title":"测试影片"}]}}"""))
                scenario.await("result replaces the skeleton") { !it.shows(R.id.resultSkeleton) && it.shows(R.id.cardFrame) }
            }
        }
    }

    @Test fun catalogContinuesAfterAnEntirePageOfDuplicates() = withFixture {
        val requestedPages = mutableListOf<Int>()
        val fetcher = object : HttpFetcher {
            override suspend fun get(url: String) = HttpResponse(200, """{"api":"https://example.test/"}""")
            override suspend fun postJson(url: String, body: String): HttpResponse {
                val page = org.json.JSONObject(body).getInt("page")
                requestedPages += page
                val rows = if (page <= 2) List(30) { """{"mediaKey":"first","title":"首部作品"}""" }
                    else listOf("""{"mediaKey":"next","title":"下一部作品"}""")
                return HttpResponse(200, """{"ret":200,"data":{"list":[${rows.joinToString()}]}}""")
            }
        }
        val tag = com.aiyifan.app.core.data.remote.NavigationTag("19", "喜剧", 1, 1, "")
        val channel = com.aiyifan.app.core.data.remote.NavigationChannel("3", "电影", listOf(tag))
        val intent = NavigationResultsActivity.forChannels(instrumentation.targetContext, listOf(channel), channel.id)
        withNavigationRepository(ChannelNavigationRepository(fetcher, RemoteConfigResolver(fetcher))) {
            ActivityScenario.launch<NavigationResultsActivity>(intent).use { scenario ->
                scenario.await("duplicate page offers continuation") { activity ->
                    val button = activity.findViewById<View>(R.id.pageStatus).findViewById<TextView>(R.id.retryButton)
                    button.isShown && button.text == activity.getString(R.string.catalog_continue_search)
                }
                shot("catalog-duplicate-page-continue")
                scenario.onActivity { activity ->
                    assertEquals(listOf(1, 2), requestedPages)
                    assertTrue(activity.findViewById<View>(R.id.pageStatus).findViewById<View>(R.id.retryButton).performClick())
                }
                scenario.await("next unique result is visible") {
                    it.findViewById<RecyclerView>(R.id.recycler)?.adapter?.itemCount == 2
                }
                scenario.onActivity {
                    assertEquals(listOf(1, 2, 3), requestedPages)
                    assertFalse(it.shows(R.id.pageStatus))
                }
            }
        }
    }

    @Test fun homeAndShortDramaShowCardsBeforeReleaseDatesArrive() = withFixture { fixture ->
        val homeDates = CompletableDeferred<Map<String, String>>()
        val shortDramaDates = CompletableDeferred<Map<String, String>>()
        val homeDatesStarted = CompletableDeferred<Unit>()
        val dramaDatesStarted = CompletableDeferred<Unit>()
        fixture.loadReleaseDates = { channelId ->
            if (channelId == fixture.homeCategory.id) {
                homeDatesStarted.complete(Unit)
                homeDates.await()
            } else {
                assertEquals("8", channelId)
                dramaDatesStarted.complete(Unit)
                shortDramaDates.await()
            }
        }
        fixture.homeCategories.complete(listOf(fixture.homeCategory))
        fixture.homePage.complete(HomeVideoPage(fixture.videos(1..12), false))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.await("home content while dates wait") {
                homeDatesStarted.isCompleted && !it.shows(R.id.homeFeedSkeleton) && it.shows(R.id.cardFrame) &&
                    it.findViewById<TextView>(R.id.cardTitle).text == "短剧 6"
            }
            homeDates.complete(mapOf("skeleton-fixture-6" to "2026-12-01"))
            scenario.await("home date is filled") {
                it.findViewById<TextView>(R.id.cardMeta)?.text?.startsWith("2026-12-01") == true
            }
            shot("home-release-date-filled")
            scenario.onActivity { it.selectDestination(MainActivity.Destination.SHORT_DRAMA) }
            scenario.await("short drama first page starts") { it.shows(R.id.dramaSkeleton) }
            fixture.dramaFailure.complete(Unit)
            scenario.await("short drama retry is available") { it.noticeIs(R.string.content_load_failed) }
            scenario.onActivity { it.findViewById<View>(R.id.dramaNotice).findViewById<View>(R.id.retryButton).performClick() }
            fixture.dramaRecovery.complete(Unit)
            scenario.await("short drama content while dates wait") {
                dramaDatesStarted.isCompleted && !it.shows(R.id.dramaSkeleton) &&
                    it.dramaGrid().findViewById<TextView>(R.id.cardTitle)?.text == "短剧 1"
            }
            shortDramaDates.complete(mapOf("skeleton-fixture-1" to "2026-12-02"))
            scenario.await("short drama date is filled") {
                it.dramaGrid().findViewById<TextView>(R.id.cardMeta)?.text?.startsWith("2026-12-02") == true
            }
            shot("short-drama-release-date-filled")
        }
    }

    @Test fun homeSeparatesCategoryFeedAndRefreshLoading() = withFixture { fixture ->
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.await("home skeletons") {
                it.shows(R.id.homeCategorySkeleton) && it.shows(R.id.homeBannerSkeleton) &&
                    it.findViewById<RecyclerView>(R.id.homeSkeletonGrid)?.childCount?.let { count -> count >= 2 } == true
            }
            verifyMotion(scenario, R.id.homeBannerSkeleton, "home")
            pullToRefresh(scenario, R.id.homeRefresh, count = 2)
            shot("home-after-pull-during-first-load")
            assertFalse("Pulling during first load restarted the request", fixture.homeRefreshStarted.isCompleted)
            fixture.homeCategories.complete(listOf(fixture.homeCategory, fixture.secondHomeCategory))
            scenario.await("categories ready before feed") {
                !it.shows(R.id.homeCategorySkeleton) && it.shows(R.id.homeFeedSkeleton)
            }
            shot("home-categories-ready")
            val firstPoster = read(scenario) {
                it.findViewById<RecyclerView>(R.id.homeSkeletonGrid).getChildAt(0)
                    .findViewById<View>(R.id.skeletonPoster).boundsOnScreen()
            }
            fixture.homePage.complete(HomeVideoPage(fixture.videos(1..30), true))
            scenario.await("home posters") { it.shows(R.id.cardFrame) && !it.shows(R.id.homeFeedSkeleton) }
            scenario.onActivity { assertEquals(firstPoster, it.findViewById<View>(R.id.cardFrame).boundsOnScreen()) }
            shot("home-content")

            pullToRefresh(scenario, R.id.homeRefresh)
            scenario.await("refresh without skeleton") {
                fixture.homeRefreshStarted.isCompleted && it.shows(R.id.cardFrame) &&
                    it.findViewById<SwipeRefreshLayout>(R.id.homeRefresh).isRefreshing
            }
            scenario.onActivity { assertFalse(it.shows(R.id.homeFeedSkeleton)) }
            shot("home-refresh")
            fixture.homeRefresh.complete(HomeVideoPage(fixture.videos(1..30), true))
            scenario.await("refresh ended") { !it.findViewById<SwipeRefreshLayout>(R.id.homeRefresh).isRefreshing }

            scenario.onActivity {
                val row = it.findViewById<View>(R.id.categoryContainer)
                assertTrue(row.findViewWithTag<View>(fixture.secondHomeCategory.id).performClick())
            }
            scenario.await("category switch skeleton") { it.shows(R.id.homeFeedSkeleton) && it.shows(R.id.homeBannerSkeleton) }
            scenario.onActivity {
                assertTrue(it.shows(R.id.categoryContainer))
                assertFalse(it.shows(R.id.homeCategorySkeleton))
            }
            shot("home-category-switch")
            pullToRefresh(scenario, R.id.homeRefresh, count = 2)
            shot("home-after-pull-during-category-switch")
            assertEquals("Pulling during category load restarted the request", 1, fixture.homeRefreshAttempts)
            fixture.secondHomePage.complete(HomeVideoPage(emptyList(), false))
            scenario.await("home empty") { it.shows(R.id.statusMessage) && !it.shows(R.id.homeFeedSkeleton) }
            scenario.onActivity { assertTrue(it.findViewById<SwipeRefreshLayout>(R.id.homeRefresh).isEnabled) }
            shot("home-empty")
        }
    }

    @Test fun hotListShowsSkeletonThenRetryAndEmpty() = withFixture { fixture ->
        ActivityScenario.launch(HotActivity::class.java).use { scenario ->
            scenario.await("popular list skeleton") { it.shows(R.id.hotSkeleton) }
            shot("hot-loading")
            fixture.hotFirst.completeExceptionally(IOException("fixture"))
            scenario.await("online service failure") {
                it.shows(R.id.hotNotice) && !it.shows(R.id.hotSkeleton) &&
                    it.findViewById<TextView>(R.id.statusMessage).text == it.getString(R.string.content_load_failed)
            }
            shot("hot-failure")
            scenario.onActivity { assertTrue(it.findViewById<View>(R.id.retryButton).performClick()) }
            scenario.await("popular list retry skeleton") { it.shows(R.id.hotSkeleton) }
            fixture.hotRetry.complete(emptyList())
            scenario.await("popular list empty") {
                it.findViewById<TextView>(R.id.statusMessage).text == it.getString(R.string.hot_results_empty)
            }
            shot("hot-empty")
            scenario.onActivity { assertTrue(it.findViewById<View>(R.id.retryButton).performClick()) }
            scenario.await("popular list starts a fresh request from the empty state") {
                fixture.hotRequests == listOf(false, true, true) && it.shows(R.id.hotSkeleton)
            }
            fixture.hotRefresh.complete(fixture.videos(1..1))
            scenario.await("popular list shows refreshed video") {
                !it.shows(R.id.hotNotice) && it.findViewById<RecyclerView>(R.id.hotRecycler).adapter?.itemCount == 1
            }
            shot("hot-refresh-content")
        }
    }

    @Test fun hotListShowsOfflineThenRetriesAfterReconnect() = withFixture { fixture ->
        val originallyAirplane = Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
        try {
            ActivityScenario.launch(HotActivity::class.java).use { scenario ->
                scenario.await("popular list request started") { fixture.hotRequests == listOf(false) }
                shell("cmd connectivity airplane-mode enable")
                scenario.await("device offline") { !it.hasValidatedInternet() }
                fixture.hotFirst.completeExceptionally(IOException("fixture"))
                scenario.await("offline status with retry") {
                    it.shows(R.id.statusIcon) && it.shows(R.id.retryButton) &&
                        it.findViewById<TextView>(R.id.statusMessage).text == it.getString(R.string.home_status_offline)
                }
                shot("hot-offline")
                shell("cmd connectivity airplane-mode disable")
                scenario.await("device reconnected") { it.hasValidatedInternet() }
                scenario.onActivity { assertTrue(it.findViewById<View>(R.id.retryButton).performClick()) }
                scenario.await("popular list retries after reconnect") {
                    fixture.hotRequests == listOf(false, true) && it.shows(R.id.hotSkeleton)
                }
                fixture.hotRetry.complete(fixture.videos(1..1))
                scenario.await("popular list shows recovered content") {
                    !it.shows(R.id.hotNotice) && it.findViewById<RecyclerView>(R.id.hotRecycler).adapter?.itemCount == 1
                }
            }
        } finally {
            shell("cmd connectivity airplane-mode ${if (originallyAirplane) "enable" else "disable"}")
        }
    }

    @Test fun searchShowsSkeletonOnlyForCurrentSubmittedQuery() = withFixture { fixture ->
        ActivityScenario.launch(SearchActivity::class.java).use { scenario ->
            scenario.onActivity {
                assertTrue(it.shows(R.id.initialScroll))
                // 影视频道只访问受控仓库，避免「全部」频道同时请求真实番剧源。
                it.findViewById<ViewGroup>(R.id.scopeContainer).getChildAt(1).performClick()
                it.findViewById<EditText>(R.id.searchEdit).setText("骨架测试")
            }
            scenario.await("suggestions without skeleton") {
                it.shows(R.id.suggestionRecycler) &&
                    it.findViewById<RecyclerView>(R.id.suggestionRecycler).adapter!!.itemCount > 0
            }
            scenario.onActivity {
                assertFalse(it.shows(R.id.searchSkeleton))
                it.findViewById<EditText>(R.id.searchEdit).onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)
            }
            scenario.await("submitted search skeleton") { it.shows(R.id.searchSkeleton) }
            scenario.onActivity {
                val skeleton = it.findViewById<ViewGroup>(R.id.searchSkeleton)
                assertTrue(skeleton.childCount > 0)
                val card = skeleton.getChildAt(0) as ViewGroup
                val top = card.getChildAt(0) as ViewGroup
                val column = top.getChildAt(1) as ViewGroup
                assertTrue(column.width > 0)
                assertTrue(column.children.all { line -> line.width in 1..column.width })
            }
            // 新骨架移动渐变而不改变根视图透明度，直接验证海报区域的像素。
            val pixel = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
            fun samplePoster(activity: Activity): Int {
                val skeleton = activity.findViewById<SkeletonLayout>(R.id.searchSkeleton)
                val canvas = android.graphics.Canvas(pixel)
                canvas.translate(-skeleton.width * 0.15f, -skeleton.width * 0.15f)
                skeleton.draw(canvas)
                return pixel.getPixel(0, 0)
            }
            val initialColor = read(scenario, ::samplePoster)
            if (isMotionEnabled(context)) {
                scenario.await("shimmer changes poster color") { samplePoster(it) != initialColor }
            } else {
                SystemClock.sleep(850)
                assertEquals(initialColor, read(scenario, ::samplePoster))
            }
            pixel.recycle()
            shot("search-loading")
            fixture.searchFirst.completeExceptionally(IOException("fixture"))
            scenario.await("search retry") { it.shows(R.id.searchStatus) && !it.shows(R.id.searchSkeleton) }
            shot("search-failure")
            scenario.onActivity { assertTrue(it.findViewById<View>(R.id.searchStatus).findViewById<View>(R.id.retryButton).performClick()) }
            scenario.await("retry skeleton") { it.shows(R.id.searchSkeleton) }
            fixture.searchRetry.complete(fixture.videos(1..6))
            scenario.await("search content") {
                !it.shows(R.id.searchSkeleton) && it.findViewById<RecyclerView>(R.id.resultRecycler).childCount > 0
            }
            shot("search-content")
            scenario.onActivity {
                it.findViewById<EditText>(R.id.searchEdit).setText("另一个关键词")
                it.findViewById<EditText>(R.id.searchEdit).onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)
            }
            scenario.await("new query skeleton") { it.shows(R.id.searchSkeleton) }
            scenario.onActivity { it.findViewById<EditText>(R.id.searchEdit).setText("") }
            scenario.await("clear returns to history") { it.shows(R.id.initialScroll) && !it.shows(R.id.searchSkeleton) }
        }
    }

    @Test fun shortDramaUsesAlignedSkeletonAndKeepsExistingContentDuringRefreshAndAppend() = withFixture { fixture ->
        val categories = CompletableDeferred<List<ShortDramaCategory>>()
        fixture.categoryResponse = categories
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { it.selectDestination(MainActivity.Destination.SHORT_DRAMA) }
            scenario.await("short drama skeleton") { activity ->
                activity.findViewById<RecyclerView>(R.id.dramaSkeletonGrid)?.childCount?.let { it >= 2 } == true
            }
            scenario.onActivity {
                assertTrue(it.shows(R.id.dramaCategorySkeleton))
                assertFalse(it.shows(R.id.dramaCategoryContainer))
            }
            verifyMotion(scenario, R.id.dramaSkeleton, "short-drama")
            verifyMotion(scenario, R.id.dramaCategorySkeleton, "short-drama-category-strip")
            val categoryStripHeight = read(scenario) {
                it.findViewById<View>(R.id.dramaCategoryScroll).height
            }
            lateinit var firstRow: List<Rect>
            scenario.onActivity { activity ->
                val grid = activity.findViewById<RecyclerView>(R.id.dramaSkeletonGrid)
                val layout = grid.layoutManager as GridLayoutManager
                val span = layout.spanCount
                val availableWidth = grid.width - grid.paddingStart - grid.paddingEnd
                val minWidth = grid.resources.getDimensionPixelSize(R.dimen.home_video_card_min_width)
                assertEquals((availableWidth / minWidth).coerceIn(2, 6), span)
                firstRow = (0 until span).map {
                    grid.getChildAt(it).findViewById<View>(R.id.skeletonPoster).boundsOnScreen()
                }
                val visible = Rect()
                assertTrue(grid.getLocalVisibleRect(visible))
                val firstRowBounds = Rect()
                layout.getDecoratedBoundsWithMargins(grid.getChildAt(0), firstRowBounds)
                val visibleRows = (visible.bottom - firstRowBounds.top - 1) / firstRowBounds.height() + 1
                val lastVisiblePosition = visibleRows * span - 1
                assertTrue("Missing skeleton tile at position $lastVisiblePosition",
                    layout.findViewByPosition(lastVisiblePosition) != null)
                assertFalse(activity.shows(R.id.dramaRecycler))
                assertFalse(activity.shows(R.id.dramaStatus))
                assertFalse(activity.findViewById<SwipeRefreshLayout>(R.id.dramaRefresh).isRefreshing)
                assertFalse(grid.canScrollVertically(1))
            }
            pullToRefresh(scenario, R.id.dramaSkeletonGrid, count = 2)
            shot("short-drama-after-pull-during-load")
            assertFalse("Pulling during skeleton loading restarted the request", fixture.refreshStarted.isCompleted)
            fixture.dramaFailure.complete(Unit)
            scenario.await("first-page retry") { it.noticeIs(R.string.content_load_failed) }
            scenario.onActivity { assertFalse(it.shows(R.id.dramaCategoryScroll)) }
            shot("short-drama-failure")
            val retry = read(scenario) {
                it.findViewById<View>(R.id.dramaNotice).findViewById<View>(R.id.retryButton).boundsOnScreen()
            }
            shell("input tap ${retry.centerX()} ${retry.centerY()}")
            scenario.await("skeleton during retry") { it.shows(R.id.dramaSkeleton) }
            fixture.dramaRecovery.complete(Unit)
            scenario.await("first row of content") { it.dramaGrid().findViewHolderForAdapterPosition(0) != null }
            scenario.onActivity { activity ->
                assertFalse(activity.shows(R.id.dramaSkeleton))
                assertEquals(firstRow, firstRow.indices.map {
                    activity.dramaGrid().findViewHolderForAdapterPosition(it)!!.itemView
                        .findViewById<View>(R.id.cardFrame).boundsOnScreen()
                })
            }
            shot("short-drama-content")
            scenario.onActivity {
                assertTrue(it.shows(R.id.dramaCategorySkeleton))
                assertFalse(it.shows(R.id.dramaCategoryContainer))
            }
            shot("short-drama-category-strip-over-content")
            categories.complete(listOf(fixture.category))
            scenario.await("category labels") {
                !it.shows(R.id.dramaCategorySkeleton) &&
                    it.findViewById<View>(R.id.dramaCategoryContainer).findViewWithTag<View?>(fixture.category.id)?.isShown == true
            }
            scenario.onActivity {
                assertEquals(categoryStripHeight, it.findViewById<View>(R.id.dramaCategoryScroll).height)
                val row = it.findViewById<android.widget.LinearLayout>(R.id.dramaCategoryContainer)
                val all = row.getChildAt(0) as TextView
                assertEquals(it.getString(R.string.short_drama_all), all.text)
                assertTrue(all.isShown && all.isEnabled && all.isClickable)
                assertTrue(it.shows(R.id.dramaRecycler))
            }
            shot("short-drama-category-strip-loaded")

            scenario.onActivity { it.dramaGrid().smoothScrollToPosition(29) }
            scenario.await("page-two request") { fixture.appendStarted.isCompleted && it.statusIs(R.string.short_drama_loading) }
            scenario.onActivity {
                assertFalse(it.shows(R.id.dramaSkeleton))
                assertEquals(30, it.dramaGrid().adapter!!.itemCount)
            }
            shot("short-drama-pagination")
            fixture.append.complete(Unit)
            scenario.await("append finished") { it.dramaGrid().adapter!!.itemCount == 60 }
            scenario.onActivity {
                it.findViewById<com.google.android.material.appbar.AppBarLayout>(R.id.dramaAppBar).setExpanded(true, false)
                it.dramaGrid().scrollToPosition(0)
            }
            scenario.await("top of list") {
                !it.dramaGrid().canScrollVertically(-1) && it.dramaGrid().scrollState == RecyclerView.SCROLL_STATE_IDLE
            }
            lateinit var gridBounds: Rect
            scenario.onActivity { gridBounds = it.dramaGrid().boundsOnScreen() }
            val x = gridBounds.centerX()
            val y = gridBounds.top + gridBounds.height() / 5
            shell("input swipe $x $y $x ${y + gridBounds.height() / 2} 450")
            scenario.await("pull-to-refresh request") { fixture.refreshStarted.isCompleted }
            scenario.onActivity {
                assertTrue(it.findViewById<SwipeRefreshLayout>(R.id.dramaRefresh).isRefreshing)
                assertTrue(it.shows(R.id.dramaRecycler))
                assertFalse(it.shows(R.id.dramaSkeleton))
                assertFalse(it.shows(R.id.dramaStatus))
                assertEquals(60, it.dramaGrid().adapter!!.itemCount)
            }
            shot("short-drama-refresh")
            fixture.refresh.complete(Unit)
            scenario.await("refresh finished") { it.dramaGrid().adapter!!.itemCount == 30 }

            scenario.onActivity {
                val label = it.findViewById<View>(R.id.dramaCategoryContainer)
                    .findViewWithTag<View>(fixture.category.id)
                assertTrue(label.performClick())
            }
            scenario.await("category and skeleton") { it.shows(R.id.dramaCategoryScroll) && it.shows(R.id.dramaSkeleton) }
            shot("short-drama-category")
            fixture.categoryResult.complete(Unit)
            scenario.await("category empty state") { it.noticeIs(R.string.short_drama_empty) && !it.shows(R.id.dramaSkeleton) }
            shot("short-drama-empty")
        }
    }

    @Test fun categorySkeletonClearsOnEmptyResultAndFailure() {
        for (fails in listOf(false, true)) {
            withFixture { fixture ->
                val categories = CompletableDeferred<List<ShortDramaCategory>>()
                fixture.categoryResponse = categories
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    scenario.onActivity { it.selectDestination(MainActivity.Destination.SHORT_DRAMA) }
                    scenario.await("category loading") {
                        it.shows(R.id.dramaCategorySkeleton) && !it.shows(R.id.dramaCategoryContainer)
                    }
                    if (fails) categories.completeExceptionally(IOException("fixture"))
                    else categories.complete(emptyList())
                    scenario.await("category row cleared") { !it.shows(R.id.dramaCategoryScroll) }
                    scenario.onActivity {
                        val row = it.findViewById<android.widget.LinearLayout>(R.id.dramaCategoryContainer)
                        assertEquals(1, row.childCount)
                        val all = row.getChildAt(0) as TextView
                        assertEquals(it.getString(R.string.short_drama_all), all.text)
                        assertFalse(all.isShown)
                        assertTrue(it.shows(R.id.dramaSkeleton))
                    }
                    shot("short-drama-category-strip-${if (fails) "failure" else "empty"}")
                }
            }
        }
    }

    @Test fun shortDramaRetryReloadsCategoriesAfterInFlightFailure() = withFixture { fixture ->
        val attempts = mutableListOf<Boolean>()
        val first = CompletableDeferred<List<ShortDramaCategory>>()
        val recovery = CompletableDeferred<List<ShortDramaCategory>>()
        fixture.loadShortDramaCategories = { refresh ->
            attempts.add(refresh)
            (if (refresh) recovery else first).await()
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { it.selectDestination(MainActivity.Destination.SHORT_DRAMA) }
            scenario.await("first category request") { attempts == listOf(false) && it.shows(R.id.dramaCategorySkeleton) }
            fixture.dramaFailure.complete(Unit)
            scenario.await("all page failure with hidden categories") {
                it.noticeIs(R.string.content_load_failed) && !it.shows(R.id.dramaCategoryScroll)
            }
            scenario.onActivity {
                val notice = it.findViewById<View>(R.id.dramaNotice)
                assertTrue(notice.findViewById<View>(R.id.retryButton).performClick())
            }
            scenario.await("video retry does not duplicate an active category request") {
                attempts == listOf(false) && it.shows(R.id.dramaSkeleton)
            }
            first.completeExceptionally(IOException("fixture"))
            scenario.await("pending category revalidation started") { attempts == listOf(false, true) }
            recovery.complete(listOf(fixture.category))
            fixture.dramaRecovery.complete(Unit)
            scenario.await("categories and video list restored") {
                it.shows(R.id.cardFrame) && it.shows(R.id.dramaCategoryContainer) && !it.shows(R.id.dramaCategorySkeleton)
            }
            shot("short-drama-categories-recovered")
        }
    }

    @Test fun playbackDetailUsesTheSameSkeletonAfterRetry() = withFixture { fixture ->
        val intent = VideoPlayerActivity.intent(context, "skeleton-fixture")
        ActivityScenario.launch<VideoPlayerActivity>(intent).use { scenario ->
            scenario.await("player skeleton") { it.shows(R.id.detailSkeleton) }
            verifyMotion(scenario, R.id.detailSkeleton, "player-detail")
            scenario.onActivity { assertFalse(it.shows(R.id.contentScroll)) }
            fixture.detailFailure.complete(Unit)
            scenario.await("detail failure") { it.shows(R.id.detailError) && !it.shows(R.id.detailSkeleton) }
            shot("player-detail-failure")
            scenario.onActivity { it.findViewById<View>(R.id.detailRecoveryButton).performClick() }
            scenario.await("detail skeleton during retry") { it.shows(R.id.detailSkeleton) }
            fixture.detailRecovery.complete(Unit)
            scenario.await("detail content") { it.shows(R.id.contentScroll) && !it.shows(R.id.detailSkeleton) }
            shot("player-detail-content")
        }
    }

    private fun <T : Activity> verifyMotion(scenario: ActivityScenario<T>, id: Int, name: String) {
        val skeleton = read(scenario) { it.findViewById<View>(id) }
        fun alpha(): Float {
            var value = 0f
            instrumentation.runOnMainSync { value = skeleton.alpha }
            return value
        }

        fun capturePhase(phase: String, name: String, matches: (Float) -> Boolean) {
            val stop = SystemClock.elapsedRealtime() + 10_000
            var value = alpha()
            while (!matches(value) && SystemClock.elapsedRealtime() < stop) {
                SystemClock.sleep(32)
                value = alpha()
            }
            assertTrue("$phase phase, last alpha=$value", matches(value))
            shot(name, waitForFrame = false)
        }

        val scale = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        InstrumentationRegistry.getArguments().getString("skeletonAnimations")?.let {
            assertEquals(it == "on", scale > 0f)
        }
        if (scale > 0f) {
            capturePhase("opaque", "$name-loading") { it >= 0.95f }
            capturePhase("dim", "$name-loading-dim") { it <= 0.72f }
        } else {
            assertEquals(1f, alpha(), 0f)
            SystemClock.sleep(850)
            assertEquals(1f, alpha(), 0f)
            shot("$name-loading-static")
        }
    }

    private fun withFixture(block: (Fixture) -> Unit) {
        val repository = AppGraph.catalogRepository
        val delegate = AppGraph.javaClass.getDeclaredField("catalogRepository\$delegate")
            .apply { isAccessible = true }.get(AppGraph)
        val value = delegate.javaClass.getDeclaredField("_value").apply { isAccessible = true }
        val originalMode = StartupSession.mode
        val preferences = ThemePreferenceStore(context)
        val originalTheme = preferences.currentMode()
        val requestedTheme = InstrumentationRegistry.getArguments().getString("skeletonTheme")
        val fixture = Fixture()
        try {
            instrumentation.runOnMainSync {
                StartupSession.mode = AppMode.ONLINE
                preferences.select(if (requestedTheme == "dark") ThemeMode.DARK else ThemeMode.LIGHT)
                value.set(delegate, fixture)
            }
            block(fixture)
        } finally {
            instrumentation.runOnMainSync {
                AppGraph.videoPlaybackController.release()
                value.set(delegate, repository)
                preferences.select(originalTheme)
                StartupSession.mode = originalMode
            }
        }
    }

    private fun Activity.shows(id: Int) = findViewById<View>(id)?.isShown == true
    private fun Activity.dramaGrid() = findViewById<RecyclerView>(R.id.dramaRecycler)
    private fun Activity.noticeIs(message: Int): Boolean {
        val status = findViewById<View>(R.id.dramaNotice).findViewById<TextView>(R.id.statusMessage)
        return status.isShown && status.text == getString(message)
    }
    private fun Activity.statusIs(message: Int): Boolean {
        val status = findViewById<TextView>(R.id.dramaStatus)
        val visibleBounds = Rect()
        return status.isShown && status.text == getString(message) &&
            status.getGlobalVisibleRect(visibleBounds) && visibleBounds.height() == status.height
    }

    private fun View.boundsOnScreen(): Rect {
        val position = IntArray(2)
        getLocationOnScreen(position)
        return Rect(position[0], position[1], position[0] + width, position[1] + height)
    }

    private fun <T : Activity, R> read(scenario: ActivityScenario<T>, block: (T) -> R): R {
        var result: R? = null
        scenario.onActivity { result = block(it) }
        return checkNotNull(result)
    }

    private fun <T : Activity> ActivityScenario<T>.await(description: String, predicate: (T) -> Boolean) {
        val stop = SystemClock.elapsedRealtime() + 10_000
        while (SystemClock.elapsedRealtime() < stop) {
            if (read(this, predicate)) return
            SystemClock.sleep(40)
        }
        assertTrue(description, read(this, predicate))
    }

    private fun shell(command: String) {
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .use { it.readBytes() }
    }

    private fun pullToRefresh(scenario: ActivityScenario<MainActivity>, @IdRes area: Int, count: Int = 1) {
        val bounds = read(scenario) { it.findViewById<View>(area).boundsOnScreen() }
        val x = bounds.centerX()
        val y = bounds.top + bounds.height() / 5
        repeat(count) { shell("input swipe $x $y $x ${y + bounds.height() / 2} 450") }
    }

    private fun shot(name: String, waitForFrame: Boolean = true) {
        // 布局断言成立后，给 SurfaceFlinger 时间合成刚发生的状态切换。
        if (waitForFrame) SystemClock.sleep(200)
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            val dir = File(context.filesDir, "loading-skeleton").apply { mkdirs() }
            File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            bitmap.recycle()
        }
    }

    private class Fixture : CatalogRepository by FakeCatalogRepository() {
        val homeCategory = Category("home-fixture", "电影", 1, 1)
        val secondHomeCategory = Category("second-home-fixture", "电视剧", 1, 2)
        var homeSnapshot: HomeFeedSnapshot? = null
        val homeCategories = CompletableDeferred<List<Category>>()
        var homeCategoryRecovery: CompletableDeferred<List<Category>>? = null
        var history: List<WatchHistory> = emptyList()
        private var homeCategoryAttempts = 0
        val homePage = CompletableDeferred<HomeVideoPage>()
        val secondHomePage = CompletableDeferred<HomeVideoPage>()
        val homeRefreshStarted = CompletableDeferred<Unit>()
        val homeRefresh = CompletableDeferred<HomeVideoPage>()
        @Volatile var homeRefreshAttempts = 0
            private set
        val searchFirst = CompletableDeferred<List<VideoSummary>>()
        val hotFirst = CompletableDeferred<List<VideoSummary>>()
        val hotRetry = CompletableDeferred<List<VideoSummary>>()
        val hotRefresh = CompletableDeferred<List<VideoSummary>>()
        val hotRequests = mutableListOf<Boolean>()
        val searchRetry = CompletableDeferred<List<VideoSummary>>()
        private val searchPending = CompletableDeferred<List<VideoSummary>>()
        private var searches = 0
        val category = ShortDramaCategory("fixture-category", "轻喜剧", 1, 1)
        var categoryResponse: CompletableDeferred<List<ShortDramaCategory>>? = null
        var loadShortDramaCategories: (suspend (Boolean) -> List<ShortDramaCategory>)? = null
        var loadReleaseDates: (suspend (String) -> Map<String, String>)? = null
        val dramaFailure = CompletableDeferred<Unit>()
        val dramaRecovery = CompletableDeferred<Unit>()
        val appendStarted = CompletableDeferred<Unit>()
        val append = CompletableDeferred<Unit>()
        val refreshStarted = CompletableDeferred<Unit>()
        val refresh = CompletableDeferred<Unit>()
        val categoryResult = CompletableDeferred<Unit>()
        val detailFailure = CompletableDeferred<Unit>()
        val detailRecovery = CompletableDeferred<Unit>()
        private var dramaAttempts = 0
        private var detailAttempts = 0

        override suspend fun getCategories(): List<Category> {
            homeCategoryAttempts++
            return (homeCategoryRecovery?.takeIf { homeCategoryAttempts > 1 } ?: homeCategories).await()
        }

        override suspend fun getHistory() = history

        override suspend fun recentHistory(
            limit: Int,
            kind: HistoryKind,
            hiddenAt: Map<String, Long>,
        ) = history.recent(limit, kind, hiddenAt)

        override suspend fun peekHomeFeedSnapshot() = homeSnapshot

        override suspend fun getHomeVideoPage(category: Category, page: Int, size: Int) =
            (if (category == homeCategory) homePage else secondHomePage).await()

        override suspend fun refreshHomeVideoPage(category: Category, size: Int): HomeVideoPage {
            homeRefreshAttempts++
            homeRefreshStarted.complete(Unit)
            return homeRefresh.await()
        }

        override suspend fun searchSuggestions(keyword: String) = listOf(SearchSuggestion(keyword))

        override suspend fun getHotVideos(refresh: Boolean): List<VideoSummary> {
            hotRequests.add(refresh)
            return when (hotRequests.size) {
                1 -> hotFirst.await()
                2 -> hotRetry.await()
                else -> hotRefresh.await()
            }
        }

        override suspend fun searchVideos(keyword: String) = when (++searches) {
            1 -> searchFirst.await()
            2 -> searchRetry.await()
            else -> searchPending.await()
        }

        override suspend fun getShortDramaCategories(refresh: Boolean) =
            loadShortDramaCategories?.invoke(refresh) ?: categoryResponse?.await() ?: listOf(category)

        override suspend fun loadCardReleaseDates(channelId: String, page: Int, videos: List<VideoSummary>, size: Int) =
            loadReleaseDates?.invoke(channelId).orEmpty()

        override suspend fun getShortDramaPage(page: Int, size: Int): HomeVideoPage {
            if (page == 2) {
                appendStarted.complete(Unit)
                append.await()
                return HomeVideoPage(videos(31..60), false)
            }
            if (++dramaAttempts == 1) {
                dramaFailure.await()
                throw IOException("fixture")
            }
            dramaRecovery.await()
            return HomeVideoPage(videos(1..30), true)
        }

        override suspend fun refreshShortDramaPage(size: Int): HomeVideoPage {
            refreshStarted.complete(Unit)
            refresh.await()
            return HomeVideoPage(videos(1..30), false)
        }

        override suspend fun refreshShortDramaPage(category: ShortDramaCategory, size: Int): HomeVideoPage {
            categoryResult.await()
            return HomeVideoPage(emptyList(), false)
        }

        override suspend fun getVideoDetail(mediaKey: String): VideoDetail {
            if (++detailAttempts == 1) {
                detailFailure.await()
                throw IOException("fixture")
            }
            detailRecovery.await()
            return VideoDetail(mediaKey, "星海列车", "", 2, introduce = "长途列车驶过夜色。")
        }

        fun videos(range: IntRange) = range.map {
            VideoSummary("skeleton-fixture-$it", title = "短剧 $it", coverUrl = "", videoType = 2)
        }
    }
}
