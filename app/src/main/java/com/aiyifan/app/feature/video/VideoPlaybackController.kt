package com.aiyifan.app.feature.video

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn as AndroidxOptIn
import androidx.core.net.toUri
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.common.MediaItem
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionParameters
import com.aiyifan.app.core.download.OfflineDownloadRepository
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.common.util.Util
import com.aiyifan.app.core.download.DownloadMetadata
import com.aiyifan.app.core.media.HlsAdFilter
import com.aiyifan.app.core.media.HlsAdPlaylistParserFactory
import com.aiyifan.app.core.media.HlsAdTimeline
import androidx.media3.session.MediaSession
import androidx.media3.ui.PlayerView
import com.aiyifan.app.core.data.CatalogRepository
import com.aiyifan.app.core.data.anime.AnimeLineKey
import com.aiyifan.app.core.data.anime.AnimePlaybackLine
import com.aiyifan.app.core.data.anime.AnimePlaybackSources
import com.aiyifan.app.core.data.anime.AnimeSourceKey
import com.aiyifan.app.core.data.anime.XIFAN_SOURCE_ID
import com.aiyifan.app.core.data.anime.AnimeSourceUnavailable
import com.aiyifan.app.core.data.anime.AnimeConfigMissing
import com.aiyifan.app.core.data.anime.AnimeHttpException
import com.aiyifan.app.core.data.anime.isAnimeKey
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.ui.PlaybackScreenAwakeController
import com.aiyifan.app.core.ui.ScreenOffPlaybackObserver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.jsoup.HttpStatusException

interface PlaybackEngine {
    val isPlaying: Boolean
    val playWhenReady: Boolean get() = isPlaying
    val isReady: Boolean get() = true
    val hasEnded: Boolean get() = false
    val currentPosition: Long
    val duration: Long

    val hasPlaybackError: Boolean get() = false
    val playbackHttpStatus: Int? get() = null
    val hasRenderedFirstFrame: Boolean get() = false
    val isAudioPlaying: Boolean get() = false
    val isBuffering: Boolean get() = false
    val supportsSeeking: Boolean get() = true

    fun setOfflineMedia(downloadId: String) { error("Offline playback is unavailable") }

    fun setMediaUrl(mediaUrl: String)
    fun setMediaUrl(mediaUrl: String, headers: Map<String, String>, mimeType: String?) = setMediaUrl(mediaUrl)
    fun setMediaUrl(mediaUrl: String, headers: Map<String, String>, mimeType: String?, anime: Boolean) =
        setMediaUrl(mediaUrl, headers, mimeType)
    fun seekToResume(positionMs: Long, savedDurationMs: Long) = seekTo(positionMs)

    fun prepare()

    fun seekTo(positionMs: Long)

    fun addPositionListener(listener: (Long) -> Unit): () -> Unit
    fun addStateListener(listener: () -> Unit): () -> Unit = {}
    fun addFirstFrameListener(listener: () -> Unit): () -> Unit = {}
    fun addSeekListener(listener: () -> Unit): () -> Unit = {}

    fun play()

    fun pause()
    fun clearMedia() = pause()

    fun attach(playerView: PlayerView)

    fun detach()

    fun setListening(enabled: Boolean) = Unit

    fun release()
}

interface PlaybackSession {
    fun release()
}

data class ActivePlaybackSession(
    val detail: VideoDetail,
    val episode: Episode,
    val offlineDownloadId: String? = null,
)

sealed interface EpisodeSwitchResult {
    data class Switched(val episode: Episode) : EpisodeSwitchResult

    data object Unavailable : EpisodeSwitchResult

    data object Failed : EpisodeSwitchResult
}

internal enum class AnimeFailureReason {
    ConfigMissing,
    NoPlayableSource,
    ResolveTimeout,
    StartupFailed,
}

internal data class AnimePlaybackFailure(
    val episode: Episode,
    val resumePositionMs: Long,
    val noSource: Boolean,
    val configMissing: Boolean = false,
    val sourceId: String? = null,
    val previousLine: AnimeLineKey? = null,
    val savedDurationMs: Long = 0L,
    val reason: AnimeFailureReason = when {
        configMissing -> AnimeFailureReason.ConfigMissing
        noSource -> AnimeFailureReason.NoPlayableSource
        else -> AnimeFailureReason.StartupFailed
    },
    val detail: VideoDetail? = null,
)

internal enum class AnimePlaybackStage { Matching, Resolving, Buffering }

class VideoPlaybackController internal constructor(
    private val engine: PlaybackEngine,
    private val repository: CatalogRepository,
    private val session: PlaybackSession,
    private val canPlay: () -> Boolean = { true },
    private val autoAdvance: () -> Boolean = { true },
    private val skipIntro: () -> Boolean = { false },
    private val clock: () -> Long = System::currentTimeMillis,
    private val offlineCatalog: OfflinePlaybackCatalog? = null,
    private val monotonicClock: () -> Long = { System.nanoTime() / 1_000_000L },
    private val seriesSkipTimes: (String) -> SeriesSkipTimes = { SeriesSkipTimes() },
    private val animeSources: AnimePlaybackSources? = null,
    private val animeStartupTimeoutMs: Long = 10_000L,
    private val animeResolveTimeoutMs: Long = 20_000L,
    animeRecoveryDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val animeRecoveryDelayMs: Long = 1_000L,
) {
    private data class PlaybackSnapshot(
        val session: ActivePlaybackSession,
        val position: Long,
        val shouldPlay: Boolean,
    )

    private data class ListeningSessionSnapshot(
        val session: ActivePlaybackSession,
        val position: Long,
        val shouldPlay: Boolean,
        val animeLine: AnimeLineKey?,
        val playedLine: PlayedLine?,
        val playedLineSaved: Boolean,
    )

    private var animeStartup: CompletableDeferred<Boolean>? = null
    private val animeRecoveryScope = CoroutineScope(animeRecoveryDispatcher + SupervisorJob())
    private var animeRecoveryJob: Job? = null
    private var animeQuery: AnimeSourceQuery? = null
    private var testingAnimeMedia = false
    private data class PlayedLine(
        val mediaKey: String,
        val episodeKey: String,
        val line: AnimePlaybackLine,
        val revision: Long?,
        val explicit: Boolean = false,
    )
    private var activePlayedLine: PlayedLine? = null
    private var playedLineSaved = false
    private var animeLoadingStage: AnimePlaybackStage? = null
    private var midBufferingSinceMs: Long? = null
    private var slowBufferingNotified = false
    internal var candidateAnimeLine: AnimePlaybackLine? = null
        private set
    internal var fallbackAttemptCount: Int = 0
        private set
    internal val activeAnimeSourceQuery: AnimeSourceQuery?
        get() = animeQuery?.takeIf { it.isOpen }
    internal val currentAnimeLineDetail: AnimePlaybackLine?
        get() = candidateAnimeLine ?: activePlayedLine?.line?.takeIf { it.key == activeAnimeLine }
    internal val isPreparingResolvedAnimeVideo: Boolean
        get() = animeLoadingStage == AnimePlaybackStage.Buffering
    internal val isMidPlaybackAnimeBuffering: Boolean
        get() = animeLoadingStage == null && !released && !isOffline && activeAnimeLine != null && engine.isBuffering
    internal val isSlowAnimeBuffering: Boolean
        get() {
            val started = midBufferingSinceMs ?: return false
            return isMidPlaybackAnimeBuffering && monotonicClock() - started >= SLOW_BUFFERING_THRESHOLD_MS
        }
    internal val animePlaybackStage: AnimePlaybackStage?
        get() = animeLoadingStage ?: AnimePlaybackStage.Buffering.takeIf { isMidPlaybackAnimeBuffering }
    internal var isManualAnimeSwitch = false
        private set
    internal var activeAnimeLine: AnimeLineKey? = null
        private set
    private val sleepTimer = SleepTimer(monotonicClock)
    private var stoppedForSleep = false
    private var removeTimerTicker: (() -> Unit)? = null
    val sleepTimerState: SleepTimerState get() = sleepTimer.state

    fun setSleepTimer(option: SleepTimerOption) {
        if (released) return
        sleepTimer.set(option, activeDetail?.mediaKey, activeEpisode?.episodeKey)
        notifyState()
    }

    /** Called independently of engine progress, including while paused or buffering. */
    fun tickSleepTimer() {
        if (released) return
        if (consumeSleepExpiry()) return
        refreshMidBufferingClock()
        val becameSlow = isSlowAnimeBuffering && !slowBufferingNotified
        if (becameSlow) slowBufferingNotified = true
        if (sleepTimer.state.option != SleepTimerOption.OFF || becameSlow) notifyState()
    }

    private fun refreshMidBufferingClock() {
        if (isMidPlaybackAnimeBuffering) {
            if (midBufferingSinceMs == null) {
                midBufferingSinceMs = monotonicClock()
                slowBufferingNotified = false
            }
        } else {
            midBufferingSinceMs = null
            slowBufferingNotified = false
        }
    }

    private fun consumeSleepExpiry(): Boolean {
        if (!sleepTimer.consumeExpiry(activeDetail?.mediaKey, activeEpisode?.episodeKey, engine.hasEnded)) return false
        // Latch before pause/notification: engine and UI callbacks may be synchronous/reentrant.
        stoppedForSleep = true
        pause()
        return true
    }

    var wasOfflineDownloadRemoved: Boolean = false
        private set
    var selectionToken: Long = 0L
        private set
    private var offlineLoadFailed = false
    private var activeOfflineDownloadId: String? = null
    private val failedLocalDownloadIds = mutableSetOf<String>()
    private var offlineSession = false
    var requestedOfflineDownloadId: String? = null
        private set
    val isOffline: Boolean get() = offlineSession
    val hasOfflinePlaybackError: Boolean get() = offlineLoadFailed || activeOfflineDownloadId != null && engine.hasPlaybackError
    val hasPlaybackError: Boolean get() = !released && (engine.hasPlaybackError || hasOfflinePlaybackError)

    private var activeDetail: VideoDetail? = null
    private var activeEpisode: Episode? = null
    private var activeSkipTimes = SeriesSkipTimes()
    private var pendingInitialIntro = false
    private var released = false
    private var paused = false
    private var replacingMedia = false
    private var endedAdvanceEpisodeKey: String? = null
    private var automaticAdvanceAtEnd = false
    private var requestVersion = 0L
    private var lastSaveAt = 0L
    private var seekPreview: SeekPreview? = null
    private var lastPlayWhenReady = engine.playWhenReady
    private val stateListeners = linkedSetOf<() -> Unit>()
    private var screenObserver: ScreenOffPlaybackObserver? = null
    var isLoading: Boolean = false
        private set
    var pendingEpisode: Episode? = null
        private set
    internal var animePlaybackFailure: AnimePlaybackFailure? = null
        private set
    var hasOverlayOwner: Boolean = false
    var requestedMediaKey: String? = null
        private set
    val playWhenReady: Boolean get() = !released && engine.playWhenReady
    internal var listeningId: String? = null
        private set
    internal val isListening: Boolean get() = !released && listeningId != null
    internal val canStartListening: Boolean
        get() = isPrepared && engine.isReady && !isLoading && !hasPlaybackError &&
            !hasOverlayOwner && !isListening
    internal val mediaSession: MediaSession? get() = (session as? Media3PlaybackSession)?.mediaSession

    private fun canStartPlayback() = isListening || canPlay()

    internal fun beginListening(id: String, selection: Long): Boolean {
        if (selection != selectionToken || !canStartListening) return false
        listeningId = id
        engine.detach()
        engine.setListening(true)
        notifyState()
        return true
    }

    internal fun endListening(id: String): Boolean {
        if (!isListening || listeningId != id) return false
        listeningId = null
        engine.setListening(false)
        if (!canPlay()) pause() else notifyState()
        return true
    }

    internal fun onScreenOff() {
        if (!isListening) pause()
    }

    private val removeStateListener = engine.addStateListener {
        if (!replacingMedia && !released) {
            if (testingAnimeMedia) {
                settleAnimeStartup()
                return@addStateListener
            }
            if (consumeSleepExpiry()) return@addStateListener
            if (engine.hasPlaybackError && !offlineSession) {
                activeOfflineDownloadId?.let(failedLocalDownloadIds::add)
            }
            if (engine.hasPlaybackError && recoverAnimePlayback()) return@addStateListener
            if (engine.playWhenReady && !lastPlayWhenReady) stoppedForSleep = false
            // Leaving the ended state (for example, replaying after a failed request)
            // starts a new completion attempt without retrying repeated ended callbacks.
            if (!engine.hasEnded && automaticAdvanceAtEnd) {
                endedAdvanceEpisodeKey = null
                automaticAdvanceAtEnd = false
            }
            applyPendingIntro()
            if (engine.playWhenReady && !canStartPlayback()) pause()
            else {
                if (lastPlayWhenReady != engine.playWhenReady) paused = !engine.playWhenReady
                lastPlayWhenReady = engine.playWhenReady
                if (!engine.playWhenReady || engine.hasEnded) saveHistory()
                if (isListening && engine.isAudioPlaying) rememberRenderedAnimeLine()
                notifyState()
            }
        }
    }
    private val removeFirstFrameListener = engine.addFirstFrameListener { rememberRenderedAnimeLine() }
    private val removeProgressListener = engine.addPositionListener {
        if (testingAnimeMedia) return@addPositionListener
        applyPendingIntro()
        if (clock() - lastSaveAt >= 5_000L) saveHistory()
    }
    private val removeSeekListener = engine.addSeekListener {
        if (!replacingMedia && !testingAnimeMedia) {
            pendingInitialIntro = false
            saveHistory()
            notifyState()
        }
    }

    /** Claims this shared controller when navigating between two video pages. */
    fun openVideo(mediaKey: String, offlineDownloadId: String? = null) {
        if (requestedMediaKey == mediaKey && requestedOfflineDownloadId == offlineDownloadId) return
        listeningId?.let(::endListening)
        selectionToken++
        val sourceChanged = requestedOfflineDownloadId != offlineDownloadId
        sleepTimer.onSelection(mediaKey, null)
        saveHistory()
        seekPreview = null
        requestVersion++
        animeRecoveryJob?.cancel()
        animeRecoveryJob = null
        animeQuery?.close()
        animeQuery = null
        isLoading = false
        pendingEpisode = null
        endedAdvanceEpisodeKey = null
        automaticAdvanceAtEnd = false
        pendingInitialIntro = false
        requestedMediaKey = mediaKey
        requestedOfflineDownloadId = offlineDownloadId
        offlineSession = offlineDownloadId != null
        offlineLoadFailed = false
        wasOfflineDownloadRemoved = false
        failedLocalDownloadIds.clear()
        animePlaybackFailure = null
        animeStartup?.complete(false)
        animeStartup = null
        testingAnimeMedia = false
        animeLoadingStage = null
        candidateAnimeLine = null
        fallbackAttemptCount = 0
        midBufferingSinceMs = null
        slowBufferingNotified = false
        activePlayedLine = null
        isManualAnimeSwitch = false
        activeAnimeLine = null
        if (activeDetail?.mediaKey != mediaKey || sourceChanged) {
            replacingMedia = true
            engine.pause()
            lastPlayWhenReady = false
            replacingMedia = false
            paused = stoppedForSleep || !canPlay()
            activeDetail = null
            activeEpisode = null
            activeOfflineDownloadId = null
        }
    }

    /**
     * 联网时将从离线入口秒开的会话无缝升级为在线会话：
     * 保留当前正在播放的本地离线缓存（不中断播放），同时更新完整剧集详情并解除纯离线锁定。
     */
    fun promoteOfflineToOnline(fullDetail: VideoDetail): Boolean {
        if (released || !offlineSession) return false
        if (requestedMediaKey != fullDetail.mediaKey) return false
        val currentDetail = activeDetail
        if (currentDetail != null && currentDetail.mediaKey != fullDetail.mediaKey) return false
        val currentEp = activeEpisode
        if (currentEp != null && fullDetail.episodes.none { it.episodeKey == currentEp.episodeKey }) return false
        offlineSession = false
        requestedOfflineDownloadId = null
        activeDetail = fullDetail
        if (currentEp != null) {
            val matched = fullDetail.episodes.first { it.episodeKey == currentEp.episodeKey }
            activeEpisode = matched.copy(
                mediaUrl = currentEp.mediaUrl ?: matched.mediaUrl,
                playbackHeaders = currentEp.playbackHeaders.ifEmpty { matched.playbackHeaders },
                playbackMimeType = currentEp.playbackMimeType ?: matched.playbackMimeType,
            )
        }
        notifyState()
        return true
    }

    val isPrepared: Boolean
        get() = !released && activeDetail != null && activeEpisode != null

    val isReleased: Boolean
        get() = released

    val isPlaying: Boolean
        get() = isPrepared && engine.isPlaying

    val currentPositionMs: Long
        get() = if (released) 0L else engine.currentPosition.coerceAtLeast(0L)

    val durationMs: Long
        get() = if (released) 0L else engine.duration.coerceAtLeast(0L)

    val canSeek: Boolean
        get() = isPrepared && !isLoading && engine.isReady && durationMs > 0L

    internal val supportsSeeking: Boolean
        get() = !released && engine.supportsSeeking

    internal val seekPreviewSource: SeekPreviewSource?
        get() = (engine as? Media3PlaybackEngine)?.seekPreviewSource

    val isPlaybackEnded: Boolean
        get() = isPrepared && engine.hasEnded &&
            (requestedMediaKey == null || requestedMediaKey == activeDetail?.mediaKey)

    val activeSession: ActivePlaybackSession?
        get() = activeDetail?.let { detail ->
            activeEpisode?.let { episode -> ActivePlaybackSession(detail, episode, activeOfflineDownloadId) }
        }

    fun prepare(
        detail: VideoDetail,
        episode: Episode,
        startPositionMs: Long = 0L,
        shouldPlay: Boolean = true,
        offlineDownloadId: String? = null,
    ): Boolean = prepareEpisode(detail, episode, startPositionMs, shouldPlay, offlineDownloadId, applyIntro = false)

    private fun prepareEpisode(
        detail: VideoDetail,
        episode: Episode,
        startPositionMs: Long,
        shouldPlay: Boolean = true,
        offlineDownloadId: String? = null,
        applyIntro: Boolean = true,
        savedDurationMs: Long = 0L,
    ): Boolean {
        val mediaUrl = episode.mediaUrl?.trim().orEmpty()
        if (released || (offlineDownloadId == null && mediaUrl.isBlank())) {
            // 空地址是上游数据问题（部分标题没有可播源）。诊断里记一笔，
            // 否则 SUMMARY 会停在 playUrlResolved，看起来像卡住。
            if (playbackTraceOn() && offlineDownloadId == null && mediaUrl.isBlank()) {
                playbackTraceMark("noMediaUrl")
                playbackTraceFinish()
            }
            return false
        }
        consumeSleepExpiry()
        sleepTimer.onSelection(detail.mediaKey, episode.episodeKey)
        saveHistory()
        seekPreview = null
        requestVersion++
        isLoading = false
        pendingEpisode = null
        endedAdvanceEpisodeKey = null
        automaticAdvanceAtEnd = false
        replacingMedia = true
        try {
            if (playbackTraceOn()) playbackTraceMark("prepareBegin")
            if (offlineDownloadId == null) {
                engine.setMediaUrl(mediaUrl, episode.playbackHeaders, episode.playbackMimeType, detail.mediaKey.isAnimeKey())
            } else engine.setOfflineMedia(offlineDownloadId)
            if (playbackTraceOn()) playbackTraceMark("mediaSourceSet")
            activeOfflineDownloadId = offlineDownloadId
            if (offlineDownloadId != null) {
                activeAnimeLine = null
                activePlayedLine = null
                playedLineSaved = false
                animePlaybackFailure = null
                if (offlineSession) requestedOfflineDownloadId = offlineDownloadId
            }
            offlineLoadFailed = false
            activeDetail = detail
            activeEpisode = episode
            activeSkipTimes = seriesSkipTimes(detail.mediaKey)
            val autoSkip = applyIntro && skipIntro()
            pendingInitialIntro = autoSkip && startPositionMs <= 0L && activeSkipTimes.introSeconds > 0L
            engine.prepare()
            if (playbackTraceOn()) playbackTraceMark("prepareCalled")
            if (pendingInitialIntro) {
                applyPendingIntro()
            } else {
                val positionMs = AutoSkipPolicy.initialPositionMs(startPositionMs, episode.opSecond, autoSkip)
                if (positionMs > 0L) engine.seekToResume(positionMs, savedDurationMs)
            }
            if (shouldPlay && !paused && !stoppedForSleep && canStartPlayback()) engine.play() else engine.pause()
            paused = !engine.playWhenReady
            lastPlayWhenReady = engine.playWhenReady
            lastSaveAt = clock()
        } finally {
            replacingMedia = false
        }
        notifyState()
        return true
    }

    private fun applyPendingIntro() {
        if (!pendingInitialIntro || !engine.isReady || durationMs <= 0L) return
        pendingInitialIntro = false
        val episode = activeEpisode ?: return
        if (!skipIntro() || engine.hasEnded) return
        val introMs = episodeTimes(episode).introMs
        if (introMs > 0L) engine.seekTo(introMs)
    }

    private fun episodeTimes(episode: Episode) =
        AutoSkipPolicy.episodeTimes(durationMs, episode.opSecond, episode.epSecond, activeSkipTimes)

    fun attach(playerView: PlayerView) {
        if (!released && !isListening) engine.attach(playerView)
    }

    fun detach() {
        engine.detach()
    }

    fun togglePlayPause() {
        if (!isPrepared) return

        if (engine.playWhenReady) {
            pause()
        } else if (canStartPlayback()) {
            paused = false
            stoppedForSleep = false
            engine.play()
            notifyState()
        }
    }

    fun pause() {
        if (released) return
        paused = true
        lastPlayWhenReady = false
        engine.pause()
        saveHistory()
        notifyState()
    }

    internal fun replayCurrentEpisode(): Boolean {
        if (!isPlaybackEnded || hasPlaybackError || isLoading) return false
        val (detail, episode) = activeSession ?: return false
        // Replay the loaded source at the configured intro boundary.
        activeSkipTimes = seriesSkipTimes(detail.mediaKey)
        seekTo(if (skipIntro()) episodeTimes(episode).introMs else 0L)
        if (!playWhenReady) togglePlayPause()
        return true
    }

    fun seekTo(positionMs: Long) {
        if (isPrepared) {
            seekPreview = null
            pendingInitialIntro = false
            engine.seekTo(positionMs.coerceAtLeast(0L))
            saveHistory()
        }
    }

    internal fun beginSeekPreview(): SeekPreview? {
        if (!canSeek || !supportsSeeking || hasPlaybackError || seekPreview?.isActive == true) return null
        return SeekPreview(currentPositionMs, requestVersion).also {
            seekPreview = it
            if (playWhenReady) pause()
        }
    }

    internal inner class SeekPreview(private val startPositionMs: Long, private val version: Long) {
        var settledPositionMs: Long? = null
            private set
        val isActive: Boolean get() = settledPositionMs == null

        private fun canMove(): Boolean = seekPreview === this && isActive && version == requestVersion &&
            isPrepared && supportsSeeking && !isLoading && !hasPlaybackError && durationMs > 0L

        fun moveTo(positionMs: Long) {
            if (!canMove()) return
            pendingInitialIntro = false
            val target = positionMs.coerceIn(0L, durationMs - 1L)
            if (target != currentPositionMs) engine.seekTo(target)
        }

        fun finish(positionMs: Long?) {
            if (seekPreview !== this || !isActive) return
            val canCommit = positionMs != null && canMove()
            moveTo(positionMs ?: startPositionMs)
            if (seekPreview !== this) return
            settledPositionMs = currentPositionMs
            if (canCommit) persistHistory()
        }
    }

    fun seekBy(offsetMs: Long) {
        if (!canSeek) return
        val duration = durationMs
        val position = currentPositionMs.coerceIn(0L, duration)
        seekTo(position + offsetMs.coerceIn(-position, duration - position))
    }

    private fun adjacentEpisode(detail: VideoDetail, episode: Episode, offset: Int): Episode? {
        val episodes = detail.episodes
        val activeIndex = episodes.indexOfFirst { it.episodeKey == episode.episodeKey }
        return if (activeIndex < 0) null else episodes.getOrNull(activeIndex + offset)
    }

    suspend fun switchEpisode(offset: Int): EpisodeSwitchResult {
        val (detail, episode) = activeSession ?: return EpisodeSwitchResult.Unavailable
        if (offset != -1 && offset != 1) return EpisodeSwitchResult.Unavailable
        val targetEpisode = adjacentEpisode(detail, episode, offset) ?: return EpisodeSwitchResult.Unavailable
        return loadEpisode(detail, targetEpisode)
    }

    private fun adjacentListeningDownload(current: ActivePlaybackSession, offset: Int): OfflinePlaybackEntry? {
        val completed = offlineCatalog?.completed(current.detail.mediaKey).orEmpty().associateBy { it.episode.episodeKey }
        val downloads = current.detail.episodes.mapNotNull { completed[it.episodeKey] }
        val index = downloads.indexOfFirst { it.episode.episodeKey == current.episode.episodeKey }
        return if (index < 0) null else downloads.getOrNull(index + offset)
    }

    internal fun canSwitchListeningEpisode(offset: Int): Boolean {
        if (!isListening || isLoading || (offset != -1 && offset != 1)) return false
        val current = activeSession
        if (current != null) {
            return if (isOffline) adjacentListeningDownload(current, offset) != null
            else adjacentEpisode(current.detail, current.episode, offset) != null
        }
        val failure = animePlaybackFailure?.takeIf { it.detail?.mediaKey == requestedMediaKey } ?: return false
        val detail = failure.detail ?: return false
        return !isOffline && adjacentEpisode(detail, failure.episode, offset) != null
    }

    internal suspend fun switchListeningEpisode(offset: Int): EpisodeSwitchResult {
        if (!canSwitchListeningEpisode(offset)) return EpisodeSwitchResult.Unavailable
        if (!isOffline) {
            if (activeSession != null) return switchEpisode(offset)
            val failure = animePlaybackFailure?.takeIf { it.detail?.mediaKey == requestedMediaKey }
                ?: return EpisodeSwitchResult.Unavailable
            val detail = failure.detail ?: return EpisodeSwitchResult.Unavailable
            val targetEpisode = adjacentEpisode(detail, failure.episode, offset)
                ?: return EpisodeSwitchResult.Unavailable
            return loadEpisode(detail, targetEpisode, startPlaying = true)
        }
        val current = activeSession ?: return EpisodeSwitchResult.Unavailable
        val download = adjacentListeningDownload(current, offset) ?: return EpisodeSwitchResult.Unavailable
        return loadOfflineDownload(download.id)
    }

    internal suspend fun selectListeningEpisode(episode: Episode): EpisodeSwitchResult {
        if (!isListening || isLoading) return EpisodeSwitchResult.Unavailable
        val active = activeSession
        val failure = animePlaybackFailure?.takeIf { it.detail?.mediaKey == requestedMediaKey }
        val detail = active?.detail ?: failure?.detail ?: return EpisodeSwitchResult.Unavailable
        val canonicalEpisode = detail.episodes.firstOrNull {
            it.episodeKey == episode.episodeKey && it.uniqueId == episode.uniqueId
        } ?: return EpisodeSwitchResult.Unavailable
        if (detail.mediaKey != requestedMediaKey ||
            detail.episodes.none { it.episodeKey == canonicalEpisode.episodeKey }
        ) return EpisodeSwitchResult.Unavailable
        if (active?.episode?.episodeKey == canonicalEpisode.episodeKey) {
            return EpisodeSwitchResult.Switched(active.episode)
        }
        val snapshot = listeningSessionSnapshot()
        val result = if (isOffline) {
            val download = offlineCatalog?.completed(detail.mediaKey)
                ?.firstOrNull { it.episode.episodeKey == canonicalEpisode.episodeKey }
                ?: return EpisodeSwitchResult.Unavailable
            loadOfflineDownload(download.id)
        } else {
            loadEpisode(detail, canonicalEpisode, startPlaying = true)
        }
        if (result !is EpisodeSwitchResult.Switched) {
            snapshot?.let(::restoreListeningSession)
        }
        return result
    }

    private fun listeningSessionSnapshot(): ListeningSessionSnapshot? = activeSession?.let { session ->
        ListeningSessionSnapshot(
            session = session,
            position = currentPositionMs,
            shouldPlay = playWhenReady,
            animeLine = activeAnimeLine,
            playedLine = activePlayedLine,
            playedLineSaved = playedLineSaved,
        )
    }

    private fun restoreListeningSession(snapshot: ListeningSessionSnapshot) {
        if (released || isLoading) return
        val current = activeSession
        if (current?.detail?.mediaKey == snapshot.session.detail.mediaKey &&
            current.episode.episodeKey == snapshot.session.episode.episodeKey
        ) return
        animePlaybackFailure = null
        sleepTimer.onSelection(snapshot.session.detail.mediaKey, snapshot.session.episode.episodeKey)
        replacingMedia = true
        try {
            engine.clearMedia()
        } finally {
            replacingMedia = false
        }
        paused = !snapshot.shouldPlay
        val restored = runCatching {
            prepareEpisode(
                detail = snapshot.session.detail,
                episode = snapshot.session.episode,
                startPositionMs = snapshot.position,
                shouldPlay = snapshot.shouldPlay,
                offlineDownloadId = snapshot.session.offlineDownloadId,
                applyIntro = false,
            )
        }.getOrDefault(false)
        activeAnimeLine = snapshot.animeLine
        activePlayedLine = snapshot.playedLine
        playedLineSaved = snapshot.playedLineSaved
        if (!restored) {
            activeDetail = null
            activeEpisode = null
            activeOfflineDownloadId = null
            activeAnimeLine = null
            activePlayedLine = null
        }
        notifyState()
    }

    suspend fun advanceToNextEpisodeIfEnded(): EpisodeSwitchResult = advanceAutomatically()

    private data class AutomaticTransition(
        val session: ActivePlaybackSession,
        val next: Episode,
        val downloadId: String?,
        val outroStartMs: Long?,
    )

    private fun automaticTransition(): AutomaticTransition? {
        if (released || replacingMedia || isLoading || stoppedForSleep || paused || !autoAdvance() ||
            sleepTimer.state.option == SleepTimerOption.END_OF_EPISODE
        ) return null
        val session = activeSession ?: return null
        val alreadyAttempted = endedAdvanceEpisodeKey == session.episode.episodeKey
        if (alreadyAttempted && automaticAdvanceAtEnd) return null
        val listeningDownload = if (isListening && isOffline) adjacentListeningDownload(session, 1) ?: return null else null
        val next = listeningDownload?.episode ?: adjacentEpisode(session.detail, session.episode, 1) ?: return null
        val downloadId = listeningDownload?.id ?: if (isOffline) {
            offlineCatalog?.completed(session.detail.mediaKey)
                ?.firstOrNull { it.episode.episodeKey == next.episodeKey }?.id ?: return null
        } else null
        // After a failed early switch, give natural completion its own attempt.
        val outroStartMs = if (!alreadyAttempted && skipIntro()) episodeTimes(session.episode).outroStartMs else null
        return AutomaticTransition(session, next, downloadId, outroStartMs)
    }

    val showNextEpisodeHint: Boolean
        get() {
            if (!isPlaying || !engine.isReady || pendingInitialIntro) return false
            val transition = automaticTransition() ?: return false
            val remainingMs = (transition.outroStartMs ?: durationMs) - currentPositionMs
            return remainingMs in 1L..10_000L
        }

    /** Single automatic transition gate shared by every playback surface and outro skipping. */
    suspend fun advanceAutomatically(positionMs: Long? = null): EpisodeSwitchResult {
        if (consumeSleepExpiry()) return EpisodeSwitchResult.Unavailable
        val transition = automaticTransition() ?: return EpisodeSwitchResult.Unavailable
        val ended = isPlaybackEnded
        val skipOutro = positionMs != null && engine.isPlaying && engine.isReady && !pendingInitialIntro &&
            transition.outroStartMs?.let { minOf(positionMs, currentPositionMs) >= it } == true
        if (!ended && !skipOutro) return EpisodeSwitchResult.Unavailable
        val current = transition.session.episode
        endedAdvanceEpisodeKey = current.episodeKey
        automaticAdvanceAtEnd = ended
        return try {
            val result = if (transition.downloadId != null) loadOfflineDownload(transition.downloadId)
            else loadEpisode(transition.session.detail, transition.next)
            result.also {
                if (result is EpisodeSwitchResult.Failed) {
                    pause()
                    // Keep the failed transition retryable after the player is paused.
                    paused = false
                }
            }
        } catch (error: CancellationException) {
            if (endedAdvanceEpisodeKey == current.episodeKey) {
                endedAdvanceEpisodeKey = null
                automaticAdvanceAtEnd = false
                notifyState()
            }
            throw error
        }
    }

    suspend fun loadEpisode(
        detail: VideoDetail,
        episode: Episode,
        resumePositionMs: Long = 0L,
        sourceId: String? = null,
        startPlaying: Boolean = false,
        savedDurationMs: Long = 0L,
    ): EpisodeSwitchResult {
        if (released || isLoading) return EpisodeSwitchResult.Unavailable
        if (requestedMediaKey != null && requestedMediaKey != detail.mediaKey) return EpisodeSwitchResult.Unavailable
        val current = activeSession
        val sameEpisode = current?.detail?.mediaKey == detail.mediaKey && current.episode.episodeKey == episode.episodeKey
        if (current != null && sameEpisode && replayCurrentEpisode()) {
            return EpisodeSwitchResult.Switched(current.episode)
        }
        val localEntry = offlineCatalog?.completed(detail.mediaKey)
            ?.firstOrNull { it.episode.episodeKey == episode.episodeKey }
        if (localEntry != null) {
            if (isOffline) {
                return loadOfflineDownload(localEntry.id, resumePositionMs, savedDurationMs)
            }
            val localAlreadyFailed = localEntry.id in failedLocalDownloadIds ||
                (sameEpisode && current.offlineDownloadId == localEntry.id && engine.hasPlaybackError)
            if (localAlreadyFailed) {
                failedLocalDownloadIds += localEntry.id
            } else {
                val localPlayable = episode.copy(
                    mediaUrl = localEntry.episode.mediaUrl ?: episode.mediaUrl,
                    playbackHeaders = localEntry.episode.playbackHeaders.ifEmpty { episode.playbackHeaders },
                    playbackMimeType = localEntry.episode.playbackMimeType ?: episode.playbackMimeType,
                )
                val resumeDuration = savedDurationMs.takeIf { it > 0L } ?: animePlaybackFailure?.takeIf {
                    it.episode.episodeKey == episode.episodeKey && it.resumePositionMs == resumePositionMs
                }?.savedDurationMs ?: 0L
                val preparedLocal = try {
                    prepareEpisode(
                        detail = detail,
                        episode = localPlayable,
                        startPositionMs = resumePositionMs,
                        shouldPlay = startPlaying || !paused,
                        offlineDownloadId = localEntry.id,
                        savedDurationMs = resumeDuration,
                    )
                } catch (_: Exception) {
                    false
                }
                if (preparedLocal) {
                    return EpisodeSwitchResult.Switched(localPlayable)
                }
                failedLocalDownloadIds += localEntry.id
            }
        }
        if (detail.mediaKey.isAnimeKey() && animeSources != null && !isOffline) {
            return loadAnimeEpisode(animeSources, detail, episode, resumePositionMs, sourceId,
                startPlaying = startPlaying, savedDurationMs = savedDurationMs)
        }
        val recoveringFromLocal = sameEpisode && current.offlineDownloadId != null
        val retrying = current?.takeIf { sameEpisode && engine.hasPlaybackError && it.offlineDownloadId == null }
        val forceRefresh = recoveringFromLocal || (retrying != null && when (engine.playbackHttpStatus) {
            401, 403, 404, 410 -> true
            else -> false
        })
        sleepTimer.onSelection(detail.mediaKey, episode.episodeKey)
        if (playbackTraceOn()) playbackTraceStart("episode")
        val resumeDuration = savedDurationMs.takeIf { it > 0L } ?: animePlaybackFailure?.takeIf {
            it.episode.episodeKey == episode.episodeKey && it.resumePositionMs == resumePositionMs
        }?.savedDurationMs ?: 0L
        val version = ++requestVersion
        isLoading = true
        pendingEpisode = episode
        animePlaybackFailure = null
        notifyState()
        try {
            // A stream variant must not replace the identity used by the catalog and history.
            if (playbackTraceOn()) playbackTraceMark("catalogResolved")
            val resolved = if (retrying != null && !forceRefresh) retrying.episode
            else repository.resolvePlayback(detail, episode, forceRefresh)
            if (playbackTraceOn()) playbackTraceMark("playUrlResolved")
            val playable = resolved.copy(
                episodeKey = episode.episodeKey,
                uniqueId = episode.uniqueId,
                episodeTitle = episode.episodeTitle,
            )
            currentCoroutineContext().ensureActive()
            if (released || version != requestVersion) return EpisodeSwitchResult.Unavailable
            return if (prepareEpisode(detail, playable, resumePositionMs, savedDurationMs = resumeDuration)) {
                EpisodeSwitchResult.Switched(playable)
            }
            else EpisodeSwitchResult.Failed
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (version == requestVersion && detail.mediaKey.isAnimeKey()) {
                animePlaybackFailure = AnimePlaybackFailure(
                    episode = episode,
                    resumePositionMs = resumePositionMs,
                    noSource = error is AnimeSourceUnavailable,
                    configMissing = error is AnimeConfigMissing,
                    sourceId = sourceId,
                    savedDurationMs = resumeDuration,
                    detail = detail,
                )
            }
            return EpisodeSwitchResult.Failed
        } finally {
            if (version == requestVersion) {
                isLoading = false
                pendingEpisode = null
                notifyState()
            }
        }
    }

    internal suspend fun animeSourceQuery(detail: VideoDetail, episode: Episode): AnimeSourceQuery? {
        val sources = animeSources ?: return null
        if (released || !detail.mediaKey.isAnimeKey() || isOffline ||
            (requestedMediaKey != null && requestedMediaKey != detail.mediaKey)
        ) return null
        val current = animeQuery
        if (current?.isOpen == true && !current.siteListFailed && current.mediaKey == detail.mediaKey &&
            current.episodeKey == episode.episodeKey
        ) return current
        current?.close()
        return AnimeSourceQuery(sources, detail, episode, currentCoroutineContext()).also { animeQuery = it }
    }

    internal fun preferActiveAnimeLine() {
        val mediaKey = activeDetail?.mediaKey ?: return
        activeAnimeLine?.let { lineKey ->
            animeSources?.rememberLine(mediaKey, lineKey)
            animeSources?.recordPlaybackResult(lineKey.siteId, succeeded = true, explicit = true)
        }
        animePlaybackFailure = null
        notifyState()
    }

    internal suspend fun cancelAnimeRecovery() {
        animeRecoveryJob?.cancelAndJoin()
    }

    internal suspend fun switchAnimeLine(
        detail: VideoDetail,
        episode: Episode,
        line: AnimePlaybackLine,
        resumePositionMs: Long = 0L,
        rememberPreference: Boolean = true,
        preserveBrowseMemory: Boolean = false,
    ): EpisodeSwitchResult {
        val sources = animeSources ?: return EpisodeSwitchResult.Unavailable
        val selection = selectionToken
        animeRecoveryJob?.takeIf { detail.mediaKey == requestedMediaKey }?.cancelAndJoin()
        if (selection != selectionToken) return EpisodeSwitchResult.Unavailable
        if (released || isLoading || isOffline || !detail.mediaKey.isAnimeKey() ||
            (requestedMediaKey != null && requestedMediaKey != detail.mediaKey)
        ) return EpisodeSwitchResult.Unavailable
        if (!preserveBrowseMemory) {
            sources.clearBrowseMemory(detail.mediaKey)
        }
        return loadAnimeEpisode(
            sources, detail, episode, resumePositionMs,
            manual = line, rememberManualPreference = rememberPreference,
        )
    }

    private fun recoverAnimePlayback(): Boolean {
        val sources = animeSources ?: return false
        val session = activeSession ?: return false
        val line = activeAnimeLine ?: return false
        if (isOffline || !session.detail.mediaKey.isAnimeKey() || session.detail.mediaKey != requestedMediaKey ||
            animePlaybackFailure?.let { it.sourceId == null } == true
        ) return false
        if (animeRecoveryJob?.isCompleted == false || isLoading) return true
        activePlayedLine?.let { sources.forgetPlayedLine(it.mediaKey, it.episodeKey, it.line) }

        val version = requestVersion
        val position = currentPositionMs
        val job = animeRecoveryScope.launch(start = CoroutineStart.LAZY) {
            if (version == requestVersion) {
                loadAnimeEpisode(
                    sources, session.detail, session.episode, position,
                    preferredSite = line.siteId, recovering = true,
                )
            }
        }
        animeRecoveryJob = job
        job.start()
        return true
    }

    private suspend fun loadAnimeEpisode(
        sources: AnimePlaybackSources,
        detail: VideoDetail,
        episode: Episode,
        resumePositionMs: Long,
        preferredSite: String? = null,
        manual: AnimePlaybackLine? = null,
        startPlaying: Boolean = false,
        recovering: Boolean = false,
        savedDurationMs: Long = 0L,
        rememberManualPreference: Boolean = true,
    ): EpisodeSwitchResult {
        val previousFailure = animePlaybackFailure
        val resumeDuration = savedDurationMs.takeIf { it > 0L } ?: previousFailure?.takeIf {
            it.episode.episodeKey == episode.episodeKey && it.resumePositionMs == resumePositionMs
        }?.savedDurationMs ?: 0L
        val previousLine = activeSession?.takeIf {
            it.detail.mediaKey == detail.mediaKey && it.episode.episodeKey != episode.episodeKey
        }?.let { activeAnimeLine } ?: previousFailure?.takeIf {
            requestedMediaKey == detail.mediaKey && it.episode.episodeKey == episode.episodeKey
        }?.previousLine
        val sameEpisode = activeSession?.let {
            it.detail.mediaKey == detail.mediaKey && it.episode.episodeKey == episode.episodeKey
        } == true
        if (!sameEpisode && activeSession != null) {
            saveHistory()
            replacingMedia = true
            try {
                engine.clearMedia()
            } finally {
                replacingMedia = false
            }
            activeDetail = null
            activeEpisode = null
            activeOfflineDownloadId = null
            activeAnimeLine = null
            activePlayedLine = null
            playedLineSaved = false
            lastPlayWhenReady = false
        }
        val version = ++requestVersion
        if (!recovering && manual == null && previousFailure?.noSource == true &&
            previousFailure.episode.episodeKey == episode.episodeKey
        ) {
            animeQuery?.close()
            animeQuery = null
        }
        val preloadedPlayed = if (manual == null && !recovering) {
            sources.playedLine(detail.mediaKey, episode.episodeKey)
        } else null
        val hasBrowseMemory = manual == null && !recovering && preloadedPlayed == null &&
            sources.browseMemory(detail.mediaKey) != null
        isManualAnimeSwitch = manual != null
        candidateAnimeLine = manual ?: preloadedPlayed
        fallbackAttemptCount = if (recovering) 1 else 0
        animeLoadingStage = if (manual != null || preloadedPlayed != null || hasBrowseMemory) {
            AnimePlaybackStage.Resolving
        } else AnimePlaybackStage.Matching
        isLoading = true
        pendingEpisode = episode
        animePlaybackFailure = null
        if (animeLoadingStage == AnimePlaybackStage.Matching) {
            animeSourceQuery(detail, episode)
        }
        notifyState()
        var snapshot: PlaybackSnapshot? = null
        var position = resumePositionMs
        var succeeded = false
        var configMissing = false
        var exhaustedSources = false
        var keepCurrentPlayback = false
        var lastAttemptFailureReason: AnimeFailureReason? = null
        var attemptedAnyLine = false
        val failedSiteIds = linkedSetOf<String>()
        val forgottenSiteIds = mutableSetOf<String>()
        var manualCandidate = manual
        try {
            var resetFailures = !recovering && manual == null
            while (version == requestVersion) {
                val previousQuery = animeQuery
                val query = animeSourceQuery(detail, episode) ?: return EpisodeSwitchResult.Unavailable
                if (query !== previousQuery) notifyState()
                if (resetFailures) {
                    query.failedLines.clear()
                    query.rateLimitedSites.clear()
                    resetFailures = false
                }
                if (recovering) activeAnimeLine?.let(query.failedLines::add)
                val tryLine: suspend (AnimePlaybackLine) -> Boolean = tryLine@{ line ->
                    attemptedAnyLine = true
                    val previousCandidate = candidateAnimeLine
                    candidateAnimeLine = line
                    if (animeLoadingStage == AnimePlaybackStage.Resolving) {
                        if (previousCandidate != line) notifyState()
                    } else {
                        updateAnimeLoadingStage(AnimePlaybackStage.Resolving)
                    }
                    val candidateRevision = sources.revision?.value
                    try {
                        var streamTimedOut = true
                        val stream = withTimeoutOrNull(animeResolveTimeoutMs) {
                            sources.stream(line).also { streamTimedOut = false }
                        }?.takeIf { it.url.isNotBlank() }
                        if (stream == null) {
                            failedSiteIds += line.key.siteId
                            lastAttemptFailureReason = if (streamTimedOut) {
                                AnimeFailureReason.ResolveTimeout
                            } else AnimeFailureReason.StartupFailed
                            return@tryLine false
                        }
                        currentCoroutineContext().ensureActive()
                        if (version != requestVersion || !query.isOpen) return@tryLine false
                        if (!testingAnimeMedia) {
                            snapshot = playbackSnapshot()
                            if (manual != null && sameEpisode && engine.hasPlaybackError) {
                                position = currentPositionMs
                            }
                            saveHistory()
                        }
                        val previous = snapshot?.takeIf { it.session.episode.episodeKey == episode.episodeKey }
                        position = previous?.position ?: position
                        val playable = episode.copy(
                            mediaUrl = stream.url,
                            playbackHeaders = stream.headers,
                            playbackMimeType = stream.mimeType,
                            playbackSourceId = line.key.siteId,
                            playbackChannel = line.key.channel,
                            playbackEntryId = line.entryId,
                        )
                        val skip = !recovering && previous == null && skipIntro()
                        val shouldPlay = (startPlaying || (previous?.shouldPlay ?: !paused)) &&
                            !stoppedForSleep && canStartPlayback()
                        val startPosition = AutoSkipPolicy.initialPositionMs(position, episode.opSecond, skip)
                        updateAnimeLoadingStage(AnimePlaybackStage.Buffering)
                        val ready = withTimeoutOrNull(animeStartupTimeoutMs) {
                            startAnimeCandidate(playable, startPosition, shouldPlay, if (sameEpisode) 0L else resumeDuration)
                        } == true
                        currentCoroutineContext().ensureActive()
                        if (version != requestVersion || !query.isOpen) return@tryLine false
                        if (!ready) {
                            failedSiteIds += line.key.siteId
                            lastAttemptFailureReason = AnimeFailureReason.StartupFailed
                            engine.clearMedia()
                            return@tryLine false
                        }
                        finishAnimeCandidate(detail, playable, line.key, position, skip)
                        activePlayedLine = PlayedLine(
                            detail.mediaKey,
                            episode.episodeKey,
                            line,
                            candidateRevision,
                            explicit = line == manual && rememberManualPreference,
                        )
                        playedLineSaved = false
                        rememberRenderedAnimeLine()
                        succeeded = true
                        failedSiteIds -= line.key.siteId
                        query.failedLines.remove(line.key)
                        true
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        failedSiteIds += line.key.siteId
                        val status = when (error) {
                            is AnimeHttpException -> error.status
                            is HttpStatusException -> error.statusCode
                            else -> null
                        }
                        if (status == 429) query.rateLimitedSites += line.key.siteId
                        lastAttemptFailureReason = AnimeFailureReason.StartupFailed
                        false
                    }
                }
                val completed = query.whileOpen {
                    val selected = manualCandidate
                    if (selected != null) {
                        if (rememberManualPreference) {
                            sources.rememberLine(detail.mediaKey, selected.key)
                        }
                        if (tryLine(selected)) return@whileOpen
                        query.failedLines += selected.key
                        fallbackAttemptCount++
                        if (sameEpisode) {
                            keepCurrentPlayback = if (testingAnimeMedia) snapshot != null
                            else !engine.hasPlaybackError && !engine.hasEnded
                            if (!testingAnimeMedia && !keepCurrentPlayback) position = currentPositionMs
                        }
                        isManualAnimeSwitch = false
                        candidateAnimeLine = null
                        notifyState()
                    }
                    if (selected == null && !recovering) {
                        val played = preloadedPlayed ?: sources.playedLine(detail.mediaKey, episode.episodeKey)
                        if (played != null && played.key !in query.failedLines) {
                            if (tryLine(played)) return@whileOpen
                            sources.forgetPlayedLine(detail.mediaKey, episode.episodeKey, played)
                            forgottenSiteIds += played.key.siteId
                            query.failedLines += played.key
                            fallbackAttemptCount++
                            candidateAnimeLine = null
                        }
                        val browsed = withTimeoutOrNull(8_000L) { sources.replayBrowseMemory(detail, episode) }
                        if (browsed != null && browsed.key !in query.failedLines) {
                            if (tryLine(browsed)) return@whileOpen
                            query.failedLines += browsed.key
                            fallbackAttemptCount++
                            candidateAnimeLine = null
                        }
                    }
                    updateAnimeLoadingStage(AnimePlaybackStage.Matching)
                    val configured = query.sites.await()
                    val remembered = sources.rememberedLine(detail.mediaKey)
                    val defaultSite = preferredSite ?: AnimeSourceKey.parse(detail.mediaKey)?.sourceId ?: XIFAN_SOURCE_ID
                    val preferred = configured.firstOrNull { it.id == remembered?.siteId }
                        ?: configured.firstOrNull { it.id == preferredSite }
                    val currentLine = activeAnimeLine.takeIf { sameEpisode && selected != null }
                    val eligible: (AnimePlaybackLine) -> Boolean = {
                        it.key !in query.failedLines && it.key.siteId !in query.rateLimitedSites &&
                            it.key != currentLine
                    }
                    val switchingAfterError = recovering || selected != null
                    var candidate = if (!switchingAfterError && preferred != null) {
                        query.preferredLine(preferred, remembered, eligible)
                    } else null
                    var quickFallback = switchingAfterError
                    while (version == requestVersion && query.isOpen) {
                        if (candidate == null) {
                            candidateAnimeLine = null
                            updateAnimeLoadingStage(AnimePlaybackStage.Matching)
                            if (quickFallback) delay(animeRecoveryDelayMs)
                            candidate = query.fallbackLine(configured, remembered ?: previousLine, defaultSite,
                                quickFallback, eligible) ?: break
                        }
                        if (tryLine(candidate)) break
                        query.failedLines += candidate.key
                        fallbackAttemptCount++
                        candidate = null
                        quickFallback = true
                    }
                }
                if (completed != null || succeeded) {
                    exhaustedSources = !succeeded
                    break
                }
                manualCandidate = null
                isManualAnimeSwitch = false
            }
            if (version != requestVersion) return EpisodeSwitchResult.Unavailable
            if (succeeded) return EpisodeSwitchResult.Switched(checkNotNull(activeEpisode))
        } catch (error: CancellationException) {
            throw error
        } catch (error: AnimeConfigMissing) {
            configMissing = true
        } catch (_: Exception) {
            // Loading the configured site list failed before the sources could be tried.
        } finally {
            if (version == requestVersion) {
                val replaced = testingAnimeMedia
                testingAnimeMedia = false
                isManualAnimeSwitch = false
                animeLoadingStage = null
                candidateAnimeLine = null
                fallbackAttemptCount = 0
                isLoading = false
                pendingEpisode = null
                if (currentCoroutineContext().isActive) {
                    (failedSiteIds - forgottenSiteIds).forEach { siteId ->
                        sources.recordPlaybackResult(siteId, succeeded = false)
                    }
                }
                if (!succeeded && currentCoroutineContext().isActive) {
                    val reason = when {
                        configMissing -> AnimeFailureReason.ConfigMissing
                        attemptedAnyLine && lastAttemptFailureReason != null -> lastAttemptFailureReason
                        exhaustedSources -> AnimeFailureReason.NoPlayableSource
                        else -> AnimeFailureReason.StartupFailed
                    }
                    animePlaybackFailure = AnimePlaybackFailure(
                        episode, position, noSource = exhaustedSources,
                        configMissing = configMissing,
                        sourceId = manual?.key?.siteId?.takeIf { keepCurrentPlayback },
                        previousLine = previousLine,
                        savedDurationMs = if (sameEpisode) 0L else resumeDuration,
                        reason = reason,
                        detail = detail,
                    )
                }
                if (!succeeded && replaced && sameEpisode) restoreAfterAnimeFailure(snapshot)
                notifyState()
            }
        }
        return EpisodeSwitchResult.Failed
    }

    private fun updateAnimeLoadingStage(stage: AnimePlaybackStage) {
        if (animeLoadingStage == stage) return
        animeLoadingStage = stage
        notifyState()
    }

    private fun rememberRenderedAnimeLine() {
        if (released || replacingMedia || testingAnimeMedia || playedLineSaved) return
        val playedSuccessfully = if (isListening) engine.isAudioPlaying else engine.hasRenderedFirstFrame
        if (!playedSuccessfully) return
        val source = animeSources ?: return
        val played = activePlayedLine ?: return
        if (played.revision == source.revision?.value) {
            source.savePlayedLine(played.mediaKey, played.episodeKey, played.line, explicit = played.explicit)
        }
        playedLineSaved = true
    }

    private fun playbackSnapshot(): PlaybackSnapshot? =
        activeSession?.takeIf { !engine.hasPlaybackError && !engine.hasEnded }
            ?.let { PlaybackSnapshot(it, currentPositionMs, playWhenReady) }

    private suspend fun startAnimeCandidate(
        episode: Episode, position: Long, shouldPlay: Boolean, savedDurationMs: Long,
    ): Boolean {
        val startup = CompletableDeferred<Boolean>()
        seekPreview = null
        animeStartup = startup
        testingAnimeMedia = true
        try {
            replacingMedia = true
            try {
                engine.setMediaUrl(checkNotNull(episode.mediaUrl), episode.playbackHeaders, episode.playbackMimeType, anime = true)
                engine.prepare()
                if (position > 0L) engine.seekToResume(position, savedDurationMs)
                if (shouldPlay) engine.play() else engine.pause()
            } finally {
                replacingMedia = false
            }
            settleAnimeStartup()
            return startup.await()
        } finally {
            if (animeStartup === startup) animeStartup = null
        }
    }

    private fun settleAnimeStartup() {
        val startup = animeStartup ?: return
        when {
            engine.hasPlaybackError -> startup.complete(false)
            engine.isReady && (engine.isPlaying || !engine.playWhenReady) -> startup.complete(true)
        }
    }

    private fun finishAnimeCandidate(
        detail: VideoDetail,
        episode: Episode,
        line: AnimeLineKey,
        resumePositionMs: Long,
        skip: Boolean,
    ) {
        sleepTimer.onSelection(detail.mediaKey, episode.episodeKey)
        activeDetail = detail
        activeEpisode = episode
        activeAnimeLine = line
        activeOfflineDownloadId = null
        activeSkipTimes = seriesSkipTimes(detail.mediaKey)
        endedAdvanceEpisodeKey = null
        automaticAdvanceAtEnd = false
        pendingInitialIntro = skip && resumePositionMs <= 0L && activeSkipTimes.introSeconds > 0L
        paused = !engine.playWhenReady
        lastPlayWhenReady = engine.playWhenReady
        lastSaveAt = clock()
        testingAnimeMedia = false
        applyPendingIntro()
    }

    private fun restoreAfterAnimeFailure(snapshot: PlaybackSnapshot?) {
        replacingMedia = true
        try {
            engine.clearMedia()
        } finally {
            replacingMedia = false
        }
        if (snapshot != null) {
            val (detail, episode, offlineId) = snapshot.session
            paused = !snapshot.shouldPlay
            val restored = runCatching {
                prepareEpisode(
                    detail,
                    episode,
                    snapshot.position,
                    snapshot.shouldPlay,
                    offlineDownloadId = offlineId,
                    applyIntro = false,
                )
            }.getOrDefault(false)
            if (restored) return
        }
        activeDetail = null
        activeEpisode = null
        activeAnimeLine = null
    }

    /** Uses persisted metadata and completed cache entries only; never resolves a remote URL. */
    fun loadOfflineDownload(
        downloadId: String, resumePositionMs: Long = 0L, savedDurationMs: Long = 0L,
    ): EpisodeSwitchResult {
        if (released || isLoading || !isOffline) return EpisodeSwitchResult.Unavailable
        val catalog = offlineCatalog ?: return offlineFailure()
        val entry = catalog.get(downloadId) ?: return offlineFailure()
        if (entry.detail.mediaKey != requestedMediaKey) return offlineFailure()
        val completed = catalog.completed(entry.detail.mediaKey).sortedBy { it.episodeOrder }
        if (completed.none { it.id == downloadId }) return offlineFailure()
        val snapshot = catalog.snapshot(entry.detail.mediaKey) ?: entry.detail
        return try {
            if (prepareEpisode(
                    snapshot, entry.episode, resumePositionMs, offlineDownloadId = downloadId,
                    savedDurationMs = savedDurationMs,
                )
            ) {
                EpisodeSwitchResult.Switched(entry.episode)
            } else offlineFailure()
        } catch (_: Exception) {
            offlineFailure()
        }
    }

    private fun offlineFailure(): EpisodeSwitchResult {
        offlineLoadFailed = true
        notifyState()
        return EpisodeSwitchResult.Failed
    }

    fun stopOfflineDownload(downloadId: String) {
        if (offlineSession) {
            if (activeOfflineDownloadId == downloadId || requestedOfflineDownloadId == downloadId) {
                wasOfflineDownloadRemoved = true
                release()
            }
            return
        }
        if (activeOfflineDownloadId == downloadId) {
            saveHistory()
            failedLocalDownloadIds.remove(downloadId)
            replacingMedia = true
            try {
                engine.clearMedia()
            } finally {
                replacingMedia = false
            }
            activeOfflineDownloadId = null
            activeDetail = null
            activeEpisode = null
            lastPlayWhenReady = false
            notifyState()
        }
    }

    fun addStateListener(listener: () -> Unit): () -> Unit {
        stateListeners += listener
        listener()
        return { stateListeners -= listener }
    }

    private fun notifyState() {
        refreshMidBufferingClock()
        stateListeners.toList().forEach { it() }
    }

    fun addPositionListener(listener: (Long) -> Unit): () -> Unit = engine.addPositionListener(listener)

    fun saveHistory() {
        val preview = seekPreview
        if (preview != null) {
            // Player callbacks also save while paused and after a seek settles.
            if (preview.isActive || (!playWhenReady && preview.settledPositionMs == currentPositionMs)) return
            seekPreview = null
        }
        if (!engine.isReady && engine.currentPosition <= 0L) return
        persistHistory()
    }

    private fun persistHistory() {
        val detail = activeDetail ?: return
        val episode = activeEpisode ?: return
        if (released || replacingMedia || testingAnimeMedia) return

        repository.saveHistory(
            detail = detail,
            episode = episode,
            progressMs = engine.currentPosition.coerceAtLeast(0L),
            durationMs = engine.duration.coerceAtLeast(0L),
        )
        lastSaveAt = clock()
    }

    fun release() {
        if (released) return

        saveHistory()
        seekPreview = null
        released = true
        sleepTimer.clear()
        removeTimerTicker?.invoke()
        removeTimerTicker = null
        requestVersion++
        animeQuery?.close()
        animeQuery = null
        animeRecoveryScope.cancel()
        animeStartup?.complete(false)
        animeStartup = null
        testingAnimeMedia = false
        isManualAnimeSwitch = false
        animeLoadingStage = null
        activePlayedLine = null
        isLoading = false
        pendingEpisode = null
        endedAdvanceEpisodeKey = null
        screenObserver?.release()
        removeProgressListener()
        removeStateListener()
        removeFirstFrameListener()
        removeSeekListener()
        notifyState()
        stateListeners.clear()
        engine.detach()
        session.release()
        engine.release()
    }

    companion object {
        private const val SLOW_BUFFERING_THRESHOLD_MS = 12_000L

        @AndroidxOptIn(markerClass = [UnstableApi::class])
        internal fun create(
            applicationContext: Context,
            repository: CatalogRepository,
            downloads: OfflineDownloadRepository? = null,
            animeSources: AnimePlaybackSources? = null,
            bufferPolicy: PlaybackBufferPolicy = PlaybackBufferPolicy(),
        ): VideoPlaybackController {
            val autoSkipPreferences = AutoSkipPreferenceStore(applicationContext)
            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    bufferPolicy.minBufferMs,
                    bufferPolicy.maxBufferMs,
                    bufferPolicy.bufferForPlaybackMs,
                    bufferPolicy.bufferForPlaybackAfterRebufferMs,
                )
                .setPrioritizeTimeOverSizeThresholds(bufferPolicy.prioritizeTimeOverSizeThresholds)
                .build()
            val player = ExoPlayer.Builder(applicationContext)
                .setLoadControl(loadControl)
                .setHandleAudioBecomingNoisy(true)
                .setSeekBackIncrementMs(10_000L)
                .setSeekForwardIncrementMs(10_000L)
                .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(applicationContext)))
                .build()
            val session = MediaSession.Builder(applicationContext, player).build()
            return VideoPlaybackController(
                engine = Media3PlaybackEngine(player, downloads, applicationContext),
                offlineCatalog = downloads?.let(::RepositoryOfflinePlaybackCatalog),
                repository = repository,
                session = Media3PlaybackSession(session),
                canPlay = { ScreenOffPlaybackObserver.canPlay(applicationContext) },
                autoAdvance = autoSkipPreferences::isAutoAdvanceEnabled,
                skipIntro = autoSkipPreferences::isEnabled,
                seriesSkipTimes = autoSkipPreferences::getSeriesTimes,
                monotonicClock = android.os.SystemClock::elapsedRealtime,
                animeSources = animeSources,
            ).also { controller ->
                controller.screenObserver = ScreenOffPlaybackObserver(applicationContext, controller::onScreenOff)
                val timerHandler = Handler(Looper.getMainLooper())
                val timerTick = object : Runnable {
                    override fun run() {
                        if (controller.isReleased) return
                        controller.tickSleepTimer()
                        timerHandler.postDelayed(this, 1_000L)
                    }
                }
                timerHandler.post(timerTick)
                controller.removeTimerTicker = { timerHandler.removeCallbacks(timerTick) }
            }
        }
    }
}

class VideoPlaybackControllerProvider(
    private val createController: () -> VideoPlaybackController,
) {
    private var controller: VideoPlaybackController? = null

    @Synchronized
    fun stopOfflineDownload(id: String) {
        controller?.stopOfflineDownload(id)
    }

    @Synchronized
    fun get(): VideoPlaybackController {
        val activeController = controller
        if (activeController != null && !activeController.isReleased) return activeController

        return createController().also { controller = it }
    }
}

internal class Media3PlaybackEngine(
    private val player: ExoPlayer,
    private val downloads: OfflineDownloadRepository?,
    private val context: Context,
) : PlaybackEngine {
    private var attachedPlayerView: PlayerView? = null
    internal var seekPreviewSource: SeekPreviewSource? = null
        private set
    private var screenAwakeController: PlaybackScreenAwakeController? = null
    private val positionListeners = linkedSetOf<(Long) -> Unit>()
    private val stateListeners = linkedSetOf<() -> Unit>()
    private val seekListeners = linkedSetOf<() -> Unit>()
    private val firstFrameListeners = linkedSetOf<() -> Unit>()
    override var hasRenderedFirstFrame = false
        private set
    private var pendingInitialSeek = false
    private var adTimeline: java.util.concurrent.atomic.AtomicReference<HlsAdTimeline?>? = null
    private var pendingResume: Pair<Long, Long>? = null
    private val positionHandler = Handler(Looper.getMainLooper())
    private val positionRunnable = object : Runnable {
        override fun run() {
            if (!player.isPlaying) return

            positionListeners.toList().forEach { listener -> listener(player.currentPosition.coerceAtLeast(0L)) }
            positionHandler.postDelayed(this, POSITION_UPDATE_INTERVAL_MS)
        }
    }
    private val playerListener = object : Player.Listener {
        override fun onRenderedFirstFrame() {
            if (playbackTraceOn()) {
                playbackTraceMark("firstFrame")
                playbackTraceFinish()
            }
            hasRenderedFirstFrame = true
            firstFrameListeners.toList().forEach { it() }
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) seekListeners.toList().forEach { it() }
        }
        override fun onEvents(player: Player, events: Player.Events) {
            if (player.duration > 0L) {
                pendingResume?.let { (position, savedDuration) ->
                    pendingResume = null
                    seekTo(adTimeline?.get()?.resume(position, savedDuration) ?: position)
                }
            }
            if (pendingInitialSeek && (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_ENDED)) {
                pendingInitialSeek = false
                if (player.duration > 0 && player.currentPosition >= player.duration) player.seekTo(0L)
            }
            stateListeners.toList().forEach { it() }
        }
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            screenAwakeController?.onIsPlayingChanged(isPlaying)
            if (isPlaying) startPositionUpdates() else positionHandler.removeCallbacks(positionRunnable)
        }
    }

    init {
        player.addListener(playerListener)
    }

    override val isPlaying: Boolean
        get() = player.isPlaying
    override val isAudioPlaying: Boolean
        get() = player.isPlaying && player.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO)
    override val playWhenReady: Boolean get() = player.playWhenReady
    override val isReady: Boolean
        get() = player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_ENDED
    override val hasEnded: Boolean get() = player.playbackState == Player.STATE_ENDED
    override val hasPlaybackError: Boolean get() = player.playerError != null
    @get:AndroidxOptIn(markerClass = [UnstableApi::class])
    override val playbackHttpStatus: Int?
        get() = generateSequence<Throwable>(player.playerError) { it.cause }
            .take(16)
            .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
            .firstOrNull()?.responseCode
    override val isBuffering: Boolean get() = player.playbackState == Player.STATE_BUFFERING
    override val supportsSeeking: Boolean
        get() = player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)

    override fun addSeekListener(listener: () -> Unit): () -> Unit {
        seekListeners += listener
        return { seekListeners -= listener }
    }

    override fun addStateListener(listener: () -> Unit): () -> Unit {
        stateListeners += listener
        return { stateListeners -= listener }
    }

    override fun addFirstFrameListener(listener: () -> Unit): () -> Unit {
        firstFrameListeners += listener
        return { firstFrameListeners -= listener }
    }

    override val currentPosition: Long
        get() = player.currentPosition

    override val duration: Long
        get() = player.duration

    @AndroidxOptIn(markerClass = [UnstableApi::class])
    override fun setOfflineMedia(downloadId: String) {
        val repository = requireNotNull(downloads)
        val task = requireNotNull(repository.get(downloadId))
        check(task.download.state == androidx.media3.exoplayer.offline.Download.STATE_COMPLETED)
        pendingInitialSeek = true
        hasRenderedFirstFrame = false
        val request = repository.offlineRequest(downloadId)
        val dataSource = repository.offlineDataSourceFactory(downloadId)
        seekPreviewSource = SeekPreviewSource.create(context, request.uri, request.mimeType, offline = dataSource)
        val metadata = DownloadMetadata.decode(request.data)
        val filterVersion = metadata?.hlsAdFilterVersion ?: HlsAdFilter.VERSION.takeIf {
            task.metadata?.detail?.mediaKey?.isAnimeKey() == true
        }
        setMediaSource(request.toMediaItem(), dataSource, filterVersion)
    }

    override fun setMediaUrl(mediaUrl: String) = setMediaUrl(mediaUrl, emptyMap(), null)

    @AndroidxOptIn(markerClass = [UnstableApi::class])
    override fun setMediaUrl(mediaUrl: String, headers: Map<String, String>, mimeType: String?) =
        setMediaUrl(mediaUrl, headers, mimeType, anime = false)

    @AndroidxOptIn(markerClass = [UnstableApi::class])
    override fun setMediaUrl(mediaUrl: String, headers: Map<String, String>, mimeType: String?, anime: Boolean) {
        val cookie = headers.entries.firstOrNull { it.key.equals("Cookie", ignoreCase = true) }?.value
        val client = if (cookie == null) mediaHttpClient else mediaHttpClientFor(mediaUrl, cookie)
        val requestHeaders = headers.filterKeys { !it.equals("Cookie", ignoreCase = true) }
        val uri = mediaUrl.toUri()
        seekPreviewSource = SeekPreviewSource.create(context, uri, mimeType, client, requestHeaders)
        val media = MediaItem.Builder().setUri(uri).setMimeType(mimeType).build()
        pendingInitialSeek = true
        hasRenderedFirstFrame = false
        if (!anime && headers.isEmpty() && mimeType == null) {
            adTimeline = null
            pendingResume = null
            player.setMediaItem(media)
            return
        }
        val upstream = OkHttpDataSource.Factory(client).setDefaultRequestProperties(requestHeaders)
        setMediaSource(media, DefaultDataSource.Factory(context, upstream), HlsAdFilter.VERSION.takeIf { anime })
    }

    @AndroidxOptIn(markerClass = [UnstableApi::class])
    private fun setMediaSource(media: MediaItem, dataSource: androidx.media3.datasource.DataSource.Factory, version: Int?) {
        val local = checkNotNull(media.localConfiguration)
        pendingResume = null
        adTimeline = null
        val source = if (version != null && Util.inferContentTypeForUriAndMimeType(local.uri, local.mimeType) == C.CONTENT_TYPE_HLS) {
            val timeline = java.util.concurrent.atomic.AtomicReference<HlsAdTimeline?>()
            adTimeline = timeline
            HlsMediaSource.Factory(dataSource)
                .setPlaylistParserFactory(HlsAdPlaylistParserFactory(version, timeline::set))
                .createMediaSource(media)
        } else {
            DefaultMediaSourceFactory(dataSource).createMediaSource(media)
        }
        player.setMediaSource(source)
    }

    private fun mediaHttpClientFor(mediaUrl: String, cookie: String): OkHttpClient {
        val target = mediaUrl.toHttpUrl()
        return mediaHttpClient.newBuilder().addNetworkInterceptor { chain ->
            val request = chain.request()
            val address = request.url
            val sameOrigin = address.scheme == target.scheme && address.host == target.host && address.port == target.port
            val builder = request.newBuilder().removeHeader("Cookie")
            if (sameOrigin) builder.header("Cookie", cookie)
            chain.proceed(builder.build())
        }.build()
    }

    override fun prepare() {
        player.prepare()
    }

    override fun seekTo(positionMs: Long) {
        pendingResume = null
        player.seekTo(positionMs)
    }

    override fun seekToResume(positionMs: Long, savedDurationMs: Long) {
        if (adTimeline == null || savedDurationMs <= 0L || player.duration > 0L) {
            seekTo(adTimeline?.get()?.resume(positionMs, savedDurationMs) ?: positionMs)
        } else {
            pendingResume = positionMs to savedDurationMs
        }
    }

    override fun addPositionListener(listener: (Long) -> Unit): () -> Unit {
        positionListeners += listener
        if (player.isPlaying) startPositionUpdates()
        return {
            positionListeners -= listener
            if (positionListeners.isEmpty()) positionHandler.removeCallbacks(positionRunnable)
        }
    }

    override fun play() {
        player.play()
        startPositionUpdates()
    }

    override fun pause() {
        player.pause()
    }

    override fun clearMedia() {
        pendingResume = null
        adTimeline = null
        seekPreviewSource = null
        hasRenderedFirstFrame = false
        player.pause()
        player.clearMediaItems()
    }

    override fun attach(playerView: PlayerView) {
        if (attachedPlayerView === playerView && playerView.player === player) return

        screenAwakeController?.detach()
        attachedPlayerView?.player = null
        playerView.player = player
        attachedPlayerView = playerView
        screenAwakeController = PlaybackScreenAwakeController(playerView::setKeepScreenOn).also {
            it.attach(player.isPlaying)
        }
    }

    override fun detach() {
        screenAwakeController?.detach()
        screenAwakeController = null
        attachedPlayerView?.player = null
        attachedPlayerView = null
    }

    private var videoTrackParameters: TrackSelectionParameters? = null

    @AndroidxOptIn(markerClass = [UnstableApi::class])
    override fun setListening(enabled: Boolean) {
        if (enabled) {
            videoTrackParameters = player.trackSelectionParameters
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
        } else {
            videoTrackParameters?.let { player.trackSelectionParameters = it }
            videoTrackParameters = null
        }
        player.setAudioAttributes(AudioAttributes.DEFAULT, enabled)
        player.setWakeMode(if (enabled) C.WAKE_MODE_LOCAL else C.WAKE_MODE_NONE)
    }

    override fun release() {
        detach()
        seekPreviewSource = null
        positionHandler.removeCallbacks(positionRunnable)
        positionListeners.clear()
        stateListeners.clear()
        seekListeners.clear()
        player.removeListener(playerListener)
        player.release()
    }

    private fun startPositionUpdates() {
        positionHandler.removeCallbacks(positionRunnable)
        positionHandler.post(positionRunnable)
    }

    private companion object {
        val mediaHttpClient = OkHttpClient()
        const val POSITION_UPDATE_INTERVAL_MS = 1_000L
    }
}

private class Media3PlaybackSession(
    val mediaSession: MediaSession,
) : PlaybackSession {
    override fun release() {
        mediaSession.release()
    }
}
