package com.aiyifan.app.feature.video

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.core.view.doOnLayout
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.ui.EpisodeAdapter
import com.aiyifan.app.core.ui.PressFeedbackTier
import com.aiyifan.app.core.ui.applySystemBarsPadding
import com.aiyifan.app.core.ui.attachPressFeedback
import com.aiyifan.app.core.ui.setupEdgeToEdge
import com.aiyifan.app.databinding.ActivityListenVideoBinding
import com.bumptech.glide.Glide
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class ListenVideoActivity : AppCompatActivity() {
    private lateinit var binding: ActivityListenVideoBinding
    private lateinit var controller: VideoPlaybackController
    private val listeningId get() = intent.getStringExtra(EXTRA_LISTENING_ID)
    private var removeStateListener: (() -> Unit)? = null
    private var coverUrl: String? = null
    private var switchFailed = false
    private var episodePicker: Dialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        controller = AppGraph.videoPlaybackController
        if (!ownsListeningSession()) {
            finish()
            return
        }
        binding = ActivityListenVideoBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.cover.clipToOutline = true
        setupEdgeToEdge()
        binding.root.applySystemBarsPadding(left = true, top = true, right = true, bottom = true)
        binding.contentScroll.doOnLayout { resizeCover() }
        binding.contentScroll.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> resizeCover() }
        binding.backButton.attachPressFeedback(PressFeedbackTier.ICON)
        binding.previousEpisode.attachPressFeedback(PressFeedbackTier.ICON)
        binding.nextEpisode.attachPressFeedback(PressFeedbackTier.ICON)
        binding.playPause.attachPressFeedback(PressFeedbackTier.ICON)
        binding.episodeSelector.attachPressFeedback(PressFeedbackTier.BUTTON)
        binding.backButton.setOnClickListener { finishAndEndListening() }
        binding.previousEpisode.setOnClickListener { switchEpisode(-1) }
        binding.nextEpisode.setOnClickListener { switchEpisode(1) }
        binding.playPause.setOnClickListener { togglePlayback() }
        binding.episodeSelector.setOnClickListener { showEpisodePicker() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finishAndEndListening()
            }
        })
    }

    override fun onStart() {
        super.onStart()
        if (isFinishing) return
        removeStateListener = controller.addStateListener(::render)
    }

    override fun onStop() {
        episodePicker?.dismiss()
        episodePicker = null
        removeStateListener?.invoke()
        removeStateListener = null
        super.onStop()
    }

    private fun render() {
        if (!ownsListeningSession()) {
            finish()
            return
        }
        val failure = controller.animePlaybackFailure?.takeIf { it.detail?.mediaKey == controller.requestedMediaKey }
        val detail = controller.activeSession?.detail ?: failure?.detail ?: return
        val episode = controller.activeSession?.episode ?: failure?.episode ?: return
        if (coverUrl != detail.coverUrl) {
            coverUrl = detail.coverUrl
            binding.cover.contentDescription = detail.title
            Glide.with(this).load(detail.coverUrl).placeholder(R.drawable.bg_listen_video_cover)
                .error(R.drawable.bg_listen_video_cover).into(binding.cover)
        }
        binding.mediaTitle.text = detail.title
        val episodeIndex = detail.episodes.indexOfFirst { it.episodeKey == episode.episodeKey }
            .coerceAtLeast(0)
        val episodeNumber = EpisodeAdapter.episodeNumberLabel(episode, episodeIndex)
        val totalEpisodes = detail.totalEpisodes.coerceAtLeast(detail.episodes.size)
        val isSingleEpisode = detail.episodes.size <= 1
        binding.episodeNumberText.text = if (isSingleEpisode) {
            getString(R.string.listen_video_episode_number, episodeNumber)
        } else {
            getString(R.string.listen_video_episode_count, episodeNumber, totalEpisodes)
        }
        binding.episodeSelector.contentDescription = if (isSingleEpisode) {
            getString(R.string.listen_video_current_episode, episodeNumber)
        } else {
            getString(R.string.listen_video_select_episode, episodeNumber)
        }
        val canSelectEpisode = !isSingleEpisode && !controller.isLoading
        binding.episodeSelector.isEnabled = canSelectEpisode
        binding.episodeSelector.alpha = if (canSelectEpisode) 1f else 0.5f
        binding.episodeSelectorIcon.isVisible = !isSingleEpisode
        val hasError = controller.hasPlaybackError || failure != null
        val playing = !hasError && controller.playWhenReady && !controller.isPlaybackEnded
        binding.playPause.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        binding.playPause.contentDescription = getString(if (playing) R.string.listen_video_pause else R.string.listen_video_play)
        binding.playPause.isEnabled = (controller.isPrepared || failure != null) && !controller.isLoading
        binding.previousEpisode.isEnabled = controller.canSwitchListeningEpisode(-1)
        binding.nextEpisode.isEnabled = controller.canSwitchListeningEpisode(1)
        binding.previousEpisode.alpha = if (binding.previousEpisode.isEnabled) 1f else 0.38f
        binding.nextEpisode.alpha = if (binding.nextEpisode.isEnabled) 1f else 0.38f
        if (!switchFailed && hasError) showPlaybackFailure()
        switchFailed = hasError
    }

    private fun switchEpisode(offset: Int) {
        if (!ownsListeningSession()) return
        lifecycleScope.launch {
            if (controller.switchListeningEpisode(offset) is EpisodeSwitchResult.Failed &&
                ownsListeningSession() && !switchFailed
            ) showPlaybackFailure()
        }
    }

    private fun showEpisodePicker() {
        if (!ownsListeningSession() || controller.isLoading) return
        val detail = controller.activeSession?.detail
            ?: controller.animePlaybackFailure?.takeIf { it.detail?.mediaKey == controller.requestedMediaKey }?.detail
            ?: return
        val currentEpisode = controller.activeSession?.episode
            ?: controller.animePlaybackFailure?.takeIf { it.detail?.mediaKey == controller.requestedMediaKey }?.episode
            ?: return
        if (detail.episodes.size <= 1) return
        val downloadedKeys = AppGraph.downloadRepository.completed(detail.mediaKey)
            .mapNotNullTo(mutableSetOf()) { it.metadata?.episode?.episodeKey }
        downloadedKeys += currentEpisode.episodeKey
        val networkLost = !controller.isOffline && !PlayerOfflineRelatedHelper.isNetworkConnected(this)
        episodePicker?.dismiss()
        episodePicker = EpisodePickerSheet.show(
            context = this,
            detail = detail,
            currentEpisode = currentEpisode,
            downloadedKeys = downloadedKeys,
            offlineOnly = controller.isOffline,
            networkLost = networkLost,
        ) { episode ->
            if (controller.isLoading) {
                false
            } else if (networkLost && episode.episodeKey !in downloadedKeys) {
                Toast.makeText(this, R.string.listen_video_episode_unavailable, Toast.LENGTH_SHORT).show()
                false
            } else {
                lifecycleScope.launch {
                    val result = controller.selectListeningEpisode(episode)
                    if (!ownsListeningSession()) return@launch
                    if (result is EpisodeSwitchResult.Failed) showPlaybackFailure()
                }
                true
            }
        }
    }

    private fun togglePlayback() {
        if (!ownsListeningSession()) return
        val failure = controller.animePlaybackFailure?.takeIf { it.detail?.mediaKey == controller.requestedMediaKey }
        if (!controller.hasPlaybackError && failure == null) {
            if (!controller.replayCurrentEpisode()) controller.togglePlayPause()
            return
        }
        if (failure != null) {
            val failedDetail = failure.detail ?: controller.activeSession?.detail ?: return
            lifecycleScope.launch {
                val result = controller.loadEpisode(
                    failedDetail,
                    failure.episode,
                    failure.resumePositionMs,
                    startPlaying = true,
                    savedDurationMs = failure.savedDurationMs,
                )
                if (!ownsListeningSession()) return@launch
                if (result is EpisodeSwitchResult.Failed) showPlaybackFailure()
                if (result is EpisodeSwitchResult.Switched && !controller.playWhenReady) controller.togglePlayPause()
            }
            return
        }
        val current = controller.activeSession ?: return
        lifecycleScope.launch {
            val position = controller.currentPositionMs
            val offlineId = current.offlineDownloadId?.takeIf { controller.isOffline }
            val result = if (offlineId != null) {
                controller.loadOfflineDownload(offlineId, position)
            } else {
                controller.loadEpisode(current.detail, current.episode, position, startPlaying = true)
            }
            if (!ownsListeningSession()) return@launch
            if (result is EpisodeSwitchResult.Failed) showPlaybackFailure()
            if (result is EpisodeSwitchResult.Switched && !controller.playWhenReady) controller.togglePlayPause()
        }
    }

    private fun showPlaybackFailure() =
        Toast.makeText(this, R.string.listen_video_playback_failed, Toast.LENGTH_SHORT).show()

    private fun ownsListeningSession() =
        controller.isListening && listeningId != null && controller.listeningId == listeningId

    private fun finishAndEndListening() {
        finish()
        listeningId?.let(controller::endListening)
    }

    private fun resizeCover() {
        val scroll = binding.contentScroll
        val container = binding.contentContainer
        val maxWidth = resources.getDimensionPixelSize(R.dimen.listen_video_cover_max_width)
        val horizontalInsets = scroll.paddingLeft + scroll.paddingRight + container.paddingLeft + container.paddingRight
        val reservedHeight = container.paddingTop + container.paddingBottom + binding.mediaTitle.height +
            binding.episodeSelector.height + resources.getDimensionPixelSize(R.dimen.dp_16) +
            resources.getDimensionPixelSize(R.dimen.dp_12)
        val availableWidth = (scroll.width - horizontalInsets).coerceAtLeast(1)
        val availableHeight = (scroll.height - scroll.paddingTop - scroll.paddingBottom - reservedHeight)
            .coerceAtLeast(1)
        val width = minOf(maxWidth, availableWidth, availableHeight * 2 / 3).coerceAtLeast(1)
        val height = (width * 1.5f).roundToInt()
        if (binding.cover.layoutParams.width != width || binding.cover.layoutParams.height != height) {
            binding.cover.updateLayoutParams {
                this.width = width
                this.height = height
            }
        }
    }

    companion object {
        internal const val EXTRA_LISTENING_ID = "listeningId"

        internal fun intent(context: Context, id: String) =
            Intent(context, ListenVideoActivity::class.java).putExtra(EXTRA_LISTENING_ID, id)
    }
}
