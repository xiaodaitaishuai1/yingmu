package com.aiyifan.app.feature.video

import com.aiyifan.app.core.data.FakeCatalogRepository
import com.aiyifan.app.core.data.anime.AnimeHttpException
import com.aiyifan.app.core.data.anime.AnimeLineKey
import com.aiyifan.app.core.data.anime.AnimePlaybackLine
import com.aiyifan.app.core.data.anime.AnimePlaybackSite
import com.aiyifan.app.core.data.anime.AnimePlaybackSources
import com.aiyifan.app.core.data.anime.AnimeStream
import com.aiyifan.app.core.data.anime.AnimeSourceUnavailable
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import com.aiyifan.app.core.data.CatalogRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoPlaybackControllerTest {

    @Test
    fun `retrying an unavailable ordinary stream forces a fresh url`() = runBlocking {
        val episode = sampleEpisode(key = "first")
        val detail = sampleDetail(listOf(episode))
        val refreshes = mutableListOf<Boolean>()
        val repository = object : CatalogRepository by FakeCatalogRepository() {
            override suspend fun resolvePlayback(detail: VideoDetail, episode: Episode, forceRefresh: Boolean): Episode {
                refreshes += forceRefresh
                return if (forceRefresh) episode.copy(mediaUrl = "https://example.com/fresh.m3u8") else episode
            }
        }
        val engine = FakePlaybackEngine()
        val controller = VideoPlaybackController(engine, repository, FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        controller.openVideo(detail.mediaKey)
        assertTrue(controller.loadEpisode(detail, episode) is EpisodeSwitchResult.Switched)
        engine.hasPlaybackError = true
        engine.playbackHttpStatus = 403

        val retry = controller.loadEpisode(detail, episode) as EpisodeSwitchResult.Switched

        assertEquals(listOf(false, true), refreshes)
        assertEquals("https://example.com/fresh.m3u8", retry.episode.mediaUrl)
    }

    @Test
    fun `transient failures retry the active resolved url without requesting another source`() = runBlocking {
        val episode = sampleEpisode(key = "first")
        val detail = sampleDetail(listOf(episode))
        val resolved = episode.copy(mediaUrl = "https://example.com/resolved.m3u8")
        var requests = 0
        val repository = object : CatalogRepository by FakeCatalogRepository() {
            override suspend fun resolvePlayback(detail: VideoDetail, episode: Episode, forceRefresh: Boolean): Episode {
                requests++
                return if (requests == 1) resolved else episode.copy(mediaUrl = null)
            }
        }
        val engine = FakePlaybackEngine()
        val controller = VideoPlaybackController(engine, repository, FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        controller.openVideo(detail.mediaKey)
        assertTrue(controller.loadEpisode(detail, episode) is EpisodeSwitchResult.Switched)

        for (status in listOf(null, 429, 503)) {
            engine.hasPlaybackError = true
            engine.playbackHttpStatus = status

            val retry = controller.loadEpisode(detail, episode) as EpisodeSwitchResult.Switched

            assertEquals(resolved.mediaUrl, retry.episode.mediaUrl)
        }
        assertEquals(1, requests)
    }

    @Test
    fun `reopening a played episode resolves its successful line without another site lookup`() = runBlocking {
        val episode = sampleEpisode(key = "bangumi:42")
        val detail = sampleDetail(listOf(episode)).copy(mediaKey = "bangumi:14")
        val engine = FakePlaybackEngine()
        val sources = TestAnimePlaybackSources()
        val controller = VideoPlaybackController(engine, FakeCatalogRepository(), FakePlaybackSession(), animeSources = sources, animeRecoveryDelayMs = 0L)
        controller.openVideo(detail.mediaKey)
        assertTrue(controller.loadEpisode(detail, episode) is EpisodeSwitchResult.Switched)
        val successful = sources.attempts.single()
        assertEquals(null, sources.playedLine(detail.mediaKey, episode.episodeKey))
        engine.dispatchFirstFrame()
        assertEquals(successful, sources.playedLine(detail.mediaKey, episode.episodeKey))
        val lookups = sources.lookups.toList()
        controller.release()
        val reopenedEngine = FakePlaybackEngine()
        val reopened = VideoPlaybackController(reopenedEngine, FakeCatalogRepository(), FakePlaybackSession(), animeSources = sources, animeRecoveryDelayMs = 0L)
        reopened.openVideo(detail.mediaKey)

        assertTrue(reopened.loadEpisode(detail, episode, 1_200) is EpisodeSwitchResult.Switched)
        assertEquals(lookups, sources.lookups)
        assertEquals(listOf(successful, successful), sources.attempts)
        assertEquals(1_200L, reopenedEngine.currentPosition)
        reopened.release()
    }

    @Test
    fun `stale played entry is tried once and the fallback is saved only after a frame`() = runBlocking {
        val episode = sampleEpisode(key = "bangumi:42")
        val detail = sampleDetail(listOf(episode)).copy(mediaKey = "bangumi:14")
        val engine = FakePlaybackEngine()
        val sources = TestAnimePlaybackSources().apply {
            savePlayedLine(detail.mediaKey, episode.episodeKey, first)
            failedLines += first
        }
        val controller = VideoPlaybackController(
            engine, FakeCatalogRepository(), FakePlaybackSession(), animeSources = sources, animeRecoveryDelayMs = 0,
        )
        controller.openVideo(detail.mediaKey)
        assertTrue(controller.loadEpisode(detail, episode) is EpisodeSwitchResult.Switched)
        assertEquals(listOf(sources.first, sources.backup), sources.attempts)
        assertEquals(null, sources.playedLine(detail.mediaKey, episode.episodeKey))
        engine.dispatchFirstFrame()
        assertEquals(sources.backup, sources.playedLine(detail.mediaKey, episode.episodeKey))
        controller.release()
    }

    @Test
    fun `first episode and next episode expose matching resolving and buffering stages`() = runBlocking {
        val episodes = listOf(sampleEpisode(key = "bangumi:42"), sampleEpisode(key = "bangumi:43"))
        val detail = sampleDetail(episodes).copy(mediaKey = "bangumi:14")
        val engine = FakePlaybackEngine()
        val sources = TestAnimePlaybackSources()
        val controller = VideoPlaybackController(engine, FakeCatalogRepository(), FakePlaybackSession(), animeSources = sources, animeRecoveryDelayMs = 0L)
        controller.openVideo(detail.mediaKey)
        val stages = mutableListOf<AnimePlaybackStage?>()
        controller.addStateListener { stages += controller.animePlaybackStage }
        val expected = listOf(AnimePlaybackStage.Matching, AnimePlaybackStage.Resolving, AnimePlaybackStage.Buffering, null)
        for (episode in episodes) {
            stages.clear()
            assertTrue(controller.loadEpisode(detail, episode) is EpisodeSwitchResult.Switched)
            assertEquals(expected, stages)
        }
        controller.release()
    }

    @Test
    fun `manual switch cancels matching and uses the explicitly selected line instead of the saved line`() = runBlocking {
        val episode = sampleEpisode(key = "bangumi:42")
        val detail = sampleDetail(listOf(episode)).copy(mediaKey = "bangumi:14")
        val sources = TestAnimePlaybackSources().apply { onLookup = { awaitCancellation() } }
        val controller = VideoPlaybackController(FakePlaybackEngine(), FakeCatalogRepository(), FakePlaybackSession(), animeSources = sources, animeRecoveryDelayMs = 0L)
        controller.openVideo(detail.mediaKey)
        val auto = async(start = CoroutineStart.UNDISPATCHED) { controller.loadEpisode(detail, episode) }
        assertEquals(AnimePlaybackStage.Matching, controller.animePlaybackStage)
        auto.cancelAndJoin()
        assertEquals(null, controller.animePlaybackStage)
        sources.savePlayedLine(detail.mediaKey, episode.episodeKey, sources.first)
        assertTrue(controller.switchAnimeLine(detail, episode, sources.other) is EpisodeSwitchResult.Switched)
        assertEquals(listOf(sources.other), sources.attempts)
        assertEquals(null, controller.animePlaybackStage)
        controller.release()
    }

    @Test
    fun `manual selection preempts a stalled automatic resolution and keeps the shared lookups`() = runBlocking {
        val episode = sampleEpisode(key = "bangumi:42")
        val detail = sampleDetail(listOf(episode)).copy(mediaKey = "bangumi:14")
        val sources = TestAnimePlaybackSources().apply {
            onStream = { if (it == first) awaitCancellation() }
        }
        val controller = VideoPlaybackController(
            FakePlaybackEngine(), FakeCatalogRepository(), FakePlaybackSession(), animeSources = sources, animeRecoveryDelayMs = 0L)
        controller.openVideo(detail.mediaKey)
        try {
            val auto = async(start = CoroutineStart.UNDISPATCHED) { controller.loadEpisode(detail, episode) }
            assertTrue(controller.isLoading)
            val query = checkNotNull(controller.animeSourceQuery(detail, episode))
            val choices = query.siteResults.value?.get(sources.other.key.siteId)?.getOrThrow()
            auto.cancelAndJoin()

            assertTrue(controller.switchAnimeLine(detail, episode, checkNotNull(choices).single()) is EpisodeSwitchResult.Switched)
            assertEquals(listOf("first", "other"), sources.lookups)
            assertEquals(listOf(sources.other.key), sources.remembered)
            assertEquals(sources.other.key, controller.activeAnimeLine)
        } finally {
            controller.release()
        }
    }

    @Test
    fun `a slow first site does not block a ready top tier candidate`() = runBlocking {
        val episode = sampleEpisode(key = "bangumi:42")
        val detail = sampleDetail(listOf(episode)).copy(mediaKey = "bangumi:14")
        val sources = TestAnimePlaybackSources().apply {
            onLookup = { if (it == first.key.siteId) awaitCancellation() }
        }
        val controller = VideoPlaybackController(
            FakePlaybackEngine(), FakeCatalogRepository(), FakePlaybackSession(), animeSources = sources, animeRecoveryDelayMs = 0L)
        controller.openVideo(detail.mediaKey)
        try {
            val result = withTimeout(1_000) { controller.loadEpisode(detail, episode) }
            assertTrue(result is EpisodeSwitchResult.Switched)
            assertEquals(listOf(sources.other), sources.attempts)
        } finally {
            controller.release()
        }
    }

    @Test
    fun `rate limited anime site skips remaining lines and plays another site`() = runBlocking {
        val episode = sampleEpisode(key = "bangumi:42")
        val detail = sampleDetail(listOf(episode)).copy(mediaKey = "bangumi:14")
        val sources = TestAnimePlaybackSources().apply { rateLimitedLines += first }
        val controller = VideoPlaybackController(
            FakePlaybackEngine(), FakeCatalogRepository(), FakePlaybackSession(), animeSources = sources, animeRecoveryDelayMs = 0L)
        controller.openVideo(detail.mediaKey)

        val result = controller.loadEpisode(detail, episode, sourceId = sources.first.key.siteId)

        assertTrue(result is EpisodeSwitchResult.Switched)
        assertEquals(listOf(sources.first, sources.other), sources.attempts)
        assertEquals(sources.other.key, controller.activeAnimeLine)
        assertEquals(null, controller.animePlaybackFailure)
    }

    @Test
    fun `failed manual line falls back automatically when the requested episode is not playing`() = runBlocking {
        val episode = sampleEpisode(key = "bangumi:42")
        val detail = sampleDetail(listOf(episode)).copy(mediaKey = "bangumi:14")
        val sources = TestAnimePlaybackSources().apply { failedLines += other }
        val controller = VideoPlaybackController(
            FakePlaybackEngine(), FakeCatalogRepository(), FakePlaybackSession(), animeSources = sources, animeRecoveryDelayMs = 0L)
        controller.openVideo(detail.mediaKey)

        val result = controller.switchAnimeLine(detail, episode, sources.other)

        assertTrue(result is EpisodeSwitchResult.Switched)
        assertEquals(listOf(sources.other, sources.first), sources.attempts)
        assertEquals(sources.first.key, controller.activeAnimeLine)
    }

    @Test
    fun `manual fallback continues from the current position when both streams fail`() = runBlocking {
        val episode = sampleEpisode(key = "bangumi:42")
        val detail = sampleDetail(listOf(episode)).copy(mediaKey = "bangumi:14")
        val engine = FakePlaybackEngine()
        val sources = TestAnimePlaybackSources()
        val controller = VideoPlaybackController(
            engine, FakeCatalogRepository(), FakePlaybackSession(), animeSources = sources, animeRecoveryDelayMs = 0L)
        controller.openVideo(detail.mediaKey)
        controller.loadEpisode(detail, episode, sourceId = sources.first.key.siteId)
        sources.failedLines += sources.backup
        sources.onStream = { line ->
            if (line == sources.backup) {
                engine.currentPosition = 26_000L
                engine.hasPlaybackError = true
                engine.dispatchState()
            }
        }

        assertTrue(controller.switchAnimeLine(detail, episode, sources.backup) is EpisodeSwitchResult.Switched)
        assertEquals(listOf(sources.first, sources.backup, sources.other), sources.attempts)
        assertEquals(sources.other.key, controller.activeAnimeLine)
        assertEquals(26_000L, engine.currentPosition)
    }

    @Test
    fun `playback errors resume at the current position without revisiting failed lines`() = runBlocking {
        val episode = sampleEpisode(key = "bangumi:42")
        val detail = sampleDetail(listOf(episode)).copy(mediaKey = "bangumi:14")
        val engine = FakePlaybackEngine()
        val sources = TestAnimePlaybackSources()
        val controller = VideoPlaybackController(
            engine, FakeCatalogRepository(), FakePlaybackSession(), animeSources = sources,
            animeRecoveryDispatcher = Dispatchers.Unconfined,
            animeRecoveryDelayMs = 0L,
        )
        controller.openVideo(detail.mediaKey)
        controller.loadEpisode(detail, episode, sourceId = sources.first.key.siteId)

        engine.currentPosition = 34_000L
        engine.hasPlaybackError = true
        engine.dispatchState()
        assertEquals(sources.backup.key, controller.activeAnimeLine)
        assertEquals(34_000L, engine.currentPosition)
        assertTrue(controller.playWhenReady)

        controller.pause()
        engine.currentPosition = 52_000L
        engine.hasPlaybackError = true
        engine.dispatchState()
        assertEquals(sources.other.key, controller.activeAnimeLine)
        assertEquals(52_000L, engine.currentPosition)
        assertFalse(controller.playWhenReady)

        engine.hasPlaybackError = true
        repeat(3) { engine.dispatchState() }
        assertEquals(listOf(sources.first, sources.backup, sources.other), sources.attempts)
        assertTrue(checkNotNull(controller.animePlaybackFailure).noSource)
        assertEquals(52_000L, controller.animePlaybackFailure?.resumePositionMs)
    }

    @Test
    fun `changing videos cancels source recovery for the old episode`() = runBlocking {
        val episode = sampleEpisode(key = "bangumi:42")
        val detail = sampleDetail(listOf(episode)).copy(mediaKey = "bangumi:14")
        val engine = FakePlaybackEngine()
        val sources = TestAnimePlaybackSources()
        val cancelled = CompletableDeferred<Unit>()
        sources.onStream = { line ->
            if (line == sources.backup) {
                try {
                    awaitCancellation()
                } finally {
                    cancelled.complete(Unit)
                }
            }
        }
        val controller = VideoPlaybackController(
            engine, FakeCatalogRepository(), FakePlaybackSession(), animeSources = sources,
            animeRecoveryDispatcher = Dispatchers.Unconfined,
            animeRecoveryDelayMs = 0L,
        )
        controller.openVideo(detail.mediaKey)
        controller.loadEpisode(detail, episode, sourceId = sources.first.key.siteId)

        engine.hasPlaybackError = true
        repeat(3) { engine.dispatchState() }
        assertTrue(controller.isLoading)
        assertEquals(listOf(sources.first, sources.backup), sources.attempts)
        controller.openVideo("bangumi:15")

        assertTrue(cancelled.isCompleted)
        assertFalse(controller.isLoading)
        assertEquals(null, controller.activeAnimeLine)
        assertEquals(null, controller.animePlaybackFailure)
        assertTrue(sources.remembered.isEmpty())
    }

    @Test
    fun `playback recovery reuses the site list and candidates from startup`() = runBlocking {
        val episode = sampleEpisode(key = "bangumi:42")
        val detail = sampleDetail(listOf(episode)).copy(mediaKey = "bangumi:14")
        val engine = FakePlaybackEngine()
        val sources = TestAnimePlaybackSources()
        val controller = VideoPlaybackController(
            engine, FakeCatalogRepository(), FakePlaybackSession(), animeSources = sources,
            animeRecoveryDispatcher = Dispatchers.Unconfined,
            animeRecoveryDelayMs = 0L,
        )
        controller.openVideo(detail.mediaKey)
        controller.loadEpisode(detail, episode, sourceId = sources.first.key.siteId)

        sources.failSiteList = true
        engine.hasPlaybackError = true
        repeat(3) { engine.dispatchState() }

        assertEquals(1, sources.siteListRequests)
        assertEquals(listOf("first", "other"), sources.lookups)
        assertEquals(sources.backup.key, controller.activeAnimeLine)
        assertEquals(null, controller.animePlaybackFailure)
    }

    @Test
    fun `failed site matching and empty playback address exhaust the available sources`() = runBlocking {
        val episode = sampleEpisode(key = "bangumi:42")
        val detail = sampleDetail(listOf(episode)).copy(mediaKey = "bangumi:14")
        val sources = TestAnimePlaybackSources().apply {
            failedLookups += first.key.siteId
            failedLines += other
        }
        val controller = VideoPlaybackController(
            FakePlaybackEngine(), FakeCatalogRepository(), FakePlaybackSession(), animeSources = sources, animeRecoveryDelayMs = 0L)
        controller.openVideo(detail.mediaKey)

        val result = controller.loadEpisode(detail, episode, sourceId = sources.first.key.siteId)

        assertEquals(EpisodeSwitchResult.Failed, result)
        assertEquals(listOf(sources.first.key.siteId, sources.other.key.siteId), sources.lookups)
        assertEquals(listOf(sources.other), sources.attempts)
        assertTrue(checkNotNull(controller.animePlaybackFailure).noSource)
    }

    @Test
    fun `slow address resolution has its own timeout before the player starts`() = runBlocking {
        val episode = sampleEpisode(key = "bangumi:42")
        val detail = sampleDetail(listOf(episode)).copy(mediaKey = "bangumi:14")
        val sources = TestAnimePlaybackSources().apply {
            onStream = { line ->
                when (line) {
                    first -> awaitCancellation()
                    backup -> delay(60L)
                }
            }
        }
        val controller = VideoPlaybackController(
            FakePlaybackEngine(), FakeCatalogRepository(), FakePlaybackSession(),
            animeSources = sources, animeStartupTimeoutMs = 5L, animeResolveTimeoutMs = 500L, animeRecoveryDelayMs = 0L)
        controller.openVideo(detail.mediaKey)

        val result = controller.loadEpisode(detail, episode, sourceId = sources.first.key.siteId)

        assertTrue(result is EpisodeSwitchResult.Switched)
        assertEquals(listOf(sources.first, sources.backup), sources.attempts)
    }

    @Test
    fun `automatic anime playback tries another line and then another site before confirming playback`() = runBlocking {
        val episode = sampleEpisode(key = "bangumi:42")
        val detail = sampleDetail(listOf(episode)).copy(mediaKey = "bangumi:14")
        val engine = FakePlaybackEngine()
        val sources = TestAnimePlaybackSources()
        engine.onPrepare = {
            engine.hasPlaybackError = engine.setMediaCalls == 1
            engine.isReady = engine.setMediaCalls == 3
        }
        val controller = VideoPlaybackController(
            engine, FakeCatalogRepository(), FakePlaybackSession(),
            animeSources = sources, animeStartupTimeoutMs = 50L, animeRecoveryDelayMs = 0L)
        controller.openVideo(detail.mediaKey)

        val result = controller.loadEpisode(detail, episode, 17_000L, sourceId = "first")

        assertTrue(result is EpisodeSwitchResult.Switched)
        assertEquals(listOf(sources.first, sources.backup, sources.other), sources.attempts)
        assertTrue(sources.remembered.isEmpty())
        assertEquals(sources.other.key, controller.activeAnimeLine)
        assertEquals(episode.episodeKey, controller.activeSession?.episode?.episodeKey)
        assertEquals(17_000L, engine.currentPosition)
    }

    @Test
    fun `manual anime failure restores paused playback and successful choice is preferred when changing episodes`() = runBlocking {
        val firstEpisode = sampleEpisode(key = "bangumi:42")
        val secondEpisode = sampleEpisode(key = "bangumi:43")
        val thirdEpisode = sampleEpisode(key = "bangumi:44")
        val detail = sampleDetail(listOf(firstEpisode, secondEpisode, thirdEpisode)).copy(mediaKey = "bangumi:14")
        val engine = FakePlaybackEngine()
        val sources = TestAnimePlaybackSources()
        val controller = VideoPlaybackController(
            engine, FakeCatalogRepository(), FakePlaybackSession(), animeSources = sources, animeRecoveryDelayMs = 0L)
        controller.openVideo(detail.mediaKey)
        controller.loadEpisode(detail, firstEpisode, sourceId = "first")
        controller.pause()
        engine.currentPosition = 23_000L
        engine.onPrepare = { engine.hasPlaybackError = engine.setMediaCalls == 2 }
        sources.failedLines += sources.other

        assertEquals(EpisodeSwitchResult.Failed, controller.switchAnimeLine(detail, firstEpisode, sources.backup))
        assertEquals(sources.first.key, controller.activeAnimeLine)
        assertEquals(23_000L, engine.currentPosition)
        assertFalse(engine.playWhenReady)
        sources.failedLines -= sources.other
        assertTrue(controller.switchAnimeLine(detail, firstEpisode, sources.other) is EpisodeSwitchResult.Switched)
        assertEquals(23_000L, engine.currentPosition)
        assertFalse(engine.playWhenReady)
        controller.loadEpisode(detail, secondEpisode, sourceId = "first")
        assertEquals(sources.other, sources.attempts.last())
        sources.failedLines += sources.other
        controller.loadEpisode(detail, thirdEpisode, sourceId = "first")
        assertEquals(listOf(sources.other, sources.first), sources.attempts.takeLast(2))
    }

    @Test
    fun `exhausting anime lines leaves the requested episode and position retryable`() = runBlocking {
        val episode = sampleEpisode(key = "bangumi:42")
        val detail = sampleDetail(listOf(episode)).copy(mediaKey = "bangumi:14")
        val engine = FakePlaybackEngine()
        val sources = TestAnimePlaybackSources()
        sources.failedLines += listOf(sources.first, sources.backup, sources.other)
        val controller = VideoPlaybackController(engine, FakeCatalogRepository(), FakePlaybackSession(), animeSources = sources, animeRecoveryDelayMs = 0L)
        controller.openVideo(detail.mediaKey)

        assertEquals(EpisodeSwitchResult.Failed, controller.loadEpisode(detail, episode, 8_000L, savedDurationMs = 25_000L))
        val failure = checkNotNull(controller.animePlaybackFailure)
        assertTrue(failure.noSource)
        assertEquals(null, controller.activeAnimeLine)
        assertTrue(sources.remembered.isEmpty())
        sources.failedLines -= sources.other
        assertTrue(controller.loadEpisode(detail, failure.episode, failure.resumePositionMs) is EpisodeSwitchResult.Switched)
        assertEquals(sources.other.key, controller.activeAnimeLine)
        assertEquals(8_000L, engine.currentPosition)
        assertEquals(25_000L, engine.savedResumeDurationMs)
    }

    @Test
    fun `next episode queries sites again and prefers the manually remembered line`() = runBlocking {
        val episodes = (1..3).map { sampleEpisode(key = "bangumi:$it") }
        val detail = sampleDetail(episodes).copy(mediaKey = "bangumi:14")
        val sources = TestAnimePlaybackSources()
        val secondEpisodeLine = sources.other.copy(entryId = "other-episode-2")
        val thirdEpisodeLine = sources.other.copy(entryId = "other-episode-3")
        sources.episodeLines[episodes[1].episodeKey] = listOf(sources.first, sources.backup, secondEpisodeLine)
        sources.episodeLines[episodes[2].episodeKey] = listOf(sources.first, sources.backup, thirdEpisodeLine)
        val controller = VideoPlaybackController(
            FakePlaybackEngine(), FakeCatalogRepository(), FakePlaybackSession(), animeSources = sources, animeRecoveryDelayMs = 0L)
        controller.openVideo(detail.mediaKey)
        controller.switchAnimeLine(detail, episodes[0], sources.first)
        sources.failedLines += listOf(sources.first, sources.backup)
        controller.switchEpisode(1)
        assertEquals(sources.other.key, controller.activeAnimeLine)
        sources.failedLines.clear()
        sources.attempts.clear()
        sources.lookups.clear()

        assertTrue(controller.switchEpisode(1) is EpisodeSwitchResult.Switched)

        assertEquals(listOf(sources.first), sources.attempts)
        assertEquals(listOf(sources.first.key.siteId, sources.other.key.siteId), sources.lookups)
        assertEquals(episodes[2].episodeKey, controller.activeSession?.episode?.episodeKey)
        assertEquals(sources.first.key, controller.activeAnimeLine)
    }

    @Test
    fun `auto advance keeps the explicit preference after a fallback plays`() = runBlocking {
        val episodes = (1..3).map { sampleEpisode(key = "bangumi:$it") }
        val detail = sampleDetail(episodes).copy(mediaKey = "bangumi:14")
        val engine = FakePlaybackEngine()
        val sources = TestAnimePlaybackSources()
        val otherBackup = AnimePlaybackLine(AnimeLineKey("other", "backup"), "other-episode-3-backup")
        sources.episodeLines[episodes[2].episodeKey] = listOf(sources.first, sources.backup, otherBackup)
        val controller = VideoPlaybackController(engine, FakeCatalogRepository(), FakePlaybackSession(), animeSources = sources, animeRecoveryDelayMs = 0L)
        controller.openVideo(detail.mediaKey)
        controller.switchAnimeLine(detail, episodes[0], sources.first)
        sources.failedLines += listOf(sources.first, sources.backup)
        controller.switchEpisode(1)
        assertEquals(sources.other.key, controller.activeAnimeLine)
        sources.failedLines.clear()
        sources.lookups.clear()
        sources.attempts.clear()
        engine.hasEnded = true

        assertTrue(controller.advanceToNextEpisodeIfEnded() is EpisodeSwitchResult.Switched)

        assertEquals(listOf(sources.first), sources.attempts)
        assertEquals(listOf(sources.first.key.siteId, sources.other.key.siteId), sources.lookups)
        assertEquals(sources.first.key, controller.activeAnimeLine)
    }

    @Test
    fun `retry after a failed auto advance still uses the explicitly remembered line`() = runBlocking {
        val episodes = (1..3).map { sampleEpisode(key = "bangumi:$it") }
        val detail = sampleDetail(episodes).copy(mediaKey = "bangumi:14")
        val engine = FakePlaybackEngine()
        val sources = TestAnimePlaybackSources()
        val controller = VideoPlaybackController(engine, FakeCatalogRepository(), FakePlaybackSession(), animeSources = sources, animeRecoveryDelayMs = 0L)
        controller.openVideo(detail.mediaKey)
        controller.switchAnimeLine(detail, episodes[0], sources.first)
        sources.failedLines += listOf(sources.first, sources.backup)
        controller.switchEpisode(1)
        engine.hasEnded = true
        engine.onPrepare = { engine.hasPlaybackError = true }

        assertEquals(EpisodeSwitchResult.Failed, controller.advanceToNextEpisodeIfEnded())
        assertEquals(null, controller.activeSession)
        val failure = checkNotNull(controller.animePlaybackFailure)
        assertEquals(episodes[2].episodeKey, failure.episode.episodeKey)
        sources.failedLines.clear()
        sources.attempts.clear()
        engine.onPrepare = {}

        assertTrue(controller.loadEpisode(detail, failure.episode, failure.resumePositionMs) is EpisodeSwitchResult.Switched)
        assertEquals(listOf(sources.first), sources.attempts)
        assertTrue(controller.isPlaying)
    }

    @Test
    fun `explicit anime play restarts a paused session after a playback error`() = runBlocking {
        val episodes = (1..2).map { sampleEpisode(key = "bangumi:$it") }
        val detail = sampleDetail(episodes).copy(mediaKey = "bangumi:14")
        val engine = FakePlaybackEngine()
        val sources = TestAnimePlaybackSources()
        val controller = VideoPlaybackController(engine, FakeCatalogRepository(), FakePlaybackSession(), animeSources = sources, animeRecoveryDelayMs = 0L)
        controller.openVideo(detail.mediaKey)
        controller.loadEpisode(detail, episodes[1])
        controller.pause()
        engine.hasPlaybackError = true

        assertTrue(controller.loadEpisode(detail, episodes[1], 9_000L, startPlaying = true) is EpisodeSwitchResult.Switched)
        assertEquals(episodes[1].episodeKey, controller.activeSession?.episode?.episodeKey)
        assertEquals(9_000L, engine.currentPosition)
        assertTrue(controller.isPlaying)
    }

    @Test
    fun `switching videos during anime startup ignores later engine callbacks`() = runBlocking {
        val episode = sampleEpisode(key = "bangumi:42")
        val detail = sampleDetail(listOf(episode)).copy(mediaKey = "bangumi:14")
        val engine = FakePlaybackEngine()
        engine.onPrepare = { engine.isReady = false }
        val sources = TestAnimePlaybackSources()
        val controller = VideoPlaybackController(engine, FakeCatalogRepository(), FakePlaybackSession(), animeSources = sources, animeRecoveryDelayMs = 0L)
        controller.openVideo(detail.mediaKey)

        val oldRequest = async(start = CoroutineStart.UNDISPATCHED) { controller.loadEpisode(detail, episode) }
        assertEquals(1, engine.setMediaCalls)
        assertEquals(null, controller.activeSession)
        controller.openVideo("bangumi:15")
        engine.isReady = true
        engine.dispatchState()

        assertEquals(EpisodeSwitchResult.Unavailable, oldRequest.await())
        assertEquals("bangumi:15", controller.requestedMediaKey)
        assertEquals(null, controller.activeAnimeLine)
        assertEquals(null, controller.animePlaybackFailure)
        assertTrue(sources.remembered.isEmpty())
    }

    private class TestAnimePlaybackSources : AnimePlaybackSources {
        val first = AnimePlaybackLine(AnimeLineKey("first", "A"), "1")
        val backup = AnimePlaybackLine(AnimeLineKey("first", "B"), "2")
        val other = AnimePlaybackLine(AnimeLineKey("other", null), "3")
        val attempts = mutableListOf<AnimePlaybackLine>()
        val lookups = mutableListOf<String>()
        val remembered = mutableListOf<AnimeLineKey>()
        val failedLines = mutableSetOf<AnimePlaybackLine>()
        val failedLookups = mutableSetOf<String>()
        val rateLimitedLines = mutableSetOf<AnimePlaybackLine>()
        var onStream: suspend (AnimePlaybackLine) -> Unit = {}
        var onLookup: suspend (String) -> Unit = {}
        var failSiteList = false
        var siteListRequests = 0
            private set
        val episodeLines = mutableMapOf<String, List<AnimePlaybackLine>>()
        private val playedLines = mutableMapOf<Pair<String, String>, AnimePlaybackLine>()

        override fun playedLine(mediaKey: String, episodeKey: String) = playedLines[mediaKey to episodeKey]
        override fun savePlayedLine(mediaKey: String, episodeKey: String, line: AnimePlaybackLine) {
            playedLines[mediaKey to episodeKey] = line
        }
        override fun forgetPlayedLine(mediaKey: String, episodeKey: String, line: AnimePlaybackLine) {
            playedLines.remove(mediaKey to episodeKey, line)
        }

        override suspend fun sites(): List<AnimePlaybackSite> {
            siteListRequests++
            if (failSiteList) throw AnimeHttpException(503)
            return listOf(AnimePlaybackSite("first", "First", tier = 0), AnimePlaybackSite("other", "Other", tier = 0))
        }
        override suspend fun lines(detail: VideoDetail, episode: Episode, siteId: String): List<AnimePlaybackLine> {
            lookups += siteId
            onLookup(siteId)
            if (siteId in failedLookups) throw AnimeHttpException(503)
            return (episodeLines[episode.episodeKey] ?: listOf(first, backup, other)).filter { it.key.siteId == siteId }
        }
        override suspend fun stream(line: AnimePlaybackLine): AnimeStream? {
            attempts += line
            onStream(line)
            if (line in rateLimitedLines) throw AnimeHttpException(429)
            return if (line in failedLines) null else AnimeStream("https://example.com/${line.entryId}.mp4")
        }
        override fun rememberedLine(mediaKey: String) = remembered.lastOrNull()
        override fun rememberLine(mediaKey: String, key: AnimeLineKey) { remembered += key }
    }

    @Test
    fun `online playback errors are observable by presentation listeners`() {
        val engine = FakePlaybackEngine()
        val controller = VideoPlaybackController(engine, FakeCatalogRepository(), FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        val errors = mutableListOf<Boolean>()
        controller.addStateListener { errors += controller.hasPlaybackError }
        engine.hasPlaybackError = true
        engine.dispatchState()
        assertTrue(errors.last())
        engine.hasPlaybackError = false
        engine.dispatchState()
        assertFalse(errors.last())
    }

    @Test
    fun `pending selection survives callbacks and rolls back on failure`() = runBlocking {
        val first = sampleEpisode(key = "first")
        val second = sampleEpisode(key = "second")
        val gate = CompletableDeferred<Episode>()
        val repository = object : CatalogRepository by FakeCatalogRepository() {
            override suspend fun resolvePlayback(detail: VideoDetail, episode: Episode, forceRefresh: Boolean) = gate.await()
        }
        val controller = VideoPlaybackController(FakePlaybackEngine(), repository, FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        val detail = sampleDetail(listOf(first, second))
        controller.prepare(detail, first)
        val selections = mutableListOf<String?>()
        controller.addStateListener {
            selections += (controller.pendingEpisode ?: controller.activeSession?.episode)?.episodeKey
        }
        val request = async(start = CoroutineStart.UNDISPATCHED) { controller.loadEpisode(detail, second) }
        assertEquals(second, controller.pendingEpisode)
        assertEquals("second", selections.last())
        controller.pause()
        assertEquals("second", selections.last())
        assertEquals(EpisodeSwitchResult.Unavailable, controller.loadEpisode(detail, first))
        assertEquals(second, controller.pendingEpisode)
        gate.completeExceptionally(IllegalStateException("network"))
        assertEquals(EpisodeSwitchResult.Failed, request.await())
        assertEquals(null, controller.pendingEpisode)
        assertEquals("first", selections.last())
        assertFalse(controller.isLoading)
    }

    @Test
    fun `anime retry retains the saved position when the first request cannot resolve a source`() = runBlocking {
        val episode = sampleEpisode(key = "bangumi:42")
        val detail = sampleDetail(listOf(episode)).copy(mediaKey = "bangumi:14")
        var hasSource = false
        val repository = object : CatalogRepository by FakeCatalogRepository() {
            override suspend fun resolvePlayback(detail: VideoDetail, episode: Episode, forceRefresh: Boolean): Episode {
                if (!hasSource) throw AnimeSourceUnavailable()
                return episode
            }
        }
        val engine = FakePlaybackEngine()
        val controller = VideoPlaybackController(engine, repository, FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        controller.openVideo(detail.mediaKey)

        assertEquals(EpisodeSwitchResult.Failed, controller.loadEpisode(detail, episode, 17_000L))
        val failure = checkNotNull(controller.animePlaybackFailure)
        assertTrue(failure.noSource)
        hasSource = true
        assertTrue(controller.loadEpisode(detail, failure.episode, failure.resumePositionMs) is EpisodeSwitchResult.Switched)
        assertEquals(17_000L, engine.currentPosition)
        assertEquals(null, controller.animePlaybackFailure)
    }

    @Test
    fun `cancelled pending selection restores active episode`() = runBlocking {
        val first = sampleEpisode(key = "first")
        val second = sampleEpisode(key = "second")
        val gate = CompletableDeferred<Episode>()
        val repository = object : CatalogRepository by FakeCatalogRepository() {
            override suspend fun resolvePlayback(detail: VideoDetail, episode: Episode, forceRefresh: Boolean) = gate.await()
        }
        val controller = VideoPlaybackController(FakePlaybackEngine(), repository, FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        val detail = sampleDetail(listOf(first, second))
        controller.prepare(detail, first)
        val request = async(start = CoroutineStart.UNDISPATCHED) { controller.loadEpisode(detail, second) }
        request.cancel()
        request.join()
        assertEquals(null, controller.pendingEpisode)
        assertEquals(first, controller.activeSession?.episode)
        assertFalse(controller.isLoading)
    }

    @Test
    fun `successful selection clears pending before publishing new session`() = runBlocking {
        val first = sampleEpisode(key = "first")
        val second = sampleEpisode(key = "second")
        val controller = VideoPlaybackController(FakePlaybackEngine(), FakeCatalogRepository(), FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        val detail = sampleDetail(listOf(first, second))
        controller.prepare(detail, first)
        controller.loadEpisode(detail, second)
        assertEquals(null, controller.pendingEpisode)
        assertFalse(controller.isLoading)
        assertEquals(second, controller.activeSession?.episode)
    }

    @Test
    fun `new video and release clear a pending selection without accepting its late response`() = runBlocking {
        val gate = CompletableDeferred<Episode>()
        val repository = object : CatalogRepository by FakeCatalogRepository() {
            override suspend fun resolvePlayback(detail: VideoDetail, episode: Episode, forceRefresh: Boolean) = gate.await()
        }
        val controller = VideoPlaybackController(FakePlaybackEngine(), repository, FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        val episode = sampleEpisode()
        controller.openVideo("video-1")
        val request = async(start = CoroutineStart.UNDISPATCHED) { controller.loadEpisode(sampleDetail(), episode) }
        controller.openVideo("video-2")
        assertEquals(null, controller.pendingEpisode)
        controller.release()
        gate.complete(episode)
        assertEquals(EpisodeSwitchResult.Unavailable, request.await())
        assertEquals(null, controller.activeSession)
    }

    @Test
    fun `relative seek clamps both ends and persists each change while paused`() = kotlinx.coroutines.runBlocking<Unit> {
        val repository = FakeCatalogRepository()
        val engine = FakePlaybackEngine(currentPosition = 5_000L, duration = 25_000L)
        val controller = VideoPlaybackController(engine, repository, FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        controller.prepare(sampleDetail(), sampleEpisode(), shouldPlay = false)
        controller.seekBy(-10_000L)
        assertEquals(0L, engine.currentPosition)
        controller.seekBy(10_000L)
        controller.seekBy(10_000L)
        assertEquals(20_000L, engine.currentPosition)
        controller.seekBy(10_000L)
        assertEquals(25_000L, engine.currentPosition)
        assertEquals(25_000L, repository.getHistory().single().progressMs)
        assertFalse(controller.playWhenReady)
    }

    @Test
    fun `seek preview only persists the final position even when pause and seek callbacks save history`() {
        val writes = mutableListOf<Long>()
        val repository = object : CatalogRepository by FakeCatalogRepository() {
            override fun saveHistory(detail: VideoDetail, episode: Episode, progressMs: Long, durationMs: Long) {
                writes += progressMs
            }
        }
        val engine = FakePlaybackEngine(currentPosition = 5_000L, duration = 25_000L)
        val controller = VideoPlaybackController(engine, repository, FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        controller.prepare(sampleDetail(), sampleEpisode())
        engine.supportsSeeking = false
        assertEquals(null, controller.beginSeekPreview())
        assertTrue(controller.playWhenReady)

        engine.supportsSeeking = true
        val preview = checkNotNull(controller.beginSeekPreview())
        assertFalse(controller.playWhenReady)
        preview.moveTo(10_000L)
        engine.dispatchSeek()
        engine.dispatchState()
        preview.moveTo(16_000L)
        engine.dispatchSeek()
        controller.saveHistory()
        assertEquals(emptyList<Long>(), writes)

        engine.isReady = false
        preview.finish(0L)
        assertEquals(0L, engine.currentPosition)
        engine.dispatchSeek()
        engine.isReady = true
        engine.dispatchState()
        assertEquals(listOf(0L), writes)

        val canceled = checkNotNull(controller.beginSeekPreview())
        canceled.moveTo(21_000L)
        canceled.finish(null)
        engine.dispatchSeek()
        engine.dispatchState()
        assertEquals(0L, engine.currentPosition)
        assertEquals(listOf(0L), writes)

        controller.seekTo(7_000L)
        assertEquals(listOf(0L, 7_000L), writes)
    }

    @Test
    fun `relative seek ignores unknown duration unprepared and loading states`() = runBlocking {
        val gate = CompletableDeferred<Episode>()
        val repository = object : CatalogRepository by FakeCatalogRepository() {
            override suspend fun resolvePlayback(detail: VideoDetail, episode: Episode, forceRefresh: Boolean) = gate.await()
        }
        val engine = FakePlaybackEngine(currentPosition = 5_000L, duration = 25_000L)
        val controller = VideoPlaybackController(engine, repository, FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        controller.seekBy(10_000L)
        assertEquals(5_000L, engine.currentPosition)
        controller.prepare(sampleDetail(), sampleEpisode())
        engine.duration = 0L
        controller.seekBy(10_000L)
        assertFalse(controller.canSeek)
        assertEquals(5_000L, engine.currentPosition)
        engine.duration = 25_000L
        val request = async(start = CoroutineStart.UNDISPATCHED) { controller.loadEpisode(sampleDetail(), sampleEpisode()) }
        controller.seekBy(10_000L)
        assertFalse(controller.canSeek)
        assertEquals(5_000L, engine.currentPosition)
        request.cancel()
        request.join()
        assertTrue(controller.canSeek)
        controller.release()
        controller.seekBy(10_000L)
        assertEquals(5_000L, engine.currentPosition)
    }

    @Test
    fun `resolved stream keeps catalog identity for next episode and history`() = runBlocking {
        val first = sampleEpisode(key = "first")
        val second = sampleEpisode(key = "second")
        val base = FakeCatalogRepository()
        val repository = object : CatalogRepository by base {
            override suspend fun resolvePlayback(detail: VideoDetail, episode: Episode, forceRefresh: Boolean) =
                episode.copy(episodeKey = "stream-${episode.episodeKey}", uniqueId = 999)
        }
        val controller = VideoPlaybackController(FakePlaybackEngine(), repository, FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        val detail = sampleDetail(listOf(first, second))

        controller.loadEpisode(detail, first)
        assertEquals(first.episodeKey, controller.activeSession?.episode?.episodeKey)
        assertEquals(first.uniqueId, controller.activeSession?.episode?.uniqueId)
        assertTrue(controller.switchEpisode(1) is EpisodeSwitchResult.Switched)
        controller.saveHistory()
        val history = base.getHistory().single()
        assertEquals(second.episodeKey, history.episodeKey)
        assertEquals(second, PlaybackResumePolicy.target(detail, history)?.episode)
    }

    @Test
    fun `release only reaches the engine and session once`() {
        val engine = FakePlaybackEngine()
        val session = FakePlaybackSession()
        val controller = VideoPlaybackController(engine, FakeCatalogRepository(), session, animeRecoveryDelayMs = 0L)

        controller.release()
        controller.release()

        assertEquals(1, engine.releaseCalls)
        assertEquals(1, session.releaseCalls)
    }

    @Test
    fun `provider recreates a controller after its cached controller is released`() {
        val engines = mutableListOf<FakePlaybackEngine>()
        val provider = VideoPlaybackControllerProvider {
            FakePlaybackEngine().also(engines::add).let { engine ->
                VideoPlaybackController(engine, FakeCatalogRepository(), FakePlaybackSession(), animeRecoveryDelayMs = 0L)
            }
        }

        val releasedController = provider.get()
        releasedController.release()
        val recreatedController = provider.get()

        assertNotSame(releasedController, recreatedController)
        assertEquals(1, engines.first().releaseCalls)
    }

    @Test
    fun `prepare rejects an episode without a media url`() {
        val engine = FakePlaybackEngine()
        val controller = VideoPlaybackController(engine, FakeCatalogRepository(), FakePlaybackSession(), animeRecoveryDelayMs = 0L)

        val prepared = controller.prepare(sampleDetail(), sampleEpisode(mediaUrl = "  "))

        assertFalse(prepared)
        assertEquals(0, engine.setMediaCalls)
        assertFalse(controller.isPrepared)
    }

    @Test
    fun `save history records the active episode playback progress`() = kotlinx.coroutines.runBlocking<Unit> {
        val repository = FakeCatalogRepository()
        val engine = FakePlaybackEngine(currentPosition = 12_345L, duration = 67_890L)
        val detail = sampleDetail()
        val episode = sampleEpisode()
        val controller = VideoPlaybackController(engine, repository, FakePlaybackSession(), animeRecoveryDelayMs = 0L)

        assertTrue(controller.prepare(detail, episode))
        controller.saveHistory()

        val history = repository.getHistory().single()
        assertEquals(detail.mediaKey, history.mediaKey)
        assertEquals(episode.episodeKey, history.episodeKey)
        assertEquals(12_345L, history.progressMs)
        assertEquals(67_890L, history.durationMs)
    }

    @Test
    fun `prepare resumes from the supplied playback position`() {
        val engine = FakePlaybackEngine()
        val controller = VideoPlaybackController(engine, FakeCatalogRepository(), FakePlaybackSession(), animeRecoveryDelayMs = 0L)

        assertTrue(controller.prepare(sampleDetail(), sampleEpisode(), startPositionMs = 12_345L))

        assertEquals(12_345L, engine.seekPositionMs)
    }

    @Test
    fun `prepare keeps playback paused when requested`() {
        val engine = FakePlaybackEngine()
        val controller = VideoPlaybackController(engine, FakeCatalogRepository(), FakePlaybackSession(), animeRecoveryDelayMs = 0L)

        assertTrue(controller.prepare(sampleDetail(), sampleEpisode(), startPositionMs = 12_345L, shouldPlay = false))

        assertEquals(12_345L, engine.seekPositionMs)
        assertFalse(engine.isPlaying)
    }

    @Test
    fun `position listener receives playback progress from the engine`() {
        val engine = FakePlaybackEngine()
        val controller = VideoPlaybackController(engine, FakeCatalogRepository(), FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        val positions = mutableListOf<Long>()

        controller.addPositionListener(positions::add)
        engine.dispatchPosition(34_000L)

        assertEquals(listOf(34_000L), positions)
    }

    @Test
    fun `prepared episode is exposed as the active playback session`() {
        val detail = sampleDetail()
        val episode = sampleEpisode()
        val controller = VideoPlaybackController(FakePlaybackEngine(), FakeCatalogRepository(), FakePlaybackSession(), animeRecoveryDelayMs = 0L)

        assertTrue(controller.prepare(detail, episode))

        assertEquals(episode, controller.activeSession?.episode)
    }

    @Test
    fun `next episode resolves before replacing the active playback session`() = runBlocking {
        val first = sampleEpisode(key = "episode-1")
        val second = sampleEpisode(key = "episode-2")
        val controller = VideoPlaybackController(FakePlaybackEngine(), FakeCatalogRepository(), FakePlaybackSession(), animeRecoveryDelayMs = 0L)

        assertTrue(controller.prepare(sampleDetail(episodes = listOf(first, second)), first))

        assertEquals(EpisodeSwitchResult.Switched(second), controller.switchEpisode(offset = 1))
        assertEquals(second, controller.activeSession?.episode)
    }

    @Test
    fun `ended playback advances to the next episode only once`() = runBlocking {
        val first = sampleEpisode(key = "episode-1")
        val second = sampleEpisode(key = "episode-2")
        val engine = FakePlaybackEngine()
        val controller = VideoPlaybackController(engine, FakeCatalogRepository(), FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        val detail = sampleDetail(episodes = listOf(first, second))
        controller.prepare(detail, first)
        engine.hasEnded = true

        assertEquals(EpisodeSwitchResult.Switched(second), controller.advanceToNextEpisodeIfEnded())
        assertEquals(EpisodeSwitchResult.Unavailable, controller.advanceToNextEpisodeIfEnded())
        assertEquals(second, controller.activeSession?.episode)
    }

    @Test
    fun `ended final episode does not advance`() = runBlocking {
        val final = sampleEpisode(key = "episode-final")
        val engine = FakePlaybackEngine()
        val controller = VideoPlaybackController(engine, FakeCatalogRepository(), FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        controller.prepare(sampleDetail(episodes = listOf(final)), final)
        engine.hasEnded = true

        assertEquals(EpisodeSwitchResult.Unavailable, controller.advanceToNextEpisodeIfEnded())
        assertEquals(final, controller.activeSession?.episode)
    }

    @Test
    fun `selecting the ended episode replays the loaded source with the current intro preference`() = runBlocking {
        val episode = sampleEpisode(key = "episode-final")
        val detail = sampleDetail(episodes = listOf(episode))
        val engine = FakePlaybackEngine(duration = 100_000L)
        var customTimes = SeriesSkipTimes()
        val controller = VideoPlaybackController(
            engine, FakeCatalogRepository(), FakePlaybackSession(),
            skipIntro = { true },
            seriesSkipTimes = { customTimes }, animeRecoveryDelayMs = 0L)
        controller.prepare(detail, episode, shouldPlay = false)
        engine.currentPosition = engine.duration
        engine.hasEnded = true
        customTimes = SeriesSkipTimes(introSeconds = 4L)

        assertEquals(EpisodeSwitchResult.Switched(episode), controller.loadEpisode(detail, episode))
        assertEquals(4_000L, engine.currentPosition)
        assertTrue(engine.playWhenReady)
        assertEquals(1, engine.setMediaCalls)
    }

    @Test
    fun `failed automatic advance keeps the episode and does not repeatedly resolve`() = runBlocking {
        val first = sampleEpisode(key = "first")
        val second = sampleEpisode(key = "second")
        var requests = 0
        val repository = object : CatalogRepository by FakeCatalogRepository() {
            override suspend fun resolvePlayback(detail: VideoDetail, episode: Episode, forceRefresh: Boolean): Episode {
                requests++
                throw IllegalStateException("network")
            }
        }
        val engine = FakePlaybackEngine()
        val controller = VideoPlaybackController(engine, repository, FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        controller.prepare(sampleDetail(listOf(first, second)), first)
        engine.hasEnded = true

        assertEquals(EpisodeSwitchResult.Failed, controller.advanceToNextEpisodeIfEnded())
        assertEquals(EpisodeSwitchResult.Unavailable, controller.advanceToNextEpisodeIfEnded())
        assertEquals(1, requests)
        assertEquals(first, controller.activeSession?.episode)
        assertFalse(controller.isLoading)
    }

    @Test
    fun `automatic advance waits for playback end and allows each subsequent episode`() = runBlocking {
        val episodes = (1..3).map { sampleEpisode(key = "episode-$it") }
        val engine = FakePlaybackEngine()
        val controller = VideoPlaybackController(engine, FakeCatalogRepository(), FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        controller.prepare(sampleDetail(episodes), episodes.first())
        assertEquals(EpisodeSwitchResult.Unavailable, controller.advanceToNextEpisodeIfEnded())
        engine.hasEnded = true
        assertEquals(EpisodeSwitchResult.Switched(episodes[1]), controller.advanceToNextEpisodeIfEnded())
        assertEquals(EpisodeSwitchResult.Unavailable, controller.advanceToNextEpisodeIfEnded())
        engine.hasEnded = true
        assertEquals(EpisodeSwitchResult.Switched(episodes[2]), controller.advanceToNextEpisodeIfEnded())
        assertTrue(engine.playWhenReady)
    }

    @Test
    fun `outro switch in progress prevents duplicate automatic advance`() = runBlocking {
        val episodes = (1..3).map { sampleEpisode(key = "episode-$it") }
        val gate = CompletableDeferred<Episode>()
        var requests = 0
        val repository = object : CatalogRepository by FakeCatalogRepository() {
            override suspend fun resolvePlayback(detail: VideoDetail, episode: Episode, forceRefresh: Boolean): Episode {
                requests++
                return gate.await()
            }
        }
        val engine = FakePlaybackEngine()
        val controller = VideoPlaybackController(engine, repository, FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        val detail = sampleDetail(episodes)
        controller.prepare(detail, episodes.first())
        val outro = async(start = CoroutineStart.UNDISPATCHED) { controller.loadEpisode(detail, episodes[1]) }
        engine.hasEnded = true
        assertEquals(EpisodeSwitchResult.Unavailable, controller.advanceToNextEpisodeIfEnded())
        gate.complete(episodes[1])
        assertEquals(EpisodeSwitchResult.Switched(episodes[1]), outro.await())
        assertEquals(EpisodeSwitchResult.Unavailable, controller.advanceToNextEpisodeIfEnded())
        assertEquals(1, requests)
    }

    @Test
    fun `replaying after a failed advance allows a new end attempt`() = runBlocking {
        val episodes = (1..2).map { sampleEpisode(key = "episode-$it") }
        val repository = FakeCatalogRepository().apply { resolvePlaybackFailure = IllegalStateException("network") }
        val engine = FakePlaybackEngine()
        val controller = VideoPlaybackController(engine, repository, FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        controller.prepare(sampleDetail(episodes), episodes.first())
        engine.hasEnded = true
        assertEquals(EpisodeSwitchResult.Failed, controller.advanceToNextEpisodeIfEnded())
        engine.hasEnded = false
        engine.dispatchState()
        repository.resolvePlaybackFailure = null
        engine.hasEnded = true
        assertEquals(EpisodeSwitchResult.Switched(episodes[1]), controller.advanceToNextEpisodeIfEnded())
    }

    @Test
    fun `cancelled automatic advance can resume when the playback surface changes`() = runBlocking {
        val episodes = (1..2).map { sampleEpisode(key = "episode-$it") }
        val gate = CompletableDeferred<Episode>()
        val repository = object : CatalogRepository by FakeCatalogRepository() {
            override suspend fun resolvePlayback(detail: VideoDetail, episode: Episode, forceRefresh: Boolean) = gate.await()
        }
        val engine = FakePlaybackEngine()
        val controller = VideoPlaybackController(engine, repository, FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        controller.prepare(sampleDetail(episodes), episodes.first())
        engine.hasEnded = true
        val request = async(start = CoroutineStart.UNDISPATCHED) { controller.advanceToNextEpisodeIfEnded() }
        request.cancel()
        request.join()
        assertFalse(controller.isLoading)

        gate.complete(episodes[1])
        assertEquals(EpisodeSwitchResult.Switched(episodes[1]), controller.advanceToNextEpisodeIfEnded())
    }

    @Test
    fun `failed adjacent resolution keeps the active playback session`() = runBlocking {
        val first = sampleEpisode(key = "episode-1")
        val second = sampleEpisode(key = "episode-2")
        val repository = FakeCatalogRepository().apply {
            resolvePlaybackFailure = IllegalStateException("network")
        }
        val controller = VideoPlaybackController(FakePlaybackEngine(), repository, FakePlaybackSession(), animeRecoveryDelayMs = 0L)

        assertTrue(controller.prepare(sampleDetail(episodes = listOf(first, second)), first))

        assertEquals(EpisodeSwitchResult.Failed, controller.switchEpisode(offset = 1))
        assertEquals(first, controller.activeSession?.episode)
    }

    @Test
    fun `switch saves the outgoing episode before replacing media`() = runBlocking {
        val first = sampleEpisode(key = "first")
        val second = sampleEpisode(key = "second")
        val repository = FakeCatalogRepository()
        val engine = FakePlaybackEngine(currentPosition = 42_000L, duration = 100_000L)
        val controller = VideoPlaybackController(engine, repository, FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        controller.prepare(sampleDetail(listOf(first, second)), first)

        controller.switchEpisode(1)

        assertEquals("first", repository.getHistory().single().episodeKey)
        assertEquals(42_000L, repository.getHistory().single().progressMs)
    }

    @Test
    fun `unknown active episode cannot jump to the first episode`() = runBlocking {
        val controller = VideoPlaybackController(FakePlaybackEngine(), FakeCatalogRepository(), FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        controller.prepare(sampleDetail(listOf(sampleEpisode(key = "first"))), sampleEpisode(key = "missing"))

        assertEquals(EpisodeSwitchResult.Unavailable, controller.switchEpisode(1))
    }

    @Test
    fun `release persists the final position`() = kotlinx.coroutines.runBlocking<Unit> {
        val repository = FakeCatalogRepository()
        val controller = VideoPlaybackController(FakePlaybackEngine(currentPosition = 9_000L), repository, FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        controller.prepare(sampleDetail(), sampleEpisode())
        controller.release()

        assertEquals(9_000L, repository.getHistory().single().progressMs)
    }

    @Test
    fun `pause during resolution prevents late autoplay`() = runBlocking {
        val gate = CompletableDeferred<Episode>()
        val repository = object : CatalogRepository by FakeCatalogRepository() {
            override suspend fun resolvePlayback(detail: VideoDetail, episode: Episode, forceRefresh: Boolean): Episode = gate.await()
        }
        val engine = FakePlaybackEngine()
        val controller = VideoPlaybackController(engine, repository, FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        val episode = sampleEpisode()
        val request = async(start = CoroutineStart.UNDISPATCHED) { controller.loadEpisode(sampleDetail(), episode) }
        controller.pause()
        gate.complete(episode)

        assertTrue(request.await() is EpisodeSwitchResult.Switched)
        assertFalse(engine.isPlaying)
    }

    @Test
    fun `duplicate switches are ignored and stale response cannot replace a new session`() = runBlocking {
        val gate = CompletableDeferred<Episode>()
        val repository = object : CatalogRepository by FakeCatalogRepository() {
            override suspend fun resolvePlayback(detail: VideoDetail, episode: Episode, forceRefresh: Boolean): Episode = gate.await()
        }
        val controller = VideoPlaybackController(FakePlaybackEngine(), repository, FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        val first = sampleEpisode(key = "first")
        val second = sampleEpisode(key = "second")
        controller.prepare(sampleDetail(listOf(first, second)), first)
        val request = async(start = CoroutineStart.UNDISPATCHED) { controller.switchEpisode(1) }
        assertEquals(EpisodeSwitchResult.Unavailable, controller.switchEpisode(1))
        controller.prepare(sampleDetail(), sampleEpisode(key = "new"))
        gate.complete(second)

        assertEquals(EpisodeSwitchResult.Unavailable, request.await())
        assertEquals("new", controller.activeSession?.episode?.episodeKey)
    }

    @Test
    fun `buffering play intent can be paused without toggling back to play`() {
        val engine = FakePlaybackEngine()
        val controller = VideoPlaybackController(engine, FakeCatalogRepository(), FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        controller.prepare(sampleDetail(), sampleEpisode())
        engine.isPlaying = false
        controller.togglePlayPause()

        assertFalse(engine.playWhenReady)
    }

    @Test
    fun `progress is persisted every five seconds even without a page listener`() = kotlinx.coroutines.runBlocking<Unit> {
        var now = 1_000L
        val repository = FakeCatalogRepository()
        val engine = FakePlaybackEngine()
        val controller = VideoPlaybackController(engine, repository, FakePlaybackSession(), clock = { now }, animeRecoveryDelayMs = 0L)
        controller.prepare(sampleDetail(), sampleEpisode())
        now = 5_999L
        engine.dispatchPosition(4_999L)
        assertTrue(repository.getHistory().isEmpty())
        now = 6_000L
        engine.dispatchPosition(5_000L)
        assertEquals(5_000L, repository.getHistory().single().progressMs)
        controller.seekTo(8_000L)
        assertEquals(8_000L, repository.getHistory().single().progressMs)
    }

    @Test
    fun `screen locked at prepare stays paused after screen becomes interactive`() {
        var interactive = false
        val engine = FakePlaybackEngine()
        val controller = VideoPlaybackController(engine, FakeCatalogRepository(), FakePlaybackSession(), canPlay = { interactive }, animeRecoveryDelayMs = 0L)
        controller.prepare(sampleDetail(), sampleEpisode())
        assertFalse(engine.playWhenReady)
        interactive = true
        assertFalse(controller.playWhenReady)
        controller.togglePlayPause()
        assertTrue(engine.playWhenReady)
    }

    @Test
    fun `cancellation propagates and releases the loading guard`() = runBlocking {
        val repository = object : CatalogRepository by FakeCatalogRepository() {
            override suspend fun resolvePlayback(detail: VideoDetail, episode: Episode, forceRefresh: Boolean): Episode {
                throw kotlinx.coroutines.CancellationException("cancelled")
            }
        }
        val controller = VideoPlaybackController(FakePlaybackEngine(), repository, FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        var cancelled = false
        try { controller.loadEpisode(sampleDetail(), sampleEpisode()) }
        catch (_: kotlinx.coroutines.CancellationException) { cancelled = true }
        assertTrue(cancelled)
        assertFalse(controller.isLoading)
        assertFalse(controller.isPrepared)
    }

    @Test
    fun `old video cannot switch episodes while a new video detail is loading`() = runBlocking {
        val first = sampleEpisode(key = "first")
        val second = sampleEpisode(key = "second")
        val controller = VideoPlaybackController(FakePlaybackEngine(), FakeCatalogRepository(), FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        controller.openVideo("video-1")
        controller.prepare(sampleDetail(listOf(first, second)), first)
        controller.openVideo("video-2")

        assertEquals(EpisodeSwitchResult.Unavailable, controller.switchEpisode(1))
        assertFalse(controller.isLoading)
        assertFalse(controller.playWhenReady)
    }

    @Test
    fun `sleep deadline counts paused time and clears after saving`() = kotlinx.coroutines.runBlocking<Unit> {
        var now = 0L
        val engine = FakePlaybackEngine(currentPosition = 1234L)
        val repository = FakeCatalogRepository()
        val controller = VideoPlaybackController(engine, repository, FakePlaybackSession(), monotonicClock = { now }, animeRecoveryDelayMs = 0L)
        controller.prepare(sampleDetail(), sampleEpisode())
        controller.setSleepTimer(SleepTimerOption.MINUTES_15)
        controller.pause()
        now = 900_000L
        controller.tickSleepTimer()
        assertEquals(SleepTimerOption.OFF, controller.sleepTimerState.option)
        assertFalse(controller.playWhenReady)
        assertEquals(1234L, repository.getHistory().single().progressMs)
    }

    @Test
    fun `timer replacement cancellation and surface handoff retain correct deadline`() {
        var now = 0L
        val controller = VideoPlaybackController(FakePlaybackEngine(), FakeCatalogRepository(), FakePlaybackSession(), monotonicClock = { now }, animeRecoveryDelayMs = 0L)
        controller.prepare(sampleDetail(), sampleEpisode())
        controller.setSleepTimer(SleepTimerOption.MINUTES_15)
        now = 60_000L
        controller.detach()
        controller.hasOverlayOwner = true
        controller.openVideo("video-1")
        assertEquals(840_000L, controller.sleepTimerState.remainingMs)
        controller.setSleepTimer(SleepTimerOption.MINUTES_30)
        assertEquals(1_800_000L, controller.sleepTimerState.remainingMs)
        controller.setSleepTimer(SleepTimerOption.OFF)
        now = 10_000_000L
        controller.tickSleepTimer()
        assertTrue(controller.playWhenReady)
        controller.setSleepTimer(SleepTimerOption.MINUTES_60)
        controller.release()
        assertEquals(SleepTimerOption.OFF, controller.sleepTimerState.option)
    }

    @Test
    fun `expiry during initial async loading prevents late autoplay`() = runBlocking {
        var now = 0L
        val gate = CompletableDeferred<Episode>()
        val repository = object : CatalogRepository by FakeCatalogRepository() {
            override suspend fun resolvePlayback(detail: VideoDetail, episode: Episode, forceRefresh: Boolean) = gate.await()
        }
        val controller = VideoPlaybackController(FakePlaybackEngine(), repository, FakePlaybackSession(), monotonicClock = { now }, animeRecoveryDelayMs = 0L)
        val request = async(start = CoroutineStart.UNDISPATCHED) { controller.loadEpisode(sampleDetail(), sampleEpisode()) }
        controller.setSleepTimer(SleepTimerOption.MINUTES_15)
        now = 900_000L
        controller.tickSleepTimer()
        gate.complete(sampleEpisode())
        assertTrue(request.await() is EpisodeSwitchResult.Switched)
        assertFalse(controller.playWhenReady)
    }

    @Test
    fun `episode timer takes priority over outro and reentrant ended callbacks`() = runBlocking {
        val engine = FakePlaybackEngine()
        val episodes = listOf(sampleEpisode().copy(epSecond = 10), sampleEpisode(key = "second"))
        val controller = VideoPlaybackController(engine, FakeCatalogRepository(), FakePlaybackSession(), skipIntro = { true }, animeRecoveryDelayMs = 0L)
        controller.prepare(sampleDetail(episodes), episodes.first())
        controller.setSleepTimer(SleepTimerOption.END_OF_EPISODE)
        assertEquals(EpisodeSwitchResult.Unavailable, controller.advanceAutomatically(20_000L))
        controller.addStateListener {
            if (controller.isPlaybackEnded) runBlocking { controller.advanceToNextEpisodeIfEnded() }
        }
        engine.hasEnded = true
        engine.dispatchState()
        assertFalse(controller.playWhenReady)
        assertEquals(episodes.first(), controller.activeSession?.episode)
        assertEquals(SleepTimerOption.OFF, controller.sleepTimerState.option)
        assertEquals(EpisodeSwitchResult.Unavailable, controller.advanceToNextEpisodeIfEnded())
    }

    @Test
    fun `manual episode or video selection cancels episode timer but preserves minute timer`() = runBlocking {
        val episodes = listOf(sampleEpisode(), sampleEpisode(key = "second"))
        val controller = VideoPlaybackController(FakePlaybackEngine(), FakeCatalogRepository(), FakePlaybackSession(), animeRecoveryDelayMs = 0L)
        controller.prepare(sampleDetail(episodes), episodes.first())
        controller.setSleepTimer(SleepTimerOption.END_OF_EPISODE)
        controller.switchEpisode(1)
        assertEquals(SleepTimerOption.OFF, controller.sleepTimerState.option)
        controller.setSleepTimer(SleepTimerOption.END_OF_EPISODE)
        controller.openVideo("another")
        assertEquals(SleepTimerOption.OFF, controller.sleepTimerState.option)
        controller.setSleepTimer(SleepTimerOption.MINUTES_15)
        controller.openVideo("third")
        assertEquals(SleepTimerOption.MINUTES_15, controller.sleepTimerState.option)
    }

    @Test
    fun `custom series timings apply to successive episodes with unmarked streams`() = runBlocking {
        val engine = FakePlaybackEngine(duration = 2_700_000L)
        var settings = SeriesSkipTimes(80L, 90L)
        val episodes = listOf(sampleEpisode(), sampleEpisode("second"), sampleEpisode("third"))
            .map { it.copy(opSecond = 0, epSecond = 0) }
        val detail = sampleDetail(episodes)
        val controller = VideoPlaybackController(
            engine, FakeCatalogRepository(), FakePlaybackSession(),
            skipIntro = { true }, seriesSkipTimes = { settings }, animeRecoveryDelayMs = 0L)

        controller.loadEpisode(detail, episodes[0])
        assertEquals(80_000L, engine.seekPositionMs)
        settings = SeriesSkipTimes(80L, 95L)
        engine.dispatchPosition(2_599_999L)
        assertFalse(controller.showNextEpisodeHint)
        engine.dispatchPosition(2_600_000L)
        assertTrue(controller.showNextEpisodeHint)
        controller.pause()
        assertFalse(controller.showNextEpisodeHint)
        controller.togglePlayPause()
        controller.seekTo(2_500_000L)
        assertFalse(controller.showNextEpisodeHint)
        engine.dispatchPosition(2_610_000L)
        assertEquals(EpisodeSwitchResult.Switched(episodes[1]), controller.advanceAutomatically(2_610_000L))
        assertEquals(80_000L, engine.seekPositionMs)
        assertEquals(EpisodeSwitchResult.Unavailable, controller.advanceAutomatically(2_610_000L))
        engine.duration = 2_880_000L
        engine.dispatchPosition(2_775_000L)
        assertTrue(controller.showNextEpisodeHint)
        assertEquals(EpisodeSwitchResult.Unavailable, controller.advanceAutomatically(2_775_000L))
        engine.dispatchPosition(2_785_000L)
        assertEquals(EpisodeSwitchResult.Switched(episodes[2]), controller.advanceAutomatically(2_785_000L))
        engine.dispatchPosition(2_875_000L)
        assertFalse(controller.showNextEpisodeHint)
    }

    @Test
    fun `natural completion can retry a failed early outro transition`() = runBlocking {
        val episodes = listOf(sampleEpisode(), sampleEpisode("second"))
        var nextEpisodeRequests = 0
        val repository = object : CatalogRepository by FakeCatalogRepository() {
            override suspend fun resolvePlayback(detail: VideoDetail, episode: Episode, forceRefresh: Boolean): Episode {
                if (++nextEpisodeRequests == 1) error("temporary network failure")
                return episode
            }
        }
        val engine = FakePlaybackEngine(duration = 120_000L)
        val controller = VideoPlaybackController(
            engine, repository, FakePlaybackSession(), skipIntro = { true },
            seriesSkipTimes = { SeriesSkipTimes(outroSeconds = 20L) }, animeRecoveryDelayMs = 0L)
        controller.prepare(sampleDetail(episodes), episodes.first())
        engine.dispatchPosition(100_000L)
        assertEquals(EpisodeSwitchResult.Failed, controller.advanceAutomatically(100_000L))
        controller.togglePlayPause()
        assertEquals(EpisodeSwitchResult.Unavailable, controller.advanceAutomatically(101_000L))
        engine.dispatchPosition(110_000L)
        assertTrue(controller.showNextEpisodeHint)
        engine.hasEnded = true
        assertEquals(EpisodeSwitchResult.Switched(episodes[1]), controller.advanceToNextEpisodeIfEnded())
        assertEquals(2, nextEpisodeRequests)
    }

    @Test
    fun `resume beats custom intro and normal end still warns when auto skip is disabled`() = runBlocking {
        val engine = FakePlaybackEngine(duration = 120_000L)
        var enabled = true
        val episodes = listOf(sampleEpisode(), sampleEpisode("second"))
        val controller = VideoPlaybackController(
            engine, FakeCatalogRepository(), FakePlaybackSession(),
            skipIntro = { enabled }, seriesSkipTimes = { SeriesSkipTimes(30L, 20L) }, animeRecoveryDelayMs = 0L)
        controller.loadEpisode(sampleDetail(episodes), episodes.first(), resumePositionMs = 12_000L)
        assertEquals(12_000L, engine.seekPositionMs)
        enabled = false
        engine.dispatchPosition(100_000L)
        assertFalse(controller.showNextEpisodeHint)
        assertEquals(EpisodeSwitchResult.Unavailable, controller.advanceAutomatically(100_000L))
        engine.dispatchPosition(110_000L)
        assertTrue(controller.showNextEpisodeHint)
        controller.setSleepTimer(SleepTimerOption.END_OF_EPISODE)
        assertFalse(controller.showNextEpisodeHint)
    }

    @Test
    fun `custom intro waits for known duration and overlapping settings fall back to server times`() = runBlocking {
        val engine = FakePlaybackEngine()
        val episodes = listOf(sampleEpisode().copy(opSecond = 10L, epSecond = 80L), sampleEpisode("second"))
        val controller = VideoPlaybackController(
            engine, FakeCatalogRepository(), FakePlaybackSession(),
            skipIntro = { true }, seriesSkipTimes = { SeriesSkipTimes(85L, 30L) }, animeRecoveryDelayMs = 0L)
        controller.loadEpisode(sampleDetail(episodes), episodes.first())
        assertEquals(0L, engine.seekPositionMs)
        assertFalse(controller.showNextEpisodeHint)
        engine.duration = 100_000L
        engine.dispatchState()
        assertEquals(10_000L, engine.seekPositionMs)
        engine.dispatchPosition(70_000L)
        assertTrue(controller.showNextEpisodeHint)
        assertEquals(EpisodeSwitchResult.Unavailable, controller.advanceAutomatically(70_000L))
        engine.dispatchPosition(80_000L)
        assertEquals(EpisodeSwitchResult.Switched(episodes[1]), controller.advanceAutomatically(80_000L))
    }

    private fun sampleDetail(episodes: List<Episode> = emptyList()) = VideoDetail(
        mediaKey = "video-1",
        title = "Sample video",
        coverUrl = "",
        videoType = 1,
        episodes = episodes,
    )

    private fun sampleEpisode(
        key: String = "episode-1",
        mediaUrl: String = "https://example.com/video.m3u8",
    ) = Episode(
        episodeKey = key,
        episodeTitle = "Episode 1",
        uniqueId = 1,
        mediaUrl = mediaUrl,
    )

    private class FakePlaybackEngine(
        override var currentPosition: Long = 0L,
        override var duration: Long = 0L,
    ) : PlaybackEngine {
        override var hasPlaybackError = false
        override var playbackHttpStatus: Int? = null
        override var isReady = true
        override var hasEnded = false
        override var isPlaying = false
        override var playWhenReady = false
        override var supportsSeeking = true
        var setMediaCalls = 0
        var releaseCalls = 0
        var seekPositionMs = 0L
        var onPrepare: () -> Unit = {}
        private val positionListeners = linkedSetOf<(Long) -> Unit>()
        private val stateListeners = linkedSetOf<() -> Unit>()
        private val seekListeners = linkedSetOf<() -> Unit>()
        private val firstFrameListeners = linkedSetOf<() -> Unit>()
        override var hasRenderedFirstFrame = false

        override fun setMediaUrl(mediaUrl: String) {
            setMediaCalls++
            hasEnded = false
            hasPlaybackError = false
            playbackHttpStatus = null
            hasRenderedFirstFrame = false
        }

        override fun addStateListener(listener: () -> Unit): () -> Unit {
            stateListeners += listener
            return { stateListeners -= listener }
        }

        fun dispatchState() = stateListeners.toList().forEach { it() }

        override fun addSeekListener(listener: () -> Unit): () -> Unit {
            seekListeners += listener
            return { seekListeners -= listener }
        }

        fun dispatchSeek() = seekListeners.toList().forEach { it() }

        override fun addFirstFrameListener(listener: () -> Unit): () -> Unit {
            firstFrameListeners += listener
            return { firstFrameListeners -= listener }
        }

        fun dispatchFirstFrame() {
            hasRenderedFirstFrame = true
            firstFrameListeners.toList().forEach { it() }
        }

        override fun prepare() = onPrepare()

        var savedResumeDurationMs = 0L
            private set

        override fun seekToResume(positionMs: Long, savedDurationMs: Long) {
            savedResumeDurationMs = savedDurationMs
            seekTo(positionMs)
        }

        override fun seekTo(positionMs: Long) {
            seekPositionMs = positionMs
            currentPosition = positionMs
        }

        override fun addPositionListener(listener: (Long) -> Unit): () -> Unit {
            positionListeners += listener
            return { positionListeners -= listener }
        }

        fun dispatchPosition(positionMs: Long) {
            currentPosition = positionMs
            positionListeners.toList().forEach { it(positionMs) }
        }

        override fun play() {
            isPlaying = true
            playWhenReady = true
        }

        override fun pause() {
            isPlaying = false
            playWhenReady = false
        }

        override fun attach(playerView: androidx.media3.ui.PlayerView) = Unit

        override fun detach() = Unit

        override fun release() {
            releaseCalls++
        }
    }

    private class FakePlaybackSession : PlaybackSession {
        var releaseCalls = 0

        override fun release() {
            releaseCalls++
        }
    }
}
