package com.aiyifan.app.core.ui

import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import com.aiyifan.app.R

internal fun TextView.setEpisodeStatusDrawable(current: Boolean, downloaded: Boolean) {
    val drawableId = when {
        current -> R.drawable.ic_episode_current
        downloaded -> R.drawable.ic_episode_downloaded
        else -> null
    }
    val icon = drawableId?.let { AppCompatResources.getDrawable(context, it)?.mutate() }
    if (icon != null) {
        val size = resources.getDimensionPixelSize(R.dimen.dp_12)
        icon.setBounds(0, 0, size, size)
        icon.setTint(context.getColor(if (current) R.color.accent_text else R.color.text_secondary))
    }
    setCompoundDrawablesRelative(icon, null, null, null)
}
