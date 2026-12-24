@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.aiyifan.app.feature.download

import android.graphics.Bitmap
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.drawToBitmap
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aiyifan.app.R
import com.aiyifan.app.core.data.CatalogRepository
import com.aiyifan.app.core.data.FakeCatalogRepository
import com.aiyifan.app.core.download.OfflineDownloadRepository
import com.aiyifan.app.core.download.DownloadQueueAction
import com.aiyifan.app.core.download.STOP_REASON_QUEUE
import com.aiyifan.app.core.download.STOP_REASON_WIFI
import com.aiyifan.app.core.download.downloadId
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.startup.AppMode
import com.aiyifan.app.core.startup.StartupSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class DownloadOrderDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test fun batchAndRetryUseOriginalOrder() = runBlocking(Dispatchers.Main) {
        val episodes = (20 downTo 1).map { Episode("$it", "第 $it 集", it, null) }
        val detail = VideoDetail("queue-order", "星夜来信", "", 1, episodes = episodes)
        val ids = (1..20).map { downloadId(detail.mediaKey, "$it") }
        val gates = ids.associateWith { CompletableDeferred<Unit>() }.toMutableMap()
        val repository = OfflineDownloadRepository(context, object : CatalogRepository by FakeCatalogRepository() {
            override suspend fun resolveDownload(detail: VideoDetail, episode: Episode): Episode {
                gates.getValue(downloadId(detail.mediaKey, episode.episodeKey)).await()
                throw IOException("Fixture failure")
            }
        })
        repository.awaitLoaded()
        assumeTrue(repository.tasks.value.isEmpty())
        val manager = repository.manager
        val starts = mutableListOf<String>()
        val listener = object : DownloadManager.Listener {
            override fun onDownloadChanged(downloadManager: DownloadManager, download: Download, finalException: Exception?) {
                if (download.state == Download.STATE_DOWNLOADING) starts.add(download.request.id)
            }
        }
        val previousNetwork = repository.mobileDataAllowed
        val previousLimit = repository.parallelDownloads
        val previousRetry = manager.minRetryCount
        val previousRequirements = manager.requirements
        val previousTheme = AppCompatDelegate.getDefaultNightMode()
        val previousMode = StartupSession.mode
        manager.addListener(listener)
        try {
            StartupSession.mode = AppMode.ONLINE
            repository.setMobileDataAllowed(true)
            manager.requirements = Requirements(0)
            repository.setParallelDownloads(2)
            manager.minRetryCount = 0
            val keys = DownloadBatch.orderedKeys(episodes, episodes.map { it.episodeKey }.toSet())
            DownloadBatch.prepare(keys, { false }, { key ->
                repository.enqueue(detail, episodes.first { it.episodeKey == key })
            }, { assertEquals(PreparationStatus.ADDED, it.status) })
            assertEquals(ids, repository.tasks.value.orderedQueue().map { it.id })
            await { starts.size >= 2 }
            assertEquals(ids.take(2), starts)
            repository.pause(ids.last())
            await { repository.get(ids.last())?.download?.stopReason == OfflineDownloadRepository.STOP_REASON_USER }
            repository.resume(ids.last())
            await { repository.get(ids.last())?.download?.stopReason == STOP_REASON_QUEUE }
            gates.getValue(ids[0]).complete(Unit)
            await { starts.size >= 3 && repository.get(ids[0])?.download?.state == Download.STATE_FAILED }
            assertEquals(ids.take(3), starts)
            assertEquals(ids, repository.tasks.value.orderedQueue().map { it.id })
            gates[ids[0]] = CompletableDeferred()
            capture("failed", AppCompatDelegate.MODE_NIGHT_NO)
            capture("failed", AppCompatDelegate.MODE_NIGHT_YES)
            repository.retry(ids[0])
            assertEquals(STOP_REASON_QUEUE, repository.get(ids[0])?.download?.stopReason)
            assertEquals(ids, repository.tasks.value.orderedQueue().map { it.id })
            capture("retry", AppCompatDelegate.MODE_NIGHT_YES)
            capture("retry", AppCompatDelegate.MODE_NIGHT_NO)
            gates.getValue(ids[1]).complete(Unit)
            await { starts.size >= 4 }
            assertEquals(ids[0], starts[3])
            for (limit in listOf(3, 4, 1)) {
                repository.setParallelDownloads(limit)
                await { manager.currentDownloads.count { it.state == Download.STATE_DOWNLOADING } == limit }
            }
            ids.forEach { gates.getValue(it).complete(Unit) }
            await { ids.all { repository.get(it)?.download?.state == Download.STATE_FAILED } }
            assertEquals(ids, starts.distinct())
            assertEquals(ids, repository.tasks.value.orderedQueue().map { it.id })
            repository.remove(ids.first())
            repository.enqueue(detail, episodes.last())
            assertEquals(ids.drop(1) + ids.first(), repository.tasks.value.orderedQueue().map { it.id })
            await { repository.get(ids.first())?.download?.state == Download.STATE_FAILED }

            val waiting = ids.drop(1).take(3)
            waiting.forEach { gates[it] = CompletableDeferred() }
            repository.setParallelDownloads(2)
            val offline = context.getSystemService(android.net.ConnectivityManager::class.java).activeNetwork == null
            if (offline) repository.setMobileDataAllowed(false)
            starts.clear()
            waiting.reversed().forEach { repository.retry(it) }
            if (offline) {
                await { waiting.all { repository.get(it)?.download?.stopReason == STOP_REASON_WIFI } }
                repository.setMobileDataAllowed(true)
                await { starts.size >= 2 }
                assertEquals(waiting.take(2), starts)
            }
            repository.applyQueueAction(DownloadQueueAction.PAUSE, waiting.toSet())
            await { waiting.all { repository.get(it)?.download?.stopReason == OfflineDownloadRepository.STOP_REASON_USER } }
            starts.clear()
            repository.applyQueueAction(DownloadQueueAction.RESUME, waiting.reversed().toSet())
            await { starts.size >= 2 }
            assertEquals(waiting.take(2), starts)
        } finally {
            manager.removeListener(listener)
            ids.forEach { repository.remove(it) }
            manager.minRetryCount = previousRetry
            manager.requirements = previousRequirements
            repository.setParallelDownloads(previousLimit)
            repository.setMobileDataAllowed(previousNetwork)
            AppCompatDelegate.setDefaultNightMode(previousTheme)
            StartupSession.mode = previousMode
        }
    }

    private suspend fun await(condition: () -> Boolean) = withTimeout(30_000) {
        while (!condition()) delay(60)
    }

    private suspend fun capture(state: String, theme: Int) {
        if (InstrumentationRegistry.getArguments().getString("queueScreenshots") != "true") return
        AppCompatDelegate.setDefaultNightMode(theme)
        withContext(Dispatchers.IO) {
            ActivityScenario.launch(DownloadsActivity::class.java).use { scenario ->
                await {
                    var ready = false
                    scenario.onActivity {
                        val list = it.findViewById<RecyclerView>(R.id.recycler)
                        val first = list.findViewHolderForAdapterPosition(0)?.itemView ?: return@onActivity
                        val expected = if (state == "failed") R.string.download_retry else R.string.download_pause
                        ready = first.isLaidOut && first.findViewById<TextView>(R.id.subtitle).text.toString() == "第 1 集" &&
                            first.findViewById<View>(R.id.actionButton).contentDescription.toString().contains(it.getString(expected))
                    }
                    ready
                }
                val mode = if (theme == AppCompatDelegate.MODE_NIGHT_YES) "dark" else "light"
                val file = File(context.filesDir, "queue-$state-$mode.png")
                lateinit var bitmap: Bitmap
                scenario.onActivity { bitmap = it.window.decorView.drawToBitmap() }
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            }
        }
    }

    /** Invoke twice with orderPhase=seed then verify, each in a fresh instrumentation process. */
    @Test fun pausedBatchesSurviveProcessRestart() = runBlocking(Dispatchers.Main) {
        val phase = InstrumentationRegistry.getArguments().getString("orderPhase")
        assumeTrue(phase == "seed" || phase == "verify")
        val gate = CompletableDeferred<Unit>()
        val repository = OfflineDownloadRepository(context, object : CatalogRepository by FakeCatalogRepository() {
            override suspend fun resolveDownload(detail: VideoDetail, episode: Episode): Episode {
                gate.await()
                return episode
            }
        })
        repository.awaitLoaded()
        val first = Episode("20", "第20集", 20, null)
        val second = Episode("1", "第1集", 1, null)
        val film = VideoDetail("queue-a", "影片一", "", 1, episodes = listOf(second, first))
        val other = film.copy(mediaKey = "queue-b")
        val ids = listOf(downloadId("queue-a", "20"), downloadId("queue-b", "1"), downloadId("queue-a", "1"))
        if (phase == "seed") {
            assumeTrue(repository.tasks.value.isEmpty())
            repository.enqueue(film, first)
            repository.enqueue(other, second)
            repository.enqueue(film, first)
            repository.enqueue(film, second)
            repository.applyQueueAction(DownloadQueueAction.PAUSE, ids.toSet())
            await { ids.all { repository.get(it)?.download?.stopReason == OfflineDownloadRepository.STOP_REASON_USER } }
            assertEquals(ids, repository.tasks.value.orderedQueue().map { it.id })
        } else {
            try {
                assertEquals(ids, repository.tasks.value.orderedQueue().map { it.id })
                assertEquals(ids, repository.tasks.value.orderedQueue().filter {
                    it.download.stopReason == OfflineDownloadRepository.STOP_REASON_USER
                }.map { it.id })
            } finally {
                ids.forEach { repository.remove(it) }
            }
        }
    }
}
