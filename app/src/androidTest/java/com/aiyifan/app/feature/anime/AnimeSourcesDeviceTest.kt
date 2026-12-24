package com.aiyifan.app.feature.anime

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatDelegate
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.aiyifan.app.BuildConfig
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.data.anime.AnimeCatalog
import com.aiyifan.app.core.data.anime.XIFAN_SOURCE_ID
import com.aiyifan.app.core.data.anime.AnimeHttpException
import com.aiyifan.app.core.data.anime.AnimeOnlineSources
import com.aiyifan.app.core.data.anime.AnimeSourceProviders
import com.aiyifan.app.core.data.anime.AnimeSubscription
import com.aiyifan.app.core.data.anime.AnimeTransport
import com.aiyifan.app.core.data.anime.BANGUMI_SOURCE_ID
import com.aiyifan.app.core.data.anime.BangumiClient
import com.aiyifan.app.core.data.anime.WebAnimeSource
import com.aiyifan.app.core.data.anime.WebAnimeStreamExtractor
import com.aiyifan.app.core.data.anime.WebSelectorAnimeSourceProvider
import com.aiyifan.app.core.data.anime.XifanAnimeSourceProvider
import com.aiyifan.app.core.data.anime.XifanSource
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.startup.AppMode
import com.aiyifan.app.core.startup.StartupSession
import com.aiyifan.app.feature.search.SearchActivity
import com.aiyifan.app.feature.video.VideoPlayerActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.jsoup.HttpStatusException

@RunWith(AndroidJUnit4::class)
class AnimeSourcesDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun searchFallsBackAndKeepsTheLatestSourceAndResults() {
        assumeTrue(BuildConfig.ANIME_ENABLED)
        val fallbackStarted = CompletableDeferred<Unit>()
        val finishFallback = CompletableDeferred<Unit>()
        val staleStarted = CompletableDeferred<Unit>()
        val finishStale = CompletableDeferred<Unit>()
        val staleTransportFinished = CompletableDeferred<Unit>()
        val requests = CopyOnWriteArrayList<Pair<String, String>>()
        val fallbackTitle = "换源后命中的番剧"
        val nextTitle = "同一片源的下一部番剧"
        val latestTitle = "最新搜索命中的番剧"
        val staleTitle = "旧搜索结果"
        val manualTitle = "手动选择后的结果"
        val xifanName = "稀饭动漫 NEXT"
        val subscriptionJson = """{"schemaVersion":2,"mediaSources":[
            {"id":"xifan-dongman-next","factoryId":"json-api",
             "arguments":{"name":"$xifanName","searchConfig":{"headers":"apikey: fixture-key"}}}
        ]}"""
        val transport = AnimeTransport { url, body, _ ->
            when {
                url.endsWith("/search_animes") -> {
                    val keyword = checkNotNull(body).getString("search_term")
                    requests += XIFAN_SOURCE_ID to keyword
                    when (keyword) {
                        "换源测试" -> {
                            fallbackStarted.complete(Unit)
                            finishFallback.await()
                            """[{"id":42,"title":"$fallbackTitle"}]"""
                        }
                        "继续搜索" -> """[{"id":43,"title":"$nextTitle"}]"""
                        "较慢搜索" -> "[]"
                        "全部为空" -> "[]"
                        "失败后重试" -> {
                            if (requests.count { it == XIFAN_SOURCE_ID to keyword } == 1) throw IOException("fixture")
                            """[{"id":44,"title":"$latestTitle"}]"""
                        }
                        "最新搜索" -> """[{"id":44,"title":"$latestTitle"}]"""
                        else -> error("Unexpected Xifan query: $keyword")
                    }
                }
                url.endsWith("/get_anime_detail") -> {
                    val id = checkNotNull(body).getInt("p_id")
                    val title = when (id) {
                        42 -> fallbackTitle
                        43 -> nextTitle
                        44 -> latestTitle
                        else -> error("Unexpected detail: $id")
                    }
                    """{"anime":{"id":$id,"title":"$title","release_year":"2025"},"sources":[]}"""
                }
                url.contains("/search/subjects?") -> {
                    val keyword = checkNotNull(body).getString("keyword")
                    requests += BANGUMI_SOURCE_ID to keyword
                    when (keyword) {
                        "换源测试", "继续搜索", "最新搜索" -> """{"data":[]}"""
                        "全部为空" -> """{"data":[]}"""
                        "失败后重试" -> throw IOException("fixture")
                        "较慢搜索" -> withContext(NonCancellable) {
                            staleStarted.complete(Unit)
                            finishStale.await()
                            staleTransportFinished.complete(Unit)
                            """{"data":[{"id":99,"type":2,"name":"$staleTitle"}]}"""
                        }
                        "手动选择" -> """{"data":[{"id":88,"type":2,"name":"$manualTitle"}]}"""
                        else -> error("Unexpected Bangumi query: $keyword")
                    }
                }
                else -> error("Unexpected URL: $url")
            }
        }
        try {
            withSearchCatalog(transport, subscriptionJson) {
                ActivityScenario.launch<SearchActivity>(SearchActivity.animeIntent(context)).use { scenario ->
                    submitSearch(scenario, "换源测试")
                    runBlocking { withTimeout(6_000) { fallbackStarted.await() } }
                    scenario.recreate()
                    scenario.onActivity {
                        assertTrue(it.findViewById<View>(R.id.searchSkeleton).isShown)
                        assertTrue(!it.findViewById<View>(R.id.searchStatus).isShown)
                        assertEquals("换源测试", it.findViewById<EditText>(R.id.searchEdit).text.toString())
                        assertEquals(XIFAN_SOURCE_ID to "换源测试", requests.last())
                    }
                    screenshot("anime-search-fallback-loading", "换源测试")

                    finishFallback.complete(Unit)
                    awaitText(fallbackTitle, 6_000)
                    scenario.recreate()
                    screenshot("anime-search-fallback-hit", fallbackTitle)

                    submitSearch(scenario, "继续搜索")
                    awaitText(nextTitle, 6_000)
                    assertEquals(listOf(BANGUMI_SOURCE_ID to "换源测试", XIFAN_SOURCE_ID to "换源测试",
                        BANGUMI_SOURCE_ID to "继续搜索", XIFAN_SOURCE_ID to "继续搜索"), requests.toList())

                    submitSearch(scenario, "较慢搜索")
                    runBlocking { withTimeout(6_000) { staleStarted.await() } }
                    screenshot("anime-search-fallback-reverse-loading", "较慢搜索")
                    submitSearch(scenario, "最新搜索")
                    awaitText(latestTitle, 6_000)
                    finishStale.complete(Unit)
                    runBlocking { withTimeout(6_000) { staleTransportFinished.await() } }
                    screenshot("anime-search-fallback-latest", latestTitle)
                    assertEquals(null, find(staleTitle))

                    submitSearch(scenario, "全部为空")
                    val emptyMessage = context.getString(R.string.search_empty_title, "全部为空")
                    awaitText(emptyMessage, 6_000)
                    scenario.recreate()
                    screenshot("anime-search-recreated-empty", emptyMessage)

                    submitSearch(scenario, "失败后重试")
                    val retryLabel = context.getString(R.string.home_status_retry)
                    awaitText(retryLabel, 6_000)
                    scenario.recreate()
                    screenshot("anime-search-recreated-failure", retryLabel)
                    scenario.onActivity {
                        val retry = it.findViewById<View>(R.id.retryButton)
                        assertTrue(retry.isShown)
                        assertTrue(retry.performClick())
                    }
                    awaitText(latestTitle, 6_000)
                    assertEquals(2, requests.count { it == XIFAN_SOURCE_ID to "失败后重试" })

                    submitSearch(scenario, "手动选择")
                    awaitText(manualTitle, 6_000)
                    assertEquals(BANGUMI_SOURCE_ID to "手动选择", requests.last())
                }
            }
        } finally {
            finishFallback.complete(Unit)
            finishStale.complete(Unit)
        }
    }

    @Test
    fun searchFallsBackWhenSubscriptionFirstLoads() {
        assumeTrue(BuildConfig.ANIME_ENABLED)
        val releaseBangumi = CompletableDeferred<Unit>()
        val subscriptionStarted = CompletableDeferred<Unit>()
        val releaseSubscription = CompletableDeferred<Unit>()
        val transport = AnimeTransport { url, _, _ ->
            when {
                url.contains("/search/subjects?") -> {
                    releaseBangumi.await()
                    """{"data":[]}"""
                }
                url == AnimeSubscription.URL -> {
                    subscriptionStarted.complete(Unit)
                    releaseSubscription.await()
                    """{"schemaVersion":2,"mediaSources":[
                        {"id":"xifan-dongman-next","factoryId":"json-api",
                         "arguments":{"name":"稀饭动漫 NEXT","searchConfig":{"headers":"apikey: fixture-key"}}}
                    ]}"""
                }
                url.endsWith("/search_animes") -> """[{"id":42,"title":"首次换源结果"}]"""
                url.endsWith("/get_anime_detail") -> """{"anime":{"id":42,"title":"首次换源结果"},"sources":[]}"""
                else -> error("Unexpected URL: $url")
            }
        }
        try {
            withSearchCatalog(transport, null) {
                ActivityScenario.launch<SearchActivity>(SearchActivity.animeIntent(context)).use { scenario ->
                    submitSearch(scenario, "首次换源")
                    assertEquals(null, find("首次换源结果"))
                    releaseBangumi.complete(Unit)
                    runBlocking { withTimeout(6_000) { subscriptionStarted.await() } }
                    releaseSubscription.complete(Unit)
                    screenshot("anime-search-first-load", "首次换源结果")
                }
            }
        } finally {
            releaseBangumi.complete(Unit)
            releaseSubscription.complete(Unit)
        }
    }

    private fun withSearchCatalog(transport: AnimeTransport, subscriptionJson: String?, test: () -> Unit) {
        val xifan = XifanSource(transport, { "fixture-key" }, requestIntervalMs = 0)
        val providers = AnimeSourceProviders(listOf(
            WebSelectorAnimeSourceProvider(WebAnimeSource(WebAnimeStreamExtractor(context))),
            XifanAnimeSourceProvider(xifan),
        ))
        val subscription = AnimeSubscription(transport, { subscriptionJson }, {}, { providers })
        val sources = AnimeOnlineSources(
            subscription, { providers },
            context.getSharedPreferences("anime_search_fallback_fixture", Context.MODE_PRIVATE),
        )
        val catalog = AnimeCatalog(BangumiClient(transport), xifan, online = sources)
        val originalMode = StartupSession.mode
        val originalTheme = AppCompatDelegate.getDefaultNightMode()
        fun replaceDelegate(name: String, replacement: Any): () -> Unit {
            val delegate = AppGraph.javaClass.getDeclaredField("$name\$delegate")
                .apply { isAccessible = true }.get(AppGraph)
            val value = delegate.javaClass.getDeclaredField("_value").apply { isAccessible = true }
            val original = value.get(delegate)
            value.set(delegate, replacement)
            return { value.set(delegate, original) }
        }
        val restore = mutableListOf<() -> Unit>()
        instrumentation.runOnMainSync {
            StartupSession.mode = AppMode.ONLINE
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
            restore += replaceDelegate("animeSources", sources)
            restore += replaceDelegate("animeCatalog", catalog)
        }
        try {
            test()
        } finally {
            instrumentation.runOnMainSync {
                restore.asReversed().forEach { it() }
                AppCompatDelegate.setDefaultNightMode(originalTheme)
                StartupSession.mode = originalMode
            }
        }
    }

    @Test
    fun liveSearchEpisodesUseNumberedPreviews() {
        assumeTrue(BuildConfig.ANIME_ENABLED)
        assumeTrue(InstrumentationRegistry.getArguments().getString("searchEpisodeNumbersLive") == "true")
        val originalMode = AppCompatDelegate.getDefaultNightMode()
        instrumentation.runOnMainSync {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        }
        StartupSession.mode = AppMode.ONLINE
        try {
            ActivityScenario.launch<SearchActivity>(SearchActivity.animeIntent(context)).use { scenario ->
                submitSearch(scenario, "钢之炼金术师")
                verifySearchResult(scenario, 0, "2009", 64, "anime-search-2009")
                verifySearchResult(scenario, 1, "2003", 51, "anime-search-2003")
            }
            ActivityScenario.launch<SearchActivity>(Intent(context, SearchActivity::class.java)).use { scenario ->
                submitSearch(scenario, "灵笼")
                verifySearchResult(scenario, 0, null, null, "aiyifan-search")
            }
        } finally {
            StartupSession.mode = null
            instrumentation.runOnMainSync { AppCompatDelegate.setDefaultNightMode(originalMode) }
        }
    }

    private fun submitSearch(scenario: ActivityScenario<SearchActivity>, query: String) {
        scenario.onActivity { activity ->
            activity.findViewById<EditText>(R.id.searchEdit).setText(query)
            activity.findViewById<EditText>(R.id.searchEdit).onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)
        }
    }

    private fun verifySearchResult(
        scenario: ActivityScenario<SearchActivity>,
        position: Int,
        year: String?,
        count: Int?,
        screenshotName: String,
    ) {
        val deadline = SystemClock.elapsedRealtime() + 40_000
        var positioned = false
        while (SystemClock.elapsedRealtime() < deadline) {
            var labels: List<String>? = null
            scenario.onActivity { activity ->
                val results = activity.findViewById<RecyclerView>(R.id.resultRecycler)
                if (!positioned && (results.adapter?.itemCount ?: 0) > position) {
                    (results.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(position, 0)
                    positioned = true
                    return@onActivity
                }
                val row = results.findViewHolderForAdapterPosition(position)?.itemView ?: return@onActivity
                val grid = row.findViewById<ViewGroup>(R.id.episodeGrid)
                if (!grid.isShown) return@onActivity
                if (year != null) assertTrue(row.findViewById<TextView>(R.id.metaText).text.contains(year))
                labels = (0 until grid.childCount).mapNotNull { column ->
                    val tile = grid.getChildAt(column) as? ViewGroup ?: return@mapNotNull null
                    (tile.getChildAt(0) as TextView).text.toString()
                }
                assertTrue(row.findViewById<View>(R.id.playButton).isShown)
            }
            labels?.let { actual ->
                val ellipsis = context.getString(R.string.search_ep_ellipsis)
                if (count != null) {
                    assertEquals(listOf("1", "2", "3", "4", ellipsis, count.toString()), actual)
                } else {
                    assertTrue(actual.size in 1..6 && actual.all { it == ellipsis || it.toIntOrNull() != null })
                }
                screenshot(screenshotName, context.getString(R.string.search_play_now))
                return
            }
            SystemClock.sleep(200)
        }
        error("Search did not load episode previews for $screenshotName")
    }

    @Test
    fun searchAndPlayerShowSourceMenusAndManualUpdatePrompt() {
        StartupSession.mode = AppMode.ONLINE
        try {
            ActivityScenario.launch<SearchActivity>(SearchActivity.animeIntent(context)).use { scenario ->
                scenario.onActivity { activity ->
                    activity.showAnimeSources(
                        kotlinx.coroutines.flow.MutableStateFlow(BANGUMI_SOURCE_ID), onUpdated = {}, onSelect = { _, _ -> },
                    )
                }
                val update = context.getString(R.string.anime_source_update)
                screenshot("anime-search-sources", update)
                click(update)
                screenshot("anime-source-update-confirm", context.getString(R.string.anime_source_update_message))
                if (InstrumentationRegistry.getArguments().getString("liveSubscription") == "true") {
                    click(context.getString(R.string.anime_source_update_confirm))
                    screenshot("anime-search-sources-live", "稀饭动漫 Next", timeout = 25_000)
                }
            }
            ActivityScenario.launch<VideoPlayerActivity>(VideoPlayerActivity.intent(context, "bangumi:537775")).use { scenario ->
                scenario.onActivity { activity ->
                    assertTrue(activity.findViewById<TextView>(R.id.anime_playback_source).performClick())
                }
                screenshot("anime-player-sources", context.getString(R.string.anime_source_update))
            }
        } finally {
            StartupSession.mode = null
        }
    }

    @Test
    fun liveApiSearchOpensItsOwnEpisodeInMedia3() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("livePlayback") == "true")
        StartupSession.mode = AppMode.ONLINE
        try {
            val key = runBlocking {
                check(AppGraph.animeSources.available().any { it.id == XIFAN_SOURCE_ID })
                val mediaKey = args.getString("liveMediaKey")
                    ?: AppGraph.animeCatalog.search("芙莉莲", XIFAN_SOURCE_ID).first().mediaKey
                val detail = AppGraph.animeCatalog.detail(mediaKey)
                check(detail.episodes.isNotEmpty())
                if (args.containsKey("liveMediaKey")) {
                    val episode = detail.episodes.first()
                    val playable = AppGraph.animeCatalog.resolvePlayback(detail, episode, XIFAN_SOURCE_ID)
                    check(playable.mediaUrl.isNullOrBlank().not())
                }
                mediaKey
            }
            ActivityScenario.launch<VideoPlayerActivity>(VideoPlayerActivity.intent(context, key, autoPlayAnime = true)).use { scenario ->
                val deadline = SystemClock.elapsedRealtime() + 45_000
                while (SystemClock.elapsedRealtime() < deadline) {
                    var playing = false
                    scenario.onActivity {
                        val player = AppGraph.videoPlaybackController
                        playing = player.isPlaying && player.activeSession?.episode?.playbackSourceId == XIFAN_SOURCE_ID
                    }
                    if (playing) return
                    SystemClock.sleep(300)
                }
                error("No playable API episode started in Media3")
            }
        } finally {
            StartupSession.mode = null
        }
    }

    @Test
    fun reportLiveSearchDetailAndPlaybackBySource() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveSourceAudit") == "true")
        val sources = AppGraph.animeSources.available()
        check(sources.isNotEmpty())
        val slots = Semaphore(6)
        val report = sources.map { source ->
            async {
                slots.withPermit {
                    var step = "search"
                    val status = try {
                        withTimeoutOrNull(40_000) {
                            val query = if (source.id.startsWith("hanime1-")) "sample" else "芙莉莲"
                            val provider = AppGraph.animeCatalog
                            val hit = provider.search(query, source.id).firstOrNull() ?: return@withTimeoutOrNull "empty search"
                            step = "detail"
                            val detail = provider.detail(hit.mediaKey)
                            val episode = detail.episodes.firstOrNull() ?: return@withTimeoutOrNull "empty episodes"
                            step = "resolve"
                            val stream = provider.resolvePlayback(detail, episode, source.id)
                            step = "play"
                            if (renders(stream)) "played" else "no first frame"
                        } ?: "timeout during $step"
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        throw error
                    } catch (error: AnimeHttpException) {
                        "$step HTTP ${error.status}"
                    } catch (error: HttpStatusException) {
                        "$step HTTP ${error.statusCode}"
                    } catch (error: Exception) {
                        "$step ${error.javaClass.simpleName}"
                    }
                    Log.i("AnimeSourceAudit", "${source.id} $status")
                    "${source.id}: $status"
                }
            }
        }.awaitAll()
        File(context.cacheDir, "anime-source-audit.txt").writeText(report.joinToString("\n"))
    }

    @OptIn(UnstableApi::class)
    private suspend fun renders(episode: Episode): Boolean = withContext(Dispatchers.Main) {
        val upstream = DefaultHttpDataSource.Factory().setDefaultRequestProperties(episode.playbackHeaders)
        val player = ExoPlayer.Builder(context).setMediaSourceFactory(DefaultMediaSourceFactory(upstream)).build()
        try {
            player.volume = 0f
            player.setMediaItem(MediaItem.Builder().setUri(checkNotNull(episode.mediaUrl)).setMimeType(episode.playbackMimeType).build())
            player.prepare()
            player.play()
            repeat(30) {
                if (player.playerError != null) return@withContext false
                if (player.playbackState == Player.STATE_READY && player.currentPosition > 0) return@withContext true
                delay(250)
            }
            false
        } finally {
            player.release()
        }
    }

    private fun find(text: String): AccessibilityNodeInfo? = instrumentation.uiAutomation.rootInActiveWindow
        ?.findAccessibilityNodeInfosByText(text)?.firstOrNull()

    private fun awaitText(text: String, timeout: Long): AccessibilityNodeInfo {
        val deadline = SystemClock.elapsedRealtime() + timeout
        while (SystemClock.elapsedRealtime() < deadline) {
            instrumentation.waitForIdleSync()
            find(text)?.let { return it }
            SystemClock.sleep(150)
        }
        error("Text did not appear: $text")
    }

    private fun click(text: String) {
        val node = awaitText(text, 6_000)
        assertTrue(node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun screenshot(name: String, text: String, timeout: Long = 6_000) {
        awaitText(text, timeout)
        SystemClock.sleep(350)
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        File(context.cacheDir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
