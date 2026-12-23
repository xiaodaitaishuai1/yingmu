package com.aiyifan.app.feature.video

import androidx.core.net.toUri
import com.aiyifan.app.core.startup.AppMode
import com.aiyifan.app.core.startup.StartupSession
import com.aiyifan.app.feature.startup.StartupActivity

import android.app.Dialog
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import android.provider.Settings
import android.text.format.DateUtils
import android.util.Log
import android.util.Rational
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.Gravity
import android.view.View
import android.view.ViewConfiguration
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ImageButton
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.TooltipCompat
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnLayout
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.ui.PlayerControlView
import androidx.media3.ui.R as MediaR
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.model.VideoSummary
import com.aiyifan.app.core.ui.PressFeedbackTier
import com.aiyifan.app.core.ui.appAlertDialog
import com.aiyifan.app.core.ui.attachPressFeedback
import com.aiyifan.app.core.data.anime.AnimeConfigMissing
import com.aiyifan.app.core.data.anime.AnimeLineKey
import com.aiyifan.app.core.data.anime.AnimePlaybackLine
import com.aiyifan.app.core.data.anime.isAnimeKey
import com.aiyifan.app.feature.download.DownloadCollectionActivity
import com.aiyifan.app.feature.download.DownloadSelectionDialog
import com.aiyifan.app.feature.download.DownloadsActivity
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.ui.EpisodeAdapter
import com.aiyifan.app.core.ui.FullscreenLockState
import com.aiyifan.app.core.ui.OptionsSheetToggle
import com.aiyifan.app.core.ui.applySystemBarsPadding
import com.aiyifan.app.core.ui.panelEasing
import com.aiyifan.app.core.ui.panelMotionEnabled
import com.aiyifan.app.core.ui.gridSpansFor
import com.aiyifan.app.core.ui.setupEdgeToEdge
import com.aiyifan.app.core.ui.ScreenOffPlaybackObserver
import com.aiyifan.app.databinding.ActivityVideoPlayerBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlin.math.abs
import java.util.UUID

class VideoPlayerActivity : AppCompatActivity() {
    private lateinit var binding: ActivityVideoPlayerBinding
    private lateinit var playbackController: VideoPlaybackController
    private var playbackSelectionToken = -1L
    private var pendingListeningId: String? = null
    private var offlineErrorShown = false
    private val offlineDownloadId: String? get() = intent.getStringExtra(EXTRA_DOWNLOAD_ID)
    private var detail: VideoDetail? = null
    private var selectedEpisode: Episode? = null
    private var playingEpisode: Episode? = null
    private lateinit var episodeAdapter: EpisodeAdapter
    private lateinit var relatedSectionController: PlayerRelatedSectionController
    private val navigationHistory = PlayerNavigationHistory()
    private var onlineUpgradeJob: Job? = null
    private var detailFromLocalFallback = false
    private var isNetworkLost = false
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var isFullScreen = false
    private var isInAppMiniPlayerVisible = false
    private var restoreMiniPlayerOnStart = false
    private var controllerVisibility = View.GONE
    private lateinit var autoSkipPreferenceStore: AutoSkipPreferenceStore
    private var removePositionListener: (() -> Unit)? = null
    private var removeStateListener: (() -> Unit)? = null
    private var playbackJob: Job? = null
    private var automaticAdvanceJob: Job? = null
    private var detailJob: Job? = null
    private var prefetchJob: Job? = null
    private enum class DetailState { Loading, Content, Failed, MissingAnimeConfig }
    private var detailState = DetailState.Loading
    private var preferredAnimeSite: String? = null
    private var pendingEpisodeNumber: Int? = null
    private lateinit var animeOverlayController: AnimePlaybackOverlayController
    private var sourceSheet: AnimePlaybackSourceSheet? = null
    private var sourceSheetEpisodeKey: String? = null
    private var autoPlayAnimeRequested = false
    private var overlayHandoffPending = false
    private var openingOverlaySettings = false
    private var overlayRequestId = 0L
    private var pendingOverlayStart: Intent? = null
    private val overlayPermissionLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        // Granting permission never starts playback or opens a window by itself.
        openingOverlaySettings = false
    }
    private var playerBrightness = -1f
    private var sleepTimerDialog: Dialog? = null
    private var seriesSkipSheet: Dialog? = null
    private var episodePicker: Dialog? = null
    private var introSheet: Dialog? = null
    private var offlineBlockedDialog: Dialog? = null
    private var activeSidePanel: PlayerSidePanel? = null
    private var restorePlayerController = false
    private lateinit var playerGestureListener: PlayerGestureTouchListener
    private lateinit var seekPreview: PlayerSeekPreview
    private lateinit var feedbackController: PlayerFeedbackController
    private var pictureMode = PlayerPictureMode.FIT
    private var speedPlayer: Player? = null
    private val speedListener = object : Player.Listener {
        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) = updateEpisodeButtons()
        override fun onAvailableCommandsChanged(availableCommands: Player.Commands) = updateEpisodeButtons()

        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED,
                    Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED, Player.EVENT_AVAILABLE_COMMANDS_CHANGED)
            ) updateCompactPlayPause()
        }
    }
    private var restorePipLayout: (() -> Unit)? = null
    private val fullscreenLockState = FullscreenLockState()
    private val unlockPromptHideRunnable = Runnable {
        fullscreenLockState.hideUnlockPrompt()
        renderFullscreenLock()
    }

    @UnstableApi
    override fun onCreate(savedInstanceState: Bundle?) {
        if (StartupSession.mode != AppMode.ONLINE) {
            super.onCreate(null)
            StartupActivity.restart(this)
            return
        }
        super.onCreate(savedInstanceState)
        autoPlayAnimeRequested = savedInstanceState?.getBoolean(EXTRA_AUTO_PLAY_ANIME) ?: intent.requestsAnimeAutoPlay()
        navigationHistory.restoreFromBundle(savedInstanceState)
        preferredAnimeSite = intent.getStringExtra(EXTRA_ANIME_SOURCE)
        pendingEpisodeNumber = if (savedInstanceState != null) {
            savedInstanceState.getInt(EXTRA_EPISODE_NUMBER, 0).takeIf { it > 0 }
        } else {
            intent.getIntExtra(EXTRA_EPISODE_NUMBER, 0).takeIf { it > 0 }
        }
        setupEdgeToEdge()
        binding = ActivityVideoPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        feedbackController = PlayerFeedbackController(binding.playerGestureFeedback)
        playbackController = AppGraph.videoPlaybackController
        autoSkipPreferenceStore = AutoSkipPreferenceStore(this)
        binding.pageContent.applySystemBarsPadding(
            left = true,
            top = true,
            right = true,
            bottom = true,
            shouldApply = { restorePipLayout == null && FullScreenInsetsPolicy.shouldApplyPageInsets(isFullScreen) },
        )
        ViewCompat.setOnApplyWindowInsetsListener(binding.playerContainer) { _, insets ->
            applyFullscreenHudInsets(insets)
            insets
        }
        binding.playerView.setControllerAnimationEnabled(false)
        binding.playerView.controllerAutoShow = false
        pictureMode = PlayerPictureMode.entries.firstOrNull {
            it.name == savedInstanceState?.getString(STATE_PICTURE_MODE)
        } ?: PlayerPictureMode.FIT
        binding.playerView.resizeMode = pictureMode.resizeMode
        val contentFrame = binding.playerView.findViewById<View>(MediaR.id.exo_content_frame)
        val subtitles = binding.playerView.subtitleView
        contentFrame.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
            // Media3 places subtitles inside the video frame, which extends outside the viewport in crop mode.
            subtitles?.setPadding(
                (-left).coerceAtLeast(0), (-top).coerceAtLeast(0),
                (right - binding.playerView.width).coerceAtLeast(0),
                (bottom - binding.playerView.height).coerceAtLeast(0),
            )
        }
        seekPreview = PlayerSeekPreview(lifecycleScope, binding.playerContainer, binding.playerSeekPreview,
            binding.playerSeekPreviewImage, binding.playerSeekPreviewTime,
            binding.playerView.findViewById(MediaR.id.exo_progress),
            source = { playbackController.seekPreviewSource },
            durationMs = { playbackController.durationMs },
            canPreview = ::canSeekFromDetail,
        )

        binding.backButton.setOnClickListener { handleBack() }
        for (id in listOf(R.id.fullScreenButton, R.id.portraitFullScreenButton, R.id.playerCompactFullscreen)) {
            binding.playerView.findViewById<View>(id).setOnClickListener { setFullScreen(!isFullScreen) }
        }
        binding.fullScreenBackButton.setOnClickListener { setFullScreen(false) }
        binding.fullScreenLockButton.setOnClickListener {
            if (!isFullScreen || restorePipLayout != null) return@setOnClickListener
            fullscreenLockState.lock()
            renderFullscreenLock()
        }
        binding.fullScreenLockOverlay.setOnClickListener {
            binding.root.removeCallbacks(unlockPromptHideRunnable)
            if (fullscreenLockState.value == FullscreenLockState.Value.UNLOCK_PROMPT) {
                fullscreenLockState.hideUnlockPrompt()
            } else {
                fullscreenLockState.revealUnlockPrompt()
                binding.root.postDelayed(unlockPromptHideRunnable, FullscreenLockState.UNLOCK_PROMPT_TIMEOUT_MS)
            }
            renderFullscreenLock()
        }
        binding.fullScreenUnlockButton.setOnClickListener {
            fullscreenLockState.unlock()
            renderFullscreenLock()
            binding.playerView.showController()
        }
        binding.playerView.setControllerVisibilityListener(
            PlayerView.ControllerVisibilityListener { controllerVisibility ->
                this.controllerVisibility = controllerVisibility
                if (controllerVisibility != View.VISIBLE) seekPreview.cancel()
                updatePlayerTopBars()
            },
        )
        playerGestureListener = PlayerGestureTouchListener()
        binding.playerView.apply {
            isSoundEffectsEnabled = false
            setOnClickListener {
                // Media3 handles controller clicks once a Player is attached.
                if (useController && player == null) {
                    if (isControllerFullyVisible) hideController() else showController()
                }
            }
            setOnTouchListener(playerGestureListener)
        }
        val settingsSheet = PlayerSettingsSheet(
            this,
            binding.playerView,
            toggleOption = {
                OptionsSheetToggle(R.string.auto_skip_intro_outro, autoSkipPreferenceStore.isEnabled()) { enabled ->
                    autoSkipPreferenceStore.setEnabled(enabled)
                    showPlayerFeedback(
                        getString(if (enabled) R.string.player_feedback_auto_skip_on else R.string.player_feedback_auto_skip_off),
                    )
                    renderNextEpisodeHint()
                }
            },
            autoAdvanceOption = {
                OptionsSheetToggle(R.string.player_auto_advance, autoSkipPreferenceStore.isAutoAdvanceEnabled()) { enabled ->
                    autoSkipPreferenceStore.setAutoAdvanceEnabled(enabled)
                    showPlayerFeedback(
                        getString(if (enabled) R.string.player_feedback_auto_advance_on else R.string.player_feedback_auto_advance_off),
                    )
                    renderNextEpisodeHint()
                }
            },
            portraitTimer = { showSleepTimer() },
            sleepTimerSummary = { SleepTimerDialog.statusSummary(this, playbackController.sleepTimerState) },
            sidePanel = { newSidePanel() },
            present = ::presentPlayerDialog,
            extraOption = {
                if ((detail?.episodes?.size ?: 0) > 1) R.string.series_skip_title to ::showSeriesSkipSheet else null
            },
            skipSummary = {
                detail?.mediaKey?.let { key ->
                    val times = autoSkipPreferenceStore.getSeriesTimes(key)
                    getString(
                        R.string.player_manual_skip_desc,
                        SeriesSkipLabels.duration(times.introSeconds),
                        SeriesSkipLabels.duration(times.outroSeconds),
                    )
                }
            },
            pictureMode = { pictureMode },
            onPictureModeChanged = { mode -> applyPictureMode(mode, showFeedback = true) },
            onFeedback = { message -> showPlayerFeedback(message) },
        )
        isNetworkLost = !PlayerOfflineRelatedHelper.isNetworkConnected(this)
        registerNetworkMonitor()
        listOf<View?>(
            binding.backButton,
            binding.fullScreenBackButton,
            binding.fullScreenLockButton,
            binding.fullScreenUnlockButton,
            binding.portraitPlayerMenuButton,
            binding.fullScreenMenuButton,
            binding.floatingWindowButton,
            binding.fullScreenFloatingWindowButton,
            binding.listenVideoButton,
            binding.fullScreenListenVideoButton,
            binding.inAppMiniPlayPauseButton,
            binding.inAppMiniCloseButton,
            binding.inAppMiniRewindButton,
            binding.inAppMiniForwardButton,
            binding.inAppMiniSleepTimerButton,
            binding.playerView.findViewById<View?>(R.id.portraitPlayPauseButton),
            binding.playerView.findViewById<View?>(R.id.portraitFullScreenButton),
            binding.playerView.findViewById<View?>(R.id.playerCompactPlayPause),
            binding.playerView.findViewById<View?>(R.id.playerNextEpisodeButton),
        ).forEach { it?.attachPressFeedback(PressFeedbackTier.ICON) }
        listOf<View?>(
            binding.favoriteButton,
            binding.shareButton,
            binding.downloadButton,
            binding.offlineCollectionButton,
            binding.networkRetryButton,
            binding.detailRecoveryButton,
            binding.playerView.findViewById<View?>(R.id.playerSpeedButton),
            binding.playerView.findViewById<View?>(R.id.playerEpisodePickerButton),
            binding.playerView.findViewById<View?>(R.id.playerSleepTimerButton),
        ).forEach { it?.attachPressFeedback(PressFeedbackTier.BUTTON) }
        binding.episodeAllButton.attachPressFeedback(PressFeedbackTier.LINK)
        binding.detailIntroButton.attachPressFeedback(PressFeedbackTier.LINK)
        binding.detailIntroButton.setOnClickListener {
            detail?.let { current ->
                introSheet?.dismiss()
                introSheet = VideoIntroSheet.show(this, current, ::presentPlayerDialog)
            }
        }
        binding.portraitPlayerMenuButton.setOnClickListener { settingsSheet.showSettings() }
        binding.fullScreenMenuButton.setOnClickListener { settingsSheet.showSettings() }
        binding.playerView.findViewById<View>(R.id.playerSpeedButton).setOnClickListener { settingsSheet.showSpeed() }
        binding.playerView.findViewById<View>(R.id.playerEpisodePickerButton).setOnClickListener { showEpisodePicker() }
        updateEpisodeButtons()
        updateCompactPlayPause()
        for (id in listOf(R.id.portraitPlayPauseButton, R.id.playerCompactPlayPause)) {
            binding.playerView.findViewById<View>(id).setOnClickListener {
                binding.playerView.findViewById<View>(MediaR.id.exo_play_pause).performClick()
            }
        }
        binding.playerView.findViewById<ImageButton>(R.id.playerNextEpisodeButton).setOnClickListener { switchEpisode(1) }
        binding.playerView.findViewById<View>(R.id.playerSleepTimerButton).setOnClickListener { showSleepTimer() }
        binding.playerView.showController()
        binding.inAppMiniSleepTimerButton.setOnClickListener { showSleepTimer(inPlayer = false) }
        // 三个动作按钮的底色由 styles.xml 的 EpisodeActionButton / .Primary 决定。
        // 之前在这里把 backgroundTintList 清成 null 想让形状 drawable 生效，结果把橙底一起清成纯黑；
        // 现在样式里直接用 backgroundTint，不要在代码里再覆盖一次，否则改样式不会有任何效果。
        binding.downloadButton.setOnClickListener {
            detail?.takeUnless { playbackController.isOffline }
                ?.let { DownloadSelectionDialog.show(this, it) }
        }
        animeOverlayController = AnimePlaybackOverlayController(
            activity = this,
            binding = binding,
            sources = AppGraph.animePlaybackSources,
            onSelectSource = ::selectAnimeSource,
            onRetry = ::retryAnimePlayback,
            onInvalidate = ::renderAnimePlaybackRetry,
        )
        binding.detailRecoveryButton.setOnClickListener {
            if (!ownsPlaybackSelection()) return@setOnClickListener
            when (detailState) {
                DetailState.Failed -> loadDetail(intent.getStringExtra(EXTRA_MEDIA_KEY).orEmpty())
                DetailState.MissingAnimeConfig -> selectAnimeSource()
                else -> Unit
            }
        }
        binding.floatingWindowButton.setOnClickListener { showFloatingPresentation() }
        binding.fullScreenFloatingWindowButton.setOnClickListener { showFloatingPresentation() }
        TooltipCompat.setTooltipText(binding.floatingWindowButton, getString(R.string.hardcoded_text_022))
        TooltipCompat.setTooltipText(binding.fullScreenFloatingWindowButton, getString(R.string.hardcoded_text_022))
        binding.listenVideoButton.setOnClickListener { openListeningPage() }
        binding.offlineCollectionButton.setOnClickListener {
            val currentDetail = detail
            if (currentDetail != null) {
                startActivity(DownloadCollectionActivity.intent(this, currentDetail))
            } else {
                startActivity(Intent(this, DownloadsActivity::class.java))
            }
        }
        binding.networkRetryButton.setOnClickListener { retryNetworkConnection() }
        binding.fullScreenListenVideoButton.setOnClickListener { openListeningPage() }
        TooltipCompat.setTooltipText(binding.listenVideoButton, getString(R.string.listen_video))
        TooltipCompat.setTooltipText(binding.fullScreenListenVideoButton, getString(R.string.listen_video))
        updateListenVideoButtons()
        binding.inAppMiniPlayPauseButton.setOnClickListener {
            playbackController.togglePlayPause()
            updateInAppMiniPlayPauseButton()
        }
        binding.inAppMiniCloseButton.setOnClickListener { closePlayback() }
        binding.inAppMiniRewindButton.setOnClickListener { playbackController.seekBy(-10_000L) }
        binding.inAppMiniForwardButton.setOnClickListener { playbackController.seekBy(10_000L) }
        binding.inAppMiniPlayer.configureResize(binding.inAppMiniResizeHandle, ::resizeInAppMiniPlayer)
        binding.root.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val sizeChanged = right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop
            if (isInAppMiniPlayerVisible && sizeChanged) {
                binding.inAppMiniPlayer.post { resizeInAppMiniPlayer(binding.inAppMiniPlayer.layoutParams.width) }
            }
            // 普通播放态高度跟随宽度，旋转或分屏改变尺寸后需要重算
            if (sizeChanged && restorePipLayout == null && !isInPictureInPictureMode &&
                !isFullScreen && !isInAppMiniPlayerVisible &&
                binding.playerContainer.layoutParams.height > 0
            ) {
                binding.playerContainer.post {
                    if (restorePipLayout != null || isInPictureInPictureMode || isFullScreen ||
                        isInAppMiniPlayerVisible || binding.playerContainer.layoutParams.height <= 0
                    ) return@post
                    (binding.playerContainer.layoutParams as LinearLayout.LayoutParams).apply {
                        height = normalPlayerHeight()
                        binding.playerContainer.layoutParams = this
                    }
                }
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBack()
            }
        })
        setupStaticLists()
        // A recreated Activity can start in PiP without receiving another mode-change callback.
        if (isInPictureInPictureMode) preparePictureInPictureLayout()
    }

    override fun onStart() {
        super.onStart()
        if (!::binding.isInitialized) return
        if (playbackController.isReleased) playbackController = AppGraph.videoPlaybackController
        if (playbackController.hasOverlayOwner) {
            playbackController.hasOverlayOwner = false
            stopService(FloatingPlayerService.intent(this))
        }
        val mediaKey = intent.getStringExtra(EXTRA_MEDIA_KEY).orEmpty()
        restoreListeningPlayback()
        val needsLoad = playbackController.requestedMediaKey != mediaKey ||
            playbackController.requestedOfflineDownloadId != offlineDownloadId ||
            pendingEpisodeNumber != null ||
            (detailState == DetailState.Loading || (detailState == DetailState.Content && playbackController.animePlaybackFailure == null)) &&
            playbackController.activeSession == null && !playbackController.isLoading
        playbackController.openVideo(mediaKey, offlineDownloadId)
        playbackSelectionToken = playbackController.selectionToken
        window.attributes = window.attributes.apply { screenBrightness = playerBrightness }
        registerPositionListener()
        removeStateListener = playbackController.addStateListener {
            if (playbackSelectionToken != playbackController.selectionToken) return@addStateListener
            if (playbackController.wasOfflineDownloadRemoved && (offlineDownloadId != null || playbackController.isOffline)) {
                Toast.makeText(this, R.string.offline_playback_removed, Toast.LENGTH_SHORT).show()
                finish()
                return@addStateListener
            }
            showOfflinePlaybackError()
            if (playbackController.isLoading || playbackController.hasPlaybackError || playbackController.isPlaybackEnded) {
                playerGestureListener.cancel()
            }
            if (playbackController.hasPlaybackError) resetFullscreenLock()
            val timerLabel = SleepTimerDialog.label(this, playbackController.sleepTimerState)
            binding.playerView.findViewById<android.widget.TextView>(R.id.playerSleepTimerButton).text = timerLabel
            binding.inAppMiniSleepTimerButton.text = timerLabel
            syncFromActivePlaybackSession()
            renderAnimePlaybackRetry()
            updateEpisodeButtons()
            updateListenVideoButtons()
            updateInAppMiniPlayPauseButton()
            renderNextEpisodeHint()
            if (playbackController.isPlaybackEnded) {
                resetFullscreenLock()
                advanceEpisodeAutomatically()
            }
        }
        syncFromActivePlaybackSession()
        renderAnimePlaybackRetry()
        if (needsLoad && detailJob?.isActive != true) {
            loadRequestedDetail(mediaKey)
        } else if (autoPlayAnimeRequested && detailState == DetailState.Content && !playbackController.isLoading) {
            loadDetail(mediaKey)
        }
        val recovery = FloatingPlayerRecovery.consumePosition(this)
        if (playbackController.activeSession?.detail?.mediaKey == intent.getStringExtra(EXTRA_MEDIA_KEY)) {
            if (recovery != null || playbackController.hasOverlayOwner) {
                playbackController.hasOverlayOwner = false
                stopService(FloatingPlayerService.intent(this))
            }
            attachPlayerToCurrentSurface()
        }
        if (restoreMiniPlayerOnStart && !isInPictureInPictureMode) {
            restoreMiniPlayerOnStart = false
            showInAppMiniPlayer()
        }
    }

    override fun onResume() {
        super.onResume()
        // A quick return can resume this Activity before it has stopped.
        if (::binding.isInitialized && restoreListeningPlayback()) {
            syncFromActivePlaybackSession()
            attachPlayerToCurrentSurface()
        }
    }

    private fun restoreListeningPlayback(): Boolean {
        val returnedId = intent.getStringExtra(ListenVideoActivity.EXTRA_LISTENING_ID) ?: return false
        val selection = intent.getLongExtra(STATE_LISTENING_SELECTION, -1L)
        intent.removeExtra(ListenVideoActivity.EXTRA_LISTENING_ID)
        intent.removeExtra(STATE_LISTENING_SELECTION)
        if (playbackController.requestedMediaKey != intent.getStringExtra(EXTRA_MEDIA_KEY) ||
            selection != playbackController.selectionToken
        ) return false
        if (playbackController.isOffline) {
            playbackController.activeSession?.offlineDownloadId?.let { intent.putExtra(EXTRA_DOWNLOAD_ID, it) }
        }
        playbackController.endListening(returnedId)
        return true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        cancelPendingOverlayStart()
        playerGestureListener.cancel()
        applyPictureMode(PlayerPictureMode.FIT, showFeedback = false)
        resetFullscreenLock()
        setIntent(intent)
        preferredAnimeSite = intent.getStringExtra(EXTRA_ANIME_SOURCE)
        pendingEpisodeNumber = intent.getIntExtra(EXTRA_EPISODE_NUMBER, 0).takeIf { it > 0 }
        sourceSheet?.dismiss()
        introSheet?.dismiss()
        introSheet = null
        offlineBlockedDialog?.dismiss()
        offlineBlockedDialog = null
        autoPlayAnimeRequested = intent.requestsAnimeAutoPlay()
        detailJob?.cancel()
        onlineUpgradeJob?.cancel()
        playbackJob?.cancel()
        automaticAdvanceJob?.cancel()
        prefetchJob?.cancel()
        detail = null
        detailFromLocalFallback = false
        if (::relatedSectionController.isInitialized) relatedSectionController.reset()
        playingEpisode = null
        selectedEpisode = null
        offlineErrorShown = false
        if (playbackController.isReleased) playbackController = AppGraph.videoPlaybackController
        val nextMediaKey = intent.getStringExtra(EXTRA_MEDIA_KEY).orEmpty()
        if (::binding.isInitialized && playbackController.activeSession?.detail?.mediaKey != nextMediaKey) {
            playbackController.detach()
            binding.playerView.player = null
            binding.inAppMiniPlayerView.player = null
        }
        playbackController.openVideo(nextMediaKey, offlineDownloadId)
        playbackSelectionToken = playbackController.selectionToken
        if (::binding.isInitialized) {
            renderAnimePlaybackRetry()
            updateEpisodeButtons()
            updateListenVideoButtons()
        }
        loadRequestedDetail(nextMediaKey)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(EXTRA_AUTO_PLAY_ANIME, autoPlayAnimeRequested)
        outState.putString(STATE_PICTURE_MODE, pictureMode.name)
        pendingEpisodeNumber?.let { outState.putInt(EXTRA_EPISODE_NUMBER, it) }
        navigationHistory.saveToBundle(outState)
    }

    private fun Intent.requestsAnimeAutoPlay(): Boolean =
        getBooleanExtra(EXTRA_AUTO_PLAY_ANIME, false) &&
            getStringExtra(EXTRA_MEDIA_KEY)?.isAnimeKey() == true &&
            getStringExtra(EXTRA_DOWNLOAD_ID) == null

    private fun ownsPlaybackSelection(): Boolean =
        playbackSelectionToken == playbackController.selectionToken &&
        playbackController.requestedMediaKey == intent.getStringExtra(EXTRA_MEDIA_KEY) &&
            playbackController.requestedOfflineDownloadId == offlineDownloadId

    private fun loadRequestedDetail(mediaKey: String) {
        val downloadId = offlineDownloadId
        if (downloadId == null) {
            loadDetail(mediaKey)
        } else {
            if (playbackController.activeSession?.offlineDownloadId == downloadId) {
                syncFromActivePlaybackSession()
                attachPlayerToCurrentSurface()
                if (!isNetworkLost && playbackController.isOffline) {
                    upgradeToOnlineDetailIfAvailable(mediaKey)
                }
                return
            }
            detailJob?.cancel()
            onlineUpgradeJob?.cancel()
            val token = playbackSelectionToken
            renderDetailState(DetailState.Loading)
            detailJob = lifecycleScope.launch {
                try {
                    AppGraph.downloadRepository.awaitLoaded()
                    val cachedEpisode = AppGraph.downloadRepository.get(downloadId)?.metadata?.episode
                    val history = try {
                        cachedEpisode?.let { AppGraph.catalogRepository.getEpisodeHistory(mediaKey, it.episodeKey) }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Log.w(TAG, "Offline resume history unavailable: ${error.javaClass.simpleName}")
                        null
                    }
                    ensureActive()
                    if (token != playbackController.selectionToken || offlineDownloadId != downloadId) return@launch
                    val result = playbackController.loadOfflineDownload(downloadId, history?.progressMs ?: 0L, history?.durationMs ?: 0L)
                    handleEpisodeResult(result)
                    if (result is EpisodeSwitchResult.Failed) {
                        finish()
                    } else if (!isNetworkLost) {
                        upgradeToOnlineDetailIfAvailable(mediaKey)
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    if (token != playbackController.selectionToken) return@launch
                    Toast.makeText(this@VideoPlayerActivity, R.string.offline_playback_unavailable, Toast.LENGTH_LONG).show()
                    finish()
                }
            }
        }
    }

    private fun showOfflinePlaybackError() {
        if (!playbackController.hasOfflinePlaybackError) {
            offlineErrorShown = false
        } else if (!offlineErrorShown) {
            offlineErrorShown = true
            showPlayerFeedback(getString(R.string.offline_playback_unavailable))
        }
    }

    private fun setupStaticLists() {
        episodeAdapter = EpisodeAdapter { episode ->
            detail?.let { selectEpisode(it, episode) }
        }
        binding.episodeRecycler.apply {
            layoutManager = LinearLayoutManager(this@VideoPlayerActivity, RecyclerView.HORIZONTAL, false)
            val edge = resources.getDimensionPixelSize(R.dimen.episode_rail_padding)
            setPadding(edge, 0, edge, 0)
            itemAnimator = null
            adapter = episodeAdapter
        }
        relatedSectionController = PlayerRelatedSectionController(
            activity = this,
            binding = binding,
            isLargeScreen = ::isLargeScreen,
            currentMediaKey = { detail?.mediaKey },
            isPureOffline = { playbackController.isOffline },
            isNetworkLost = { isNetworkLost },
            onOpenOnlineVideo = ::openRelatedOnlineVideo,
            onOpenOfflineVideo = { item ->
                startActivity(offlineIntent(this, item.firstDownloadId, item.mediaKey))
            },
        ).also(PlayerRelatedSectionController::setup)
        binding.episodeAllButton.setOnClickListener { showEpisodePicker() }
        binding.root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            applyDetailContentWidth()
        }
        applyDetailContentWidth()
    }

    private fun centerEpisodeRail() {
        val rail = binding.episodeRecycler
        rail.doOnLayout {
            rail.smoothCenterItem(episodeAdapter.selectedPosition())
        }
    }

    private fun selectEpisode(detail: VideoDetail, episode: Episode) {
        if (!ownsPlaybackSelection() || this.detail?.mediaKey != detail.mediaKey) return
        if (!playbackController.isOffline && isNetworkLost) {
            val cachedKeys = completedEpisodeKeys(detail.mediaKey)
            if (episode.episodeKey !in cachedKeys) {
                showOfflineBlockedEpisodeDialog(detail, episode, cachedKeys)
                return
            }
        }
        if (episode.episodeKey == playingEpisode?.episodeKey && !playbackController.hasPlaybackError &&
            playbackController.animePlaybackFailure == null && !playbackController.isPlaybackEnded
        ) {
            centerEpisodeRail()
        } else {
            loadEpisodePlayback(detail, episode)
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun loadDetail(mediaKey: String) {
        if (mediaKey.isBlank()) {
            Toast.makeText(this, R.string.video_not_found, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val canResumeActiveSession = !playbackController.isPlaybackEnded &&
            !playbackController.hasPlaybackError && playbackController.animePlaybackFailure == null
        val active = playbackController.activeSession
        if (pendingEpisodeNumber == null && active?.detail?.mediaKey == mediaKey &&
            (!autoPlayAnimeRequested || canResumeActiveSession)
        ) {
            syncFromActivePlaybackSession()
            attachPlayerToCurrentSurface()
            if (autoPlayAnimeRequested) {
                autoPlayAnimeRequested = false
                if (!playbackController.playWhenReady) playbackController.togglePlayPause()
            }
            return
        }
        detailJob?.cancel()
        detail = null
        if (playbackTraceOn()) playbackTraceStart("detail")
        renderDetailState(DetailState.Loading)
        renderAnimePlaybackRetry()
        detailJob = lifecycleScope.launch {
            AppGraph.downloadRepository.awaitLoaded()
            val localCompleted = AppGraph.downloadRepository.completed(mediaKey)
            val loadedDetail = try {
                AppGraph.catalogRepository.getVideoDetail(mediaKey).also {
                    detailFromLocalFallback = false
                    isNetworkLost = !PlayerOfflineRelatedHelper.isNetworkConnected(this@VideoPlayerActivity)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                ensureActive()
                if (!ownsPlaybackSelection()) return@launch
                val fallback = localCompleted.firstOrNull()?.let { first ->
                    AppGraph.downloadRepository.filmSnapshot(mediaKey) ?: first.metadata?.detail
                }
                if (fallback != null) {
                    isNetworkLost = !PlayerOfflineRelatedHelper.isNetworkConnected(this@VideoPlayerActivity)
                    detailFromLocalFallback = true
                    fallback
                } else {
                    Log.w(TAG, "Detail request failed: ${error.javaClass.simpleName}")
                    val state = if (error is AnimeConfigMissing) DetailState.MissingAnimeConfig else DetailState.Failed
                    renderDetailState(state)
                    return@launch
                }
            }
            if (playbackTraceOn()) playbackTraceMark("detailLoaded")
            val history = try {
                AppGraph.catalogRepository.latestHistory(setOf(mediaKey))[mediaKey]
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Resume history unavailable: ${error.javaClass.simpleName}")
                null
            }
            ensureActive()
            if (!ownsPlaybackSelection()) return@launch
            if (playbackTraceOn()) playbackTraceMark("historyLoaded")
            detail = loadedDetail
            AppGraph.downloadRepository.rememberFilm(loadedDetail)
            renderDetail(loadedDetail)
            renderAnimePlaybackRetry()
            AppGraph.catalogRepository.markFavoriteEpisodesKnown(loadedDetail)
            val autoPlay = autoPlayAnimeRequested
            autoPlayAnimeRequested = false
            val requestedEpisodeNumber = pendingEpisodeNumber
            pendingEpisodeNumber = null
            intent.removeExtra(EXTRA_EPISODE_NUMBER)
            val cachedKeys = localCompleted.mapNotNullTo(mutableSetOf()) { it.metadata?.episode?.episodeKey }
            val fallbackCachedEpisode = loadedDetail.episodes.firstOrNull { it.episodeKey in cachedKeys }
            val explicitEpisode = PlaybackResumePolicy.episodeForNumber(loadedDetail, requestedEpisodeNumber)
            val explicitHistory = if (explicitEpisode != null) {
                history?.takeIf { it.episodeKey == explicitEpisode.episodeKey }
                    ?: try {
                        AppGraph.catalogRepository.getEpisodeHistory(mediaKey, explicitEpisode.episodeKey)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        null
                    }
            } else null
            ensureActive()
            if (!ownsPlaybackSelection()) return@launch
            val explicitTarget = if (requestedEpisodeNumber != null && explicitEpisode != null) {
                PlaybackResumePolicy.explicitTarget(loadedDetail, requestedEpisodeNumber, explicitHistory)
            } else null
            val target = explicitTarget ?: if (autoPlay || !mediaKey.isAnimeKey() || history != null) {
                PlaybackResumePolicy.target(loadedDetail, history)
            } else if (fallbackCachedEpisode != null) {
                PlaybackResumeTarget(fallbackCachedEpisode, 0L)
            } else null
            if (target != null) {
                val targetIsCached = target.episode.episodeKey in cachedKeys
                val savedDuration = if (explicitTarget != null) {
                    explicitHistory?.durationMs ?: 0L
                } else {
                    history?.takeIf { it.episodeKey == target.episode.episodeKey }?.durationMs ?: 0L
                }
                loadEpisodePlayback(
                    loadedDetail,
                    target.episode,
                    resumePositionMs = target.positionMs,
                    replacePending = explicitTarget != null,
                    startPlaying = explicitTarget != null || autoPlay || targetIsCached,
                    savedDurationMs = savedDuration,
                )
                // 详情已渲染，用户接下来最可能点的就是这一集：提前把地址取好。
                // 地址复用窗口只有 60 秒且强刷会绕过它，因此不会拿到过期直链；
                // 预取与真正的点集会合并成同一个请求。
                if (!targetIsCached && target.episode.mediaUrl.isNullOrBlank()) {
                    prefetchEpisodes(loadedDetail, listOf(target.episode))
                }
            } else if (mediaKey.isAnimeKey() && binding.playerView.player == null) {
                binding.playerView.showController()
            }
        }
    }

    /**
     * 提前解析播放地址，缩短用户点集到首帧的等待。
     *
     * 只在详情渲染后触发，且受当前选择守卫约束：预取结果回来时若用户已切走，
     * 直接丢弃。番剧链路不走这里——它每次解析都会打上游站点，预取可能触发限流。
     */
    private fun prefetchEpisodes(detail: VideoDetail, episodes: List<Episode>) {
        if (detail.mediaKey.isAnimeKey() || detail.episodes.isEmpty()) return
        prefetchJob?.cancel()
        prefetchJob = lifecycleScope.launch {
            for (episode in episodes) {
                ensureActive()
                try {
                    val resolved = AppGraph.catalogRepository.resolvePlayback(detail, episode)
                    if (!ownsPlaybackSelection() || this@VideoPlayerActivity.detail?.mediaKey != detail.mediaKey) {
                        return@launch
                    }
                    if (resolved.mediaUrl.isNullOrBlank()) return@launch
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // 预取失败不影响正常路径：用户点集时会重新解析。
                    return@launch
                }
            }
        }
    }

    private fun renderDetail(detail: VideoDetail) {
        val kind = PlayerDetailPresentation.classify(detail)
        binding.title.text = detail.title
        binding.fullScreenVideoTitle.text = detail.title
        renderDetailSummary(detail, kind)
        renderMovieLanguages(detail, kind)
        binding.episodeSection.isVisible = kind != PlayerMediaKind.MOVIE
        renderFavorite(AppGraph.catalogRepository.isFavorite(detail.mediaKey))
        binding.favoriteButton.setOnClickListener {
            val isFavorite = AppGraph.catalogRepository.toggleFavorite(detail)
            renderFavorite(isFavorite)
            showPlayerFeedback(
                getString(if (isFavorite) R.string.video_favorite_added else R.string.video_favorite_removed),
            )
        }
        binding.shareButton.setOnClickListener {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, detail.title)
            }, getString(R.string.video_share_chooser)))
        }

        val offline = playbackController.isOffline
        binding.onlineActionRow.isVisible = !offline
        binding.offlineActionRow.isVisible = offline
        binding.downloadButton.isVisible = !offline
        binding.favoriteButton.isVisible = !offline
        renderDetailState(DetailState.Content)
        renderNetworkAndBottomSection(detail, kind)
        updateEpisodeButtons()
        renderEpisodeSelection()
    }

    private fun renderFavorite(isFavorite: Boolean) {
        binding.favoriteButton.setText(if (isFavorite) R.string.video_favorited else R.string.video_favorite)
        binding.favoriteButton.setIconResource(if (isFavorite) R.drawable.ic_favorite else R.drawable.ic_heart)
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun renderDetailSummary(detail: VideoDetail, kind: PlayerMediaKind) {
        val pureOffline = playbackController.isOffline
        val playingLocalCache = playbackController.activeSession?.takeIf { it.detail.mediaKey == detail.mediaKey }
            ?.offlineDownloadId != null
        binding.detailOfflineBadge.isVisible = pureOffline || playingLocalCache

        if (pureOffline) {
            binding.detailScore.isVisible = false
            val completed = AppGraph.downloadRepository.completed(detail.mediaKey)
            val totalBytes = completed.sumOf { task ->
                task.download.bytesDownloaded.takeIf { it > 0L }
                    ?: task.download.contentLength.takeIf { it > 0L }
                    ?: 0L
            }
            val sizeText = getString(R.string.player_offline_local_size, PlayerOfflineRelatedHelper.formatByteSize(totalBytes))
            val parts = buildList {
                if (kind != PlayerMediaKind.MOVIE) {
                    add(getString(R.string.player_offline_cached_count, completed.size.coerceAtLeast(1)))
                }
                if (totalBytes > 0L) add(sizeText)
            }
            binding.meta.text = parts.joinToString(" · ")
            binding.meta.isVisible = binding.meta.text.isNotEmpty()
        } else {
            val score = PlayerDetailPresentation.formatScore(detail.score)
            val playCount = PlayerDetailPresentation.formatPlayCount(detail.playCount)
            val status = if (kind == PlayerMediaKind.ANIME && detail.episodes.isEmpty()) {
                getString(R.string.anime_empty_episodes)
            } else {
                PlayerDetailPresentation.statusText(detail, kind)
            }
            binding.detailScore.isVisible = score != null
            binding.detailScore.text = score?.let { "★ $it" }.orEmpty()
            val trailingParts = listOfNotNull(playCount, status)
            val metaText = trailingParts.joinToString(" · ")
            binding.meta.text = if (score != null && metaText.isNotEmpty()) " · $metaText" else metaText
            binding.meta.isVisible = binding.meta.text.isNotEmpty()
        }
        binding.detailIntroLabel.setText(
            if (kind == PlayerMediaKind.ANIME) R.string.video_detail_anime_action else R.string.video_detail_intro_action,
        )
    }

    private fun renderNetworkAndBottomSection(detail: VideoDetail, kind: PlayerMediaKind) {
        if (::relatedSectionController.isInitialized) {
            relatedSectionController.render(detail, kind)
        }
    }

    private fun openRelatedOnlineVideo(video: VideoSummary) {
        val targetKey = video.mediaKey.trim()
        if (targetKey.isEmpty()) return
        val currentKey = detail?.mediaKey ?: intent.getStringExtra(EXTRA_MEDIA_KEY)
        if (currentKey == targetKey) return
        playbackController.saveHistory()
        navigationHistory.pushBeforeNavigating(currentKey, targetKey)
        binding.contentScroll.scrollTo(0, 0)
        onNewIntent(
            intent(
                context = this,
                mediaKey = targetKey,
                autoPlayAnime = targetKey.isAnimeKey(),
            ),
        )
    }

    private fun navigateBackToPreviousVideo(): Boolean {
        val previousKey = navigationHistory.popPrevious() ?: return false
        playbackController.saveHistory()
        binding.contentScroll.scrollTo(0, 0)
        onNewIntent(
            intent(
                context = this,
                mediaKey = previousKey,
                autoPlayAnime = previousKey.isAnimeKey(),
            ),
        )
        return true
    }

    private fun completedEpisodeKeys(mediaKey: String): Set<String> =
        AppGraph.downloadRepository.completed(mediaKey)
            .mapNotNullTo(mutableSetOf()) { it.metadata?.episode?.episodeKey }

    private fun showOfflineBlockedEpisodeDialog(
        detail: VideoDetail,
        episode: Episode,
        cachedKeys: Set<String>,
    ) {
        val index = detail.episodes.indexOfFirst { it.episodeKey == episode.episodeKey }.coerceAtLeast(0)
        val label = EpisodeAdapter.cardNumberLabel(episode, index)
        val cachedEpisode = detail.episodes.firstOrNull { it.episodeKey in cachedKeys }
        val builder = appAlertDialog()
            .setTitle(R.string.player_offline_blocked_title)
            .setMessage(getString(R.string.player_offline_blocked_message, label))
            .setPositiveButton(R.string.player_network_lost_retry) { _, _ -> retryNetworkConnection() }
        if (cachedEpisode != null) {
            builder.setNegativeButton(R.string.player_offline_blocked_watch_cached) { _, _ ->
                loadEpisodePlayback(detail, cachedEpisode, startPlaying = true)
            }
        } else {
            builder.setNegativeButton(R.string.confirmation_cancel, null)
        }
        offlineBlockedDialog?.dismiss()
        offlineBlockedDialog = builder.create().also(::presentPlayerDialog)
    }

    private fun retryNetworkConnection() {
        val connected = PlayerOfflineRelatedHelper.isNetworkConnected(this)
        isNetworkLost = !connected
        val currentDetail = detail
        if (currentDetail != null) {
            val kind = PlayerDetailPresentation.classify(currentDetail)
            renderDetailSummary(currentDetail, kind)
            renderNetworkAndBottomSection(currentDetail, kind)
            renderEpisodeSelection()
            if (connected && (playbackController.isOffline || detailFromLocalFallback)) {
                upgradeToOnlineDetailIfAvailable(currentDetail.mediaKey)
            }
        }
        if (!connected) {
            showPlayerFeedback(getString(R.string.player_network_lost_title))
        }
    }

    /**
     * 联网时后台拉取完整在线详情，将纯离线入口或断网回退的本地快照无感升级为完整选集视图，
     * 同时不中断当前正在播放的本地离线缓存。
     */
    private fun upgradeToOnlineDetailIfAvailable(mediaKey: String) {
        if (mediaKey.isBlank() || isNetworkLost) return
        onlineUpgradeJob?.cancel()
        val token = playbackSelectionToken
        onlineUpgradeJob = lifecycleScope.launch {
            val onlineDetail = try {
                AppGraph.catalogRepository.getVideoDetail(mediaKey)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                return@launch
            }
            ensureActive()
            if (token != playbackController.selectionToken ||
                intent.getStringExtra(EXTRA_MEDIA_KEY) != mediaKey ||
                isNetworkLost
            ) return@launch
            if (playbackController.isOffline) {
                if (!playbackController.promoteOfflineToOnline(onlineDetail)) return@launch
                intent.removeExtra(EXTRA_DOWNLOAD_ID)
            }
            detailFromLocalFallback = false
            detail = onlineDetail
            AppGraph.downloadRepository.rememberFilm(onlineDetail)
            AppGraph.catalogRepository.markFavoriteEpisodesKnown(onlineDetail)
            renderDetail(onlineDetail)
            renderAnimePlaybackRetry()
        }
    }

    private fun registerNetworkMonitor() {
        val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                runOnUiThread { onNetworkConnectivityChanged(connected = true) }
            }

            override fun onLost(network: Network) {
                runOnUiThread {
                    val stillConnected = PlayerOfflineRelatedHelper.isNetworkConnected(this@VideoPlayerActivity)
                    onNetworkConnectivityChanged(connected = stillConnected)
                }
            }
        }
        networkCallback = callback
        runCatching { manager.registerDefaultNetworkCallback(callback) }
    }

    private fun onNetworkConnectivityChanged(connected: Boolean) {
        if (isFinishing || isDestroyed) return
        val lost = !connected
        if (isNetworkLost == lost) return
        isNetworkLost = lost
        val currentDetail = detail ?: return
        val kind = PlayerDetailPresentation.classify(currentDetail)
        renderNetworkAndBottomSection(currentDetail, kind)
        renderEpisodeSelection()
        if (connected && (playbackController.isOffline || detailFromLocalFallback)) {
            upgradeToOnlineDetailIfAvailable(currentDetail.mediaKey)
        }
    }

    private fun renderMovieLanguages(detail: VideoDetail, kind: PlayerMediaKind) {
        val show = kind == PlayerMediaKind.MOVIE && !playbackController.isOffline && detail.languages.size > 1
        binding.movieLanguageSection.isVisible = show
        binding.movieLanguageGroup.removeAllViews()
        if (!show) return
        val hPad = dpToPx(14)
        val heightPx = dpToPx(36)
        detail.languages.forEach { lang ->
            val selected = lang.mediaKey == detail.mediaKey
            val pill = android.widget.TextView(this).apply {
                text = lang.name
                textSize = 12.5f
                setTypeface(typeface, if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                gravity = android.view.Gravity.CENTER
                setPadding(hPad, 0, hPad, 0)
                layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, heightPx)
                setBackgroundResource(if (selected) R.drawable.bg_chip_selected else R.drawable.bg_chip)
                setTextColor(getColor(if (selected) R.color.accent_text else R.color.text_primary))
                attachPressFeedback(PressFeedbackTier.BUTTON)
                setOnClickListener {
                    if (lang.mediaKey == this@VideoPlayerActivity.detail?.mediaKey) return@setOnClickListener
                    onNewIntent(intent(this@VideoPlayerActivity, lang.mediaKey))
                }
            }
            binding.movieLanguageGroup.addView(pill)
        }
    }

    private fun renderDetailState(state: DetailState) {
        detailState = state
        val configMissing = state == DetailState.MissingAnimeConfig
        binding.contentScroll.isVisible = state == DetailState.Content
        binding.detailSkeleton.root.isVisible = state == DetailState.Loading
        binding.detailErrorMessage.setText(
            if (configMissing) R.string.anime_source_missing else R.string.video_detail_load_failed,
        )
        binding.detailRecoveryButton.setText(
            if (configMissing) R.string.anime_source_picker else R.string.navigation_retry,
        )
        binding.detailError.isVisible = configMissing || state == DetailState.Failed
        binding.animeSourceSummary.isVisible =
            state == DetailState.Content && !playbackController.isOffline && detail?.mediaKey?.isAnimeKey() == true
        if (state == DetailState.Loading) {
            binding.contentScroll.scrollTo(0, 0)
            binding.fullScreenVideoTitle.text = null
        }
    }

    private fun loadEpisodePlayback(
        detail: VideoDetail,
        episode: Episode,
        resumePositionMs: Long = 0L,
        line: AnimePlaybackLine? = null,
        replacePending: Boolean = false,
        startPlaying: Boolean = false,
        savedDurationMs: Long = 0L,
        rememberPreference: Boolean = true,
        preserveBrowseMemory: Boolean = false,
    ) {
        if (playbackController.isLoading && !replacePending) return
        val previousJob = playbackJob
        val previousAdvance = automaticAdvanceJob
        playbackJob = lifecycleScope.launch {
            if (replacePending) {
                previousJob?.cancelAndJoin()
                previousAdvance?.cancelAndJoin()
                playbackController.cancelAnimeRecovery()
            }
            if (!ownsPlaybackSelection() || detail.mediaKey != playbackController.requestedMediaKey) return@launch
            val result = if (line == null) {
                playbackController.loadEpisode(detail, episode, resumePositionMs, preferredAnimeSite,
                    startPlaying = startPlaying, savedDurationMs = savedDurationMs)
            } else if (rememberPreference && !preserveBrowseMemory) {
                playbackController.switchAnimeLine(detail, episode, line, resumePositionMs)
            } else {
                playbackController.switchAnimeLine(
                    detail,
                    episode,
                    line,
                    resumePositionMs,
                    rememberPreference = rememberPreference,
                    preserveBrowseMemory = preserveBrowseMemory,
                )
            }
            if (line != null && result == EpisodeSwitchResult.Failed &&
                playbackController.animePlaybackFailure?.sourceId != null
            ) {
                showPlayerFeedback(getString(R.string.anime_source_line_failed))
            }
            handleEpisodeResult(result)
        }
    }

    private fun switchEpisode(offset: Int) {
        if (playbackController.isLoading) return
        playerGestureListener.cancel()
        playbackJob = lifecycleScope.launch { handleEpisodeResult(playbackController.switchEpisode(offset)) }
    }

    private fun handleEpisodeResult(result: EpisodeSwitchResult) {
        when (result) {
            is EpisodeSwitchResult.Switched -> {
                syncFromActivePlaybackSession()
                if (!playbackController.hasOverlayOwner) attachPlayerToCurrentSurface()
            }
            EpisodeSwitchResult.Failed -> {
                resetFullscreenLock()
                if (playbackController.hasOfflinePlaybackError) showOfflinePlaybackError()
                else if (playbackController.requestedMediaKey?.isAnimeKey() == true) renderAnimePlaybackRetry()
                else showPlayerFeedback(getString(R.string.video_stream_load_failed))
            }
            EpisodeSwitchResult.Unavailable -> Unit
        }
        updateEpisodeButtons()
    }

    private fun renderAnimePlaybackRetry() {
        if (!::animeOverlayController.isInitialized) return
        val mediaKey = intent.getStringExtra(EXTRA_MEDIA_KEY).orEmpty()
        val owns = ownsPlaybackSelection()
        animeOverlayController.render(
            mediaKey = mediaKey,
            detail = detail,
            isDetailLoading = detailState == DetailState.Loading,
            isContentLoaded = detailState == DetailState.Content,
            autoPlayAnimeRequested = autoPlayAnimeRequested,
            isOffline = playbackController.isOffline,
            ownsSelection = owns,
            inPipOrMiniPlayer = restorePipLayout != null || isInAppMiniPlayerVisible,
            controller = playbackController,
        )
        if (binding.animeSourceSummary.isVisible && owns) {
            sourceSheet?.highlight(playbackController.activeAnimeLine)
            val target = sourceSelectionEpisode()
            if (sourceSheet != null && sourceSheetEpisodeKey != target?.episodeKey) {
                sourceSheetEpisodeKey = target?.episodeKey
                sourceSheet?.load(detail, target)
            }
        }
    }

    private fun retryAnimePlayback() {
        if (!ownsPlaybackSelection() || playbackController.isLoading) return
        val mediaKey = intent.getStringExtra(EXTRA_MEDIA_KEY).orEmpty()
        if (!mediaKey.isAnimeKey()) return
        val failure = playbackController.animePlaybackFailure
        if (failure?.reason == AnimeFailureReason.ConfigMissing) {
            selectAnimeSource()
            return
        }
        if (failure?.reason == AnimeFailureReason.NoPlayableSource) {
            selectAutomaticAnimeSource()
            return
        }
        val currentDetail = detail ?: return
        val active = playbackController.activeSession?.takeIf { it.detail.mediaKey == mediaKey }
        val episode = failure?.episode ?: active?.episode ?: return
        val resume = failure?.resumePositionMs ?: playbackController.currentPositionMs
        loadEpisodePlayback(currentDetail, episode, resume)
    }

    private fun selectAnimeSource() {
        if (!ownsPlaybackSelection() || sourceSheet != null) return
        val mediaKey = intent.getStringExtra(EXTRA_MEDIA_KEY).orEmpty()
        if (!mediaKey.isAnimeKey() || playbackController.isOffline) return
        if (isNetworkLost) {
            showPlayerFeedback(getString(R.string.player_network_lost_source_hint))
            return
        }
        val episode = sourceSelectionEpisode()
        sourceSheetEpisodeKey = episode?.episodeKey
        sourceSheet = AnimePlaybackSourceSheet(
            activity = this,
            sources = AppGraph.animePlaybackSources,
            queryFor = playbackController::animeSourceQuery,
            onAutomatic = ::selectAutomaticAnimeSource,
            onLine = { target, line ->
                val currentDetail = detail
                if (currentDetail != null && currentDetail.mediaKey == mediaKey && ownsPlaybackSelection() &&
                    sourceSelectionEpisode()?.episodeKey == target.episodeKey
                ) {
                    val active = playbackController.activeSession?.episode
                    if (line.key != playbackController.activeAnimeLine || active?.episodeKey != target.episodeKey ||
                        playbackController.hasPlaybackError || playbackController.isLoading
                    ) {
                        loadEpisodePlayback(currentDetail, target, animeResumePosition(target), line, replacePending = true)
                    } else {
                        playbackController.preferActiveAnimeLine()
                    }
                }
            },
            onManualPick = { pick ->
                val currentDetail = detail
                if (currentDetail != null && currentDetail.mediaKey == mediaKey && ownsPlaybackSelection()) {
                    if (pick.rememberSelection) {
                        AppGraph.animePlaybackSources.saveBrowseMemory(currentDetail.mediaKey, pick.toBrowseMemory())
                    } else {
                        AppGraph.animePlaybackSources.clearBrowseMemory(currentDetail.mediaKey)
                    }
                    loadEpisodePlayback(
                        detail = currentDetail,
                        episode = pick.targetEpisode,
                        resumePositionMs = animeResumePosition(pick.targetEpisode),
                        line = pick.toPlaybackLine(),
                        replacePending = true,
                        rememberPreference = pick.rememberSelection,
                        preserveBrowseMemory = true,
                    )
                }
            },
            onUpdated = {
                if (!ownsPlaybackSelection() || intent.getStringExtra(EXTRA_MEDIA_KEY) != mediaKey) return@AnimePlaybackSourceSheet
                if (detailState == DetailState.MissingAnimeConfig) loadDetail(mediaKey) else renderAnimePlaybackRetry()
                sourceSheet?.load(detail, sourceSelectionEpisode())
            },
            onDismissed = { sourceSheet = null },
            sidePanel = newSidePanel(wide = true),
            present = ::presentPlayerDialog,
        ).also {
            it.highlight(playbackController.activeAnimeLine)
            it.show()
            it.load(detail, episode)
        }
    }

    private fun sourceSelectionEpisode(): Episode? =
        playbackController.pendingEpisode ?: playbackController.animePlaybackFailure?.episode
            ?: playbackController.activeSession?.episode ?: selectedEpisode ?: detail?.episodes?.firstOrNull()

    private fun animeResumePosition(episode: Episode): Long =
        playbackController.animePlaybackFailure?.takeIf { it.episode.episodeKey == episode.episodeKey }?.resumePositionMs
            ?: playbackController.currentPositionMs.takeIf {
                playbackController.activeSession?.episode?.episodeKey == episode.episodeKey
            } ?: 0L

    private fun selectAutomaticAnimeSource() {
        if (!ownsPlaybackSelection()) return
        val currentDetail = detail ?: return
        val missingSource = playbackController.animePlaybackFailure?.takeIf {
            it.reason == AnimeFailureReason.NoPlayableSource
        }
        val episode = missingSource?.episode ?: sourceSelectionEpisode() ?: return
        val sources = AppGraph.animePlaybackSources
        if (missingSource != null) sources.invalidateSiteCache(currentDetail.mediaKey)
        val hadBrowseMemory = sources.browseMemory(currentDetail.mediaKey) != null
        if (hadBrowseMemory) {
            sources.clearBrowseMemory(currentDetail.mediaKey)
            sources.playedLine(currentDetail.mediaKey, episode.episodeKey)?.let { played ->
                sources.clearPlayedLine(currentDetail.mediaKey, episode.episodeKey, played)
            }
        }
        val healthy = playbackController.activeSession?.episode?.episodeKey == episode.episodeKey &&
            !playbackController.hasPlaybackError && !playbackController.isPlaybackEnded && !playbackController.isLoading
        if (missingSource != null || !healthy || hadBrowseMemory) {
            loadEpisodePlayback(currentDetail, episode, animeResumePosition(episode), replacePending = true)
        }
    }

    private fun updateEpisodeButtons() {
        val session = playbackController.activeSession?.takeIf { it.detail.mediaKey == intent.getStringExtra(EXTRA_MEDIA_KEY) }
        val index = session?.detail?.episodes?.indexOfFirst { it.episodeKey == session.episode.episodeKey } ?: -1
        val count = session?.detail?.episodes?.size ?: 0
        val multiple = (detail?.episodes?.size ?: count) > 1
        binding.playerView.findViewById<View>(R.id.portraitPlayPauseButton).isVisible = !isFullScreen
        binding.playerView.findViewById<View>(R.id.portraitFullScreenButton).isVisible = !isFullScreen
        binding.playerView.findViewById<View>(R.id.playerToolbarRow).isVisible = isFullScreen
        binding.playerView.findViewById<View>(MediaR.id.exo_time)?.let { timeRow ->
            val hPad = if (isFullScreen) dpToPx(14) else 0
            timeRow.setPadding(hPad, 0, hPad, 0)
        }
        binding.playerView.findViewById<View>(R.id.playerSleepTimerButton).isVisible = isFullScreen
        binding.playerView.findViewById<View>(R.id.playerNextEpisodeButton).apply {
            isVisible = isFullScreen && multiple
            isEnabled = !playbackController.isLoading && index >= 0 && index + 1 < count
            alpha = if (isEnabled) 1f else 0.4f
        }
        binding.playerView.findViewById<View>(R.id.playerEpisodePickerButton).apply {
            isVisible = isFullScreen && multiple
            isEnabled = detail != null && !playbackController.isLoading
        }
        val player = binding.playerView.player
        binding.playerView.findViewById<android.widget.TextView>(R.id.playerSpeedButton).apply {
            isVisible = isFullScreen && player?.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH) == true
            val speed = player?.playbackParameters?.speed ?: 1f
            text = getString(R.string.player_speed_value, speed.toString().removeSuffix(".0"))
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun updateCompactPlayPause() {
        val player = binding.playerView.player
        val showPlay = Util.shouldShowPlayButton(player)
        for (id in listOf(R.id.portraitPlayPauseButton, R.id.playerCompactPlayPause)) {
            binding.playerView.findViewById<ImageButton>(id).apply {
                setImageResource(if (showPlay) R.drawable.ic_play else R.drawable.ic_pause)
                contentDescription = getString(if (showPlay) R.string.player_play else R.string.player_pause)
                isEnabled = player?.isCommandAvailable(Player.COMMAND_PLAY_PAUSE) == true
            }
        }
    }

    private fun newSidePanel(wide: Boolean = false): PlayerSidePanel? =
        if (isFullScreen && binding.playerView.width > 0) PlayerSidePanel(this, binding.playerView.width, wide) else null

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun presentPlayerDialog(dialog: Dialog) {
        playerGestureListener.cancel()
        if (dialog !is PlayerSidePanel) {
            dialog.show()
            return
        }
        val controller = binding.playerView.findViewById<PlayerControlView>(MediaR.id.exo_controller)
        val title = binding.fullScreenTitleBar
        val lockButton = binding.fullScreenLockButton
        val previous = activeSidePanel
        activeSidePanel = dialog
        if (previous == null) restorePlayerController = controllerVisibility == View.VISIBLE
        else {
            previous.onAfterExit = null
            previous.dismissImmediately()
        }
        dialog.onAfterExit = null
        dialog.addOnClosed {
            if (activeSidePanel === dialog) {
                activeSidePanel = null
                controller.animate().cancel()
                title.animate().cancel()
                lockButton.animate().cancel()
                controller.alpha = 1f
                title.alpha = 1f
                lockButton.alpha = 1f
                renderFullscreenLock()
                if (restorePlayerController && binding.playerView.useController) binding.playerView.showController()
                restorePlayerController = false
            }
        }
        val open = {
            if (activeSidePanel === dialog && !isFinishing && !isDestroyed) {
                binding.playerView.useController = false
                controller.alpha = 1f
                title.alpha = 1f
                lockButton.alpha = 1f
                dialog.show()
            }
        }
        if (previous != null || controllerVisibility != View.VISIBLE || !panelMotionEnabled()) open()
        else {
            title.animate().alpha(0f).setDuration(125L).setInterpolator(panelEasing).start()
            lockButton.animate().alpha(0f).setDuration(125L).setInterpolator(panelEasing).start()
            controller.animate().alpha(0f).setDuration(125L).setInterpolator(panelEasing).withEndAction(open).start()
        }
    }

    private fun dismissPlayerSidePanel() {
        restorePlayerController = false
        activeSidePanel?.apply {
            onAfterExit = null
            dismissImmediately()
        }
    }

    private fun showSeriesSkipSheet() {
        val series = detail?.takeIf { it.episodes.size > 1 } ?: return
        if (!ownsPlaybackSelection() || series.mediaKey != playbackController.requestedMediaKey) return
        fun availablePlayback(): SeriesAutoSkipSheet.Playback? {
            if (!ownsPlaybackSelection() || !playbackController.canSeek) return null
            val episode = playbackController.activeSession
                ?.takeIf { it.detail.mediaKey == series.mediaKey }?.episode ?: return null
            val duration = playbackController.durationMs
            if (playbackController.hasPlaybackError) return null
            val position = playbackController.currentPositionMs.coerceIn(0L, duration)
            return SeriesAutoSkipSheet.Playback(episode, duration, position, playbackController.supportsSeeking)
        }
        seriesSkipSheet?.dismiss()
        seriesSkipSheet = SeriesAutoSkipSheet.show(
            this, autoSkipPreferenceStore.getSeriesTimes(series.mediaKey),
            playback = ::availablePlayback,
            beginSeekPreview = {
                val active = playbackController.activeSession
                if (ownsPlaybackSelection() && active?.detail?.mediaKey == series.mediaKey) {
                    playbackController.beginSeekPreview()
                } else null
            },
            observePlayback = { refresh ->
                val stopState = playbackController.addStateListener(refresh)
                val stopPosition = playbackController.addPositionListener { refresh() }
                val stopObserving = {
                    stopState()
                    stopPosition()
                }
                stopObserving
            },
            sidePanel = newSidePanel(wide = true),
            present = ::presentPlayerDialog,
        ) {
            autoSkipPreferenceStore.setSeriesTimes(series.mediaKey, it)
            showPlayerFeedback(getString(R.string.player_feedback_skip_saved))
        }
    }

    private fun showSleepTimer(inPlayer: Boolean = true) {
        sleepTimerDialog?.dismiss()
        sleepTimerDialog = SleepTimerDialog.showTimer(
            this, playbackController, panel = if (inPlayer) newSidePanel() else null,
            inPlayer = inPlayer,
            onSelectedOption = { option ->
                val message = when (option) {
                    SleepTimerOption.OFF -> getString(R.string.player_feedback_sleep_timer_off)
                    SleepTimerOption.END_OF_EPISODE -> getString(R.string.player_feedback_sleep_timer_end)
                    SleepTimerOption.MINUTES_15 -> getString(R.string.player_feedback_sleep_timer_minutes, 15)
                    SleepTimerOption.MINUTES_30 -> getString(R.string.player_feedback_sleep_timer_minutes, 30)
                    SleepTimerOption.MINUTES_60 -> getString(R.string.player_feedback_sleep_timer_minutes, 60)
                }
                if (inPlayer) {
                    showPlayerFeedback(message)
                } else {
                    Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
                }
            },
            present = ::presentPlayerDialog,
        )
    }

    private fun handlePlaybackPosition(positionMs: Long) {
        renderNextEpisodeHint()
        advanceEpisodeAutomatically(positionMs)
    }

    private fun advanceEpisodeAutomatically(positionMs: Long? = null) {
        if (playbackController.isListening || playerGestureListener.isBoostingFromPause ||
            automaticAdvanceJob?.isActive == true || playbackController.isLoading
        ) return
        automaticAdvanceJob = lifecycleScope.launch {
            handleEpisodeResult(playbackController.advanceAutomatically(positionMs))
        }
    }

    private fun renderNextEpisodeHint() {
        val show = playbackController.showNextEpisodeHint
        feedbackController.setPersistentHint(if (show) getString(R.string.player_next_episode_hint) else null)
        binding.miniNextEpisodeHint.isVisible = show
    }

    private fun attachPlayerToCurrentSurface() {
        if (playbackController.isListening) return
        playerGestureListener.cancel()
        if (isInAppMiniPlayerVisible && restorePipLayout == null) {
            playbackController.attach(binding.inAppMiniPlayerView)
        } else {
            playbackController.attach(binding.playerView)
        }
        val player = binding.playerView.player.takeUnless { isInAppMiniPlayerVisible && restorePipLayout == null }
        if (speedPlayer !== player) {
            speedPlayer?.removeListener(speedListener)
            speedPlayer = player
            player?.addListener(speedListener)
        }
        updateEpisodeButtons()
        updateCompactPlayPause()
    }

    private fun canSeekFromDetail(): Boolean =
        ownsPlaybackSelection() && playbackController.canSeek && !playbackController.hasPlaybackError &&
            activeSidePanel == null && restorePipLayout == null && !isInAppMiniPlayerVisible &&
            fullscreenLockState.value == FullscreenLockState.Value.UNLOCKED &&
            binding.playerView.player != null && playbackController.supportsSeeking

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun applyPictureMode(mode: PlayerPictureMode, showFeedback: Boolean = false) {
        pictureMode = mode
        if (restorePipLayout == null) binding.playerView.resizeMode = mode.resizeMode
        if (showFeedback) {
            showPlayerFeedback(getString(R.string.player_feedback_picture_mode, getString(mode.label)))
        }
    }

    private fun handleBack() {
        activeSidePanel?.let { panel ->
            if (panel.isShowing) panel.dismiss() else panel.dismissImmediately()
            return
        }
        when (
            VideoPlayerBackBehavior.action(
                isFullScreen = isFullScreen,
                canMinimizeInApp = currentDestination() == PlaybackDestination.IN_APP_MINI_PLAYER,
                hasPreviousVideo = navigationHistory.canPop(),
            )
        ) {
            VideoPlayerBackAction.EXIT_FULL_SCREEN -> setFullScreen(false)
            VideoPlayerBackAction.POP_PREVIOUS_VIDEO -> {
                if (!navigateBackToPreviousVideo()) closePlayback()
            }
            VideoPlayerBackAction.MINIMIZE_TO_IN_APP_PLAYER -> showInAppMiniPlayer()
            VideoPlayerBackAction.NAVIGATE_UP -> closePlayback()
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun setFullScreen(enabled: Boolean) {
        playerGestureListener.cancel()
        dismissPlayerSidePanel()
        isFullScreen = enabled
        updateEpisodeButtons()
        if (!enabled) resetFullscreenLock()
        // 平板等大屏不强制竖屏，否则退出全屏会把用户按回竖屏
        requestedOrientation = when {
            !enabled && isLargeScreen() -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            enabled -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        for (id in listOf(R.id.fullScreenButton, R.id.playerCompactFullscreen)) {
            binding.playerView.findViewById<ImageButton>(id).apply {
                setImageResource(if (enabled) R.drawable.ic_fullscreen_exit else R.drawable.ic_fullscreen)
                contentDescription = getString(if (enabled) R.string.player_exit_fullscreen else R.string.hardcoded_text_023)
            }
        }
        WindowCompat.getInsetsController(window, binding.root).apply {
            systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (enabled) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
        }
        ViewCompat.requestApplyInsets(binding.pageContent)
        ViewCompat.requestApplyInsets(binding.playerContainer)
        updatePlayerTopBars()
        binding.detailBody.isVisible = !enabled && !isInAppMiniPlayerVisible
        binding.animeSwitchSourceButton.isVisible = enabled
        (binding.playerContainer.layoutParams as LinearLayout.LayoutParams).apply {
            height = if (enabled) 0 else normalPlayerHeight()
            weight = if (enabled) 1f else 0f
            binding.playerContainer.layoutParams = this
        }
        renderFullscreenLock()
        binding.playerView.showController()
    }

    /**
     * 普通播放态的高度：按 16:9 跟随宽度，并限制在窗口高度的一半以内。
     *
     * 固定 211dp 在平板上会明显偏小，而纯按比例又会在横屏矮窗口里挤掉内容区。
     */
    private fun normalPlayerHeight(): Int {
        // On wide screens the video follows the capped detail column instead of the whole window.
        val liquidWidth = contentColumnWidthPx(binding.root.width)
        val width = binding.playerContainer.width.takeIf { it > 0 } ?: liquidWidth
        val byRatio = (width.toLong() * 9 / 16).toInt()
        val maxByWindow = (resources.displayMetrics.heightPixels * 0.5f).toInt()
        // 下限同样受窗口上限约束，否则极矮的窗口里下限会反过来超过上限
        val minHeight = minOf(dpToPx(NORMAL_PLAYER_HEIGHT_DP / 2), maxByWindow)
        return byRatio.coerceAtMost(maxByWindow).coerceAtLeast(minHeight)
    }

    private fun resetFullscreenLock() {
        binding.root.removeCallbacks(unlockPromptHideRunnable)
        if (fullscreenLockState.value == FullscreenLockState.Value.UNLOCKED) return
        fullscreenLockState.reset()
        renderFullscreenLock()
    }

    private fun renderFullscreenLock() {
        val locked = fullscreenLockState.value != FullscreenLockState.Value.UNLOCKED
        val unlockPromptVisible = fullscreenLockState.value == FullscreenLockState.Value.UNLOCK_PROMPT
        binding.fullScreenLockOverlay.isVisible = isFullScreen && restorePipLayout == null && locked
        binding.fullScreenUnlockButton.isVisible = isFullScreen && restorePipLayout == null && unlockPromptVisible
        if (!binding.fullScreenUnlockButton.isVisible) binding.root.removeCallbacks(unlockPromptHideRunnable)
        val useController = !locked && restorePipLayout == null && activeSidePanel == null
        if (binding.playerView.useController != useController) binding.playerView.useController = useController
        binding.playerView.importantForAccessibility = if (locked) {
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        } else {
            View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        }
        feedbackController.setLocked(locked)
        if (locked) {
            playerGestureListener.cancel()
        }
        updatePlayerTopBars()
    }

    private fun applyFullscreenHudInsets(insets: WindowInsetsCompat) {
        val bottomBar = binding.playerView.findViewById<View>(MediaR.id.exo_bottom_bar)
        if (!isFullScreen || restorePipLayout != null) {
            val hPad = dpToPx(8)
            bottomBar?.setPadding(hPad, 0, hPad, dpToPx(4))
            binding.fullScreenTitleBar.setPadding(dpToPx(16), 0, dpToPx(16), 0)
            updateEndMargin(binding.fullScreenLockButton, dpToPx(16))
            updateEndMargin(binding.fullScreenUnlockButton, dpToPx(16))
            feedbackController.updateTopMargin(dpToPx(52))
            return
        }
        val safe = insets.getInsets(WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.systemBars())
        val safeLeft = maxOf(safe.left, dpToPx(24))
        val safeRight = maxOf(safe.right, dpToPx(24))
        val safeTop = maxOf(safe.top, dpToPx(10))
        val safeBottom = maxOf(safe.bottom, dpToPx(10))
        binding.fullScreenTitleBar.setPadding(safeLeft, safeTop, safeRight, 0)
        bottomBar?.setPadding(safeLeft, 0, safeRight, safeBottom)
        updateEndMargin(binding.fullScreenLockButton, safeRight)
        updateEndMargin(binding.fullScreenUnlockButton, safeRight)
        feedbackController.updateTopMargin(safeTop + dpToPx(52))
    }

    private fun updateEndMargin(view: View, marginEndPx: Int) {
        val lp = view.layoutParams as? android.view.ViewGroup.MarginLayoutParams ?: return
        if (lp.marginEnd != marginEndPx) {
            lp.marginEnd = marginEndPx
            view.layoutParams = lp
        }
    }

    private fun updatePlayerTopBars() {
        val visible = controllerVisibility == View.VISIBLE &&
            restorePipLayout == null && fullscreenLockState.value == FullscreenLockState.Value.UNLOCKED
        val showFullScreenControls = visible &&
            FullScreenControlVisibility.shouldShowTitleBar(isFullScreen, controllerVisibility)
        binding.playerTopBar.isVisible = visible && !isFullScreen
        binding.fullScreenTitleBar.isVisible = showFullScreenControls
        binding.fullScreenLockButton.isVisible = showFullScreenControls
    }

    private fun updateListenVideoButtons() {
        val enabled = ownsPlaybackSelection() && playbackController.canStartListening &&
            pendingListeningId == null && !overlayHandoffPending && !openingOverlaySettings
        binding.listenVideoButton.isEnabled = enabled
        binding.fullScreenListenVideoButton.isEnabled = enabled
        binding.listenVideoButton.alpha = if (enabled) 1f else .38f
        binding.fullScreenListenVideoButton.alpha = binding.listenVideoButton.alpha
    }

    private fun openListeningPage() {
        if (pendingListeningId != null || !ownsPlaybackSelection() || !playbackController.canStartListening ||
            overlayHandoffPending || openingOverlaySettings
        ) return
        playerGestureListener.cancel()
        val playback = playbackController
        val id = UUID.randomUUID().toString()
        val selection = playbackSelectionToken
        pendingListeningId = id
        updateListenVideoButtons()
        val result = object : ResultReceiver(Handler(Looper.getMainLooper())) {
            override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                if (pendingListeningId != id || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    if (pendingListeningId == id) pendingListeningId = null
                    if (playback.endListening(id) && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        attachPlayerToCurrentSurface()
                    }
                    return
                }
                pendingListeningId = null
                if (resultCode == ListenVideoService.RESULT_STARTED && playback.listeningId == id && ownsPlaybackSelection()) {
                    intent.putExtra(ListenVideoActivity.EXTRA_LISTENING_ID, id)
                    intent.putExtra(STATE_LISTENING_SELECTION, selection)
                    if (runCatching { startActivity(ListenVideoActivity.intent(this@VideoPlayerActivity, id)) }.isSuccess) return
                    intent.removeExtra(ListenVideoActivity.EXTRA_LISTENING_ID)
                    intent.removeExtra(STATE_LISTENING_SELECTION)
                }
                if (playback.endListening(id)) attachPlayerToCurrentSurface()
                showListeningStartFailure()
            }
        }
        if (runCatching { startService(ListenVideoService.startIntent(this, id, selection, result)) }.getOrNull() == null) {
            pendingListeningId = null
            showListeningStartFailure()
        }
    }

    private fun showListeningStartFailure() {
        updateListenVideoButtons()
        showPlayerFeedback(getString(R.string.listen_video_start_failed))
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (openingOverlaySettings || overlayHandoffPending || playbackController.hasOverlayOwner ||
            pendingListeningId != null || playbackController.isListening
        ) return
        if (!ScreenOffPlaybackObserver.canPlay(this)) return
        when (currentDestination()) {
            PlaybackDestination.PICTURE_IN_PICTURE -> {
                // Home is a lifecycle transition. If system PiP is denied, keep the
                // current detail/fullscreen layout so returning from the launcher can
                // reattach the main player surface. The in-app mini player remains an
                // explicit back-navigation action and is not an automatic Home fallback.
                enterSystemPictureInPicture()
            }

            PlaybackDestination.OVERLAY,
            PlaybackDestination.IN_APP_MINI_PLAYER,
            PlaybackDestination.NONE,
            -> Unit
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode)
        if (isInPictureInPictureMode) preparePictureInPictureLayout() else restorePictureInPictureLayout()
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun preparePictureInPictureLayout() {
        if (restorePipLayout != null) return
        playerGestureListener.cancel()
        dismissPlayerSidePanel()
        sourceSheet?.dismiss()
        resetFullscreenLock()
        val hiddenViews = listOf(
            binding.playerTopBar,
            binding.detailBody,
            binding.fullScreenTitleBar,
            binding.inAppMiniPlayer,
        )
        val visibility = hiddenViews.map { it.visibility }
        val playerVisibility = binding.playerContainer.visibility
        val params = LinearLayout.LayoutParams(binding.playerContainer.layoutParams as LinearLayout.LayoutParams)
        val page = binding.pageContent
        val padding = intArrayOf(page.paddingLeft, page.paddingTop, page.paddingRight, page.paddingBottom)
        val background = binding.root.background
        val playerBackground = binding.playerView.background
        val useController = binding.playerView.useController
        val controllerWasVisible = controllerVisibility == View.VISIBLE
        restorePipLayout = {
            hiddenViews.forEachIndexed { index, view -> view.visibility = visibility[index] }
            binding.playerContainer.visibility = playerVisibility
            binding.playerContainer.layoutParams = params
            page.setPadding(padding[0], padding[1], padding[2], padding[3])
            binding.root.background = background
            binding.playerView.background = playerBackground
            binding.playerView.resizeMode = pictureMode.resizeMode
            binding.playerView.useController = useController
            if (controllerWasVisible && useController) binding.playerView.showController()
            attachPlayerToCurrentSurface()
            updatePlayerTopBars()
            ViewCompat.requestApplyInsets(page)
        }
        hiddenViews.forEach { it.isVisible = false }
        renderAnimePlaybackRetry()
        feedbackController.reset()
        sleepTimerDialog?.dismiss()
        binding.playerView.hideController()
        binding.playerView.useController = false
        binding.playerView.resizeMode = PlayerPictureMode.FIT.resizeMode
        binding.root.setBackgroundColor(android.graphics.Color.BLACK)
        binding.playerView.setBackgroundColor(android.graphics.Color.BLACK)
        page.setPadding(0, 0, 0, 0)
        binding.playerContainer.isVisible = true
        binding.playerContainer.layoutParams = binding.playerContainer.layoutParams.apply {
            height = android.view.ViewGroup.LayoutParams.MATCH_PARENT
            (this as LinearLayout.LayoutParams).weight = 0f
        }
        attachPlayerToCurrentSurface()
        ViewCompat.requestApplyInsets(page)
    }

    private fun restorePictureInPictureLayout() {
        val restore = restorePipLayout ?: return
        restorePipLayout = null
        restore()
        renderAnimePlaybackRetry()
    }

    private fun enterSystemPictureInPicture(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        val source = android.graphics.Rect()
        val params = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9))
        if (binding.playerContainer.getGlobalVisibleRect(source)) params.setSourceRectHint(source)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // onUserLeaveHint checks playback ownership and handles a denied PiP request.
            params.setAutoEnterEnabled(false)
        }
        preparePictureInPictureLayout()
        val entered = runCatching { enterPictureInPictureMode(params.build()) }.getOrDefault(false)
        if (!entered) restorePictureInPictureLayout()
        return entered
    }

    private fun showFloatingPresentation() {
        if (overlayHandoffPending || openingOverlaySettings || pendingListeningId != null || playbackController.isListening) return
        if (!ownsPlaybackSelection() || !playbackController.isPrepared || playbackController.hasPlaybackError) {
            showPlayerFeedback(getString(R.string.floating_player_not_ready))
            return
        }
        if (Settings.canDrawOverlays(this)) {
            startOverlayPlayer()
        } else {
            openingOverlaySettings = true
            try {
                overlayPermissionLauncher.launch(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:$packageName".toUri()),
                )
            } catch (_: RuntimeException) {
                openingOverlaySettings = false
                showPlayerFeedback(getString(R.string.floating_player_permission_unavailable))
            }
        }
    }

    private fun startOverlayPlayer() {
        if (!Settings.canDrawOverlays(this)) return
        resetFullscreenLock()
        overlayHandoffPending = true
        val requestId = ++overlayRequestId
        val requestedController = playbackController
        val token = playbackSelectionToken
        val handler = Handler(Looper.getMainLooper())
        lateinit var request: Intent
        fun complete(success: Boolean) {
            if (requestId != overlayRequestId || !overlayHandoffPending) return
            overlayHandoffPending = false
            pendingOverlayStart = null
            if (!FloatingPlayerService.clearStartRequest(request)) return
            if (requestedController !== playbackController || token != playbackController.selectionToken) return
            if (success && !isFinishing && !isDestroyed && playbackController.hasOverlayOwner) {
                // Only leave after the window has actually acquired the existing player.
                moveTaskToBack(true)
            } else {
                playbackController.hasOverlayOwner = false
                stopService(FloatingPlayerService.intent(this))
                if (!isFinishing && !isDestroyed && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
                    attachPlayerToCurrentSurface()
                    showPlayerFeedback(getString(R.string.floating_player_start_failed))
                } else {
                    playbackController.pause()
                }
            }
        }
        val timeout = Runnable { complete(false) }
        val receiver = object : ResultReceiver(handler) {
            override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                handler.removeCallbacks(timeout)
                complete(resultCode == FloatingPlayerService.RESULT_STARTED)
            }
        }
        request = FloatingPlayerService.startIntent(this, token, receiver)
        pendingOverlayStart = request
        handler.postDelayed(timeout, 5_000L)
        try {
            ContextCompat.startForegroundService(this, request)
        } catch (_: RuntimeException) {
            handler.removeCallbacks(timeout)
            complete(false)
        }
    }

    private fun cancelPendingOverlayStart() {
        val request = pendingOverlayStart ?: return
        pendingOverlayStart = null
        overlayHandoffPending = false
        overlayRequestId++
        if (FloatingPlayerService.clearStartRequest(request)) {
            playbackController.hasOverlayOwner = false
            stopService(FloatingPlayerService.intent(this))
        }
    }

    private fun showInAppMiniPlayer() {
        if (!playbackController.isPrepared) return
        resetFullscreenLock()
        isInAppMiniPlayerVisible = true
        binding.inAppMiniPlayer.isVisible = true
        binding.detailBody.isVisible = false
        binding.playerContainer.isVisible = false
        playbackController.attach(binding.inAppMiniPlayerView)
        updateInAppMiniPlayPauseButton()
        binding.inAppMiniPlayer.post {
            if (isInAppMiniPlayerVisible) resizeInAppMiniPlayer(binding.inAppMiniPlayer.layoutParams.width)
        }
    }

    private fun updateInAppMiniPlayPauseButton() {
        binding.inAppMiniPlayPauseButton.setImageResource(
            if (playbackController.playWhenReady) R.drawable.ic_pause else R.drawable.ic_play,
        )
        binding.inAppMiniPlayPauseButton.contentDescription = if (playbackController.playWhenReady) "暂停播放" else "继续播放"
        for (button in listOf(binding.inAppMiniRewindButton, binding.inAppMiniForwardButton)) {
            button.isEnabled = playbackController.canSeek
            button.alpha = if (button.isEnabled) 1f else 0.4f
        }
    }

    private fun syncFromActivePlaybackSession() {
        if (playbackSelectionToken != playbackController.selectionToken) return
        val session = playbackController.activeSession?.takeIf {
            it.detail.mediaKey == intent.getStringExtra(EXTRA_MEDIA_KEY)
        }
        if (session != null) {
            val sessionDetail = session.detail
            if (playbackController.isOffline && session.offlineDownloadId != null) {
                intent.putExtra(EXTRA_DOWNLOAD_ID, session.offlineDownloadId)
            }
            if (detail != sessionDetail && (offlineDownloadId != null || detailJob?.isActive != true)) {
                detail = sessionDetail
                renderDetail(sessionDetail)
            }
            playingEpisode = session.episode
        } else {
            playingEpisode = null
        }
        renderEpisodeSelection()
    }

    private fun renderEpisodeSelection() {
        val currentDetail = detail ?: return
        val session = playbackController.activeSession?.takeIf { it.detail.mediaKey == currentDetail.mediaKey }
        val ownsEpisodeSelection = playbackController.requestedMediaKey == currentDetail.mediaKey
        val previousEpisodeKey = selectedEpisode?.episodeKey
        selectedEpisode = playbackController.pendingEpisode
            ?.takeIf { ownsEpisodeSelection }
            ?: session?.episode
            ?: playbackController.animePlaybackFailure?.episode?.takeIf { ownsEpisodeSelection }
        val downloadedEpisodeKeys = completedEpisodeKeys(currentDetail.mediaKey)
        val pureOffline = playbackController.isOffline
        val visibleEpisodes = if (pureOffline) {
            currentDetail.episodes.filter { it.episodeKey in downloadedEpisodeKeys }.ifEmpty { currentDetail.episodes }
        } else {
            currentDetail.episodes
        }
        val originalIndices = if (pureOffline && visibleEpisodes.size != currentDetail.episodes.size) {
            currentDetail.episodes.withIndex().associate { it.value.episodeKey to it.index }
        } else {
            null
        }
        val lost = !pureOffline && isNetworkLost
        episodeAdapter.setTitled(currentDetail.hasTitledEpisodes)
        episodeAdapter.setNetworkLost(lost)
        val railHeight = if (currentDetail.hasTitledEpisodes) {
            resources.getDimensionPixelSize(R.dimen.episode_card_height)
        } else {
            dpToPx(if (lost) 48 else 44)
        }
        binding.episodeRailContainer.layoutParams?.let { params ->
            if (params.height != railHeight) {
                params.height = railHeight
                binding.episodeRailContainer.layoutParams = params
            }
        }
        episodeAdapter.setSelectionEnabled(!playbackController.isLoading)
        episodeAdapter.submitList(
            visibleEpisodes,
            selectedEpisode,
            downloadedEpisodeKeys = downloadedEpisodeKeys.takeIf { it.isNotEmpty() || pureOffline || lost },
            originalIndices = originalIndices,
        )
        renderDetailSummary(currentDetail, PlayerDetailPresentation.classify(currentDetail))
        renderEpisodeStatus(currentDetail, visibleEpisodes.size, pureOffline)
        if (selectedEpisode?.episodeKey != previousEpisodeKey) centerEpisodeRail()
        val title = PlayerEpisodePresentation.title(currentDetail, selectedEpisode, getString(R.string.player_episode_title))
        binding.fullScreenVideoTitle.text = title
    }

    /**
     * 选集标题行右侧的状态。
     *
     * 离线态显示「已下载剧集」与「共 N 集」；在线态显示「选集」与「全部 N 集」。
     */
    private fun renderEpisodeStatus(currentDetail: VideoDetail, visibleCount: Int, pureOffline: Boolean) {
        val loading = playbackController.isLoading
        binding.episodeSectionTitle.setText(
            if (pureOffline) R.string.player_offline_episodes_title else R.string.hardcoded_text_027,
        )
        binding.episodeAllButton.isEnabled = !loading
        if (loading) {
            binding.episodeDownloadSummary.setText(R.string.video_stream_loading)
            binding.episodeAllButton.contentDescription = getString(R.string.video_stream_loading)
            return
        }
        if (pureOffline) {
            binding.episodeDownloadSummary.text = getString(R.string.player_offline_episodes_count, visibleCount)
            binding.episodeAllButton.contentDescription = getString(R.string.player_offline_episodes_picker_title, visibleCount)
        } else {
            val total = currentDetail.totalEpisodes.takeIf { it > 0 } ?: currentDetail.episodes.size
            binding.episodeDownloadSummary.text = getString(R.string.episode_all_episodes, total)
            binding.episodeAllButton.contentDescription = getString(R.string.episode_all_episodes, total)
        }
    }

    private fun showEpisodePicker() {
        val currentDetail = detail ?: return
        if (currentDetail.episodes.isEmpty() || playbackController.isLoading) return
        val downloaded = completedEpisodeKeys(currentDetail.mediaKey)
        val pureOffline = playbackController.isOffline
        val lost = !pureOffline && isNetworkLost
        episodePicker?.dismiss()
        episodePicker = EpisodePickerSheet.show(
            context = this,
            detail = currentDetail,
            currentEpisode = selectedEpisode,
            downloadedKeys = downloaded,
            sidePanel = newSidePanel(),
            offlineOnly = pureOffline,
            networkLost = lost,
            present = ::presentPlayerDialog,
        ) { episode ->
            if (playbackController.isLoading) {
                showPlayerFeedback(getString(R.string.video_stream_loading))
                false
            } else {
                selectEpisode(currentDetail, episode)
                true
            }
        }
    }

    private fun currentDestination(): PlaybackDestination = PlaybackPresentationPolicy.destinationWhenLeaving(
        PlaybackCapabilities(
            hasPlayableMedia = playingEpisode?.mediaUrl?.isNotBlank() == true ||
                playbackController.activeSession?.offlineDownloadId != null,
            isPrepared = playbackController.isPrepared,
            isPlaying = playbackController.isPlaying,
            supportsPictureInPicture = supportsSystemPictureInPicture(),
            pictureInPictureEnabled = supportsSystemPictureInPicture(),
            hasOverlayPermission = Settings.canDrawOverlays(this),
        ),
    )

    private fun supportsSystemPictureInPicture(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    override fun onStop() {
        cancelPendingOverlayStart()
        if (!::binding.isInitialized) {
            super.onStop()
            return
        }
        playerGestureListener.cancel()
        dismissPlayerSidePanel()
        episodePicker?.dismiss()
        episodePicker = null
        resetFullscreenLock()
        sleepTimerDialog?.dismiss()
        sleepTimerDialog = null
        sourceSheet?.dismiss()
        seriesSkipSheet?.dismiss()
        seriesSkipSheet = null
        introSheet?.dismiss()
        introSheet = null
        offlineBlockedDialog?.dismiss()
        offlineBlockedDialog = null
        unregisterPositionListener()
        removeStateListener?.invoke()
        removeStateListener = null
        window.attributes = window.attributes.apply { screenBrightness = -1f }
        super.onStop()
        if (!isInPictureInPictureMode && isInAppMiniPlayerVisible && !isChangingConfigurations) {
            restoreMiniPlayerOnStart = true
            isInAppMiniPlayerVisible = false
            binding.inAppMiniPlayer.isVisible = false
        }
        if (!playbackController.isListening && ownsPlaybackSelection() &&
            (!ScreenOffPlaybackObserver.canPlay(this) ||
            (!overlayHandoffPending && !playbackController.hasOverlayOwner && !isChangingConfigurations)
            )
        ) playbackController.pause()
        playbackController.saveHistory()
    }

    override fun onDestroy() {
        cancelPendingOverlayStart()
        if (!::binding.isInitialized) {
            super.onDestroy()
            return
        }
        playbackJob?.cancel()
        automaticAdvanceJob?.cancel()
        detailJob?.cancel()
        onlineUpgradeJob?.cancel()
        prefetchJob?.cancel()
        if (::relatedSectionController.isInitialized) relatedSectionController.cancel()
        networkCallback?.let { callback ->
            val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            runCatching { manager?.unregisterNetworkCallback(callback) }
        }
        networkCallback = null
        sourceSheet?.dismiss()
        seriesSkipSheet?.dismiss()
        introSheet?.dismiss()
        introSheet = null
        offlineBlockedDialog?.dismiss()
        offlineBlockedDialog = null
        resetFullscreenLock()
        unregisterPositionListener()
        removeStateListener?.invoke()
        feedbackController.reset()
        seekPreview.close()
        speedPlayer?.removeListener(speedListener)
        speedPlayer = null
        binding.playerView.player = null
        binding.inAppMiniPlayerView.player = null
        if (isFinishing && !playbackController.hasOverlayOwner && !playbackController.isListening &&
            ownsPlaybackSelection()
        ) {
            playbackController.saveHistory()
            playbackController.release()
        }
        super.onDestroy()
    }

    private fun registerPositionListener() {
        if (removePositionListener == null) {
            removePositionListener = playbackController.addPositionListener(::handlePlaybackPosition)
        }
    }

    private fun unregisterPositionListener() {
        removePositionListener?.invoke()
        removePositionListener = null
    }

    private fun closePlayback() {
        playbackController.saveHistory()
        playbackController.release()
        finish()
    }

    private fun showPlayerFeedback(
        text: CharSequence,
        durationMs: Long = PlayerFeedbackController.MESSAGE_AUTO_HIDE_DELAY_MS,
    ) {
        feedbackController.showTransient(text, durationMs)
    }

    private fun dpToPx(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun isLargeScreen(): Boolean =
        resources.configuration.smallestScreenWidthDp >= 600

    /** Wide screens stay readable instead of stretching the synopsis to the full window. */
    private fun applyDetailContentWidth() {
        if (::relatedSectionController.isInitialized) {
            relatedSectionController.updateGridSpansIfNeeded()
        }
        if (!isLargeScreen()) return
        val target = contentColumnWidthPx(binding.root.width)
        for (column in listOf(binding.contentColumn, binding.detailSkeleton.root, binding.detailError)) {
            val params = column.layoutParams as FrameLayout.LayoutParams
            if (params.width != target) {
                params.width = target
                column.layoutParams = params
            }
        }
    }

    /** Width of the detail column itself: capped on wide screens, full window otherwise. */
    private fun contentColumnWidthPx(windowWidth: Int): Int {
        val base = windowWidth.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        if (!isLargeScreen()) return base
        val available = (base - dpToPx(32)).coerceAtLeast(1)
        return resources.getDimensionPixelSize(R.dimen.content_max_width).coerceAtMost(available)
    }

    /** Episode cells keep room for the user's font scale without shrinking below the touch floor. */
    private fun episodeSpans(): Int {
        val fontScale = resources.configuration.fontScale.coerceIn(1f, 1.5f)
        // The column carries 16dp horizontal padding on each side; measure the inner content width.
        val available = contentColumnWidthPx(binding.root.width) - dpToPx(32)
        val minCellWidth = (resources.getDimensionPixelSize(R.dimen.episode_cell_min_width) * fontScale).toInt()
        return gridSpansFor(available, minCellWidth, minSpans = 2, maxSpans = 6)
    }

    private fun resizeInAppMiniPlayer(requestedWidth: Int): Int {
        val mini = binding.inAppMiniPlayer
        if (mini.width == 0 || binding.root.width == 0) return requestedWidth
        val insets = ViewCompat.getRootWindowInsets(binding.root)
            ?.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        val margin = dpToPx(IN_APP_MINI_MARGIN_DP)
        val safeLeft = (insets?.left ?: 0) + margin
        val safeTop = (insets?.top ?: 0) + margin
        val availableWidth = (binding.root.width - safeLeft - (insets?.right ?: 0) - margin).coerceAtLeast(1)
        val availableHeight = (binding.root.height - safeTop - (insets?.bottom ?: 0) - margin).coerceAtLeast(1)
        val size = FloatingWindowSizePolicy.fit(
            requestedWidth, dpToPx(IN_APP_MINI_MIN_WIDTH_DP), availableWidth, availableWidth, availableHeight,
        )
        val params = mini.layoutParams as FrameLayout.LayoutParams
        val x = mini.left.coerceIn(safeLeft, safeLeft + availableWidth - size.width)
        val y = mini.top.coerceIn(safeTop, safeTop + availableHeight - size.height)
        val rtl = binding.root.layoutDirection == View.LAYOUT_DIRECTION_RTL
        // Drag coordinates are measured from the physical left edge in every locale.
        val gravity = Gravity.TOP or if (rtl) Gravity.END else Gravity.START
        if (params.gravity == gravity && params.leftMargin == x && params.topMargin == y &&
            params.width == size.width && params.height == size.height
        ) return size.width
        params.gravity = gravity
        params.setMargins(x, y, 0, 0)
        params.marginStart = if (rtl) 0 else x
        params.marginEnd = if (rtl) x else 0
        params.width = size.width
        params.height = size.height
        mini.layoutParams = params
        return size.width
    }

    private data class HorizontalSeek(val session: ActivePlaybackSession, val startMs: Long, val width: Int)

    private inner class PlayerGestureTouchListener : View.OnTouchListener {
        private val audioManager by lazy { getSystemService(AUDIO_SERVICE) as AudioManager }
        private val touchSlop = ViewConfiguration.get(this@VideoPlayerActivity).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f
        private var startBrightness = 0
        private var startVolume = 0
        private var moved = false
        private var vertical = false
        private var horizontal = false
        private var canceled = false
        private var horizontalSeek: HorizontalSeek? = null
        private var boosted = false
        private var boostedPlayer: Player? = null
        private var originalParameters: PlaybackParameters? = null
        private var resumePaused = false
        val isBoostingFromPause: Boolean get() = boostedPlayer != null && resumePaused
        private var selectionAtBoost = -1L
        private val boost = Runnable { startBoost() }
        private var tapDetector: GestureDetector? = null

        override fun onTouch(view: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    startBrightness = PlayerGesturePolicy.brightnessPercent(
                        window.attributes.screenBrightness,
                        Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, DEFAULT_SYSTEM_BRIGHTNESS),
                    )
                    startVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                    moved = false
                    vertical = false
                    horizontal = false
                    canceled = false
                    boosted = false
                    if (PlayerGesturePolicy.isBoostEdge(downX, view.width)) {
                        view.postDelayed(boost, PlayerGesturePolicy.BOOST_HOLD_MS)
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (canceled) return true
                    val deltaX = event.x - downX
                    val deltaY = event.y - downY
                    if (!moved && maxOf(abs(deltaX), abs(deltaY)) > touchSlop) {
                        moved = true
                        view.removeCallbacks(boost)
                        cancelTap(event)
                    }
                    if (!boosted && moved && !vertical && !horizontal) {
                        vertical = abs(deltaY) > abs(deltaX)
                        horizontal = abs(deltaX) > abs(deltaY)
                        if (horizontal && canSeekFromDetail()) {
                            playbackController.activeSession?.let { session ->
                                horizontalSeek = HorizontalSeek(session, playbackController.currentPositionMs, view.width)
                            }
                        }
                    }
                    if (!boosted && vertical) {
                        when (PlayerGesturePolicy.kindFor(downX, view.width)) {
                            PlayerGestureKind.BRIGHTNESS -> updateWindowBrightness(deltaY, view.height)
                            PlayerGestureKind.VOLUME -> updateMediaVolume(deltaY, view.height)
                        }
                    }
                    if (horizontalSeek != null) updateHorizontalSeek(deltaX, view.width, commit = false)
                }
                MotionEvent.ACTION_UP -> {
                    view.removeCallbacks(boost)
                    if (canceled) {
                        cancelTap(event)
                        return true
                    }
                    if (boosted) {
                        endBoost()
                        cancelTap(event)
                        return true
                    }
                    if (horizontalSeek != null) {
                        updateHorizontalSeek(event.x - downX, view.width, commit = true)
                        endHorizontalSeek()
                    }
                    if (moved) return true
                }
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                    cancel()
                    cancelTap(event)
                    return true
                }
            }
            val taps = tapDetector ?: GestureDetector(view.context, object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(event: MotionEvent): Boolean = true

                override fun onSingleTapConfirmed(event: MotionEvent): Boolean =
                    !moved && !boosted && activeSidePanel == null && view.performClick()

                override fun onDoubleTapEvent(event: MotionEvent): Boolean = handleDoubleTap(event)
            }).apply { setIsLongpressEnabled(false) }.also { tapDetector = it }
            taps.onTouchEvent(event)
            return true
        }

        @androidx.annotation.OptIn(UnstableApi::class)
        private fun handleDoubleTap(event: MotionEvent): Boolean {
            if (event.actionMasked != MotionEvent.ACTION_UP || moved || boosted || activeSidePanel != null ||
                event.eventTime - event.downTime >= PlayerGesturePolicy.BOOST_HOLD_MS ||
                maxOf(abs(event.x - downX), abs(event.y - downY)) > touchSlop
            ) return false
            if (!ownsPlaybackSelection() || !playbackController.isPrepared) return false
            if (binding.playerView.player == null) return false
            if (playbackController.isPlaybackEnded) return playbackController.replayCurrentEpisode()
            playbackController.togglePlayPause()
            return true
        }

        private fun cancelTap(event: MotionEvent) {
            val taps = tapDetector ?: return
            val cancellation = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
            taps.onTouchEvent(cancellation)
            cancellation.recycle()
        }

        private fun updateHorizontalSeek(deltaX: Float, width: Int, commit: Boolean) {
            val seek = horizontalSeek ?: return
            if (width != seek.width || !canSeekFromDetail() || playbackController.activeSession != seek.session) {
                endHorizontalSeek()
                return
            }
            val target = PlayerGesturePolicy.seekPosition(seek.startMs, deltaX, width, playbackController.durationMs)
            if (commit) {
                playbackController.seekTo(target)
                return
            }
            val offset = target - seek.startMs
            feedbackController.showTransient(
                getString(
                    R.string.player_gesture_seek,
                    if (offset < 0) "−" else "+",
                    DateUtils.formatElapsedTime(abs(offset) / 1_000),
                    DateUtils.formatElapsedTime(target / 1_000),
                ),
                autoHideDelayMs = null,
                announcePolite = false,
            )
        }

        private fun endHorizontalSeek() {
            if (horizontalSeek == null) return
            horizontalSeek = null
            feedbackController.clearTransient()
        }

        private fun startBoost() {
            val player = binding.playerView.player ?: return
            if (!ownsPlaybackSelection() || !playbackController.isPrepared || playbackController.isLoading ||
                playbackController.hasPlaybackError || playbackController.isPlaybackEnded ||
                !player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)
            ) return
            boosted = true
            boostedPlayer = player
            originalParameters = player.playbackParameters
            resumePaused = !player.playWhenReady
            selectionAtBoost = playbackController.selectionToken
            player.setPlaybackSpeed(2f)
            if (resumePaused) playbackController.togglePlayPause()
            feedbackController.showTransient(getString(R.string.player_gesture_boost), autoHideDelayMs = null)
        }

        private fun endBoost() {
            val player = boostedPlayer ?: return
            boostedPlayer = null
            if (resumePaused && player === binding.playerView.player &&
                selectionAtBoost == playbackController.selectionToken && ownsPlaybackSelection()
            ) playbackController.pause()
            originalParameters?.let { parameters ->
                if (player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)) player.playbackParameters = parameters
            }
            originalParameters = null
            feedbackController.clearTransient()
        }

        fun cancel() {
            binding.playerView.removeCallbacks(boost)
            moved = true
            canceled = true
            seekPreview.cancel()
            endHorizontalSeek()
            endBoost()
        }

        private fun updateWindowBrightness(deltaY: Float, height: Int) {
            val brightness = PlayerGesturePolicy.adjustVertical(startBrightness, deltaY, height, 1, 100)
            playerBrightness = brightness / 100f
            window.attributes = window.attributes.apply { screenBrightness = playerBrightness }
            feedbackController.showTransient(
                getString(R.string.player_gesture_brightness, brightness),
                autoHideDelayMs = PlayerFeedbackController.DEFAULT_AUTO_HIDE_DELAY_MS,
                announcePolite = false,
            )
        }

        private fun updateMediaVolume(deltaY: Float, height: Int) {
            val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val volume = PlayerGesturePolicy.adjustVertical(startVolume, deltaY, height, 0, maxVolume)
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0)
            feedbackController.showTransient(
                getString(R.string.player_gesture_volume, volume * 100 / maxVolume.coerceAtLeast(1)),
                autoHideDelayMs = PlayerFeedbackController.DEFAULT_AUTO_HIDE_DELAY_MS,
                announcePolite = false,
            )
        }
    }

    companion object {
        private const val TAG = "VideoPlayerActivity"
        private const val EXTRA_MEDIA_KEY = "mediaKey"
        private const val EXTRA_DOWNLOAD_ID = "offlineDownloadId"
        private const val EXTRA_AUTO_PLAY_ANIME = "autoPlayAnime"
        private const val EXTRA_ANIME_SOURCE = "preferredAnimeSource"
        private const val EXTRA_EPISODE_NUMBER = "episodeNumber"
        private const val STATE_PICTURE_MODE = "pictureMode"
        private const val STATE_LISTENING_SELECTION = "listeningSelection"
        private const val NORMAL_PLAYER_HEIGHT_DP = 211
        private const val IN_APP_MINI_MIN_WIDTH_DP = 180
        private const val IN_APP_MINI_MARGIN_DP = 16
        private const val DEFAULT_SYSTEM_BRIGHTNESS = 128

        fun offlineIntent(context: Context, taskId: String, mediaKey: String): Intent =
            intent(context, mediaKey).putExtra(EXTRA_DOWNLOAD_ID, taskId)

        fun intent(
            context: Context,
            mediaKey: String,
            autoPlayAnime: Boolean = false,
            preferredAnimeSource: String? = null,
            episodeNumber: Int? = null,
        ): Intent =
            Intent(context, VideoPlayerActivity::class.java)
                .putExtra(EXTRA_MEDIA_KEY, mediaKey)
                .apply {
                    if (autoPlayAnime) putExtra(EXTRA_AUTO_PLAY_ANIME, true)
                    if (preferredAnimeSource != null) putExtra(EXTRA_ANIME_SOURCE, preferredAnimeSource)
                    if (episodeNumber != null && episodeNumber > 0) putExtra(EXTRA_EPISODE_NUMBER, episodeNumber)
                }
    }
}
