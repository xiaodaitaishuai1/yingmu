package com.aiyifan.app.feature.video

import android.app.Dialog
import android.graphics.Typeface
import android.view.Gravity
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import com.aiyifan.app.R
import com.aiyifan.app.core.data.anime.AnimeHttpException
import com.aiyifan.app.core.data.anime.AnimeLineKey
import com.aiyifan.app.core.data.anime.AnimePlaybackLine
import com.aiyifan.app.core.data.anime.AnimePlaybackSite
import com.aiyifan.app.core.data.anime.AnimePlaybackSources
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.ui.AppBottomSheetDialog
import com.aiyifan.app.core.ui.requestSheetExpandForContent
import com.aiyifan.app.databinding.ItemAnimePlaybackSourceBinding
import com.aiyifan.app.databinding.SheetAnimePlaybackSourcesBinding
import com.aiyifan.app.feature.anime.bindAnimeSourceSite
import com.aiyifan.app.feature.anime.confirmAnimeSourceUpdate
import com.aiyifan.app.feature.anime.showAnimeSiteFailed
import com.aiyifan.app.feature.anime.showAnimeSiteLoading
import com.aiyifan.app.feature.anime.showAnimeSiteStatus
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import org.jsoup.HttpStatusException

internal class AnimePlaybackSourceSheet(
    private val activity: AppCompatActivity,
    private val sources: AnimePlaybackSources,
    private val queryFor: suspend (VideoDetail, Episode) -> AnimeSourceQuery?,
    private val onAutomatic: () -> Unit,
    private val onLine: (Episode, AnimePlaybackLine) -> Unit,
    private val onManualPick: ((ManualBrowsePick) -> Unit)? = null,
    private val onUpdated: () -> Unit,
    private val onDismissed: () -> Unit,
    private val sidePanel: PlayerSidePanel? = null,
    private val present: (Dialog) -> Unit = Dialog::show,
) {
    private enum class Mode { AUTO, MANUAL }

    private sealed interface SiteRowState {
        data object WaitingForEpisode : SiteRowState
        data object Pending : SiteRowState
        data class Available(val lines: List<AnimePlaybackLine>) : SiteRowState
        data object Empty : SiteRowState
        data class Failed(val restricted: Boolean) : SiteRowState
    }

    private val dialog = sidePanel ?: AppBottomSheetDialog(activity)
    private val uiContext = sidePanel?.contentContext ?: dialog.context
    private val inflater = LayoutInflater.from(uiContext)
    private val binding = SheetAnimePlaybackSourcesBinding.inflate(inflater)
    private var loadJob: Job? = null
    private var activeLine: AnimeLineKey? = null
    private var currentMode = Mode.AUTO
    private var currentDetail: VideoDetail? = null
    private var currentEpisode: Episode? = null
    private var configuredSites: List<AnimePlaybackSite> = emptyList()
    private val rowsBySite = LinkedHashMap<String, ItemAnimePlaybackSourceBinding>()
    private val statesBySite = HashMap<String, SiteRowState>()
    private val lineButtons = mutableMapOf<AnimeLineKey, MaterialButton>()
    private var manualController: AnimeManualBrowseController? = null
    private var userExpandedFailed: Boolean? = null
    private var isClosing = false
    private val subPageBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (currentMode != Mode.MANUAL || manualController?.navigateBack() != true) {
                isEnabled = false
                dialog.onBackPressedDispatcher.onBackPressed()
            }
        }
    }

    init {
        dialog.onBackPressedDispatcher.addCallback(subPageBackCallback)
        ViewCompat.setAccessibilityHeading(binding.sourceTitle, true)
        val closed = {
            loadJob?.cancel()
            manualController?.cancel()
            onDismissed()
        }
        if (dialog is AppBottomSheetDialog) {
            dialog.setAppSheetContent(binding.root)
            dialog.setOnDismissListener { closed() }
        } else {
            binding.sourceHandle.isVisible = false
            binding.sourceCloseButton.isVisible = false
            binding.root.updatePadding(top = dp(8))
            (binding.sourceScroll.layoutParams as? LinearLayout.LayoutParams)?.apply {
                height = 0
                weight = 1f
            }
            dialog.setContentView(binding.root)
            (dialog as PlayerSidePanel).addOnClosed(closed)
        }
        binding.sourceCloseButton.setOnClickListener { closeSheet() }
        binding.automaticSource.setOnClickListener {
            closeSheet()
            onAutomatic()
        }
        binding.updateSources.setOnClickListener {
            activity.confirmAnimeSourceUpdate(onUpdated)
        }
        binding.sourceModeAuto.setOnClickListener { switchMode(Mode.AUTO) }
        binding.sourceModeManual.setOnClickListener { switchMode(Mode.MANUAL) }
        binding.sourceRescueManual.setOnClickListener { switchMode(Mode.MANUAL) }
        binding.sourceFailedHeader.setOnClickListener {
            val nextExpanded = !binding.sourceFailedRows.isVisible
            userExpandedFailed = nextExpanded
            applyFailedExpanded(nextExpanded)
            if (nextExpanded) {
                binding.sourceFailedSection.requestSheetExpandForContent(binding.sourceFailedRows)
            }
        }
        renderModeButtons()
    }

    fun show() = present(dialog)

    fun dismiss() {
        isClosing = true
        loadJob?.cancel()
        manualController?.cancel()
        if (sidePanel != null) sidePanel.dismissImmediately()
        else (dialog as AppBottomSheetDialog).dismissImmediately()
    }

    private fun closeSheet() {
        isClosing = true
        loadJob?.cancel()
        manualController?.cancel()
        dialog.dismiss()
    }

    fun highlight(line: AnimeLineKey?) {
        if (activeLine == line) return
        lineButtons[activeLine]?.apply {
            isChecked = false
            setTypeface(null, Typeface.NORMAL)
        }
        activeLine = line
        lineButtons[line]?.apply {
            isChecked = true
            setTypeface(null, Typeface.BOLD)
        }
        if (configuredSites.isNotEmpty() && rowsBySite.isNotEmpty()) {
            refreshRowBadges()
            repartitionRows()
        }
    }

    fun load(detail: VideoDetail?, episode: Episode?) {
        if (isClosing) return
        currentDetail = detail
        currentEpisode = episode
        userExpandedFailed = null
        loadJob?.cancel()
        rowsBySite.clear()
        statesBySite.clear()
        binding.sourceRows.removeAllViews()
        binding.sourceFailedRows.removeAllViews()
        binding.sourceFailedSection.isVisible = false
        binding.sourceSubtitle.isVisible = false
        lineButtons.clear()

        val canManualBrowse = detail != null && episode != null && onManualPick != null
        binding.sourceModeGroup.isVisible = canManualBrowse
        binding.sourceRescueManual.isVisible = false
        if (!canManualBrowse && currentMode == Mode.MANUAL) {
            currentMode = Mode.AUTO
        }
        renderModeButtons()

        binding.sourceStatus.isVisible = true
        binding.sourceStatus.setText(R.string.anime_source_loading_lines)
        loadJob = activity.lifecycleScope.launch {
            val query = if (detail != null && episode != null) queryFor(detail, episode) else null
            val sites = try {
                if (query == null) sources.sites() else query.sites.await()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                binding.sourceStatus.setText(R.string.anime_source_missing)
                return@launch
            }
            configuredSites = sites
            binding.sourceStatus.isVisible = false
            if (episode != null && sites.isNotEmpty()) {
                binding.sourceSubtitle.isVisible = true
                binding.sourceSubtitle.text = activity.getString(
                    R.string.anime_source_target_summary,
                    episode.episodeTitle,
                    sites.size,
                )
            }
            binding.sourceRescueManual.isVisible = canManualBrowse
            if (currentMode == Mode.MANUAL) {
                ensureManualControllerBound()
            }

            sites.forEach { site ->
                val row = ItemAnimePlaybackSourceBinding.inflate(inflater, binding.sourceRows, true)
                row.bindAnimeSourceSite(site.name, site.iconUrl)
                rowsBySite[site.id] = row
                if (query == null || episode == null) {
                    statesBySite[site.id] = SiteRowState.WaitingForEpisode
                    row.showAnimeSiteStatus(R.string.anime_source_waiting_for_episode)
                } else {
                    statesBySite[site.id] = SiteRowState.Pending
                    row.showAnimeSiteLoading()
                }
            }
            refreshRowBadges()
            if (query == null || episode == null) return@launch

            query.siteResults.collect { results ->
                if (results == null) return@collect
                var anyChanged = false
                for (site in sites) {
                    val outcome = results[site.id]
                    val nextState = when {
                        outcome == null -> SiteRowState.Pending
                        outcome.isSuccess -> {
                            val lines = outcome.getOrNull().orEmpty()
                            if (lines.isEmpty()) SiteRowState.Empty else SiteRowState.Available(lines)
                        }
                        else -> {
                            val error = outcome.exceptionOrNull()
                            val status = when (error) {
                                is AnimeHttpException -> error.status
                                is HttpStatusException -> error.statusCode
                                else -> null
                            }
                            SiteRowState.Failed(restricted = status in RESTRICTED_STATUSES)
                        }
                    }
                    if (statesBySite[site.id] == nextState) continue
                    statesBySite[site.id] = nextState
                    anyChanged = true
                    val row = rowsBySite.getValue(site.id)
                    lineButtons.keys.removeAll { it.siteId == site.id }
                    when (nextState) {
                        SiteRowState.WaitingForEpisode ->
                            row.showAnimeSiteStatus(R.string.anime_source_waiting_for_episode)
                        SiteRowState.Pending ->
                            row.showAnimeSiteLoading()
                        is SiteRowState.Available ->
                            showAvailableLines(row, site.name, episode, nextState.lines)
                        SiteRowState.Empty ->
                            row.showAnimeSiteStatus(R.string.anime_source_episode_missing)
                        is SiteRowState.Failed ->
                            row.showAnimeSiteFailed(nextState.restricted) {
                                query.retrySite(site.id)
                            }
                    }
                }
                if (anyChanged) {
                    refreshRowBadges()
                    repartitionRows()
                }
            }
        }
    }

    private fun refreshRowBadges() {
        val activeSiteId = activeLine?.siteId
        for (site in configuredSites) {
            val row = rowsBySite[site.id] ?: continue
            val state = statesBySite[site.id]
            val isCurrentSite = site.id == activeSiteId && state is SiteRowState.Available
            row.root.isSelected = isCurrentSite
            when {
                isCurrentSite -> {
                    row.siteBadge.isVisible = true
                    row.siteBadge.setText(R.string.anime_source_current_badge)
                    row.siteBadge.setTextColor(uiContext.getColor(R.color.accent_text))
                    row.siteBadge.setTypeface(null, Typeface.BOLD)
                    row.siteBadge.setBackgroundResource(R.drawable.bg_anime_source_current_badge)
                }
                state is SiteRowState.Available -> {
                    row.siteBadge.isVisible = true
                    row.siteBadge.text = activity.getString(R.string.anime_source_line_count, state.lines.size)
                    row.siteBadge.setTextColor(uiContext.getColor(R.color.text_secondary))
                    row.siteBadge.setTypeface(null, Typeface.NORMAL)
                    row.siteBadge.background = null
                }
                else -> {
                    row.siteBadge.isVisible = false
                    row.siteBadge.background = null
                }
            }
        }
    }

    private fun repartitionRows() {
        val activeSiteId = activeLine?.siteId
        val primarySites = ArrayList<AnimePlaybackSite>(configuredSites.size)
        val unavailableSites = ArrayList<AnimePlaybackSite>(configuredSites.size)
        for (site in configuredSites) {
            val state = statesBySite[site.id]
            if (state is SiteRowState.Empty || state is SiteRowState.Failed) {
                unavailableSites += site
            } else {
                primarySites += site
            }
        }
        // 当前正在使用的可用源置顶，其余保持订阅顺序（有可用线路的排在正在查询之前）。
        val orderedPrimary = primarySites.sortedWith(
            compareBy<AnimePlaybackSite> { site ->
                when {
                    site.id == activeSiteId && statesBySite[site.id] is SiteRowState.Available -> 0
                    statesBySite[site.id] is SiteRowState.Available -> 1
                    else -> 2
                }
            },
        )

        syncChildrenOrder(binding.sourceRows, orderedPrimary.map { rowsBySite.getValue(it.id).root })
        syncChildrenOrder(binding.sourceFailedRows, unavailableSites.map { rowsBySite.getValue(it.id).root })

        val failedCount = unavailableSites.size
        binding.sourceFailedSection.isVisible = failedCount > 0
        if (failedCount > 0) {
            binding.sourceFailedTitle.text = activity.getString(R.string.anime_source_unavailable_group, failedCount)
            val availableCount = primarySites.count { statesBySite[it.id] is SiteRowState.Available }
            val defaultExpanded = failedCount <= AUTO_EXPAND_FAILED_LIMIT || availableCount == 0
            applyFailedExpanded(userExpandedFailed ?: defaultExpanded)
        }
    }

    private fun syncChildrenOrder(container: ViewGroup, desired: List<android.view.View>) {
        desired.forEachIndexed { targetIndex, view ->
            val currentParent = view.parent as? ViewGroup
            if (currentParent !== container) {
                currentParent?.removeView(view)
                container.addView(view, targetIndex.coerceAtMost(container.childCount))
            } else {
                val currentIndex = container.indexOfChild(view)
                if (currentIndex != targetIndex) {
                    container.removeViewAt(currentIndex)
                    container.addView(view, targetIndex.coerceAtMost(container.childCount))
                }
            }
        }
    }

    private fun applyFailedExpanded(expanded: Boolean) {
        binding.sourceFailedRows.isVisible = expanded
        binding.sourceFailedChevron.rotation = if (expanded) 90f else 0f
    }

    private fun switchMode(mode: Mode) {
        if (currentMode == mode) {
            renderModeButtons()
            return
        }
        currentMode = mode
        renderModeButtons()
        binding.sourceScroll.scrollTo(0, 0)
        if (mode == Mode.MANUAL) {
            ensureManualControllerBound()
        }
    }

    private fun renderModeButtons() {
        val isAuto = currentMode == Mode.AUTO
        binding.sourceModeAuto.isChecked = isAuto
        binding.sourceModeManual.isChecked = !isAuto
        binding.autoMatchSection.isVisible = isAuto
        binding.manualBrowseContainer.isVisible = !isAuto
        syncSubPageBackCallback()
    }

    private fun syncSubPageBackCallback() {
        subPageBackCallback.isEnabled = currentMode == Mode.MANUAL && manualController?.canNavigateBack == true
    }

    private fun ensureManualControllerBound() {
        val detail = currentDetail ?: return
        val episode = currentEpisode ?: return
        val callback = onManualPick ?: return
        val controller = manualController ?: AnimeManualBrowseController(
            context = uiContext,
            parent = binding.manualBrowseContainer,
            scope = activity.lifecycleScope,
            sources = sources,
            showRememberToggle = true,
            onBackStateChanged = ::syncSubPageBackCallback,
            onPick = { pick ->
                closeSheet()
                callback(pick)
            },
        ).also { manualController = it }
        if (configuredSites.isNotEmpty()) {
            controller.bind(detail, episode, configuredSites, preferredSiteId = activeLine?.siteId)
        }
        syncSubPageBackCallback()
    }

    private fun showAvailableLines(
        row: ItemAnimePlaybackSourceBinding,
        siteName: String,
        episode: Episode,
        lines: List<AnimePlaybackLine>,
    ) {
        row.siteInlineStatus.removeAllViews()
        row.siteInlineStatus.isVisible = false
        row.sourceLines.removeAllViews()
        row.sourceLines.isVisible = true
        lines.forEach { line ->
            val button = inflater.inflate(R.layout.item_anime_playback_line, row.sourceLines, false) as MaterialButton
            val name = line.key.channel ?: activity.getString(R.string.anime_source_default_line)
            val checked = line.key == activeLine
            button.text = name
            button.contentDescription = activity.getString(R.string.anime_source_active_line, siteName, name)
            button.isChecked = checked
            button.setTypeface(null, if (checked) Typeface.BOLD else Typeface.NORMAL)
            button.setOnClickListener {
                closeSheet()
                onLine(episode, line)
            }
            lineButtons[line.key] = button
            row.sourceLines.addView(button)
        }
    }

    private fun dp(value: Int): Int = (value * uiContext.resources.displayMetrics.density).toInt()

    private companion object {
        const val AUTO_EXPAND_FAILED_LIMIT = 4
        val RESTRICTED_STATUSES = setOf(401, 403, 429, 451)
    }
}
