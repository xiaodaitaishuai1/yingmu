@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.aiyifan.app.feature.download

import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadProgress
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.WritableDownloadIndex
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.download.DownloadMetadata
import com.aiyifan.app.core.download.downloadId
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.startup.AppMode
import com.aiyifan.app.core.startup.StartupSession
import com.aiyifan.app.feature.main.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class DownloadLibraryScrollTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun shortListsStayInPlaceAndEditActionsStayAboveNavigation() = runBlocking<Unit> {
        val repository = withContext(Dispatchers.Main) { AppGraph.downloadRepository.also { it.awaitLoaded() } }
        assumeTrue("Requires an empty library", repository.tasks.value.isEmpty())
        val index = repository.manager.downloadIndex as WritableDownloadIndex
        val episode = Episode("episode-1", "第 1 集", 1, null)
        val films = (1..24).map { VideoDetail("scroll-test-$it", "测试影片 $it", "", 1, episodes = listOf(episode)) }
        val previousMode = StartupSession.mode
        val previousNightMode = AppCompatDelegate.getDefaultNightMode()

        fun record(film: VideoDetail) {
            val request = DownloadRequest.Builder(downloadId(film.mediaKey, episode.episodeKey), Uri.parse("file:///fixture.mp4"))
                .setData(DownloadMetadata(film, episode, 0, generation = "fixture").encode()).build()
            index.putDownload(Download(request, Download.STATE_COMPLETED, 1L, 2L, 4096L, 0,
                Download.FAILURE_REASON_NONE, DownloadProgress().apply { bytesDownloaded = 4096L }))
        }

        try {
            StartupSession.mode = AppMode.ONLINE
            withContext(Dispatchers.Main) {
                when (InstrumentationRegistry.getArguments().getString("downloadTabTheme")) {
                    "light" -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
                    "dark" -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
                }
            }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { it.selectDestination(MainActivity.Destination.DOWNLOADS) }
                fun waitForRows(count: Int) = await(scenario) {
                    val list = it.findViewById<RecyclerView>(R.id.films)
                    list.adapter?.itemCount == count && (count == 0 || list.childCount > 0)
                }
                fun assertEditBarVisible() = scenario.onActivity { activity ->
                    val tabs = activity.findViewById<View>(R.id.bottomTabs)
                    val footer = activity.findViewById<View>(R.id.editActions)
                    val footerBounds = Rect()
                    assertTrue(footer.getGlobalVisibleRect(footerBounds))
                    val safeBottom = if (tabs.isShown) {
                        Rect().also { assertTrue(tabs.getGlobalVisibleRect(it)) }.top
                    } else {
                        val decor = activity.window.decorView
                        val bars = requireNotNull(ViewCompat.getRootWindowInsets(decor))
                            .getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                        Rect().also { decor.getGlobalVisibleRect(it) }.bottom - bars.bottom
                    }
                    assertEquals(safeBottom, footerBounds.bottom)
                    for (id in listOf(R.id.selectAll, R.id.removeSelected)) {
                        val button = footer.findViewById<View>(id)
                        val visible = Rect()
                        assertTrue(button.getGlobalVisibleRect(visible))
                        assertEquals(button.height, visible.height())
                    }
                }

                await(scenario) { it.findViewById<View>(R.id.emptyState).isShown }
                val expandedTitle = scenario.bounds(R.id.downloadAppBar)
                val emptyMessage = scenario.bounds(R.id.emptyMessage)
                scenario.onActivity {
                    val scrollArea = it.findViewById<View>(R.id.downloadScrollArea)
                    assertFalse(scrollArea.hasAccessibilityScrollForward())
                    scrollArea.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null)
                }
                scenario.swipeUp(R.id.emptyScroll)
                assertEquals(expandedTitle, scenario.bounds(R.id.downloadAppBar))
                assertEquals(emptyMessage, scenario.bounds(R.id.emptyMessage))
                capture("download-tab-empty.png")

                record(films.first())
                repository.awaitLoaded()
                waitForRows(1)
                val shortList = scenario.bounds(R.id.films)
                scenario.swipeUp(R.id.films)
                assertEquals(expandedTitle, scenario.bounds(R.id.downloadAppBar))
                assertEquals(shortList, scenario.bounds(R.id.films))
                scenario.onActivity { assertFalse(it.findViewById<View>(R.id.downloadScrollArea).hasAccessibilityScrollForward()) }
                scenario.tap(R.id.editLibrary)
                assertEditBarVisible()
                scenario.tap(R.id.selectAll)
                scenario.tap(R.id.removeSelected)
                clickDialogChoice("取消")
                capture("download-tab-edit.png")
                scenario.tap(R.id.editLibrary)

                val row = Rect().also { rect ->
                    scenario.onActivity {
                        val list = it.findViewById<RecyclerView>(R.id.films)
                        assertTrue(list.getChildAt(0).getGlobalVisibleRect(rect))
                    }
                }
                val point = "${row.centerX()} ${row.centerY()}"
                input("swipe $point $point 800")
                assertEditBarVisible()
                scenario.onActivity { assertTrue(it.findViewById<View>(R.id.removeSelected).isEnabled) }
                scenario.tap(R.id.editLibrary)

                films.drop(1).forEach(::record)
                repository.awaitLoaded()
                waitForRows(films.size)
                await(scenario) { it.findViewById<View>(R.id.downloadScrollArea).hasAccessibilityScrollForward() }
                scenario.onActivity {
                    assertTrue(it.findViewById<View>(R.id.downloadScrollArea)
                        .performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null))
                }
                await(scenario) { it.findViewById<View>(R.id.downloadAppBar).top < 0 }
                scenario.onActivity {
                    assertTrue(it.findViewById<View>(R.id.downloadScrollArea)
                        .performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, null))
                }
                await(scenario) { it.findViewById<View>(R.id.downloadAppBar).top == 0 }
                scenario.tap(R.id.editLibrary)
                scenario.swipeUp(R.id.films)
                await(scenario) {
                    it.findViewById<View>(R.id.downloadAppBar).top < 0 &&
                        it.findViewById<RecyclerView>(R.id.films).canScrollVertically(-1)
                }
                assertEditBarVisible()
                capture("download-tab-scrolled.png")

                films.drop(1).forEach { index.removeDownload(downloadId(it.mediaKey, episode.episodeKey)) }
                repository.awaitLoaded()
                waitForRows(1)
                await(scenario) {
                    it.findViewById<View>(R.id.downloadAppBar).top == 0 &&
                        !it.findViewById<View>(R.id.downloadScrollArea).hasAccessibilityScrollForward()
                }
                assertEditBarVisible()
            }
        } finally {
            films.forEach { index.removeDownload(downloadId(it.mediaKey, episode.episodeKey)) }
            repository.awaitLoaded()
            StartupSession.mode = previousMode
            withContext(Dispatchers.Main) { AppCompatDelegate.setDefaultNightMode(previousNightMode) }
        }
    }

    @Test fun emptyBrowseActionIsReachableInShortWindow() = runBlocking<Unit> {
        val repository = withContext(Dispatchers.Main) { AppGraph.downloadRepository.also { it.awaitLoaded() } }
        assumeTrue("Requires an empty library", repository.tasks.value.isEmpty())
        val previousMode = StartupSession.mode
        try {
            StartupSession.mode = AppMode.ONLINE
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { it.selectDestination(MainActivity.Destination.DOWNLOADS) }
                await(scenario) { it.findViewById<View>(R.id.emptyScroll).isShown }
                val expandedTitle = scenario.bounds(R.id.downloadAppBar)
                var needsScroll = false
                scenario.onActivity {
                    val emptyScroll = it.findViewById<View>(R.id.emptyScroll)
                    needsScroll = emptyScroll.canScrollVertically(1)
                    assertEquals(needsScroll, emptyScroll.hasAccessibilityScrollForward())
                }
                if (InstrumentationRegistry.getArguments().getString("expectEmptyScroll") == "true") {
                    assertTrue("Expected an empty-state viewport that needs scrolling", needsScroll)
                }
                if (needsScroll) {
                    repeat(2) {
                        var canScroll = false
                        scenario.onActivity { canScroll = it.findViewById<View>(R.id.emptyScroll).canScrollVertically(1) }
                        if (canScroll) {
                            scenario.swipeUp(R.id.emptyScroll)
                            instrumentation.uiAutomation.waitForIdle(250, 5_000)
                        }
                    }
                }
                await(scenario) {
                    val browseHome = it.findViewById<View>(R.id.browseHome)
                    val visible = Rect()
                    browseHome.getGlobalVisibleRect(visible) && visible.height() == browseHome.height
                }
                assertEquals(expandedTitle, scenario.bounds(R.id.downloadAppBar))
                capture("download-tab-reachable-empty.png")
                scenario.tap(R.id.browseHome)
                await(scenario) { it.activeDestination == MainActivity.Destination.HOME }
            }
        } finally {
            StartupSession.mode = previousMode
        }
    }

    private fun View.hasAccessibilityScrollForward() = createAccessibilityNodeInfo().actionList
        .contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)

    private fun ActivityScenario<MainActivity>.bounds(id: Int): Rect = Rect().also { rect ->
        onActivity { assertTrue("View $id must be visible", it.findViewById<View>(id).getGlobalVisibleRect(rect)) }
    }

    private fun ActivityScenario<MainActivity>.tap(id: Int) {
        val center = IntArray(2)
        onActivity {
            val view = it.findViewById<View>(id)
            view.getLocationOnScreen(center)
            center[0] += view.width / 2
            center[1] += view.height / 2
        }
        input("tap ${center[0]} ${center[1]}")
    }

    private fun ActivityScenario<MainActivity>.swipeUp(id: Int) = bounds(id).let {
        val x = it.left + it.width() * 3 / 4
        input("swipe $x ${it.top + it.height() * 4 / 5} $x ${it.top + it.height() / 5} 400")
    }

    private fun await(scenario: ActivityScenario<MainActivity>, predicate: (MainActivity) -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 5_000
        while (SystemClock.uptimeMillis() < deadline) {
            var ready = false
            scenario.onActivity { ready = predicate(it) }
            if (ready) return
            SystemClock.sleep(50)
        }
        throw AssertionError("Download Tab did not reach the expected layout")
    }

    private fun input(command: String) {
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("input $command"))
            .use { it.readBytes() }
        instrumentation.waitForIdleSync()
    }

    private fun capture(name: String) {
        val screenshot = instrumentation.uiAutomation.takeScreenshot()
        try {
            File(instrumentation.targetContext.cacheDir, name).outputStream().use {
                screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        } finally {
            screenshot.recycle()
        }
    }
}
