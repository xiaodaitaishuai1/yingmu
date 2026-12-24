package com.aiyifan.app.feature.video

import android.content.Context
import android.view.Gravity
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import androidx.core.view.isVisible
import com.aiyifan.app.R
import com.aiyifan.app.core.data.anime.AnimeBrowseChannel
import com.aiyifan.app.core.data.anime.AnimeBrowseDetail
import com.aiyifan.app.core.data.anime.AnimeBrowseEpisode
import com.aiyifan.app.core.data.anime.AnimeBrowseHit
import com.aiyifan.app.core.data.anime.AnimeBrowseMemory
import com.aiyifan.app.core.data.anime.AnimeBrowseMemoryStore
import com.aiyifan.app.core.data.anime.AnimeLineKey
import com.aiyifan.app.core.data.anime.AnimePlaybackLine
import com.aiyifan.app.core.data.anime.AnimePlaybackSite
import com.aiyifan.app.core.data.anime.AnimePlaybackSources
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.ui.requestSheetExpandForContent
import com.aiyifan.app.databinding.ViewAnimeManualBrowseBinding
import com.aiyifan.app.feature.anime.loadAnimeSiteIcon
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

internal data class ManualBrowsePick(
    val site: AnimePlaybackSite,
    val hit: AnimeBrowseHit,
    val channel: AnimeBrowseChannel,
    val channelIndex: Int,
    val pickedEpisode: AnimeBrowseEpisode,
    val pickedEpisodeIndex: Int,
    val targetEpisode: Episode,
    val targetOrderIndex: Int,
    val rememberSelection: Boolean,
) {
    fun toPlaybackLine(): AnimePlaybackLine = AnimePlaybackLine(
        key = AnimeLineKey(site.id, channel.name),
        entryId = pickedEpisode.id,
        exactMatch = false,
        matchedTitle = hit.title,
    )

    fun toBrowseMemory(): AnimeBrowseMemory = AnimeBrowseMemory(
        siteId = site.id,
        entryId = hit.entryId,
        entryTitle = hit.title,
        channel = channel.name,
        channelIndex = channelIndex,
        episodeIndex = pickedEpisodeIndex,
        anchorEpisodeKey = targetEpisode.episodeKey,
        anchorOrderIndex = targetOrderIndex,
    )

    fun planBatchLines(detail: VideoDetail): Map<String, AnimePlaybackLine> =
        AnimeBrowseMemoryStore.planBatchLines(
            detail = detail,
            siteId = site.id,
            entryTitle = hit.title,
            channel = channel,
            anchorEpisodeKey = targetEpisode.episodeKey,
            anchorOrderIndex = targetOrderIndex,
            anchorChannelEpisodeIndex = pickedEpisodeIndex,
        )
}

internal class AnimeManualBrowseController(
    private val context: Context,
    parent: ViewGroup,
    private val scope: CoroutineScope,
    private val sources: AnimePlaybackSources,
    private val showRememberToggle: Boolean,
    private val onBackStateChanged: () -> Unit = {},
    private val onPick: (ManualBrowsePick) -> Unit,
) {
    private val inflater = LayoutInflater.from(context)
    val binding = ViewAnimeManualBrowseBinding.inflate(inflater, parent, true)

    private var sites: List<AnimePlaybackSite> = emptyList()
    private var selectedSite: AnimePlaybackSite? = null
    private var currentDetail: VideoDetail? = null
    private var targetEpisode: Episode? = null
    private var searchJob: Job? = null
    private var subjectJob: Job? = null
    private var sitePopup: PopupMenu? = null
    private var openedSubject: AnimeBrowseDetail? = null
    private var selectedChannelIndex = 0

    val canNavigateBack: Boolean
        get() = binding.manualSubjectSection.isVisible

    init {
        binding.manualRememberSwitch.isVisible = showRememberToggle
        if (showRememberToggle) {
            binding.manualRememberSwitch.isChecked = sources.rememberBrowseSelectionEnabled()
            binding.manualRememberSwitch.setOnCheckedChangeListener { _, checked ->
                sources.setRememberBrowseSelectionEnabled(checked)
            }
        }
        binding.manualSiteButton.setOnClickListener { showSitePopup() }
        binding.manualSearchButton.setOnClickListener { submitSearch(forceRefresh = true) }
        binding.manualKeywordInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                submitSearch(forceRefresh = true)
                true
            } else {
                false
            }
        }
        binding.manualBackToHits.setOnClickListener { navigateBack() }
    }

    fun navigateBack(): Boolean {
        if (!binding.manualSubjectSection.isVisible) return false
        subjectJob?.cancel()
        openedSubject = null
        binding.manualSubjectSection.isVisible = false
        binding.manualHitsSection.isVisible = true
        onBackStateChanged()
        return true
    }

    fun cancel() {
        searchJob?.cancel()
        subjectJob?.cancel()
        sitePopup?.dismiss()
        sitePopup = null
    }

    fun bind(
        detail: VideoDetail,
        episode: Episode,
        configuredSites: List<AnimePlaybackSite>,
        preferredSiteId: String? = null,
    ) {
        val mediaChanged = currentDetail?.mediaKey != detail.mediaKey
        currentDetail = detail
        targetEpisode = episode
        sites = configuredSites
        binding.manualTargetEpisode.text = context.getString(
            R.string.anime_manual_target_episode,
            episode.episodeTitle,
        )
        if (mediaChanged || binding.manualKeywordInput.text.isNullOrBlank()) {
            binding.manualKeywordInput.setText(detail.title)
        }
        val memorySiteId = sources.browseMemory(detail.mediaKey)?.siteId
        val rememberedSiteId = sources.rememberedLine(detail.mediaKey)?.siteId
        val nextSite = configuredSites.firstOrNull { it.id == selectedSite?.id }
            ?: configuredSites.firstOrNull { it.id == memorySiteId }
            ?: configuredSites.firstOrNull { it.id == preferredSiteId }
            ?: configuredSites.firstOrNull { it.id == rememberedSiteId }
            ?: configuredSites.firstOrNull()
        selectedSite = nextSite
        renderSelectedSite()
        if (openedSubject == null) {
            submitSearch(forceRefresh = false)
        } else {
            renderChannelsAndEpisodes()
        }
    }

    private fun renderSelectedSite() {
        val site = selectedSite
        binding.manualSiteButton.text = site?.name ?: context.getString(R.string.anime_manual_site_picker_label)
        binding.manualSiteButton.isEnabled = sites.size > 1
        binding.manualSiteIcon.loadAnimeSiteIcon(site?.iconUrl, cornerRadiusDp = 5f)
    }

    private fun showSitePopup() {
        if (sites.isEmpty()) return
        sitePopup?.dismiss()
        val popup = PopupMenu(context, binding.manualSiteButton)
        sitePopup = popup
        sites.forEachIndexed { index, site ->
            popup.menu.add(0, index, index, site.name)
        }
        popup.setOnDismissListener { if (sitePopup === popup) sitePopup = null }
        popup.setOnMenuItemClickListener { item ->
            val picked = sites.getOrNull(item.itemId) ?: return@setOnMenuItemClickListener false
            if (picked.id != selectedSite?.id) {
                selectedSite = picked
                openedSubject = null
                binding.manualSubjectSection.isVisible = false
                binding.manualHitsSection.isVisible = true
                onBackStateChanged()
                renderSelectedSite()
                submitSearch(forceRefresh = false)
            }
            true
        }
        popup.show()
    }

    private fun submitSearch(forceRefresh: Boolean) {
        val site = selectedSite ?: return
        val keyword = binding.manualKeywordInput.text?.toString()?.trim().orEmpty()
        searchJob?.cancel()
        hideKeyboard()
        subjectJob?.cancel()
        openedSubject = null
        binding.manualSubjectSection.isVisible = false
        binding.manualHitsSection.isVisible = true
        onBackStateChanged()

        binding.manualHitsList.removeAllViews()
        if (keyword.isEmpty()) {
            binding.manualHitsStatusRow.isVisible = false
            return
        }
        showHitsStatus(loading = true, messageRes = R.string.anime_manual_searching)
        searchJob = scope.launch {
            val hits = try {
                sources.searchSite(site.id, keyword, forceRefresh = forceRefresh)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                ensureActive()
                showHitsStatus(loading = false, messageRes = R.string.anime_manual_search_failed)
                return@launch
            }
            ensureActive()
            if (site.id != selectedSite?.id) return@launch
            renderHits(hits, expandSheet = forceRefresh)
        }
    }

    private fun renderHits(hits: List<AnimeBrowseHit>, expandSheet: Boolean) {
        binding.manualHitsList.removeAllViews()
        if (hits.isEmpty()) {
            showHitsStatus(loading = false, messageRes = R.string.anime_manual_empty_hits)
            return
        }
        binding.manualHitsStatusRow.isVisible = false
        val vPad = dp(10)
        val hPad = dp(12)
        val gap = dp(6)
        hits.forEachIndexed { index, hit ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(52)
                setPadding(hPad, vPad, hPad, vPad)
                setBackgroundResource(R.drawable.bg_anime_source_summary)
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (index > 0) topMargin = gap
                }
                setOnClickListener { openHit(hit) }
            }
            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            textCol.addView(TextView(context).apply {
                text = hit.title
                setTextColor(context.getColor(R.color.text_primary))
                textSize = 14f
                paint.isFakeBoldText = true
            })
            if (!hit.year.isNullOrBlank()) {
                textCol.addView(TextView(context).apply {
                    text = hit.year
                    setTextColor(context.getColor(R.color.text_secondary))
                    textSize = 12f
                })
            }
            val chevron = ImageView(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginStart = dp(8) }
                setImageResource(R.drawable.ic_chevron_right)
                imageTintList = context.getColorStateList(R.color.text_secondary)
                importantForAccessibility = ImageView.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            row.addView(textCol)
            row.addView(chevron)
            binding.manualHitsList.addView(row)
        }
        if (expandSheet) {
            binding.manualHitsSection.requestSheetExpandForContent(binding.manualHitsList)
        }
    }

    private fun openHit(hit: AnimeBrowseHit) {
        val site = selectedSite?.takeIf { it.id == hit.siteId } ?: return
        subjectJob?.cancel()
        openedSubject = null
        binding.manualHitsSection.isVisible = false
        binding.manualSubjectSection.isVisible = true
        onBackStateChanged()
        binding.manualSubjectTitle.text = hit.title
        binding.manualChannelGroup.removeAllViews()
        binding.manualEpisodeFlow.removeAllViews()
        showSubjectStatus(loading = true, messageRes = R.string.anime_manual_loading_episodes)
        subjectJob = scope.launch {
            val loaded = try {
                sources.browseSiteTitle(site.id, hit.entryId, hint = hit)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
            if (loaded == null) {
                showSubjectStatus(loading = false, messageRes = R.string.anime_manual_load_channels_failed)
                return@launch
            }
            openedSubject = loaded
            val memory = currentDetail?.let { sources.browseMemory(it.mediaKey) }
                ?.takeIf { it.siteId == site.id && it.entryId == hit.entryId }
            selectedChannelIndex = memory?.let { mem ->
                loaded.channels.indexOfFirst { it.name == mem.channel }.takeIf { it >= 0 }
                    ?: mem.channelIndex.takeIf { it in loaded.channels.indices }
            } ?: 0
            renderChannelsAndEpisodes()
        }
    }

    private fun renderChannelsAndEpisodes() {
        val subject = openedSubject ?: return
        val detail = currentDetail ?: return
        val target = targetEpisode ?: return
        val site = selectedSite ?: return
        binding.manualChannelGroup.removeAllViews()
        binding.manualEpisodeFlow.removeAllViews()
        if (subject.channels.isEmpty()) {
            binding.manualChannelScroll.isVisible = false
            showSubjectStatus(loading = false, messageRes = R.string.anime_manual_empty_channels)
            return
        }
        binding.manualSubjectStatusRow.isVisible = false
        binding.manualChannelScroll.isVisible = true
        val safeChannelIndex = selectedChannelIndex.coerceIn(0, subject.channels.lastIndex)
        selectedChannelIndex = safeChannelIndex

        var selectedChip: MaterialButton? = null
        subject.channels.forEachIndexed { index, ch ->
            val chip = inflater.inflate(R.layout.item_anime_playback_line, binding.manualChannelGroup, false) as MaterialButton
            chip.text = ch.name ?: context.getString(R.string.anime_source_default_line)
            val isSelected = index == safeChannelIndex
            chip.isChecked = isSelected
            if (isSelected) selectedChip = chip
            if (index > 0) {
                (chip.layoutParams as? ViewGroup.MarginLayoutParams)?.marginStart = dp(6)
            }
            chip.setOnClickListener {
                if (selectedChannelIndex != index) {
                    selectedChannelIndex = index
                    renderChannelsAndEpisodes()
                }
            }
            binding.manualChannelGroup.addView(chip)
        }
        selectedChip?.let { chip ->
            binding.manualChannelScroll.post {
                if (chip.isAttachedToWindow) binding.manualChannelScroll.smoothCenterChild(chip)
            }
        }

        val activeChannel = subject.channels[safeChannelIndex]
        val preselected = AnimeBrowseMemoryStore.preselectEpisodeIndex(activeChannel, detail, target)
        val targetOrderIndex = detail.episodes.indexOfFirst { it.episodeKey == target.episodeKey }.coerceAtLeast(0)
        activeChannel.episodes.forEachIndexed { epIndex, ep ->
            val button = inflater.inflate(R.layout.item_anime_playback_line, binding.manualEpisodeFlow, false) as MaterialButton
            button.text = ep.title.ifBlank { ep.number ?: (epIndex + 1).toString() }
            button.isChecked = epIndex == preselected
            button.setOnClickListener {
                onPick(
                    ManualBrowsePick(
                        site = site,
                        hit = subject.hit,
                        channel = activeChannel,
                        channelIndex = safeChannelIndex,
                        pickedEpisode = ep,
                        pickedEpisodeIndex = epIndex,
                        targetEpisode = target,
                        targetOrderIndex = targetOrderIndex,
                        rememberSelection = showRememberToggle && binding.manualRememberSwitch.isChecked,
                    ),
                )
            }
            binding.manualEpisodeFlow.addView(button)
        }
        binding.manualSubjectSection.requestSheetExpandForContent(binding.manualEpisodeFlow)
    }

    private fun showHitsStatus(loading: Boolean, messageRes: Int) {
        binding.manualHitsStatusRow.isVisible = true
        binding.manualHitsSpinner.isVisible = loading
        binding.manualHitsStatusText.setText(messageRes)
    }

    private fun showSubjectStatus(loading: Boolean, messageRes: Int) {
        binding.manualSubjectStatusRow.isVisible = true
        binding.manualSubjectSpinner.isVisible = loading
        binding.manualSubjectStatusText.setText(messageRes)
    }

    private fun hideKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        imm.hideSoftInputFromWindow(binding.manualKeywordInput.windowToken, 0)
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()
}
