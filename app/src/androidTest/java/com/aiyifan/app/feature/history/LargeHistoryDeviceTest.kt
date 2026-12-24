package com.aiyifan.app.feature.history

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.SystemClock
import android.os.Trace
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.data.HistoryKind
import com.aiyifan.app.core.data.SqliteWatchHistoryStore
import com.aiyifan.app.core.data.WatchHistoryCodec
import com.aiyifan.app.core.data.remote.RemoteCatalogRepository
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.model.WatchHistory
import com.aiyifan.app.core.startup.AppMode
import com.aiyifan.app.core.startup.StartupSession
import com.aiyifan.app.feature.collection.CollectionActivity
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import com.aiyifan.app.feature.video.VideoPlayerActivity
import java.util.UUID
import java.util.concurrent.Executors

class LargeHistoryDeviceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun animeAndLocalHistoryUseTheSameFilterBeforeLimiting() {
        val name = "qa-history-" + UUID.randomUUID()
        try {
            SqliteWatchHistoryStore(context, name).use { store ->
                val keys = listOf("bangumi:1", "anime-source:site:42", "film", "anime-source:invalid")
                keys.forEachIndexed { i, key ->
                    store.save(WatchHistory(key, "ep", "Title", "", 1, 20, 100, i.toLong()))
                }
                assertEquals(2, store.historyCount(HistoryKind.NON_ANIME))
                assertEquals(keys[1], store.recentHistory(1, HistoryKind.ANIME).single().mediaKey)
                assertEquals(keys.takeLast(2).reversed(), store.recentHistory(5, HistoryKind.NON_ANIME).map { it.mediaKey })
            }
        } finally {
            context.deleteDatabase("$name.db")
        }
    }

    @Test fun migrationAndOrderedWritesSurviveReopen() {
        val name = "qa-history-" + UUID.randomUUID()
        val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        val file = context.getDatabasePath("$name.db")
        val records = (0 until 10_000).map { index ->
            WatchHistory("m${index / 10}", "e${index % 10}", "Title", "", 1, 200, 1000, index.toLong())
        }
        val stale = records.last().copy(updatedAt = 1)
        val payload = WatchHistoryCodec.encode(records + stale).dropLast(1) + ",{}]"
        assertTrue(prefs.edit().putString("watch_history", payload).commit())
        val keys = (0 until 1000).mapTo(mutableSetOf()) { "m$it" }
        val film = VideoDetail("m999", "Title", "", 1)
        val episode = Episode("e9", "9", 9, null)
        try {
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { worker ->
                SqliteWatchHistoryStore(context, name).use { store ->
                    val repository = RemoteCatalogRepository(historyStore = store, historyDispatcher = worker)
                    runBlocking {
                        assertEquals(1000, repository.latestHistory(keys).size)
                        assertEquals(1000, repository.historyCount())
                        val hidden = (990..999).associate { "m$it" to 10_000L }
                        assertEquals((989 downTo 985).map { "m$it" },
                            repository.recentHistory(5, hiddenAt = hidden).map { it.mediaKey })
                        assertEquals("m999", repository.recentHistory(1, hiddenAt = mapOf("m999" to 9998L)).single().mediaKey)
                        assertTrue(repository.recentHistory(0).isEmpty())
                        assertEquals(records.last(), repository.getEpisodeHistory("m999", "e9"))
                        assertFalse(prefs.contains("watch_history"))
                        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                            db.execSQL("CREATE TABLE changes(mediaKey TEXT, episodeKey TEXT)")
                            db.execSQL("CREATE TRIGGER watch_save AFTER INSERT ON history BEGIN " +
                                "INSERT INTO changes VALUES(NEW.mediaKey, NEW.episodeKey); END")
                            instrumentation.runOnMainSync { repository.saveHistory(film, episode, 780, 1000) }
                            assertEquals(780L, repository.latestHistory(setOf("m999"))["m999"]?.progressMs)
                            db.rawQuery("SELECT * FROM changes", null).use {
                                assertEquals(1, it.count)
                                assertTrue(it.moveToFirst())
                                assertEquals("m999", it.getString(0))
                                assertEquals("e9", it.getString(1))
                            }
                        }
                        repository.saveHistory(film, episode, 800, 1000)
                        repository.removeHistory(setOf("m999"))
                        assertTrue(repository.episodeHistories("m999").isEmpty())
                    }
                }
            }
            // Simulate process death after the migration commit but before preferences cleanup.
            assertTrue(prefs.edit().putString("watch_history", payload).commit())
            SqliteWatchHistoryStore(context, name).use { reopened ->
                assertEquals(999, reopened.getHistory().size)
                assertNull(reopened.getEpisodeHistory("m999", "e9"))
                assertFalse(prefs.contains("watch_history"))
                reopened.clear()
            }
            SqliteWatchHistoryStore(context, name).use { assertTrue(it.getHistory().isEmpty()) }
        } finally {
            context.deleteDatabase("$name.db")
            context.deleteSharedPreferences(name)
        }
    }

    private suspend fun verifyPeriodicPlaybackSave(film: VideoDetail) {
        val clip = File.createTempFile("history-qa", ".mp4", context.cacheDir)
        try {
            instrumentation.context.assets.open("playback-test.mp4").use { input ->
                clip.outputStream().use(input::copyTo)
            }
            val episode = Episode("e0", "Episode 0", 0, clip.toURI().toString())
            instrumentation.runOnMainSync {
                AppGraph.videoPlaybackController.apply {
                    openVideo(film.mediaKey)
                    prepare(film.copy(episodes = listOf(episode)), episode)
                }
            }
            ActivityScenario.launch<VideoPlayerActivity>(VideoPlayerActivity.intent(context, film.mediaKey)).use { scenario ->
                var playing = false
                val deadline = SystemClock.elapsedRealtime() + 8000
                while (!playing && SystemClock.elapsedRealtime() < deadline) {
                    scenario.onActivity { playing = AppGraph.videoPlaybackController.isPlaying }
                    SystemClock.sleep(50)
                }
                assertTrue(playing)
                Trace.beginSection("qa-history-playing")
                try {
                    SystemClock.sleep(5600)
                } finally {
                    Trace.endSection()
                }
                val saved = AppGraph.catalogRepository.getEpisodeHistory(film.mediaKey, episode.episodeKey)
                assertTrue("Expected periodic progress before pausing", (saved?.progressMs ?: 0L) >= 4000)
                scenario.onActivity { AppGraph.videoPlaybackController.pause() }
                val paused = AppGraph.catalogRepository.latestHistory(setOf(film.mediaKey))[film.mediaKey]
                assertEquals(episode.episodeKey, paused?.episodeKey)
                assertTrue(paused!!.progressMs >= saved!!.progressMs)
            }
        } finally {
            instrumentation.runOnMainSync { AppGraph.videoPlaybackController.release() }
            clip.delete()
        }
    }

    @Test fun scrollFavoriteCardsWithTenThousandEpisodeRecords() = runBlocking<Unit> {
        val repo = AppGraph.catalogRepository
        val prefix = UUID.randomUUID().toString()
        val films = (0 until 100).map { VideoDetail("$prefix-$it", "QA $it", "", 1) }
        val keys = films.mapTo(mutableSetOf()) { it.mediaKey }
        val oldMode = StartupSession.mode
        try {
            StartupSession.mode = AppMode.ONLINE
            for (film in films) {
                repeat(100) { episode ->
                    repo.saveHistory(film, Episode("e$episode", "Episode $episode", episode, null), 500, 1000)
                }
                repo.toggleFavorite(film)
            }
            val latest = repo.latestHistory(keys)
            assertEquals(100, latest.size)
            verifyPeriodicPlaybackSave(films.first())
            ActivityScenario.launch(CollectionActivity::class.java).use { scenario ->
                fun visibleHistory(): Boolean {
                    var visible = false
                    scenario.onActivity { activity ->
                        val list = activity.findViewById<RecyclerView>(R.id.recycler)
                        visible = (0 until list.childCount).any { index ->
                            list.getChildAt(index).findViewById<TextView>(R.id.meta).text.contains("Episode")
                        }
                    }
                    return visible
                }
                val deadline = SystemClock.elapsedRealtime() + 8000
                while (!visibleHistory() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(40)
                assertTrue(visibleHistory())
                Trace.beginSection("qa-history-scroll")
                try {
                    for (position in (0 until 100 step 4) + (96 downTo 0 step 4)) {
                        scenario.onActivity { it.findViewById<RecyclerView>(R.id.recycler).scrollToPosition(position) }
                        instrumentation.waitForIdleSync()
                    }
                    assertTrue(visibleHistory())
                } finally {
                    Trace.endSection()
                }
            }
        } finally {
            keys.forEach(repo::removeFavorite)
            repo.removeHistory(keys)
            repo.latestHistory(keys)
            StartupSession.mode = oldMode
        }
    }
}
