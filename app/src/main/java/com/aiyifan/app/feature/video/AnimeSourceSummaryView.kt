package com.aiyifan.app.feature.video

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.MotionEvent
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import com.aiyifan.app.R
import com.aiyifan.app.core.data.anime.AnimePlaybackSite
import com.aiyifan.app.databinding.ViewAnimeSourceSummaryBinding
import com.aiyifan.app.feature.anime.loadAnimeSiteIcon

internal sealed interface AnimeSourceSummaryState {
    data class Idle(val title: String) : AnimeSourceSummaryState

    data class Querying(
        val headline: String,
        val completedSites: List<AnimePlaybackSite>,
        val totalSites: Int,
        val isIndeterminate: Boolean,
    ) : AnimeSourceSummaryState

    data class Selected(
        val siteId: String,
        val siteName: String,
        val iconUrl: String?,
        val channelName: String,
        val subtitle: String? = null,
        val isResolving: Boolean = false,
    ) : AnimeSourceSummaryState

    data class ManualRequired(
        val title: String,
        val subtitle: String,
    ) : AnimeSourceSummaryState
}

class AnimeSourceSummaryView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {

    private val binding = ViewAnimeSourceSummaryBinding.inflate(LayoutInflater.from(context), this)
    private var renderedSelectedIconKey: String? = null
    private var renderedCheckedSiteIds: List<String> = emptyList()

    init {
        orientation = VERTICAL
        val horizontal = dp(12)
        val vertical = dp(10)
        setPadding(horizontal, vertical, horizontal, vertical)
        minimumHeight = dp(52)
        isClickable = true
        isFocusable = true
        setBackgroundResource(R.drawable.bg_anime_source_summary)
        val swapIcon = ContextCompat.getDrawable(context, R.drawable.ic_swap_horiz)?.mutate()?.apply {
            val size = dp(16)
            setBounds(0, 0, size, size)
            setTint(context.getColor(R.color.accent_text))
        }
        binding.summaryActionLabel.setCompoundDrawablesRelative(null, null, swapIcon, null)
        // 兼容直接对 R.id.anime_playback_source 调用 performClick() 的用例，同时触摸整卡由外层统一拦截响应。
        binding.animePlaybackSource.setOnClickListener { this@AnimeSourceSummaryView.performClick() }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent?): Boolean = true

    internal fun render(state: AnimeSourceSummaryState) {
        val isAlert = state is AnimeSourceSummaryState.ManualRequired
        setBackgroundResource(
            if (isAlert) R.drawable.bg_anime_source_summary_alert else R.drawable.bg_anime_source_summary,
        )
        when (state) {
            is AnimeSourceSummaryState.Idle -> renderIdle(state)
            is AnimeSourceSummaryState.Querying -> renderQuerying(state)
            is AnimeSourceSummaryState.Selected -> renderSelected(state)
            is AnimeSourceSummaryState.ManualRequired -> renderManualRequired(state)
        }
    }

    private fun renderIdle(state: AnimeSourceSummaryState.Idle) {
        binding.summarySpinner.isVisible = false
        binding.summaryAlertIcon.isVisible = false
        binding.summarySiteIcon.isVisible = true
        bindSelectedIcon("__idle__", null)
        binding.animePlaybackSource.text = state.title
        binding.animePlaybackSource.setTextColor(context.getColor(R.color.text_primary))
        binding.summarySubtitle.isVisible = false
        binding.summaryActionLabel.setText(R.string.anime_summary_action_select)
        binding.summaryProgressSection.isVisible = false
    }

    private fun renderQuerying(state: AnimeSourceSummaryState.Querying) {
        binding.summarySpinner.isVisible = true
        binding.summarySiteIcon.isVisible = false
        binding.summaryAlertIcon.isVisible = false
        binding.animePlaybackSource.text = state.headline
        binding.animePlaybackSource.setTextColor(context.getColor(R.color.text_primary))
        binding.summarySubtitle.isVisible = false
        binding.summaryActionLabel.setText(R.string.anime_summary_action_view)

        binding.summaryProgressSection.isVisible = true
        val progress = binding.summaryQueryProgress
        if (state.isIndeterminate || state.totalSites <= 0) {
            if (!progress.isIndeterminate) progress.isIndeterminate = true
        } else {
            if (progress.isIndeterminate) progress.isIndeterminate = false
            progress.max = state.totalSites
            progress.setProgressCompat(state.completedSites.size.coerceAtMost(state.totalSites), false)
        }

        if (state.totalSites <= 0) {
            binding.summaryCheckedLabel.setText(R.string.anime_summary_checked_waiting)
            clearCheckedIcons()
            binding.summaryCheckedOverflow.isVisible = false
        } else {
            binding.summaryCheckedLabel.text = context.getString(
                R.string.anime_summary_checked_progress,
                state.completedSites.size,
                state.totalSites,
            )
            renderCheckedSiteIcons(state.completedSites)
        }
    }

    private fun renderSelected(state: AnimeSourceSummaryState.Selected) {
        binding.summarySpinner.isVisible = state.isResolving
        binding.summarySiteIcon.isVisible = !state.isResolving
        binding.summaryAlertIcon.isVisible = false
        if (!state.isResolving) {
            bindSelectedIcon(state.siteId, state.iconUrl)
        }
        binding.animePlaybackSource.text = context.getString(
            R.string.anime_source_active_line,
            state.siteName,
            state.channelName,
        )
        binding.animePlaybackSource.setTextColor(context.getColor(R.color.text_primary))
        binding.summarySubtitle.isVisible = !state.subtitle.isNullOrBlank()
        binding.summarySubtitle.text = state.subtitle
        binding.summaryActionLabel.setText(R.string.anime_summary_action_change)
        binding.summaryProgressSection.isVisible = false
    }

    private fun renderManualRequired(state: AnimeSourceSummaryState.ManualRequired) {
        binding.summarySpinner.isVisible = false
        binding.summarySiteIcon.isVisible = false
        binding.summaryAlertIcon.isVisible = true
        binding.animePlaybackSource.text = state.title
        binding.animePlaybackSource.setTextColor(context.getColor(R.color.destructive_text))
        binding.summarySubtitle.isVisible = state.subtitle.isNotBlank()
        binding.summarySubtitle.text = state.subtitle
        binding.summaryActionLabel.setText(R.string.anime_summary_action_select)
        binding.summaryProgressSection.isVisible = false
    }

    private fun bindSelectedIcon(siteId: String, iconUrl: String?) {
        val key = "$siteId|${iconUrl.orEmpty()}"
        if (renderedSelectedIconKey == key) return
        renderedSelectedIconKey = key
        binding.summarySiteIcon.loadAnimeSiteIcon(iconUrl, cornerRadiusDp = 6f)
    }

    private fun renderCheckedSiteIcons(completedSites: List<AnimePlaybackSite>) {
        val visibleSites = completedSites.take(MAX_VISIBLE_ICONS)
        val ids = visibleSites.map { it.id }
        binding.summaryCheckedIcons.isVisible = visibleSites.isNotEmpty()
        if (ids != renderedCheckedSiteIds) {
            renderedCheckedSiteIds = ids
            binding.summaryCheckedIcons.removeAllViews()
            val size = dp(18)
            val gap = dp(4)
            visibleSites.forEachIndexed { index, site ->
                val icon = ImageView(context).apply {
                    layoutParams = LayoutParams(size, size).apply {
                        if (index > 0) marginStart = gap
                    }
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    contentDescription = site.name
                }
                binding.summaryCheckedIcons.addView(icon)
                icon.loadAnimeSiteIcon(site.iconUrl, cornerRadiusDp = 5f)
            }
        }
        val overflow = completedSites.size - visibleSites.size
        binding.summaryCheckedOverflow.isVisible = overflow > 0
        if (overflow > 0) {
            binding.summaryCheckedOverflow.text = context.getString(R.string.anime_summary_overflow, overflow)
        }
    }

    private fun clearCheckedIcons() {
        binding.summaryCheckedIcons.isVisible = false
        if (renderedCheckedSiteIds.isNotEmpty()) {
            renderedCheckedSiteIds = emptyList()
            binding.summaryCheckedIcons.removeAllViews()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val MAX_VISIBLE_ICONS = 6
    }
}
