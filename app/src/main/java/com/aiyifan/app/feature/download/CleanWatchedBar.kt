package com.aiyifan.app.feature.download

import android.text.format.Formatter
import androidx.core.view.isVisible
import com.aiyifan.app.R
import com.aiyifan.app.databinding.ViewCleanWatchedBarBinding

/**
 * 离线片库与离线合集共用的编辑态「一键清理已看完剧集」快捷条渲染逻辑。
 */
internal fun ViewCleanWatchedBarBinding.renderCleanWatched(
    visible: Boolean,
    watchedCount: Int,
    watchedBytes: Long,
    activeDesc: CharSequence,
) {
    root.isVisible = visible
    if (!visible) return
    val context = root.context
    if (watchedCount > 0) {
        cleanWatchedTitle.text = context.getString(
            R.string.download_clean_watched_title,
            Formatter.formatShortFileSize(context, watchedBytes.coerceAtLeast(0L)),
        )
        cleanWatchedDesc.text = activeDesc
        cleanWatchedButton.setText(R.string.download_clean_watched_action)
        cleanWatchedButton.setBackgroundResource(R.drawable.bg_accent_pill)
        cleanWatchedButton.setTextColor(context.getColor(R.color.text_on_accent))
        cleanWatchedButton.isEnabled = true
    } else {
        cleanWatchedTitle.setText(R.string.download_clean_watched_done_title)
        cleanWatchedDesc.setText(R.string.download_clean_watched_done_desc)
        cleanWatchedButton.setText(R.string.download_clean_watched_done)
        cleanWatchedButton.setBackgroundResource(R.drawable.bg_chip)
        cleanWatchedButton.setTextColor(context.getColor(R.color.text_secondary))
        cleanWatchedButton.isEnabled = false
    }
    cleanWatchedButton.alpha = 1f
}
