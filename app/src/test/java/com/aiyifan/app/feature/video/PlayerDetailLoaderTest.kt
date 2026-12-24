package com.aiyifan.app.feature.video

import com.aiyifan.app.core.data.CatalogRepository
import com.aiyifan.app.core.data.FakeCatalogRepository
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.model.WatchHistory
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class PlayerDetailLoaderTest {
    private val episodes = (1..2).map { Episode("ep$it", "$it", it, null) }
    private val detail = VideoDetail("series", "Title", "", 2, episodes = episodes)
    private val entry = OfflinePlaybackEntry("task", detail.copy(episodes = episodes.take(1)), episodes[0], 0)
    private val offline = object : OfflinePlaybackCatalog {
        override fun get(id: String) = entry.takeIf { it.id == id }
        override fun completed(mediaKey: String) = listOf(entry).filter { it.detail.mediaKey == mediaKey }
        override fun snapshot(mediaKey: String) = detail
    }

    @Test fun concurrentLoadingRestoresExplicitEpisodeProgress() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val finished = CompletableDeferred<Unit>()
        val catalog = object : CatalogRepository by FakeCatalogRepository() {
            override suspend fun getVideoDetail(mediaKey: String): VideoDetail {
                started.complete(Unit)
                finished.await()
                return detail
            }

            override suspend fun getEpisodeHistory(mediaKey: String, episodeKey: String) =
                WatchHistory(mediaKey, episodeKey, "Title", "", 2, 500, 2000, 1)
        }
        val loader = PlayerDetailLoader(catalog, offline) { started.await(); finished.complete(Unit) }
        val result = withTimeout(3_000L) { loader.load("series", 2, true) }
        assertEquals(PlaybackResumeTarget(episodes[1], 500L), result.target)
        assertTrue(result.explicit)
        assertFalse(result.cached)
        assertFalse(result.localFallback)
        assertEquals(2000L, result.durationMs)
        assertEquals("ep1", loader.offlineHistory("series", "task")?.episodeKey)
    }

    @Test fun failureUsesSnapshotOnlyIfCompletedTasksExist() = runBlocking {
        val catalog = object : CatalogRepository by FakeCatalogRepository() {
            override suspend fun getVideoDetail(mediaKey: String): VideoDetail = throw IOException("offline")
        }
        val loader = PlayerDetailLoader(catalog, offline) {}
        val result = loader.load("series", null, true)
        assertTrue(result.localFallback)
        assertTrue(result.cached)
        assertSame(detail, result.detail)
        assertEquals(episodes.first(), result.target?.episode)
        try {
            loader.load("missing", null, true)
            fail("No local episodes")
        } catch (expected: IOException) {
            assertEquals("offline", expected.message)
        }
    }

    @Test(expected = CancellationException::class)
    fun cancelledHistoryDoesNotStartFallbackPlayback() = runBlocking<Unit> {
        val catalog = object : CatalogRepository by FakeCatalogRepository() {
            override suspend fun getVideoDetail(mediaKey: String) = detail
            override suspend fun latestHistory(mediaKeys: Set<String>): Map<String, WatchHistory> =
                throw CancellationException()
        }
        PlayerDetailLoader(catalog, offline) {}.load("series", null, true)
    }
}
