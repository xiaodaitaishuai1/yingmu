package com.aiyifan.app.feature.video

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.os.ResultReceiver
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.IntentCompat
import androidx.media3.ui.PlayerView
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.databinding.ViewFloatingPlayerBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class FloatingPlayerService : Service() {
    private val windowManager by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
    private val controllerHolder = lazy { AppGraph.videoPlaybackController }
    private val controller: VideoPlaybackController
        get() = controllerHolder.value

    private var floatingRoot: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var hiddenEdge: FloatingWindowEdge? = null
    private var expandedWindowWidth = 0
    private var isClosing = false
    private var offlineErrorShown = false
    private var sleepTimerDialog: com.google.android.material.bottomsheet.BottomSheetDialog? = null
    private var removePositionListener: (() -> Unit)? = null
    private var removeStateListener: (() -> Unit)? = null
    private var controlsVisible = true
    private var controlsShownAtMs = 0L
    private var resizeInProgress = false
    private val controlsAutoHideRunnable = Runnable { hideControlsWhenIdle() }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val receiver = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_RESULT, ResultReceiver::class.java) }
        val selectionMatches = intent?.hasExtra(EXTRA_SELECTION_TOKEN) != true ||
            (intent.getLongExtra(EXTRA_SELECTION_TOKEN, -1L) == controller.selectionToken &&
                intent.getLongExtra(EXTRA_REQUEST_ID, -1L) == pendingStartId)
        if (isClosing || !Settings.canDrawOverlays(this) || !selectionMatches ||
            !controller.isPrepared || controller.hasPlaybackError
        ) {
            receiver?.send(RESULT_FAILED, null)
            if (floatingRoot == null || !Settings.canDrawOverlays(this)) stopSelf(startId)
            return START_NOT_STICKY
        }

        val started = floatingRoot != null || showFloatingPlayer()
        receiver?.send(if (started) RESULT_STARTED else RESULT_FAILED, null)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        closeFloatingPlayer(stopService = false, releasePlayback = controllerHolder.isInitialized() && controller.hasOverlayOwner)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun showFloatingPlayer(): Boolean {
        var attachmentAttempted = false
        try {
            createNotificationChannel()
            startForeground(NOTIFICATION_ID, buildMediaNotification())

            val binding = ViewFloatingPlayerBinding.inflate(LayoutInflater.from(this))
            val root = binding.root
            val params = createLayoutParams()
            floatingRoot = root
            layoutParams = params
            bindControls(root)
            showControls(root)

            windowManager.addView(root, params)
            attachmentAttempted = true
            controller.attach(binding.floatingPlayerView)
            controller.hasOverlayOwner = true
            removePositionListener = controller.addPositionListener { positionMs ->
                renderNextEpisodeHint(root)
                serviceScope.launch { controller.advanceAutomatically(positionMs) }
            }
            removeStateListener = controller.addStateListener {
                if (controller.isReleased) {
                    closeFloatingPlayer(stopService = true, releasePlayback = false)
                    return@addStateListener
                }
                if (controller.hasOfflinePlaybackError && !offlineErrorShown) {
                    offlineErrorShown = true
                    Toast.makeText(this, R.string.offline_playback_unavailable, Toast.LENGTH_LONG).show()
                } else if (!controller.hasOfflinePlaybackError) offlineErrorShown = false
                renderNextEpisodeHint(root)
                root.findViewById<android.widget.TextView>(R.id.floatingSleepTimerButton).text =
                    SleepTimerDialog.label(this, controller.sleepTimerState)
                updatePlaybackButtons(root)
                root.findViewById<ImageButton>(R.id.floatingPlayPauseButton).apply {
                    setImageResource(if (controller.playWhenReady) R.drawable.ic_pause else R.drawable.ic_play)
                    contentDescription = if (controller.playWhenReady) "暂停播放" else "继续播放"
                }
                if (controller.isPlaybackEnded) {
                    serviceScope.launch {
                        when (controller.advanceToNextEpisodeIfEnded()) {
                            EpisodeSwitchResult.Failed -> Toast.makeText(
                                this@FloatingPlayerService,
                                if (controller.isOffline) R.string.offline_playback_unavailable else R.string.video_stream_load_failed,
                                Toast.LENGTH_SHORT,
                            ).show()
                            else -> Unit
                        }
                    }
                }
            }
            return !isClosing && controller.hasOverlayOwner
        } catch (exception: RuntimeException) {
            if (attachmentAttempted) controller.detach()
            // The Activity still owns the session and will restore its surface on failure.
            closeFloatingPlayer(stopService = true, releasePlayback = false)
            return false
        }
    }

    private fun renderNextEpisodeHint(root: View) {
        root.findViewById<View>(R.id.floatingNextEpisodeHint).visibility =
            if (hiddenEdge == null && controller.showNextEpisodeHint) View.VISIBLE else View.GONE
    }

    private fun bindControls(root: View) {
        root.findViewById<View>(R.id.floatingSleepTimerButton).setOnClickListener {
            sleepTimerDialog?.dismiss()
            sleepTimerDialog = SleepTimerDialog.show(this, controller, overlayWindowType())
        }
        root.findViewById<ImageButton>(R.id.floatingCloseButton).setOnClickListener {
            closeFloatingPlayer(stopService = true)
        }

        val playPauseButton = root.findViewById<ImageButton>(R.id.floatingPlayPauseButton)
        playPauseButton.setOnClickListener {
            controller.togglePlayPause()
            playPauseButton.setImageResource(if (controller.playWhenReady) R.drawable.ic_pause else R.drawable.ic_play)
            playPauseButton.contentDescription = if (controller.playWhenReady) "暂停播放" else "继续播放"
            showControls(root)
        }

        for ((id, offset) in listOf(R.id.floatingRewindButton to -10_000L, R.id.floatingForwardButton to 10_000L)) {
            root.findViewById<ImageButton>(id).setOnClickListener {
                controller.seekBy(offset)
                showControls(root)
            }
        }
        (root as ResizablePlayerLayout).configureResize(
            root.findViewById(R.id.floatingResizeHandle),
            resizeWidth = ::resizeFloatingPlayer,
            onStart = {
                resizeInProgress = true
                showControls(root)
                root.removeCallbacks(controlsAutoHideRunnable)
            },
            onFinish = {
                resizeInProgress = false
                showControls(root)
            },
        )

        val dragTouchListener = DragTouchListener()
        root.setOnTouchListener(dragTouchListener)
        root.findViewById<PlayerView>(R.id.floatingPlayerView).apply {
            contentDescription = getString(R.string.floating_player_toggle_controls)
            setOnClickListener { toggleControls(root) }
            setOnTouchListener(dragTouchListener)
        }
        root.findViewById<View>(R.id.floatingRestoreHandle).apply {
            setOnClickListener { restoreFloatingWindow(showControls = true) }
            setOnTouchListener(dragTouchListener)
        }
    }

    private fun createLayoutParams(): WindowManager.LayoutParams {
        val defaultWidth = dpToPx(DEFAULT_WIDTH_DP)
        val metrics = displayMetrics()
        val size = FloatingWindowSizePolicy.fit(
            requestedWidth = defaultWidth,
            minWidth = dpToPx(MIN_WIDTH_DP),
            maxWidth = dpToPx(MAX_WIDTH_DP),
            availableWidth = metrics.widthPixels,
            availableHeight = metrics.heightPixels,
        )
        return WindowManager.LayoutParams(
            size.width,
            size.height,
            overlayWindowType(),
            // Service windows do not inherit Activity hardware acceleration. TextureView needs it.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.OPAQUE,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dpToPx(DEFAULT_MARGIN_DP).coerceAtMost(metrics.widthPixels - size.width)
            y = dpToPx(DEFAULT_MARGIN_DP).coerceAtMost(metrics.heightPixels - size.height)
        }
    }

    private fun closeFloatingPlayer(stopService: Boolean, releasePlayback: Boolean = true) {
        if (isClosing) return
        isClosing = true
        sleepTimerDialog?.dismiss()
        sleepTimerDialog = null
        removePositionListener?.invoke()
        removePositionListener = null
        removeStateListener?.invoke()
        removeStateListener = null
        if (controllerHolder.isInitialized()) controller.hasOverlayOwner = false

        val root = floatingRoot
        floatingRoot = null
        layoutParams = null
        root?.removeCallbacks(controlsAutoHideRunnable)
        if (root != null) {
            runCatching { windowManager.removeView(root) }
        }
        if (controllerHolder.isInitialized() && releasePlayback) {
            controller.saveHistory()
            controller.release()
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (stopService) stopSelf()
    }

    private fun buildMediaNotification() = NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle(getString(R.string.floating_player_notification_title))
        .setContentText("悬浮播放器正在运行")
        .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
        .setOngoing(true)
        .build()

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL_ID,
            "悬浮视频播放",
            NotificationManager.IMPORTANCE_LOW,
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun overlayWindowType(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
        @Suppress("DEPRECATION")
        WindowManager.LayoutParams.TYPE_PHONE
    }

    private fun dpToPx(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun showControls(root: View) {
        controlsVisible = true
        controlsShownAtMs = SystemClock.elapsedRealtime()
        root.findViewById<View>(R.id.floatingSleepTimerButton).visibility = View.VISIBLE
        root.findViewById<View>(R.id.floatingCloseButton).visibility = View.VISIBLE
        root.findViewById<View>(R.id.floatingPlaybackControls).visibility = View.VISIBLE
        root.findViewById<View>(R.id.floatingResizeHandle).visibility = View.VISIBLE
        updatePlaybackButtons(root)
        hideRestoreHandle(root)
        root.removeCallbacks(controlsAutoHideRunnable)
        if (!resizeInProgress) root.postDelayed(controlsAutoHideRunnable, CONTROLS_AUTO_HIDE_DELAY_MS)
    }

    private fun hideControlsWhenIdle() {
        val root = floatingRoot ?: return
        if (resizeInProgress || !controlsVisible) return
        val nowMs = SystemClock.elapsedRealtime()
        if (!FloatingControlsVisibilityPolicy.shouldAutoHide(
                controlsVisible = controlsVisible,
                shownAtMs = controlsShownAtMs,
                nowMs = nowMs,
                delayMs = CONTROLS_AUTO_HIDE_DELAY_MS,
            )
        ) {
            root.postDelayed(
                controlsAutoHideRunnable,
                (CONTROLS_AUTO_HIDE_DELAY_MS - (nowMs - controlsShownAtMs)).coerceAtLeast(0L),
            )
            return
        }
        hideControls(root)
    }

    private fun hideControls(root: View) {
        controlsVisible = false
        root.findViewById<View>(R.id.floatingSleepTimerButton).visibility = View.GONE
        root.findViewById<View>(R.id.floatingCloseButton).visibility = View.GONE
        root.findViewById<View>(R.id.floatingPlaybackControls).visibility = View.GONE
        root.findViewById<View>(R.id.floatingResizeHandle).visibility = View.GONE
    }

    private fun toggleControls(root: View) {
        if (FloatingControlsVisibilityPolicy.togglesToVisible(controlsVisible)) {
            showControls(root)
        } else {
            root.removeCallbacks(controlsAutoHideRunnable)
            hideControls(root)
        }
    }

    private fun updatePlaybackButtons(root: View) {
        for (id in listOf(R.id.floatingRewindButton, R.id.floatingForwardButton)) {
            root.findViewById<ImageButton>(id).apply {
                isEnabled = controller.canSeek
                alpha = if (isEnabled) 1f else 0.45f
            }
        }
    }

    private fun restorePlayerActivity() {
        val session = controller.activeSession ?: return
        val restoreIntent = if (controller.isOffline) {
            session.offlineDownloadId?.let { VideoPlayerActivity.offlineIntent(this, it, session.detail.mediaKey) }
        } else {
            null
        } ?: VideoPlayerActivity.intent(this, session.detail.mediaKey)
        try {
            startActivity(
                restoreIntent.addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT,
                ),
            )
        } catch (_: RuntimeException) {
            Toast.makeText(this, R.string.floating_player_restore_failed, Toast.LENGTH_SHORT).show()
            return
        }
        FloatingPlayerRecovery.record(this, controller.currentPositionMs)
        controller.detach()
        closeFloatingPlayer(stopService = true, releasePlayback = false)
    }

    private fun displayMetrics(): DisplayMetrics = DisplayMetrics().also { metrics ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val windowMetrics = windowManager.currentWindowMetrics
            val bounds = windowMetrics.bounds
            val insets = windowMetrics.windowInsets.getInsetsIgnoringVisibility(
                android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout(),
            )
            metrics.widthPixels = bounds.width() - insets.left - insets.right
            metrics.heightPixels = bounds.height() - insets.top - insets.bottom
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getMetrics(metrics)
        }
    }

    private fun clampPosition(params: WindowManager.LayoutParams): FloatingWindowPosition {
        val displayMetrics = displayMetrics()
        return FloatingWindowPositionPolicy.clampToDisplay(
            x = params.x,
            y = params.y,
            windowWidth = params.width,
            windowHeight = params.height,
            displayWidth = displayMetrics.widthPixels,
            displayHeight = displayMetrics.heightPixels,
        )
    }

    private fun updateLayout(params: WindowManager.LayoutParams) {
        try {
            if (!Settings.canDrawOverlays(this)) {
                closeFloatingPlayer(stopService = true)
                return
            }
            floatingRoot?.let { windowManager.updateViewLayout(it, params) }
        } catch (_: RuntimeException) {
            closeFloatingPlayer(stopService = true)
        }
    }

    private fun resizeFloatingPlayer(requestedWidth: Int): Int {
        val params = layoutParams ?: return requestedWidth
        if (hiddenEdge != null) return expandedWindowWidth
        val metrics = displayMetrics()
        val size = FloatingWindowSizePolicy.fit(
            requestedWidth, dpToPx(MIN_WIDTH_DP), dpToPx(MAX_WIDTH_DP), metrics.widthPixels, metrics.heightPixels,
        )
        params.width = size.width
        params.height = size.height
        clampPosition(params).also {
            params.x = it.x
            params.y = it.y
        }
        updateLayout(params)
        return size.width
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val params = layoutParams ?: return
        val edge = hiddenEdge
        if (edge == null) {
            resizeFloatingPlayer(params.width)
        } else {
            val metrics = displayMetrics()
            val size = FloatingWindowSizePolicy.fit(
                expandedWindowWidth, dpToPx(MIN_WIDTH_DP), dpToPx(MAX_WIDTH_DP), metrics.widthPixels, metrics.heightPixels,
            )
            expandedWindowWidth = size.width
            params.height = size.height
            params.x = if (edge == FloatingWindowEdge.LEFT) 0 else metrics.widthPixels - params.width
            params.y = clampPosition(params).y
            updateLayout(params)
        }
    }

    private fun settleAfterDrag(params: WindowManager.LayoutParams) {
        val displayMetrics = displayMetrics()
        FloatingWindowPositionPolicy.snapToNearestHorizontalEdge(
            x = params.x,
            y = params.y,
            windowWidth = params.width,
            windowHeight = params.height,
            displayWidth = displayMetrics.widthPixels,
            displayHeight = displayMetrics.heightPixels,
            hideThreshold = dpToPx(HIDE_EDGE_THRESHOLD_DP),
            hiddenHandleWidth = dpToPx(HIDDEN_HANDLE_WIDTH_DP),
        ).also {
            params.x = it.x
            params.y = it.y
        }
        hiddenEdge = FloatingWindowPositionPolicy.hiddenEdgeForPosition(
            x = params.x,
            windowWidth = params.width,
            displayWidth = displayMetrics.widthPixels,
        )
        floatingRoot?.let { root ->
            hiddenEdge?.let { edge ->
                root.removeCallbacks(controlsAutoHideRunnable)
                hideControls(root)
                // Android may clamp overlay windows back onto the display even with NO_LIMITS.
                // Use a real narrow window while stashed; the same player keeps its session/audio.
                expandedWindowWidth = params.width
                params.width = dpToPx(HIDDEN_HANDLE_WIDTH_DP).coerceAtMost(params.width)
                params.x = if (edge == FloatingWindowEdge.LEFT) 0 else displayMetrics.widthPixels - params.width
                root.findViewById<PlayerView>(R.id.floatingPlayerView).visibility = View.INVISIBLE
                showRestoreHandle(root, edge)
                renderNextEpisodeHint(root)
            } ?: hideRestoreHandle(root)
        }
        updateLayout(params)
    }

    private fun restoreFloatingWindow(showControls: Boolean) {
        val root = floatingRoot ?: return
        val params = layoutParams ?: return
        val edge = hiddenEdge ?: return
        val displayMetrics = displayMetrics()
        params.width = expandedWindowWidth
        params.x = FloatingWindowPositionPolicy.visibleXForEdge(
            edge = edge,
            windowWidth = params.width,
            displayWidth = displayMetrics.widthPixels,
        )
        clampPosition(params).also { params.y = it.y }
        hiddenEdge = null
        root.findViewById<PlayerView>(R.id.floatingPlayerView).visibility = View.VISIBLE
        hideRestoreHandle(root)
        renderNextEpisodeHint(root)
        updateLayout(params)
        if (showControls) showControls(root)
    }

    private fun showRestoreHandle(root: View, edge: FloatingWindowEdge) {
        root.findViewById<ImageButton>(R.id.floatingRestoreHandle).apply {
            (layoutParams as FrameLayout.LayoutParams).gravity = when (edge) {
                FloatingWindowEdge.LEFT -> Gravity.END or Gravity.CENTER_VERTICAL
                FloatingWindowEdge.RIGHT -> Gravity.START or Gravity.CENTER_VERTICAL
            }
            rotation = if (edge == FloatingWindowEdge.LEFT) 180f else 0f
            visibility = View.VISIBLE
        }
    }

    private fun hideRestoreHandle(root: View) {
        root.findViewById<View>(R.id.floatingRestoreHandle).visibility = View.GONE
    }

    private inner class DragTouchListener : View.OnTouchListener {
        private var downRawX = 0f
        private var downRawY = 0f
        private var initialX = 0
        private var initialY = 0
        private var isDragging = false
        private var wasHiddenOnDown = false
        private var lastTapUpTimeMs = 0L

        override fun onTouch(view: View, event: MotionEvent): Boolean {
            val params = layoutParams ?: return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    wasHiddenOnDown = hiddenEdge != null
                    if (wasHiddenOnDown) restoreFloatingWindow(showControls = false)
                    downRawX = event.rawX
                    downRawY = event.rawY
                    initialX = params.x
                    initialY = params.y
                    isDragging = false
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (event.pointerCount > 1) return true
                    val deltaX = event.rawX - downRawX
                    val deltaY = event.rawY - downRawY
                    if (!isDragging && maxOf(kotlin.math.abs(deltaX), kotlin.math.abs(deltaY)) >= ViewConfiguration.get(this@FloatingPlayerService).scaledTouchSlop) {
                        isDragging = true
                    }
                    if (!isDragging) return true
                    params.x = initialX + deltaX.toInt()
                    params.y = initialY + deltaY.toInt()
                    clampPosition(params).also {
                        params.x = it.x
                        params.y = it.y
                    }
                    updateLayout(params)
                    return true
                }

                MotionEvent.ACTION_CANCEL -> {
                    isDragging = false
                    lastTapUpTimeMs = 0L
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (isDragging) {
                        lastTapUpTimeMs = 0L
                        settleAfterDrag(params)
                    } else if (wasHiddenOnDown) {
                        floatingRoot?.let(::showControls)
                    } else {
                        val tapCount = if (event.eventTime - lastTapUpTimeMs <= DOUBLE_TAP_TIMEOUT_MS) 2 else 1
                        lastTapUpTimeMs = event.eventTime
                        when (FloatingTapPolicy.action(tapCount, dragged = false, scaled = false)) {
                            FloatingTapAction.ToggleControls ->
                                floatingRoot?.findViewById<View>(R.id.floatingPlayerView)?.performClick()
                            FloatingTapAction.RestoreActivity -> restorePlayerActivity()
                            FloatingTapAction.None -> Unit
                        }
                    }
                    return true
                }

                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> return true
            }
            return false
        }
    }

    companion object {
        const val RESULT_STARTED = 1
        private const val RESULT_FAILED = 0
        private const val EXTRA_RESULT = "overlayStartResult"
        private const val EXTRA_SELECTION_TOKEN = "overlaySelectionToken"
        private const val EXTRA_REQUEST_ID = "overlayRequestId"
        private var nextStartId = 0L
        private var pendingStartId: Long? = null
        const val NOTIFICATION_ID = 4101
        private const val NOTIFICATION_CHANNEL_ID = "floating_video_playback"
        private const val DEFAULT_WIDTH_DP = 320
        private const val MIN_WIDTH_DP = 240
        private const val MAX_WIDTH_DP = 480
        private const val DEFAULT_MARGIN_DP = 16
        private const val HIDE_EDGE_THRESHOLD_DP = 32
        private const val HIDDEN_HANDLE_WIDTH_DP = 24
        private const val CONTROLS_AUTO_HIDE_DELAY_MS = 2_500L
        private const val DOUBLE_TAP_TIMEOUT_MS = 300L

        fun intent(context: Context): Intent = Intent(context, FloatingPlayerService::class.java)

        // Requests are issued, cancelled and consumed on the main thread in this process.
        fun startIntent(context: Context, selectionToken: Long, result: ResultReceiver): Intent {
            val requestId = ++nextStartId
            pendingStartId = requestId
            return intent(context)
                .putExtra(EXTRA_SELECTION_TOKEN, selectionToken)
                .putExtra(EXTRA_REQUEST_ID, requestId)
                .putExtra(EXTRA_RESULT, result)
        }

        fun clearStartRequest(intent: Intent): Boolean {
            if (intent.getLongExtra(EXTRA_REQUEST_ID, -1L) != pendingStartId) return false
            pendingStartId = null
            return true
        }
    }
}
