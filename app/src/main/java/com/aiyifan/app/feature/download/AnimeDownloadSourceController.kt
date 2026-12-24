package com.aiyifan.app.feature.download

import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.data.anime.AnimeBrowseMemory
import com.aiyifan.app.core.data.anime.AnimeBrowseMemoryStore
import com.aiyifan.app.core.data.anime.AnimeLineKey
import com.aiyifan.app.core.data.anime.AnimePlaybackLine
import com.aiyifan.app.core.data.anime.AnimePlaybackSite
import com.aiyifan.app.core.data.anime.AnimePlaybackSources
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.databinding.SheetDownloadSelectionBinding
import com.aiyifan.app.feature.anime.loadAnimeSiteIcon
import com.aiyifan.app.feature.video.ManualBrowsePick
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class AnimeDownloadSourceController(
    private val activity: AppCompatActivity,
    private val binding: SheetDownloadSelectionBinding,
    private val detail: VideoDetail,
    private val sources: AnimePlaybackSources = AppGraph.animePlaybackSources,
    private val onReplaceSelection: (Collection<String>, Boolean) -> Unit,
    private val onStateChanged: () -> Unit,
) {
    var isPickerOpen: Boolean = false
        private set
    var isCheckingCoverage: Boolean = true
        private set
    var unavailableKeys: Set<String> = emptySet()
        private set

    private val allEpisodeKeys = detail.episodes.mapTo(LinkedHashSet()) { it.episodeKey }
    private var sites: List<AnimePlaybackSite> = emptyList()
    private var sitesById: Map<String, AnimePlaybackSite> = emptyMap()
    private var selectedLineKey: AnimeLineKey? = null
    private var activePlayingLineKey: AnimeLineKey? = null
    private var lineByEpisodeKey: Map<String, AnimePlaybackLine> = emptyMap()
    private var coverageJob: Job? = null
    private val pickerView = AnimeDownloadSourcePickerView(
        activity = activity,
        binding = binding,
        detail = detail,
        sources = sources,
        onStateChanged = onStateChanged,
        onSelectAutoLine = ::selectAutoLine,
        onSelectManualPick = ::applyManualPick,
    )

    private val anchorEpisode: Episode
        get() = AppGraph.videoPlaybackController.activeSession
            ?.takeIf { it.detail.mediaKey == detail.mediaKey }
            ?.episode
            ?.let { active -> detail.episodes.firstOrNull { it.episodeKey == active.episodeKey } }
            ?: detail.episodes.first()

    init {
        val playback = AppGraph.videoPlaybackController
        if (playback.activeSession?.detail?.mediaKey == detail.mediaKey ||
            playback.requestedMediaKey == detail.mediaKey
        ) {
            activePlayingLineKey = playback.currentAnimeLineDetail?.key ?: playback.activeAnimeLine
        }
        binding.animeDownloadSwitchButton.setOnClickListener { openPicker() }
    }

    fun hasSelectedSource(): Boolean = lineByEpisodeKey.isNotEmpty()

    val canNavigateBackInSheet: Boolean
        get() = isPickerOpen && (pickerView.canNavigateBack || lineByEpisodeKey.isNotEmpty())

    fun navigateBackInSheet(): Boolean {
        if (!isPickerOpen) return false
        if (pickerView.navigateBack()) return true
        return closePickerBackToSelection()
    }

    fun closePickerBackToSelection(): Boolean {
        if (!isPickerOpen || lineByEpisodeKey.isEmpty()) return false
        isPickerOpen = false
        onStateChanged()
        return true
    }

    fun cancel() {
        coverageJob?.cancel()
        pickerView.cancel()
    }

    fun bindEpisode(episode: Episode): Episode {
        val line = lineByEpisodeKey.getValue(episode.episodeKey)
        return episode.copy(
            mediaUrl = null,
            playbackSourceId = line.key.siteId,
            playbackChannel = line.key.channel,
            playbackEntryId = line.entryId,
        )
    }

    fun renderHeaderAndBars(inSelectStage: Boolean) {
        if (!inSelectStage) {
            binding.animeDownloadSourceBar.isVisible = false
            binding.animeSourcePickerScroll.isVisible = false
            return
        }
        if (isPickerOpen) {
            binding.sheetTitle.setText(R.string.anime_download_pick_source_title)
            binding.animeDownloadSourceBar.isVisible = false
            binding.selectionToolbar.isVisible = false
            binding.episodes.isVisible = false
            binding.animeSourcePickerScroll.isVisible = true
        } else {
            binding.sheetTitle.setText(R.string.download_select_episodes)
            binding.animeDownloadSourceBar.isVisible = true
            binding.selectionToolbar.isVisible = true
            binding.episodes.isVisible = true
            binding.animeSourcePickerScroll.isVisible = false
            renderSourceBanner()
        }
    }

    fun start() {
        coverageJob?.cancel()
        coverageJob = activity.lifecycleScope.launch {
            sites = try {
                sources.sites()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                emptyList()
            }
            sitesById = sites.associateBy { it.id }
            val browseMem = sources.browseMemory(detail.mediaKey)
            val initialKey = activePlayingLineKey
                ?: browseMem?.let { AnimeLineKey(it.siteId, it.channel) }
                ?: sources.rememberedLine(detail.mediaKey)

            if (initialKey == null || sites.isEmpty()) {
                isCheckingCoverage = false
                openPicker()
                return@launch
            }

            isPickerOpen = false
            isCheckingCoverage = true
            onStateChanged()

            val mapped = loadLinesForSource(initialKey, browseMem)
            isCheckingCoverage = false
            if (mapped.isEmpty()) {
                openPicker()
            } else {
                applyMappedLines(initialKey, mapped)
            }
        }
    }

    private suspend fun loadLinesForSource(
        key: AnimeLineKey,
        browseMem: AnimeBrowseMemory?,
    ): Map<String, AnimePlaybackLine> = try {
        if (browseMem != null && browseMem.siteId == key.siteId && browseMem.channel == key.channel) {
            val browsed = sources.browseSiteTitle(browseMem.siteId, browseMem.entryId)
            val channel = browsed?.let {
                AnimeBrowseMemoryStore.findChannel(it.channels, browseMem.channelIndex, browseMem.channel)
            }
            if (channel != null) {
                AnimeBrowseMemoryStore.planBatchLines(
                    detail = detail,
                    siteId = browseMem.siteId,
                    entryTitle = browseMem.entryTitle,
                    channel = channel,
                    anchorEpisodeKey = browseMem.anchorEpisodeKey,
                    anchorOrderIndex = browseMem.anchorOrderIndex,
                    anchorChannelEpisodeIndex = browseMem.episodeIndex,
                )
            } else {
                sources.episodeLines(detail, key.siteId, key.channel)
            }
        } else {
            sources.episodeLines(detail, key.siteId, key.channel)
        }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.w("AnimeDownload", "查询下载线路失败 ${error.javaClass.simpleName}")
        emptyMap()
    }

    private fun selectAutoLine(key: AnimeLineKey) {
        coverageJob?.cancel()
        isPickerOpen = false
        isCheckingCoverage = true
        onStateChanged()
        coverageJob = activity.lifecycleScope.launch {
            val mapped = loadLinesForSource(key, browseMem = null)
            isCheckingCoverage = false
            if (mapped.isEmpty()) {
                openPicker()
            } else {
                applyMappedLines(key, mapped)
            }
        }
    }

    private fun applyManualPick(pick: ManualBrowsePick) {
        val mapped = pick.planBatchLines(detail)
        val key = AnimeLineKey(pick.site.id, pick.channel.name)
        isPickerOpen = false
        isCheckingCoverage = false
        applyMappedLines(key, mapped, preselectKey = pick.targetEpisode.episodeKey)
    }

    private fun applyMappedLines(
        key: AnimeLineKey,
        mapped: Map<String, AnimePlaybackLine>,
        preselectKey: String? = null,
    ) {
        selectedLineKey = key
        lineByEpisodeKey = mapped
        unavailableKeys = allEpisodeKeys - mapped.keys
        if (preselectKey != null) {
            onReplaceSelection(listOf(preselectKey), false)
        } else {
            onReplaceSelection(unavailableKeys, true)
        }
        onStateChanged()
    }

    private fun renderSourceBanner() {
        val key = selectedLineKey
        binding.animeDownloadSwitchButton.isEnabled = !isCheckingCoverage
        binding.animeDownloadSourceSpinner.isVisible = isCheckingCoverage
        binding.animeDownloadSourceIcon.isVisible = !isCheckingCoverage
        if (isCheckingCoverage) {
            binding.animeDownloadSourceLabel.setText(R.string.anime_download_checking_coverage)
            return
        }
        val site = key?.let { sitesById[it.siteId] }
        binding.animeDownloadSourceIcon.loadAnimeSiteIcon(site?.iconUrl, cornerRadiusDp = 5f)
        val siteName = site?.name ?: key?.siteId.orEmpty()
        val channelName = key?.channel ?: activity.getString(R.string.anime_source_default_line)
        binding.animeDownloadSourceLabel.text =
            activity.getString(R.string.anime_download_current_source, siteName, channelName)
    }

    private fun openPicker() {
        isPickerOpen = true
        pickerView.build(
            initialSites = sites,
            anchorEpisode = anchorEpisode,
            selectedLineKey = selectedLineKey,
            activePlayingLineKey = activePlayingLineKey,
            onSitesLoaded = { loaded ->
                sites = loaded
                sitesById = loaded.associateBy { it.id }
            },
        )
        onStateChanged()
    }
}
