package com.aiyifan.app.feature.video

import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import com.aiyifan.app.R
import com.aiyifan.app.core.data.anime.AnimeLineKey
import com.aiyifan.app.core.data.anime.AnimePlaybackLine
import com.aiyifan.app.core.data.anime.AnimePlaybackSite
import com.aiyifan.app.core.data.anime.AnimePlaybackSources
import com.aiyifan.app.core.data.anime.isAnimeKey
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.databinding.ActivityVideoPlayerBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

internal class AnimePlaybackOverlayController(
    private val activity: AppCompatActivity,
    private val binding: ActivityVideoPlayerBinding,
    private val sources: AnimePlaybackSources,
    private val onSelectSource: () -> Unit,
    private val onRetry: () -> Unit,
    private val onInvalidate: () -> Unit,
) {
    private var sitesById: Map<String, AnimePlaybackSite> = emptyMap()
    private var configuredSites: List<AnimePlaybackSite> = emptyList()
    private var loadedRevision: Long? = Long.MIN_VALUE
    private var sitesLoadJob: Job? = null
    private var observedQuery: AnimeSourceQuery? = null
    private var queryCollectJob: Job? = null

    init {
        binding.animeSourceSummary.setOnClickListener { onSelectSource() }
        binding.animeSwitchSourceButton.setOnClickListener { onSelectSource() }
        binding.animePlaybackRetry.setOnClickListener { onRetry() }
    }

    @OptIn(UnstableApi::class)
    fun render(
        mediaKey: String,
        detail: VideoDetail?,
        isDetailLoading: Boolean,
        isContentLoaded: Boolean,
        autoPlayAnimeRequested: Boolean,
        isOffline: Boolean,
        ownsSelection: Boolean,
        inPipOrMiniPlayer: Boolean,
        controller: VideoPlaybackController,
    ) {
        val anime = mediaKey.isAnimeKey() && !isOffline
        binding.playerView.setShowBuffering(
            if (anime) PlayerView.SHOW_BUFFERING_NEVER else PlayerView.SHOW_BUFFERING_WHEN_PLAYING,
        )
        binding.animeSourceSummary.isVisible = isContentLoaded && anime
        if (!anime) {
            binding.animePlaybackProgress.isVisible = false
            hideFailurePanel()
            return
        }

        ensureSitesLoaded()
        observeActiveQuery(
            controller.activeAnimeSourceQuery.takeIf {
                ownsSelection && controller.animePlaybackStage == AnimePlaybackStage.Matching
            },
        )

        val showSurfaceOverlay = ownsSelection && !inPipOrMiniPlayer
        val progressPrompt = if (showSurfaceOverlay) {
            resolveCenterProgressPrompt(isDetailLoading, autoPlayAnimeRequested, controller)
        } else {
            null
        }
        binding.animePlaybackProgress.isVisible = progressPrompt != null
        if (progressPrompt != null) {
            binding.animePlaybackProgressText.text = progressPrompt.first
            val subtext = progressPrompt.second
            binding.animePlaybackProgressSubtext.isVisible = !subtext.isNullOrBlank()
            binding.animePlaybackProgressSubtext.text = subtext
        } else {
            binding.animePlaybackProgressSubtext.isVisible = false
        }

        val failureMessage = if (isContentLoaded && showSurfaceOverlay && progressPrompt == null && !controller.isLoading) {
            resolveFailureMessage(mediaKey, controller)
        } else {
            null
        }
        if (failureMessage != null) {
            binding.animeFailureMessage.setText(failureMessage)
            binding.animePlaybackRetry.setText(R.string.anime_action_retry)
            binding.animePlaybackRetry.isVisible = true
            binding.animePlaybackFailurePanel.isVisible = true
        } else {
            hideFailurePanel()
        }

        if (binding.animeSourceSummary.isVisible) {
            binding.animeSourceSummary.render(
                resolveSummaryState(mediaKey, detail, ownsSelection, controller),
            )
        }
    }

    private fun hideFailurePanel() {
        binding.animePlaybackFailurePanel.isVisible = false
        binding.animePlaybackRetry.isVisible = false
    }

    private fun resolveCenterProgressPrompt(
        isDetailLoading: Boolean,
        autoPlayAnimeRequested: Boolean,
        controller: VideoPlaybackController,
    ): Pair<String, String?>? {
        if (isDetailLoading && autoPlayAnimeRequested) {
            return activity.getString(R.string.anime_stage_loading_detail) to null
        }
        val fallbackSubtitle = controller.candidateAnimeLine
            ?.takeIf { controller.fallbackAttemptCount > 0 }
            ?.let { line ->
                activity.getString(
                    R.string.anime_stage_switching_candidate,
                    siteNameOf(line.key.siteId),
                    channelNameOf(line.key.channel),
                )
            }
        return when {
            controller.animePlaybackStage == AnimePlaybackStage.Matching ->
                activity.getString(R.string.anime_stage_selecting_source) to fallbackSubtitle
            controller.animePlaybackStage == AnimePlaybackStage.Resolving ->
                activity.getString(R.string.anime_stage_resolving_link) to
                    (fallbackSubtitle ?: activity.getString(R.string.anime_stage_resolving_hint))
            controller.isPreparingResolvedAnimeVideo ->
                activity.getString(R.string.anime_stage_preparing_video) to null
            controller.isMidPlaybackAnimeBuffering -> {
                val slowHint = activity.getString(R.string.anime_stage_buffering_slow_hint)
                    .takeIf { controller.isSlowAnimeBuffering }
                activity.getString(R.string.anime_stage_buffering) to slowHint
            }
            else -> null
        }
    }

    private fun resolveFailureMessage(
        mediaKey: String,
        controller: VideoPlaybackController,
    ): Int? {
        val failure = controller.animePlaybackFailure
        val activeError = controller.activeSession?.detail?.mediaKey == mediaKey && controller.hasPlaybackError
        if (failure?.sourceId != null && !activeError &&
            controller.activeSession?.episode?.episodeKey == failure.episode.episodeKey
        ) {
            return null
        }
        return when {
            failure?.reason == AnimeFailureReason.ConfigMissing ->
                R.string.anime_source_missing
            failure?.reason == AnimeFailureReason.NoPlayableSource ->
                R.string.anime_failure_no_source
            failure?.reason == AnimeFailureReason.ResolveTimeout ->
                R.string.anime_failure_resolve_timeout
            failure != null || activeError ->
                R.string.anime_failure_startup
            else -> null
        }
    }

    private fun resolveSummaryState(
        mediaKey: String,
        detail: VideoDetail?,
        ownsSelection: Boolean,
        controller: VideoPlaybackController,
    ): AnimeSourceSummaryState {
        if (!ownsSelection) {
            return idleOrRememberedSummary(mediaKey, detail)
        }
        val stage = controller.animePlaybackStage
        val activeQuery = controller.activeAnimeSourceQuery
        if (stage == AnimePlaybackStage.Matching) {
            val headline = controller.candidateAnimeLine?.let { candidate ->
                activity.getString(
                    R.string.anime_summary_switching_to,
                    siteNameOf(candidate.key.siteId),
                    channelNameOf(candidate.key.channel),
                )
            } ?: if (controller.isManualAnimeSwitch) {
                activity.getString(R.string.anime_summary_switching)
            } else {
                activity.getString(R.string.anime_summary_auto_selecting)
            }
            val results = activeQuery?.siteResults?.value.orEmpty()
            val total = configuredSites.size
            val completed = results.keys.mapNotNull { id ->
                sitesById[id] ?: AnimePlaybackSite(id, id)
            }
            return AnimeSourceSummaryState.Querying(
                headline = headline,
                completedSites = completed,
                totalSites = total,
                isIndeterminate = total == 0 || completed.isEmpty(),
            )
        }

        val currentKey = controller.candidateAnimeLine?.key ?: controller.activeAnimeLine
        if (currentKey != null) {
            val isResolving = stage == AnimePlaybackStage.Resolving || controller.isPreparingResolvedAnimeVideo
            val subtitle = if (isResolving) {
                activity.getString(R.string.anime_summary_resolving_subtitle)
            } else {
                matchedTitleSubtitle(mediaKey, detail, currentKey, controller.currentAnimeLineDetail)
                    ?: availableSitesSubtitle()
            }
            return buildSelectedState(currentKey, subtitle = subtitle, isResolving = isResolving)
        }

        val failure = controller.animePlaybackFailure
        if (failure?.reason == AnimeFailureReason.ConfigMissing) {
            return AnimeSourceSummaryState.ManualRequired(
                title = activity.getString(R.string.anime_source_missing),
                subtitle = activity.getString(R.string.anime_summary_manual_required_subtitle),
            )
        }
        if (failure?.reason == AnimeFailureReason.NoPlayableSource) {
            return AnimeSourceSummaryState.ManualRequired(
                title = activity.getString(R.string.anime_summary_manual_required_title),
                subtitle = activity.getString(R.string.anime_summary_manual_required_subtitle),
            )
        }
        return idleOrRememberedSummary(mediaKey, detail)
    }

    private fun idleOrRememberedSummary(mediaKey: String, detail: VideoDetail?): AnimeSourceSummaryState {
        val browseMem = sources.browseMemory(mediaKey)
        if (browseMem != null) {
            val key = AnimeLineKey(browseMem.siteId, browseMem.channel)
            val subtitle = browseMem.entryTitle
                .takeIf { it.isNotBlank() && it != detail?.title }
                ?.let { activity.getString(R.string.anime_summary_matched_title, it) }
            return buildSelectedState(key, subtitle = subtitle, isResolving = false)
        }
        val remembered = sources.rememberedLine(mediaKey)
        if (remembered != null) {
            return buildSelectedState(remembered, subtitle = availableSitesSubtitle(), isResolving = false)
        }
        return AnimeSourceSummaryState.Idle(activity.getString(R.string.anime_source_picker))
    }

    private fun matchedTitleSubtitle(
        mediaKey: String,
        detail: VideoDetail?,
        key: AnimeLineKey,
        lineDetail: AnimePlaybackLine?,
    ): String? {
        val browseMem = sources.browseMemory(mediaKey)
            ?.takeIf { it.siteId == key.siteId && it.channel == key.channel }
        val matched = lineDetail?.takeIf { it.key == key }?.matchedTitle ?: browseMem?.entryTitle
        if (matched.isNullOrBlank()) return null
        val fuzzyOrDiffers = lineDetail?.exactMatch == false || (detail != null && matched != detail.title)
        return if (fuzzyOrDiffers) {
            activity.getString(R.string.anime_summary_matched_title, matched)
        } else {
            null
        }
    }

    private fun buildSelectedState(
        key: AnimeLineKey,
        subtitle: String?,
        isResolving: Boolean,
    ): AnimeSourceSummaryState.Selected {
        val site = sitesById[key.siteId]
        return AnimeSourceSummaryState.Selected(
            siteId = key.siteId,
            siteName = site?.name ?: key.siteId,
            iconUrl = site?.iconUrl,
            channelName = channelNameOf(key.channel),
            subtitle = subtitle,
            isResolving = isResolving,
        )
    }

    private fun availableSitesSubtitle(): String? =
        configuredSites.size.takeIf { it > 0 }?.let {
            activity.getString(R.string.anime_summary_available_sites, it)
        }

    private fun siteNameOf(siteId: String): String = sitesById[siteId]?.name ?: siteId

    private fun channelNameOf(channel: String?): String =
        channel ?: activity.getString(R.string.anime_source_default_line)

    private fun ensureSitesLoaded() {
        val currentRev = sources.revision?.value
        if (loadedRevision == currentRev && (configuredSites.isNotEmpty() || sitesLoadJob?.isActive == true)) {
            return
        }
        loadedRevision = currentRev
        sitesLoadJob?.cancel()
        sitesLoadJob = activity.lifecycleScope.launch {
            val loaded = try {
                sources.sites()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                emptyList()
            }
            configuredSites = loaded
            sitesById = loaded.associateBy { it.id }
            onInvalidate()
        }
    }

    private fun observeActiveQuery(query: AnimeSourceQuery?) {
        if (observedQuery === query) return
        observedQuery = query
        queryCollectJob?.cancel()
        queryCollectJob = null
        if (query == null) return
        queryCollectJob = activity.lifecycleScope.launch {
            launch {
                val querySites = try {
                    query.sites.await()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    emptyList()
                }
                if (querySites.isNotEmpty()) {
                    configuredSites = querySites
                    sitesById = sitesById + querySites.associateBy { it.id }
                    onInvalidate()
                }
            }
            query.siteResults.collectLatest {
                onInvalidate()
            }
        }
    }
}
