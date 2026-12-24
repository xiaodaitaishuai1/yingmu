package com.aiyifan.app.feature.tv

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.addCallback
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.feature.tv.TvPlayerPolicy.Action
import com.aiyifan.app.feature.video.AutoSkipPreferenceStore
import com.aiyifan.app.feature.video.EpisodeSwitchResult
import com.aiyifan.app.feature.video.PlaybackResumePolicy
import com.aiyifan.app.feature.video.VideoPlaybackController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
class TvPlayerActivity : AppCompatActivity() {
    private val repository get() = AppGraph.catalogRepository
    private val preferences by lazy { AutoSkipPreferenceStore(this) }
    private val key by lazy { intent.getStringExtra(MEDIA).orEmpty() }
    private lateinit var episodeKey: String
    private lateinit var playback: VideoPlaybackController
    private lateinit var surface: PlayerView
    private lateinit var overlay: LinearLayout
    private lateinit var title: TextView
    private lateinit var time: TextView
    private lateinit var progress: ProgressBar
    private lateinit var panel: FrameLayout
    private lateinit var status: TextView
    private var request: Job? = null
    private var ticker: Job? = null
    private var failed = false
    private var resumePlaying = true
    private val hide = Runnable { if (playback.playWhenReady && !failed) overlay.isVisible = false }

    // The shared engine tracks isPlaying, which drops to false during buffering.
    // onEvents runs after its individual callbacks, including onIsPlayingChanged.
    private val screenListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            surface.keepScreenOn = !failed && TvPlayerPolicy.keepAwake(
                player.isPlaying,
                player.playWhenReady,
                player.playbackState == Player.STATE_BUFFERING,
                player.playerError != null,
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        episodeKey = (savedInstanceState?.getString(EPISODE) ?: intent.getStringExtra(EPISODE)).orEmpty()
        resumePlaying = savedInstanceState?.getBoolean(PLAYING, true) ?: true
        val root = cinemaRoot()
        root.setBackgroundColor(Color.BLACK)
        surface = PlayerView(this).apply {
            useController = false
            isFocusable = false
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
        }
        root.addView(surface)
        status = cinemaText(18, true).apply {
            setShadowLayer(5f, 0f, 2f, Color.BLACK)
            gravity = Gravity.CENTER
        }
        root.addView(status, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER))
        overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(cinemaDp(44), cinemaDp(80), cinemaDp(44), cinemaDp(32))
            background = GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(0xff07080a.toInt(), 0xc008090b.toInt(), Color.TRANSPARENT),
            )
        }
        root.addView(overlay, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        val line = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        title = cinemaText(22, true)
        time = cinemaText(16)
        line.addView(title, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        line.addView(time)
        overlay.addView(line)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressTintList = ColorStateList.valueOf(getColor(R.color.accent))
            progressBackgroundTintList = ColorStateList.valueOf(0x60ffffff)
        }
        overlay.addView(progress, MATCH_PARENT, cinemaDp(30))
        overlay.addView(cinemaText(14).apply {
            text = "确认  暂停 / 播放      ←  →  跳转 10 秒      ↑  选集      ↓  播放设置"
            setTextColor(0xffd6d9df.toInt())
        })
        panel = FrameLayout(this).apply { visibility = View.GONE }
        overlay.addView(panel, LinearLayout.LayoutParams(MATCH_PARENT, cinemaDp(48)).apply {
            topMargin = cinemaDp(16)
        })
        onBackPressedDispatcher.addCallback(this) { dismiss() }
    }

    override fun onStart() {
        super.onStart()
        playback = VideoPlaybackController.create(applicationContext, repository)
        playback.attach(surface)
        surface.player?.addListener(screenListener)
        playback.openVideo(key)
        load(episodeKey, resumePlaying)
        ticker = lifecycleScope.launch {
            while (isActive) {
                delay(350)
                if (request?.isActive == true || failed) continue
                if (playback.hasPlaybackError) {
                    showError()
                    continue
                }
                updateProgress()
                if (playback.isPlaying || playback.isPlaybackEnded) {
                    val session = playback.activeSession ?: continue
                    when (val result = playback.advanceAutomatically(playback.currentPositionMs)) {
                        is EpisodeSwitchResult.Switched -> {
                            episodeKey = result.episode.episodeKey
                            panel.isVisible = false
                            showProgress()
                        }
                        EpisodeSwitchResult.Failed -> {
                            val list = session.detail.episodes
                            val next = list.indexOfFirst { it.episodeKey == episodeKey } + 1
                            episodeKey = list.getOrNull(next)?.episodeKey ?: episodeKey
                            showError()
                        }
                        EpisodeSwitchResult.Unavailable -> if (playback.isPlaybackEnded) {
                            status.text = "播放结束，按确认重新播放"
                            overlay.isVisible = true
                        }
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(EPISODE, episodeKey)
        outState.putBoolean(PLAYING, if (playback.isReleased) resumePlaying else playback.playWhenReady)
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        ticker?.cancel()
        request?.cancel()
        overlay.removeCallbacks(hide)
        if (!failed && playback.isPrepared && !playback.isLoading) resumePlaying = playback.playWhenReady
        surface.player?.removeListener(screenListener)
        surface.keepScreenOn = false
        playback.release()
        super.onStop()
    }

    private fun load(target: String, play: Boolean = true) {
        if (playback.isLoading) return
        request?.cancel()
        episodeKey = target
        failed = false
        panel.isVisible = false
        status.text = "正在加载影片…"
        request = lifecycleScope.launch {
            try {
                val detail = playback.activeSession?.detail ?: repository.getVideoDetail(key)
                val episode = detail.episodes.firstOrNull { it.episodeKey == target }
                    ?: return@launch showError()
                val history = runCatching { repository.getEpisodeHistory(key, target) }.getOrNull()
                currentCoroutineContext().ensureActive()
                val resume = PlaybackResumePolicy.target(detail, history)?.positionMs ?: 0L
                val result = playback.loadEpisode(detail, episode, resume, savedDurationMs = history?.durationMs ?: 0L)
                if (result !is EpisodeSwitchResult.Switched) return@launch showError()
                if (play != playback.playWhenReady) playback.togglePlayPause()
                status.text = ""
                showProgress()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                showError()
            }
        }
    }

    private fun showError() {
        failed = true
        surface.keepScreenOn = false
        playback.pause()
        panel.isVisible = false
        overlay.isVisible = false
        status.text = "播放失败，请检查网络。按确认重试，按返回退出"
        status.announceForAccessibility(status.text)
    }

    private fun updateProgress() {
        val session = playback.activeSession ?: return
        if (!playback.playWhenReady) overlay.isVisible = true
        if (!overlay.isVisible) return
        val detail = session.detail
        val index = detail.episodes.indexOfFirst { it.episodeKey == session.episode.episodeKey }
        val label = if (detail.episodes.size > 1) "    第${index + 1}集" else ""
        val state = if (playback.playWhenReady) "" else "已暂停    "
        title.text = "$state${detail.title}$label"
        val duration = playback.durationMs
        val position = playback.currentPositionMs
        progress.progress = (position * 1000L / duration.coerceAtLeast(1L)).coerceIn(0, 1000).toInt()
        time.text = "${TvPlayerPolicy.time(position)}   /   ${TvPlayerPolicy.time(duration)}"
    }

    private fun showProgress() {
        overlay.removeCallbacks(hide)
        overlay.isVisible = true
        updateProgress()
        if (!panel.isVisible) overlay.postDelayed(hide, 4000)
    }

    private fun dismiss() {
        if (!panel.isVisible) return finish()
        panel.isVisible = false
        showProgress()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!::playback.isInitialized || playback.isReleased) return super.dispatchKeyEvent(event)
        val action = TvPlayerPolicy.action(event.keyCode, panel.isVisible) ?: return super.dispatchKeyEvent(event)
        if (event.action != KeyEvent.ACTION_DOWN) return true
        if (event.repeatCount > 0 && action != Action.FORWARD && action != Action.BACKWARD) return true
        when {
            action == Action.DISMISS -> dismiss()
            failed && (action == Action.TOGGLE || action == Action.PLAY) -> load(episodeKey)
            !failed && playback.isPrepared && !playback.isLoading && request?.isActive != true -> handle(action)
        }
        return true
    }

    private fun handle(action: Action) {
        val session = playback.activeSession ?: return
        val detail = session.detail
        when (action) {
            Action.TOGGLE, Action.PLAY -> {
                if (playback.isPlaybackEnded) {
                    playback.replayCurrentEpisode()
                    status.text = ""
                } else if (action == Action.TOGGLE || !playback.playWhenReady) playback.togglePlayPause()
            }
            Action.PAUSE -> playback.pause()
            Action.BACKWARD, Action.FORWARD -> if (playback.supportsSeeking && playback.durationMs > 0L) {
                playback.seekTo(TvPlayerPolicy.seek(playback.currentPositionMs, playback.durationMs, action == Action.FORWARD))
                status.text = ""
            }
            Action.NEXT, Action.PREVIOUS -> {
                val index = detail.episodes.indexOfFirst { it.episodeKey == episodeKey }
                detail.episodes.getOrNull(index + if (action == Action.NEXT) 1 else -1)?.let { load(it.episodeKey) }
            }
            Action.EPISODES -> showEpisodes(detail)
            Action.CONTROLS -> showControls(detail)
            Action.DISMISS -> dismiss()
        }
        showProgress()
    }

    private fun showPanel(items: List<TextView>, focus: Int = 0) {
        panel.removeAllViews()
        val rail = cinemaRail(items)
        panel.addView(rail, MATCH_PARENT, MATCH_PARENT)
        panel.isVisible = true
        showProgress()
        val choice = items[focus.coerceIn(items.indices)]
        choice.requestFocus()
        rail.smoothCenterChild(choice)
    }

    private fun showEpisodes(detail: VideoDetail) {
        val items = cinemaEpisodes(detail, episodeKey) {
            if (it.episodeKey == episodeKey) dismiss() else load(it.episodeKey)
        }
        showPanel(items, items.indexOfFirst { it.isSelected })
    }

    private fun showControls(detail: VideoDetail, focus: Int = 0) {
        val player = surface.player ?: return
        val speeds = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
        val modes = listOf(
            AspectRatioFrameLayout.RESIZE_MODE_FIT to "适应",
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM to "裁切",
            AspectRatioFrameLayout.RESIZE_MODE_FILL to "拉伸",
        )
        val controls = mutableListOf<TextView>()
        controls += cinemaButton("选集") { showEpisodes(detail) }
        controls += cinemaButton("倍速  ${player.playbackParameters.speed}×") {
            player.setPlaybackSpeed(speeds[(speeds.indexOf(player.playbackParameters.speed) + 1) % speeds.size])
            showControls(detail, 1)
        }
        val mode = modes.indexOfFirst { it.first == surface.resizeMode }.coerceAtLeast(0)
        controls += cinemaButton("画面  ${modes[mode].second}") {
            surface.resizeMode = modes[(mode + 1) % modes.size].first
            showControls(detail, 2)
        }
        val advance = preferences.isAutoAdvanceEnabled()
        controls += cinemaButton(if (advance) "自动连播  开" else "自动连播  关") {
            preferences.setAutoAdvanceEnabled(!advance)
            showControls(detail, 3)
        }
        val skip = preferences.isEnabled()
        controls += cinemaButton(if (skip) "跳过片头片尾  开" else "跳过片头片尾  关") {
            preferences.setEnabled(!skip)
            showControls(detail, 4)
        }
        val heights = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }.flatMap { group ->
            (0 until group.length).filter { group.isTrackSupported(it) }.map { group.getTrackFormat(it).height }
        }.filter { it > 0 }.distinct().sortedDescending()
        if (heights.size > 1) {
            val caps = listOf(Int.MAX_VALUE) + heights
            val cap = player.trackSelectionParameters.maxVideoHeight
            controls += cinemaButton(if (cap == Int.MAX_VALUE) "画质  自动" else "最高  ${cap}P") {
                val next = caps[(caps.indexOf(cap) + 1) % caps.size]
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setMaxVideoSize(Int.MAX_VALUE, next).build()
                showControls(detail, 5)
            }
        }
        showPanel(controls, focus)
    }

    companion object {
        private const val MEDIA = "tv_player_media"
        private const val EPISODE = "tv_player_episode"
        private const val PLAYING = "tv_player_playing"

        fun intent(context: Context, mediaKey: String, episodeKey: String) =
            Intent(context, TvPlayerActivity::class.java).putExtra(MEDIA, mediaKey).putExtra(EPISODE, episodeKey)
    }
}
