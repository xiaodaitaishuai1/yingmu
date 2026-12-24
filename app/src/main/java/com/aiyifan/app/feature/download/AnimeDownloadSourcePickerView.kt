package com.aiyifan.app.feature.download

import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.aiyifan.app.R
import com.aiyifan.app.core.data.anime.AnimeHttpException
import com.aiyifan.app.core.data.anime.AnimeLineKey
import com.aiyifan.app.core.data.anime.AnimePlaybackSite
import com.aiyifan.app.core.data.anime.AnimePlaybackSources
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.ui.requestSheetExpandForContent
import com.aiyifan.app.databinding.ItemAnimePlaybackSourceBinding
import com.aiyifan.app.databinding.SheetDownloadSelectionBinding
import com.aiyifan.app.feature.anime.bindAnimeSourceSite
import com.aiyifan.app.feature.anime.showAnimeSiteFailed
import com.aiyifan.app.feature.anime.showAnimeSiteLoading
import com.aiyifan.app.feature.anime.showAnimeSiteStatus
import com.aiyifan.app.feature.video.AnimeManualBrowseController
import com.aiyifan.app.feature.video.ManualBrowsePick
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jsoup.HttpStatusException

internal class AnimeDownloadSourcePickerView(
    private val activity: AppCompatActivity,
    private val binding: SheetDownloadSelectionBinding,
    private val detail: VideoDetail,
    private val sources: AnimePlaybackSources,
    private val onStateChanged: () -> Unit,
    private val onSelectAutoLine: (AnimeLineKey) -> Unit,
    private val onSelectManualPick: (ManualBrowsePick) -> Unit,
) {
    private enum class PickerMode { AUTO, MANUAL }

    private val inflater = LayoutInflater.from(binding.root.context)
    private var pickerMode = PickerMode.AUTO
    private var pickerJob: Job? = null
    private var manualController: AnimeManualBrowseController? = null

    val canNavigateBack: Boolean
        get() = pickerMode == PickerMode.MANUAL && manualController?.canNavigateBack == true

    fun navigateBack(): Boolean {
        if (pickerMode == PickerMode.MANUAL && manualController?.navigateBack() == true) {
            onStateChanged()
            return true
        }
        return false
    }

    fun cancel() {
        pickerJob?.cancel()
        manualController?.cancel()
        manualController = null
    }

    fun build(
        initialSites: List<AnimePlaybackSite>,
        anchorEpisode: Episode,
        selectedLineKey: AnimeLineKey?,
        activePlayingLineKey: AnimeLineKey?,
        onSitesLoaded: (List<AnimePlaybackSite>) -> Unit,
    ) {
        cancel()
        val container = binding.animeSourcePickerContainer
        container.removeAllViews()
        val ctx = container.context

        val modeRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_anime_source_segmented_track)
            val pad = dp(3)
            setPadding(pad, pad, pad, pad)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(10) }
        }
        val autoBtn = (inflater.inflate(R.layout.item_anime_playback_line, modeRow, false) as MaterialButton).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            backgroundTintList = ctx.getColorStateList(R.color.anime_source_segment_fill)
            strokeColor = ctx.getColorStateList(R.color.anime_source_segment_stroke)
            setTextColor(ctx.getColorStateList(R.color.anime_source_segment_text))
            setText(R.string.anime_source_mode_auto)
        }
        val manualBtn = (inflater.inflate(R.layout.item_anime_playback_line, modeRow, false) as MaterialButton).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4)
            }
            backgroundTintList = ctx.getColorStateList(R.color.anime_source_segment_fill)
            strokeColor = ctx.getColorStateList(R.color.anime_source_segment_stroke)
            setTextColor(ctx.getColorStateList(R.color.anime_source_segment_text))
            setText(R.string.anime_source_mode_manual)
        }
        modeRow.addView(autoBtn)
        modeRow.addView(manualBtn)
        container.addView(modeRow)

        val autoContainer = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val availableRows = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val rescueBtn = (inflater.inflate(R.layout.item_anime_playback_line, autoContainer, false) as MaterialButton).apply {
            isCheckable = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(2)
                bottomMargin = dp(8)
            }
            setText(R.string.anime_source_rescue_manual)
            setTextColor(ctx.getColor(R.color.accent_text))
        }
        val failedSection = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            isVisible = false
        }
        val failedTitle = TextView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setTextColor(ctx.getColor(R.color.text_secondary))
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            fontFeatureSettings = "tnum"
        }
        val failedChevron = ImageView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(18), dp(18))
            setImageResource(R.drawable.ic_chevron_right)
            imageTintList = ctx.getColorStateList(R.color.text_secondary)
            importantForAccessibility = ImageView.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val failedRows = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        var userExpandedFailed: Boolean? = null
        fun applyFailedExpanded(expanded: Boolean) {
            failedRows.isVisible = expanded
            failedChevron.rotation = if (expanded) 90f else 0f
        }
        val failedHeader = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(4), 0, dp(4), 0)
            val ripple = TypedValue()
            if (ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)) {
                setBackgroundResource(ripple.resourceId)
            }
            isClickable = true
            isFocusable = true
            addView(failedTitle)
            addView(failedChevron)
            setOnClickListener {
                val nextExpanded = !failedRows.isVisible
                userExpandedFailed = nextExpanded
                applyFailedExpanded(nextExpanded)
                if (nextExpanded) {
                    failedSection.requestSheetExpandForContent(failedRows)
                }
            }
        }
        failedSection.addView(failedHeader)
        failedSection.addView(failedRows)
        var availableSiteCount = 0
        fun syncFailedGroup() {
            val failedCount = failedRows.childCount
            failedSection.isVisible = failedCount > 0
            if (failedCount > 0) {
                failedTitle.text = activity.getString(R.string.anime_source_unavailable_group, failedCount)
                val defaultExpanded = failedCount <= 4 || availableSiteCount == 0
                applyFailedExpanded(userExpandedFailed ?: defaultExpanded)
            }
        }
        autoContainer.addView(availableRows)
        autoContainer.addView(rescueBtn)
        autoContainer.addView(failedSection)
        container.addView(autoContainer)

        val manualHost = FrameLayout(ctx)
        container.addView(manualHost)
        var sites = initialSites

        fun updateModeUi() {
            val isAuto = pickerMode == PickerMode.AUTO
            autoBtn.isChecked = isAuto
            manualBtn.isChecked = !isAuto
            autoContainer.isVisible = isAuto
            manualHost.isVisible = !isAuto
            binding.animeSourcePickerScroll.scrollTo(0, 0)
            if (!isAuto && sites.isNotEmpty()) {
                val ctrl = manualController ?: AnimeManualBrowseController(
                    context = ctx,
                    parent = manualHost,
                    scope = activity.lifecycleScope,
                    sources = sources,
                    showRememberToggle = false,
                    onBackStateChanged = onStateChanged,
                    onPick = onSelectManualPick,
                ).also { manualController = it }
                ctrl.bind(detail, anchorEpisode, sites, preferredSiteId = selectedLineKey?.siteId)
            }
            onStateChanged()
        }
        autoBtn.setOnClickListener { pickerMode = PickerMode.AUTO; updateModeUi() }
        manualBtn.setOnClickListener { pickerMode = PickerMode.MANUAL; updateModeUi() }
        rescueBtn.setOnClickListener { pickerMode = PickerMode.MANUAL; updateModeUi() }
        updateModeUi()

        // 单站重试与首轮查询共享选源页生命周期。
        val parent = activity.lifecycleScope.coroutineContext
        val pageJob = Job(parent[Job])
        pickerJob = pageJob
        val pageScope = CoroutineScope(parent + pageJob)
        pageScope.launch {
            if (sites.isEmpty()) {
                sites = try {
                    sources.sites()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    emptyList()
                }
                onSitesLoaded(sites)
                if (pickerMode == PickerMode.MANUAL && sites.isNotEmpty()) updateModeUi()
            }
            if (sites.isEmpty()) {
                availableRows.addView(TextView(ctx).apply {
                    setText(R.string.anime_source_missing)
                    setTextColor(ctx.getColor(R.color.destructive_text))
                    setPadding(0, dp(12), 0, dp(12))
                })
                return@launch
            }
            sites.forEach { site ->
                val row = ItemAnimePlaybackSourceBinding.inflate(inflater, availableRows, true)
                row.bindAnimeSourceSite(site.name, site.iconUrl)
                var wasCountedAvailable = false
                fun querySite() {
                    if (wasCountedAvailable) {
                        wasCountedAvailable = false
                        availableSiteCount = (availableSiteCount - 1).coerceAtLeast(0)
                    }
                    row.root.isSelected = false
                    moveRow(row.root, availableRows)
                    syncFailedGroup()
                    row.showAnimeSiteLoading()
                    pageScope.launch {
                        val outcome = try {
                            Result.success(sources.lines(detail, anchorEpisode, site.id))
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            Result.failure(error)
                        }
                        if (outcome.isSuccess) {
                            val lines = outcome.getOrNull().orEmpty()
                            if (lines.isEmpty()) {
                                moveRow(row.root, failedRows)
                                row.showAnimeSiteStatus(R.string.anime_source_episode_missing)
                                syncFailedGroup()
                            } else {
                                wasCountedAvailable = true
                                availableSiteCount += 1
                                row.root.isSelected = site.id == selectedLineKey?.siteId
                                row.siteInlineStatus.removeAllViews()
                                row.siteInlineStatus.isVisible = false
                                row.sourceLines.removeAllViews()
                                row.sourceLines.isVisible = true
                                lines.forEach { line ->
                                    val btn = inflater.inflate(R.layout.item_anime_playback_line, row.sourceLines, false) as MaterialButton
                                    val ch = line.key.channel ?: activity.getString(R.string.anime_source_default_line)
                                    btn.text = if (line.key == activePlayingLineKey) {
                                        activity.getString(R.string.anime_download_current_playing_tag, ch)
                                    } else ch
                                    btn.isChecked = line.key == selectedLineKey
                                    btn.setOnClickListener { onSelectAutoLine(line.key) }
                                    row.sourceLines.addView(btn)
                                }
                                syncFailedGroup()
                            }
                        } else {
                            moveRow(row.root, failedRows)
                            val err = outcome.exceptionOrNull()
                            val status = when (err) {
                                is AnimeHttpException -> err.status
                                is HttpStatusException -> err.statusCode
                                else -> null
                            }
                            row.showAnimeSiteFailed(status in setOf(401, 403, 429, 451)) {
                                sources.invalidateSiteCache(detail.mediaKey, site.id)
                                querySite()
                            }
                            syncFailedGroup()
                        }
                    }
                }
                querySite()
            }
        }
    }

    private fun moveRow(view: View, target: ViewGroup) {
        val current = view.parent as? ViewGroup
        if (current !== target) {
            current?.removeView(view)
            target.addView(view)
        }
    }

    private fun dp(value: Int): Int = (value * binding.root.resources.displayMetrics.density).toInt()
}
