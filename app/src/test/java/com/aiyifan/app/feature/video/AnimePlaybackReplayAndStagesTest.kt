package com.aiyifan.app.feature.video

import androidx.media3.ui.PlayerView
import com.aiyifan.app.core.data.FakeCatalogRepository
import com.aiyifan.app.core.data.anime.AnimeBrowseMemory
import com.aiyifan.app.core.data.anime.AnimeLineKey
import com.aiyifan.app.core.data.anime.AnimePlaybackLine
import com.aiyifan.app.core.data.anime.AnimePlaybackSite
import com.aiyifan.app.core.data.anime.AnimePlaybackSources
import com.aiyifan.app.core.data.anime.AnimeStream
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimePlaybackReplayAndStagesTest {

    @Test
    fun `replaying playedLine skips Matching stage and starts directly at Resolving`() = runBlocking {
        val ep1 = Episode("bangumi:ep1", "第 1 集", 1, null)
        val detail = VideoDetail("bangumi:1001", "缓存重进测试", "", 2, episodes = listOf(ep1))
        val played = AnimePlaybackLine(AnimeLineKey("site-fast", "专线一"), "entry-1", matchedTitle = "缓存重进测试")
        val sources = StubAnimeSources().apply {
            savePlayedLine(detail.mediaKey, ep1.episodeKey, played)
        }
        val engine = StubEngine()
        val controller = VideoPlaybackController(
            engine = engine,
            repository = FakeCatalogRepository(),
            session = object : PlaybackSession { override fun release() = Unit },
            animeSources = sources,
            animeRecoveryDelayMs = 0L,
        )
        controller.openVideo(detail.mediaKey)
        val stages = mutableListOf<AnimePlaybackStage?>()
        val candidates = mutableListOf<AnimeLineKey?>()
        controller.addStateListener {
            val current = controller.animePlaybackStage
            if (stages.isEmpty() || stages.last() != current) stages += current
            candidates += controller.candidateAnimeLine?.key ?: controller.activeAnimeLine
        }
        stages.clear()
        candidates.clear()

        assertTrue(controller.loadEpisode(detail, ep1) is EpisodeSwitchResult.Switched)
        assertFalse("Played-line replay must skip Matching stage", AnimePlaybackStage.Matching in stages)
        assertEquals(listOf(AnimePlaybackStage.Resolving, AnimePlaybackStage.Buffering, null), stages)
        assertTrue(candidates.all { it == played.key })
        assertEquals(0, sources.siteLookups)
        controller.release()
    }

    @Test
    fun `replaying browseMemory skips Matching stage for subsequent episodes and clears on auto-line switch`() = runBlocking {
        val ep1 = Episode("bangumi:ep1", "第 1 集", 1, null)
        val ep2 = Episode("bangumi:ep2", "第 2 集", 2, null)
        val detail = VideoDetail("bangumi:1002", "手动绑定续播测试", "", 2, episodes = listOf(ep1, ep2))
        val boundEp2 = AnimePlaybackLine(AnimeLineKey("manual-site", "BD线路"), "manual-ep2", exactMatch = false, matchedTitle = "源站别名")
        val sources = StubAnimeSources().apply {
            saveBrowseMemory(
                detail.mediaKey,
                AnimeBrowseMemory(
                    siteId = "manual-site",
                    entryId = "sub-1",
                    entryTitle = "源站别名",
                    channel = "BD线路",
                    channelIndex = 0,
                    episodeIndex = 0,
                    anchorEpisodeKey = ep1.episodeKey,
                    anchorOrderIndex = 0,
                ),
            )
            replayedByEpisode[ep2.episodeKey] = boundEp2
        }
        val engine = StubEngine()
        val controller = VideoPlaybackController(
            engine = engine,
            repository = FakeCatalogRepository(),
            session = object : PlaybackSession { override fun release() = Unit },
            animeSources = sources,
            animeRecoveryDelayMs = 0L,
        )
        controller.openVideo(detail.mediaKey)
        val stages = mutableListOf<AnimePlaybackStage?>()
        controller.addStateListener {
            val current = controller.animePlaybackStage
            if (stages.isEmpty() || stages.last() != current) stages += current
        }
        stages.clear()

        assertTrue(controller.loadEpisode(detail, ep2) is EpisodeSwitchResult.Switched)
        assertFalse("Browse-memory replay must skip Matching stage", AnimePlaybackStage.Matching in stages)
        assertEquals(listOf(AnimePlaybackStage.Resolving, AnimePlaybackStage.Buffering, null), stages)
        assertEquals(0, sources.siteLookups)
        assertEquals(boundEp2.key, controller.activeAnimeLine)

        // 手动查找内部选集传 preserveBrowseMemory = true 时保留浏览记忆
        assertTrue(
            controller.switchAnimeLine(detail, ep2, boundEp2, preserveBrowseMemory = true) is EpisodeSwitchResult.Switched,
        )
        assertNotNull(sources.browseMemory(detail.mediaKey))

        // 在自动匹配页手动切换其他线路（默认 preserveBrowseMemory = false）则清除浏览记忆
        assertTrue(controller.switchAnimeLine(detail, ep2, sources.autoLine) is EpisodeSwitchResult.Switched)
        assertNull(sources.browseMemory(detail.mediaKey))
        controller.release()
    }

    @Test
    fun `distinguishes preparing video from mid-playback buffering and triggers slow buffering hint at 12s`() = runBlocking {
        var nowMs = 1_000L
        val ep1 = Episode("bangumi:ep1", "第 1 集", 1, null)
        val detail = VideoDetail("bangumi:1003", "缓冲提示测试", "", 2, episodes = listOf(ep1))
        val sources = StubAnimeSources()
        val engine = StubEngine(readyOnPrepare = false)
        val controller = VideoPlaybackController(
            engine = engine,
            repository = FakeCatalogRepository(),
            session = object : PlaybackSession { override fun release() = Unit },
            monotonicClock = { nowMs },
            animeSources = sources,
            animeRecoveryDelayMs = 0L,
        )
        controller.openVideo(detail.mediaKey)
        var preparingObserved = false
        controller.addStateListener {
            if (controller.isPreparingResolvedAnimeVideo) {
                preparingObserved = true
                assertFalse(controller.isMidPlaybackAnimeBuffering)
            }
        }
        engine.onPrepareHook = {
            engine.isReady = true
            engine.dispatchState()
        }
        assertTrue(controller.loadEpisode(detail, ep1) is EpisodeSwitchResult.Switched)
        assertTrue(preparingObserved)
        assertFalse(controller.isPreparingResolvedAnimeVideo)

        // 播放中途重新进入缓冲：前 11 秒不显示慢速提示，满 12 秒触发慢速换源提示
        engine.isBuffering = true
        controller.tickSleepTimer()
        assertTrue(controller.isMidPlaybackAnimeBuffering)
        assertFalse(controller.isSlowAnimeBuffering)

        nowMs += 11_000L
        controller.tickSleepTimer()
        assertFalse(controller.isSlowAnimeBuffering)

        nowMs += 1_500L
        var slowNotified = false
        controller.addStateListener { if (controller.isSlowAnimeBuffering) slowNotified = true }
        controller.tickSleepTimer()
        assertTrue(controller.isSlowAnimeBuffering)
        assertTrue(slowNotified)
        controller.release()
    }

    @Test
    fun `marks ResolveTimeout reason when single-source stream resolution exceeds timeout`() = runBlocking {
        val ep1 = Episode("bangumi:ep1", "第 1 集", 1, null)
        val detail = VideoDetail("bangumi:1004", "解析超时测试", "", 2, episodes = listOf(ep1))
        val sources = StubAnimeSources().apply {
            streamDelayMs = 200L
        }
        val controller = VideoPlaybackController(
            engine = StubEngine(),
            repository = FakeCatalogRepository(),
            session = object : PlaybackSession { override fun release() = Unit },
            animeSources = sources,
            animeResolveTimeoutMs = 30L,
            animeRecoveryDelayMs = 0L,
        )
        controller.openVideo(detail.mediaKey)

        val result = controller.switchAnimeLine(detail, ep1, sources.autoLine)
        assertEquals(EpisodeSwitchResult.Failed, result)
        assertEquals(AnimeFailureReason.ResolveTimeout, controller.animePlaybackFailure?.reason)
        controller.release()
    }

    @Test
    fun `switching from cached episode to uncached episode stops previous playback immediately even on failure`() = runBlocking {
        val ep1 = Episode("bangumi:ep1", "第 1 集", 1, null)
        val ep2 = Episode("bangumi:ep2", "第 2 集", 2, null)
        val detail = VideoDetail("bangumi:1005", "切集停播测试", "", 2, episodes = listOf(ep1, ep2))
        val sources = StubAnimeSources().apply {
            returnEmptyLines = true
        }
        val engine = StubEngine()
        val offlineEntry = OfflinePlaybackEntry("dl-ep1", detail, ep1, 0)
        val controller = VideoPlaybackController(
            engine = engine,
            repository = FakeCatalogRepository(),
            session = object : PlaybackSession { override fun release() = Unit },
            offlineCatalog = object : OfflinePlaybackCatalog {
                override fun get(id: String) = offlineEntry.takeIf { it.id == id }
                override fun completed(mediaKey: String) = if (mediaKey == detail.mediaKey) listOf(offlineEntry) else emptyList()
                override fun snapshot(mediaKey: String) = detail
            },
            animeSources = sources,
            animeRecoveryDelayMs = 0L,
        )
        controller.openVideo(detail.mediaKey)
        assertTrue(controller.loadEpisode(detail, ep1, startPlaying = true) is EpisodeSwitchResult.Switched)
        assertTrue(engine.isPlaying)
        assertEquals("dl-ep1", controller.activeSession?.offlineDownloadId)

        val result = controller.loadEpisode(detail, ep2)
        assertEquals(EpisodeSwitchResult.Failed, result)
        assertEquals(1, engine.clearMediaCalls)
        assertFalse("Old episode must be stopped when switching to another episode", engine.isPlaying)
        assertNull("Active session must not remain on episode 1 after episode 2 fails", controller.activeSession)
        assertEquals(ep2.episodeKey, controller.animePlaybackFailure?.episode?.episodeKey)
        controller.release()
    }

    private class StubAnimeSources : AnimePlaybackSources {
        val autoLine = AnimePlaybackLine(AnimeLineKey("auto-site", "主线路"), "auto-1")
        var siteLookups = 0
        var streamDelayMs = 0L
        var returnEmptyLines = false
        val replayedByEpisode = HashMap<String, AnimePlaybackLine>()
        private var preference: AnimeLineKey? = null
        private val played = HashMap<Pair<String, String>, AnimePlaybackLine>()
        private val memories = HashMap<String, AnimeBrowseMemory>()

        override suspend fun sites(): List<AnimePlaybackSite> = listOf(
            AnimePlaybackSite("auto-site", "自动测试源", tier = 0),
            AnimePlaybackSite("manual-site", "手动测试源", tier = 1),
        )

        override suspend fun lines(detail: VideoDetail, episode: Episode, siteId: String): List<AnimePlaybackLine> {
            siteLookups++
            if (returnEmptyLines) return emptyList()
            return if (siteId == "auto-site") listOf(autoLine) else emptyList()
        }

        override suspend fun stream(line: AnimePlaybackLine): AnimeStream? {
            if (streamDelayMs > 0) delay(streamDelayMs)
            return AnimeStream("https://cdn.example/${line.entryId}.m3u8")
        }

        override fun rememberedLine(mediaKey: String): AnimeLineKey? = preference
        override fun rememberLine(mediaKey: String, key: AnimeLineKey) { preference = key }
        override fun playedLine(mediaKey: String, episodeKey: String): AnimePlaybackLine? = played[mediaKey to episodeKey]
        override fun savePlayedLine(mediaKey: String, episodeKey: String, line: AnimePlaybackLine) {
            played[mediaKey to episodeKey] = line
        }
        override fun forgetPlayedLine(mediaKey: String, episodeKey: String, line: AnimePlaybackLine) {
            if (played[mediaKey to episodeKey] == line) played.remove(mediaKey to episodeKey)
        }
        override fun browseMemory(mediaKey: String): AnimeBrowseMemory? = memories[mediaKey]
        override fun saveBrowseMemory(mediaKey: String, memory: AnimeBrowseMemory) { memories[mediaKey] = memory }
        override fun clearBrowseMemory(mediaKey: String) { memories.remove(mediaKey) }
        override suspend fun replayBrowseMemory(detail: VideoDetail, episode: Episode): AnimePlaybackLine? =
            if (memories.containsKey(detail.mediaKey)) replayedByEpisode[episode.episodeKey] else null
    }

    private class StubEngine(private val readyOnPrepare: Boolean = true) : PlaybackEngine {
        override var isPlaying = false
        override var playWhenReady = false
        override var isReady = readyOnPrepare
        override var isBuffering = false
        override var currentPosition = 0L
        override var duration = 60_000L
        var onPrepareHook: () -> Unit = {}
        var clearMediaCalls = 0
        private val stateListeners = linkedSetOf<() -> Unit>()

        override fun setMediaUrl(mediaUrl: String) = Unit
        override fun setOfflineMedia(downloadId: String) = Unit
        override fun clearMedia() {
            clearMediaCalls++
            isPlaying = false
            playWhenReady = false
        }
        override fun prepare() {
            if (readyOnPrepare) isReady = true
            onPrepareHook()
        }
        override fun seekTo(positionMs: Long) { currentPosition = positionMs }
        override fun addPositionListener(listener: (Long) -> Unit): () -> Unit = {}
        override fun addStateListener(listener: () -> Unit): () -> Unit {
            stateListeners += listener
            return { stateListeners -= listener }
        }
        fun dispatchState() = stateListeners.toList().forEach { it() }
        override fun play() { isPlaying = true; playWhenReady = true }
        override fun pause() { isPlaying = false; playWhenReady = false }
        override fun attach(playerView: PlayerView) = Unit
        override fun detach() = Unit
        override fun release() = Unit
    }
}
