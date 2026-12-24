@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.aiyifan.app.feature.download

import android.graphics.Bitmap
import android.net.Uri
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadProgress
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.WritableDownloadIndex
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.download.DownloadMetadata
import com.aiyifan.app.core.download.DownloadRuntime
import com.aiyifan.app.core.download.OfflineDownloadRepository
import com.aiyifan.app.core.download.downloadId
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.startup.AppMode
import com.aiyifan.app.core.startup.StartupSession
import com.aiyifan.app.feature.main.MainActivity
import com.aiyifan.app.feature.video.RepositoryOfflinePlaybackCatalog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import android.os.SystemClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class DownloadLibraryNavigationTest {
    @Test fun collectionShowsCompletedEpisodesAndKeepsScrollWhenEditingAndDeleting() = runBlocking<Unit> {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val repo = withContext(Dispatchers.Main) { AppGraph.downloadRepository.also { it.awaitLoaded() } }
        val index = repo.manager.downloadIndex as WritableDownloadIndex
        val episodes = (1..40).map {
            val title = when (it) {
                2 -> "第 2 集 · 转学生与失踪的社团申请书 / 放学后在空教室找到的东西"
                6 -> "4.5 · 总集篇"
                else -> "第 ${it} 集"
            }
            Episode("episode-$it", title, it, null)
        }
        val filmTitle = InstrumentationRegistry.getArguments().getString("collectionTitle")
            ?: "放学后学生会的秘密活动记录：从失踪的社团申请书到空教室里的未解谜题"
        val film = VideoDetail("library-delete-fixture", filmTitle, "", 1, episodes = episodes)
        val positions = (1..31 step 2).toList()
        val completedIds = positions.map { downloadId(film.mediaKey, episodes[it].episodeKey) }
        val pausedId = downloadId(film.mediaKey, episodes.first().episodeKey)
        val previous = StartupSession.mode
        val previousNightMode = AppCompatDelegate.getDefaultNightMode()
        val snapshots = withContext(Dispatchers.Main) { DownloadRuntime.get(instrumentation.targetContext).snapshots }

        fun capture(name: String) {
            instrumentation.waitForIdleSync()
            SystemClock.sleep(400)
            val image = instrumentation.uiAutomation.takeScreenshot()
            try {
                File(instrumentation.targetContext.cacheDir, name).outputStream().use {
                    image.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
            } finally { image.recycle() }
        }

        fun collection() = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
            .filterIsInstance<DownloadCollectionActivity>().singleOrNull()
        suspend fun awaitUi(stage: String, condition: () -> Boolean) {
            val deadline = SystemClock.elapsedRealtime() + 12_000
            while (SystemClock.elapsedRealtime() < deadline) {
                if (withContext(Dispatchers.Main) { condition() }) return
                delay(50)
            }
            throw AssertionError("Timed out waiting for $stage")
        }

        fun seed(position: Int, id: String, state: Int) {
            val request = DownloadRequest.Builder(id, Uri.parse("file:///fixture.mp4"))
                .setData(DownloadMetadata(film, episodes[position], position, generation = "fixture").encode())
                .build()
            val bytes = 128_000_000L
            val complete = state == Download.STATE_COMPLETED
            val progress = DownloadProgress().apply { bytesDownloaded = if (complete) bytes else 0 }
            index.putDownload(Download(request, state, Long.MAX_VALUE, 2L, bytes,
                if (complete) 0 else 1, Download.FAILURE_REASON_NONE, progress))
        }

        try {
            snapshots.saveFilm(film)
            positions.zip(completedIds).forEach { (position, id) -> seed(position, id, Download.STATE_COMPLETED) }
            seed(0, pausedId, Download.STATE_STOPPED)
            repo.awaitLoaded()
            StartupSession.mode = AppMode.ONLINE
            withContext(Dispatchers.Main) {
                when (InstrumentationRegistry.getArguments().getString("collectionTheme")) {
                    "light" -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
                    "dark" -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
                }
                AppGraph.catalogRepository.saveHistory(film, episodes[1], 790, 1000)
            }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var main: MainActivity
                scenario.onActivity {
                    main = it
                    it.selectDestination(MainActivity.Destination.DOWNLOADS)
                }
                fun filmRow() = main.findViewById<RecyclerView>(R.id.films).findViewHolderForAdapterPosition(0)?.itemView
                awaitUi("film card") { filmRow()?.findViewById<TextView>(R.id.title)?.text == film.title }
                capture("download-library-toolbar.png")
                withContext(Dispatchers.Main) { filmRow()!!.performClick() }
                fun list() = collection()?.findViewById<RecyclerView>(R.id.episodes)
                fun row(position: Int) = list()?.findViewHolderForAdapterPosition(position)?.itemView
                fun button(id: Int) = collection()!!.findViewById<TextView>(id)
                fun episodeTitle(view: View) = view.findViewById<TextView>(R.id.episodeTitle).text.toString()
                fun assertCollectionWidth(view: View) {
                    val window = collection()!!.window.decorView
                    val insets = requireNotNull(ViewCompat.getRootWindowInsets(window))
                        .getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                    val location = IntArray(2)
                    view.getLocationInWindow(location)
                    assertEquals(insets.left, location[0])
                    assertEquals(window.width - insets.left - insets.right, view.width)
                }
                awaitUi("collection episode list") { row(0) != null }
                withContext(Dispatchers.Main) {
                    assertEquals(film.title, button(R.id.collectionTitle).text)
                    assertEquals(1, button(R.id.collectionTitle).lineCount)
                    assertCollectionWidth(button(R.id.collectionTitle).parent as View)
                    val episodeList = list()!!
                    val pageInset = episodeList.resources.getDimensionPixelSize(R.dimen.dp_16)
                    assertCollectionWidth(episodeList)
                    assertEquals(pageInset, episodeList.paddingStart)
                    assertEquals(pageInset, episodeList.paddingEnd)
                    assertEquals(completedIds.size, list()!!.adapter!!.itemCount)
                    assertEquals("第 2 集 · 转学生与失踪的社团申请书 / 放学后在空教室找到的东西", episodeTitle(row(0)!!))
                    assertEquals("第 4 集", episodeTitle(row(1)!!))
                    assertEquals("第 4.5 集 · 总集篇", episodeTitle(row(2)!!))
                    assertTrue(row(0)!!.findViewById<TextView>(R.id.episodeMeta).text.startsWith("已观看 79%"))
                    assertEquals(LinearLayoutManager::class.java, list()!!.layoutManager!!::class.java)
                }
                capture("download-collection-list.png")
                capture("download-collection-title-next-frame.png")
                withContext(Dispatchers.Main) {
                    button(R.id.editButton).performClick()
                    assertEquals(film.title, button(R.id.collectionTitle).text)
                    assertFalse(button(R.id.removeSelected).isEnabled)
                    button(R.id.selectAll).performClick()
                    assertEquals(main.getString(R.string.download_library_delete_count, completedIds.size), button(R.id.removeSelected).text)
                    button(R.id.selectAll).performClick()
                    assertFalse(button(R.id.removeSelected).isEnabled)
                    collection()!!.onBackPressedDispatcher.onBackPressed()
                    assertEquals(main.getString(R.string.download_edit), button(R.id.editButton).text)
                }
                lateinit var layout: LinearLayoutManager
                withContext(Dispatchers.Main) {
                    layout = list()!!.layoutManager as LinearLayoutManager
                    layout.scrollToPositionWithOffset(2, 0)
                }
                awaitUi("scrolled collection") { row(2) != null && row(3) != null }
                withContext(Dispatchers.Main) {
                    val anchor = layout.findFirstVisibleItemPosition()
                    val offset = layout.findViewByPosition(anchor)!!.top
                    assertTrue(row(3)!!.performLongClick())
                    assertEquals(main.getString(R.string.download_library_delete_count, 1), button(R.id.removeSelected).text)
                    row(2)!!.performClick()
                    assertEquals(main.getString(R.string.download_library_delete_count, 2), button(R.id.removeSelected).text)
                    assertEquals(anchor, layout.findFirstVisibleItemPosition())
                    assertEquals(offset, layout.findViewByPosition(anchor)!!.top)
                }
                capture("download-collection-edit.png")
                withContext(Dispatchers.Main) {
                    assertCollectionWidth(collection()!!.findViewById(R.id.editActions))
                    button(R.id.removeSelected).performClick()
                }
                clickDialogChoice("取消") { capture("download-collection-confirm.png") }
                withContext(Dispatchers.Main) {
                    assertEquals(main.getString(R.string.download_library_delete_count, 2), button(R.id.removeSelected).text)
                    assertTrue(completedIds.all { repo.get(it)?.download?.state == Download.STATE_COMPLETED })
                    button(R.id.removeSelected).performClick()
                }
                clickDialogChoice("删除")
                awaitUi("selected episodes removed") {
                    list()?.adapter?.itemCount == completedIds.size - 2 && repo.get(completedIds[2]) == null && repo.get(completedIds[3]) == null
                }

                val first = completedIds[0]
                val second = completedIds[1]
                val resumeRemoval = CompletableDeferred<Unit>()
                val removal = withContext(Dispatchers.Main) {
                    val controlledRepository = OfflineDownloadRepository(instrumentation.targetContext, AppGraph.catalogRepository) { id ->
                        if (id == first) {
                            resumeRemoval.await()
                            withTimeout(20) { awaitCancellation() }
                        }
                    }
                    controlledRepository.awaitLoaded()
                    controlledRepository.removeCompleted(listOf(first, second)).also {
                        collection()!!.findViewById<View>(R.id.backButton).performClick()
                    }
                }
                try {
                    awaitUi("library excludes pending episodes") {
                        val library = main.findViewById<RecyclerView>(R.id.films).adapter as DownloadFilmAdapter
                        val current = library.currentList.firstOrNull { it.film.detail.mediaKey == film.mediaKey } ?: return@awaitUi false
                        main in ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED) &&
                            current.film.completed.none { it.id == first || it.id == second } && filmRow() != null
                    }
                    withContext(Dispatchers.Main) { filmRow()!!.performClick() }
                    awaitUi("reopened collection keeps later episode disabled") {
                        row(1)?.isEnabled == false && row(1)?.findViewById<TextView>(R.id.episodeMeta)?.text ==
                            main.getString(R.string.download_removing)
                    }
                    withContext(Dispatchers.Main) {
                        assertTrue(repo.pendingCompletedRemovals.value.containsAll(listOf(first, second)))
                        assertFalse(row(0)!!.isEnabled)
                        assertTrue(repo.get(second)?.download?.state == Download.STATE_COMPLETED)
                        assertTrue(RepositoryOfflinePlaybackCatalog(repo).get(second) == null)
                        button(R.id.editButton).performClick()
                        button(R.id.selectAll).performClick()
                        assertEquals(main.getString(R.string.download_library_delete_count, completedIds.size - 4),
                            button(R.id.removeSelected).text)
                        button(R.id.editButton).performClick()
                    }
                    capture("download-collection-pending.png")
                } finally {
                    resumeRemoval.complete(Unit)
                    assertFalse(withTimeout(10_000) { removal.await() })
                }
                awaitUi("timeout clears pending and the next episode still deletes") {
                    repo.pendingCompletedRemovals.value.isEmpty() && repo.playableDownload(first) != null &&
                        repo.get(second) == null && list()?.adapter?.itemCount == completedIds.size - 3 &&
                        row(0)?.isEnabled == true
                }
                withContext(Dispatchers.Main) {
                    button(R.id.editButton).performClick()
                    button(R.id.selectAll).performClick()
                    button(R.id.removeSelected).performClick()
                }
                clickDialogChoice("删除")
                awaitUi("empty collection") {
                    collection()?.findViewById<TextView>(R.id.emptyEpisodes)?.isShown == true &&
                        completedIds.all { repo.get(it) == null }
                }
                capture("download-collection-empty.png")
                withContext(Dispatchers.Main) {
                    assertEquals(film.title, button(R.id.collectionTitle).text)
                    assertTrue(repo.get(pausedId) != null)
                    collection()!!.findViewById<View>(R.id.backButton).performClick()
                }
                awaitUi("back to downloads") {
                    val films = main.findViewById<RecyclerView>(R.id.films).adapter as? DownloadFilmAdapter
                    main in ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED) &&
                        films?.currentList?.none { it.film.detail.mediaKey == film.mediaKey } == true &&
                        main.findViewById<View>(R.id.queueEntry).isShown
                }
                withContext(Dispatchers.Main) { main.findViewById<View>(R.id.queueEntry).performClick() }
                fun queue() = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<DownloadsActivity>().singleOrNull()
                awaitUi("download task actions") { queue()?.findViewById<View>(R.id.editButton)?.isEnabled == true }
                capture("download-queue-toolbar.png")
                withContext(Dispatchers.Main) { queue()!!.findViewById<View>(R.id.editButton).performClick() }
                capture("download-queue-edit.png")
                withContext(Dispatchers.Main) {
                    val action = queue()!!.findViewById<TextView>(R.id.editButton)
                    assertEquals(main.getString(R.string.download_done), action.text)
                    action.performClick()
                    assertEquals(main.getString(R.string.download_edit), action.text)
                    queue()!!.finish()
                }
            }
        } finally {
            (completedIds + pausedId).forEach(index::removeDownload)
            snapshots.removeFilm(film.mediaKey)
            repo.awaitLoaded()
            withContext(Dispatchers.Main) {
                AppGraph.catalogRepository.removeHistory(setOf(film.mediaKey))
                AppCompatDelegate.setDefaultNightMode(previousNightMode)
            }
            StartupSession.mode = previous
        }
    }

    @Test fun downloadSettingsReflectQueueChangesAfterReturning() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val previousMode = StartupSession.mode
        StartupSession.mode = AppMode.ONLINE
        try {
            ActivityScenario.launch(MainActivity::class.java).use { mine ->
                mine.onActivity { it.selectDestination(MainActivity.Destination.MINE) }
                instrumentation.waitForIdleSync()
                val repo = AppGraph.downloadRepository
                val previousCount = repo.parallelDownloads
                val previousMobile = repo.mobileDataAllowed
                fun capture(name: String) {
                    instrumentation.waitForIdleSync()
                    val image = instrumentation.uiAutomation.takeScreenshot()
                    try {
                        File(instrumentation.targetContext.cacheDir, name).outputStream().use {
                            image.compress(Bitmap.CompressFormat.PNG, 100, it)
                        }
                    } finally { image.recycle() }
                }
                try {
                    mine.onActivity {
                        val mobile = it.findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.mobileDownloadSwitch)
                        val page = generateSequence(mobile.parent) { it.parent }.filterIsInstance<android.widget.ScrollView>().first()
                        page.scrollTo(0, page.getChildAt(0).height)
                        mobile.performClick()
                        assertTrue(repo.mobileDataAllowed != previousMobile)
                    }
                    instrumentation.uiAutomation.waitForIdle(200, 3000)
                    capture("download-settings.png")
                    mine.onActivity { it.findViewById<View>(R.id.downloadCountRow).performClick() }
                    clickDialogChoice("1 个") { capture("download-count-dialog.png") }
                    mine.onActivity {
                        assertTrue(repo.parallelDownloads == 1)
                        assertTrue(it.findViewById<TextView>(R.id.downloadCountValue).text == "1 个")
                    }
                    ActivityScenario.launch(DownloadsActivity::class.java).use { queue ->
                        queue.onActivity {
                            val button = it.findViewById<TextView>(R.id.parallelButton)
                            assertTrue(button.text == it.getString(R.string.download_parallel, 1))
                            button.performClick()
                        }
                        clickDialogChoice("3 个")
                    }
                    ActivityScenario.launch(MainActivity::class.java).use { reopened ->
                        reopened.onActivity { it.selectDestination(MainActivity.Destination.MINE) }
                        instrumentation.waitForIdleSync()
                        reopened.onActivity {
                            assertTrue(it.findViewById<TextView>(R.id.downloadCountValue).text == "3 个")
                            assertTrue(it.findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.mobileDownloadSwitch).isChecked != previousMobile)
                        }
                    }
                } finally {
                    instrumentation.runOnMainSync {
                        repo.setParallelDownloads(previousCount)
                        repo.setMobileDataAllowed(previousMobile)
                    }
                }
            }
        } finally { StartupSession.mode = previousMode }
    }

    @Test fun libraryReflectsPersistedEpisodesAcrossStatesAndRecreation() = runBlocking<Unit> {
        val repo = withContext(Dispatchers.Main) { AppGraph.downloadRepository.also { it.awaitLoaded() } }
        assumeTrue("Requires an empty library", repo.tasks.value.isEmpty())
        val index = repo.manager.downloadIndex as WritableDownloadIndex
        val episodes = (1..2).map { Episode("library-$it", "第 ${it} 集", it, null) }
        val film = VideoDetail("library-fixture", "山海之间", "", 1, episodes = episodes)
        val previous = StartupSession.mode
        // Seed the same persisted index used after a process restart. No transfer or network is needed.
        suspend fun record(position: Int, completed: Boolean) {
            val ep = episodes[position]
            val request = DownloadRequest.Builder(downloadId(film.mediaKey, ep.episodeKey), Uri.parse("file:///fixture.mp4"))
                .setData(DownloadMetadata(film, ep, position, generation = "fixture").encode()).build()
            val state = if (completed) Download.STATE_COMPLETED else Download.STATE_STOPPED
            val bytes = 128_000_000L
            val progress = DownloadProgress().apply { bytesDownloaded = if (completed) bytes else 0L }
            index.putDownload(Download(request, state, 1L, 2L, bytes, if (completed) 0 else 1, Download.FAILURE_REASON_NONE, progress))
            repo.awaitLoaded()
        }
        try {
            StartupSession.mode = AppMode.ONLINE
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                suspend fun awaitScene(queue: Boolean, completed: Int) {
                    val deadline = SystemClock.elapsedRealtime() + 5_000
                    var matches = false
                    while (!matches && SystemClock.elapsedRealtime() < deadline) {
                        scenario.onActivity { activity ->
                            val list = activity.findViewById<RecyclerView>(R.id.films)
                            matches = list.adapter?.itemCount == (if (completed > 0) 1 else 0) &&
                                activity.findViewById<View>(R.id.queueEntry).isShown == queue &&
                                activity.findViewById<View>(R.id.emptyState).isShown == (completed == 0) &&
                                activity.findViewById<View>(R.id.browseHome).isShown == (!queue && completed == 0) &&
                                (completed == 0 || list.getChildAt(0)?.findViewById<TextView>(R.id.summary)
                                    ?.text?.contains("已下载 ${completed} 集") == true)
                        }
                        if (!matches) delay(50)
                    }
                    assertTrue("Expected queue=$queue, completed=$completed", matches)
                }
                scenario.onActivity { it.selectDestination(MainActivity.Destination.DOWNLOADS) }
                awaitScene(false, 0)
                record(0, false)
                record(1, false)
                awaitScene(true, 0)
                record(0, true)
                awaitScene(true, 1)
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                instrumentation.waitForIdleSync()
                val image = instrumentation.uiAutomation.takeScreenshot()
                try {
                    File(instrumentation.targetContext.cacheDir, "downloads-mixed.png").outputStream().use {
                        image.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                } finally { image.recycle() }
                scenario.onActivity {
                    val row = it.findViewById<RecyclerView>(R.id.films).getChildAt(0)
                    assertTrue(row.performLongClick())
                    assertTrue(!it.findViewById<View>(R.id.queueEntry).isShown)
                    assertTrue(it.findViewById<TextView>(R.id.removeSelected).text == it.getString(R.string.download_remove_count, 1))
                }
                scenario.recreate()
                awaitScene(false, 1)
                val editImage = instrumentation.uiAutomation.takeScreenshot()
                try {
                    File(instrumentation.targetContext.cacheDir, "downloads-library-edit.png").outputStream().use {
                        editImage.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                } finally { editImage.recycle() }
                scenario.onActivity {
                    it.findViewById<View>(R.id.selectAll).performClick()
                    assertTrue(!it.findViewById<View>(R.id.removeSelected).isEnabled)
                    it.findViewById<View>(R.id.selectAll).performClick()
                    it.findViewById<View>(R.id.removeSelected).performClick()
                }
                clickDialogChoice("取消")
                scenario.onActivity { it.findViewById<View>(R.id.removeSelected).performClick() }
                clickDialogChoice("删除")
                awaitScene(true, 0)
                assertTrue(repo.get(downloadId(film.mediaKey, episodes[1].episodeKey)) != null)
                record(0, true)
                record(1, true)
                awaitScene(false, 2)
                scenario.recreate()
                awaitScene(false, 2)
            }
        } finally {
            episodes.forEach { index.removeDownload(downloadId(film.mediaKey, it.episodeKey)) }
            repo.awaitLoaded()
            StartupSession.mode = previous
        }
    }
}
