package com.aiyifan.app.feature.anime

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.View
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.data.anime.AnimeExploreRepository
import com.aiyifan.app.core.startup.AppMode
import com.aiyifan.app.core.startup.StartupSession
import com.aiyifan.app.core.ui.ThemeMode
import com.aiyifan.app.core.ui.ThemePreferenceStore
import com.aiyifan.app.feature.main.MainActivity
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class AnimeLoadingSkeletonDeviceTest {
    @Test fun exploreSectionsLoadIndependentlyAndTrendingCanRetry() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val dark = InstrumentationRegistry.getArguments().getString("skeletonTheme") == "dark"
        val theme = ThemePreferenceStore(context)
        val originalTheme = theme.currentMode()
        val originalSession = StartupSession.mode
        val originalRepository = AppGraph.animeExplore
        val delegate = AppGraph.javaClass.getDeclaredField("animeExplore\$delegate")
            .apply { isAccessible = true }.get(AppGraph)
        val field = delegate.javaClass.getDeclaredField("_value").apply { isAccessible = true }
        val trending = CompletableDeferred<String>()
        val recommendations = CompletableDeferred<String>()
        var trendingCalls = 0
        val fixture = AnimeExploreRepository { url, _, _ ->
            if ("/v1/trends" in url) {
                if (++trendingCalls == 1) trending.await() else """{"trendingSubjects":[{"bangumiId":123,"nameCn":"热门示例"}]}"""
            } else {
                recommendations.await()
            }
        }
        try {
            instrumentation.runOnMainSync {
                StartupSession.mode = AppMode.ONLINE
                theme.select(if (dark) ThemeMode.DARK else ThemeMode.LIGHT)
                field.set(delegate, fixture)
            }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { it.selectDestination(MainActivity.Destination.ANIME) }
                scenario.await("Initial skeletons") { it.shows(R.id.animeTrendingSkeleton) && it.shows(R.id.animeRecommendationSkeletonGrid) }
                val initialAlpha = scenario.readAlpha()
                if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
                    scenario.await("Animated skeleton") {
                        kotlin.math.abs(it.findViewById<View>(R.id.animeTrendingSkeleton).alpha - initialAlpha) > 0.1f
                    }
                } else {
                    SystemClock.sleep(900)
                    assertEquals(1f, scenario.readAlpha(), 0f)
                }
                scenario.onActivity { activity ->
                    assertTrue(activity.shows(R.id.animeSchedule))
                    assertTrue(activity.findViewById<View>(R.id.animeCatalogActions).findViewById<View>(R.id.catalogSearch).isShown)
                    val grid = activity.findViewById<RecyclerView>(R.id.animeRecommendationSkeletonGrid)
                    val list = activity.findViewById<RecyclerView>(R.id.animeExploreList)
                    assertEquals((list.layoutManager as GridLayoutManager).spanCount, (grid.layoutManager as GridLayoutManager).spanCount)
                }
                val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
                try {
                    File(context.filesDir, "anime-skeleton.png").outputStream().use {
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                } finally {
                    bitmap.recycle()
                }
                recommendations.complete("""{"items":[{"subjectId":124,"subjectNameCn":"推荐示例"}],"total":1}""")
                scenario.await("Recommendations finish independently") {
                    !it.shows(R.id.animeRecommendationSkeletonGrid) && it.shows(R.id.animeTrendingSkeleton) &&
                        it.shows(R.id.cardPoster)
                }
                trending.completeExceptionally(IOException("test connection failure"))
                scenario.await("Trending retry") { it.shows(R.id.animeTrendingStatus) && !it.shows(R.id.animeTrendingSkeleton) }
                scenario.onActivity {
                    val notice = it.findViewById<View>(R.id.animeTrendingStatus)
                    assertTrue(notice.findViewById<View>(R.id.retryButton).performClick())
                }
                scenario.await("Trending content") { it.shows(R.id.animeTrendingList) && !it.shows(R.id.animeTrendingStatus) }
                scenario.onActivity { assertFalse(it.shows(R.id.animeRecommendationSkeletonGrid)) }
            }
        } finally {
            instrumentation.runOnMainSync {
                StartupSession.mode = originalSession
                theme.select(originalTheme)
                field.set(delegate, originalRepository)
            }
        }
    }

    private fun MainActivity.shows(id: Int) = findViewById<View>(id)?.isShown == true

    private fun ActivityScenario<MainActivity>.readAlpha(): Float {
        var alpha = 0f
        onActivity { alpha = it.findViewById<View>(R.id.animeTrendingSkeleton).alpha }
        return alpha
    }

    private fun ActivityScenario<MainActivity>.await(message: String, check: (MainActivity) -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        var ready = false
        do {
            onActivity { ready = check(it) }
            if (ready) return
            SystemClock.sleep(40)
        } while (SystemClock.uptimeMillis() < deadline)
        assertTrue(message, ready)
    }
}
