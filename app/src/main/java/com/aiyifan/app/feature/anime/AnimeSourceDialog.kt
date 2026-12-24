package com.aiyifan.app.feature.anime

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.data.anime.AnimeSourceConfig
import com.aiyifan.app.core.data.anime.BANGUMI_SOURCE_ID
import com.aiyifan.app.core.ui.AppBottomSheetDialog
import com.aiyifan.app.core.ui.appAlertDialog
import com.aiyifan.app.core.ui.clipToRoundedOutline
import com.aiyifan.app.databinding.ItemAnimePlaybackSourceBinding
import com.aiyifan.app.databinding.SheetAnimePlaybackSourcesBinding
import com.bumptech.glide.Glide
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.CircularProgressIndicator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

internal fun AppCompatActivity.showAnimeSources(
    currentId: StateFlow<String>,
    onUpdated: () -> Unit,
    onSelect: (String, String) -> Unit,
) {
    lifecycleScope.launch {
        val sources = AppGraph.animeSources.available()
        if (isFinishing || isDestroyed) return@launch

        val sheet = AppBottomSheetDialog(this@showAnimeSources)
        val inflater = LayoutInflater.from(sheet.context)
        val binding = SheetAnimePlaybackSourcesBinding.inflate(inflater)
        ViewCompat.setAccessibilityHeading(binding.sourceTitle, true)
        binding.automaticSource.isVisible = false
        binding.sourceStatus.isVisible = false
        binding.sourceCloseButton.setOnClickListener { sheet.dismiss() }

        val rows = mutableMapOf<String, ItemAnimePlaybackSourceBinding>()
        val buttons = mutableMapOf<String, MaterialButton>()
        fun addSource(id: String, name: String, iconUrl: String? = null) {
            val row = ItemAnimePlaybackSourceBinding.inflate(inflater, binding.sourceRows, true)
            row.bindAnimeSourceSite(name, iconUrl)
            val button = inflater.inflate(R.layout.item_anime_playback_line, row.sourceLines, false) as MaterialButton
            button.contentDescription = getString(R.string.anime_search_source_select_description, name)
            button.setOnClickListener { sheet.dismissAfter { onSelect(id, name) } }
            row.sourceLines.addView(button)
            rows[id] = row
            buttons[id] = button
        }

        fun highlight(selectedId: String) {
            buttons.forEach { (id, button) ->
                val selected = id == selectedId
                rows[id]?.root?.isSelected = selected
                button.isChecked = selected
                button.setText(if (selected) R.string.anime_search_source_selected else R.string.anime_search_source_select)
            }
        }

        fun renderSources(installed: List<AnimeSourceConfig>) {
            binding.sourceRows.removeAllViews()
            rows.clear()
            buttons.clear()
            addSource(BANGUMI_SOURCE_ID, getString(R.string.anime_source_bangumi))
            installed.forEach { addSource(it.id, it.name, it.iconUrl) }
            highlight(currentId.value)
        }
        renderSources(sources)
        binding.updateSources.setOnClickListener {
            confirmAnimeSourceUpdate {
                onUpdated()
                lifecycleScope.launch {
                    val installed = AppGraph.animeSources.available()
                    if (sheet.isShowing) renderSources(installed)
                }
            }
        }
        sheet.setAppSheetContent(binding.root)
        val highlightJob = launch {
            currentId.collectLatest { selectedId ->
                if (selectedId in buttons) {
                    highlight(selectedId)
                } else {
                    renderSources(AppGraph.animeSources.available())
                }
            }
        }
        sheet.setOnDismissListener { highlightJob.cancel() }
        sheet.show()
    }
}

internal fun ImageView.loadAnimeSiteIcon(iconUrl: String?, cornerRadiusDp: Float = 6f) {
    clipToRoundedOutline(cornerRadiusDp * resources.displayMetrics.density)
    if (!iconUrl.isNullOrBlank()) {
        Glide.with(this).load(iconUrl)
            .placeholder(R.drawable.ic_anime_playback_site)
            .error(R.drawable.ic_anime_playback_site)
            .into(this)
    } else {
        Glide.with(this).clear(this)
        setImageResource(R.drawable.ic_anime_playback_site)
    }
}

internal fun ItemAnimePlaybackSourceBinding.bindAnimeSourceSite(name: String, iconUrl: String?) {
    siteName.text = name
    siteIcon.loadAnimeSiteIcon(iconUrl)
}

internal fun ItemAnimePlaybackSourceBinding.showAnimeSiteLoading() {
    sourceLines.removeAllViews()
    sourceLines.isVisible = false
    siteInlineStatus.removeAllViews()
    siteInlineStatus.isVisible = true
    val ctx = root.context
    val dp = { v: Int -> (v * ctx.resources.displayMetrics.density).toInt() }
    val spinner = CircularProgressIndicator(ctx).apply {
        isIndeterminate = true
        indicatorSize = dp(14)
        trackThickness = dp(2)
        setIndicatorColor(ctx.getColor(R.color.accent))
        importantForAccessibility = CircularProgressIndicator.IMPORTANT_FOR_ACCESSIBILITY_NO
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { marginEnd = dp(6) }
    }
    val label = TextView(ctx).apply {
        setText(R.string.anime_source_loading_lines)
        setTextColor(ctx.getColor(R.color.text_secondary))
        textSize = 12f
    }
    siteInlineStatus.addView(spinner)
    siteInlineStatus.addView(label)
}

internal fun ItemAnimePlaybackSourceBinding.showAnimeSiteStatus(@StringRes messageRes: Int, alert: Boolean = false) {
    sourceLines.removeAllViews()
    sourceLines.isVisible = false
    siteInlineStatus.removeAllViews()
    siteInlineStatus.isVisible = true
    val ctx = root.context
    siteInlineStatus.addView(TextView(ctx).apply {
        setText(messageRes)
        setTextColor(ctx.getColor(if (alert) R.color.destructive_text else R.color.text_secondary))
        textSize = 12f
    })
}

internal fun ItemAnimePlaybackSourceBinding.showAnimeSiteFailed(restricted: Boolean, onRetry: () -> Unit) {
    sourceLines.removeAllViews()
    sourceLines.isVisible = false
    siteInlineStatus.removeAllViews()
    siteInlineStatus.isVisible = true
    val ctx = root.context
    val dp = { v: Int -> (v * ctx.resources.displayMetrics.density).toInt() }
    val label = TextView(ctx).apply {
        setText(if (restricted) R.string.anime_source_access_restricted else R.string.anime_source_site_request_failed)
        setTextColor(ctx.getColor(if (restricted) R.color.destructive_text else R.color.text_secondary))
        textSize = 12f
    }
    val retryBtn = MaterialButton(ctx, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
        setText(R.string.anime_source_retry_single)
        isAllCaps = false
        setTextColor(ctx.getColor(R.color.accent_text))
        textSize = 12f
        insetTop = 0
        insetBottom = 0
        minWidth = dp(48)
        minHeight = dp(36)
        setPadding(dp(8), 0, dp(4), 0)
        setOnClickListener { onRetry() }
    }
    siteInlineStatus.addView(label)
    siteInlineStatus.addView(retryBtn)
}

internal fun AppCompatActivity.confirmAnimeSourceUpdate(onUpdated: () -> Unit) {
    appAlertDialog()
        .setTitle(R.string.anime_source_update)
        .setMessage(R.string.anime_source_update_message)
        .setNegativeButton(R.string.confirmation_cancel, null)
        .setPositiveButton(R.string.anime_source_update_confirm) { _, _ ->
            lifecycleScope.launch {
                val progress = appAlertDialog()
                    .setMessage(R.string.anime_source_updating)
                    .show()
                val job = coroutineContext[Job]
                progress.setOnCancelListener { job?.cancel() }
                try {
                    AppGraph.animeSources.update()
                    Toast.makeText(this@confirmAnimeSourceUpdate, R.string.anime_source_update_success, Toast.LENGTH_SHORT).show()
                    progress.dismiss()
                    onUpdated()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    Toast.makeText(this@confirmAnimeSourceUpdate, R.string.anime_source_update_failed, Toast.LENGTH_LONG).show()
                } finally {
                    progress.dismiss()
                }
            }
        }
        .show()
}
