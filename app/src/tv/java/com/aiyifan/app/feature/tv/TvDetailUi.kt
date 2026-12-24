package com.aiyifan.app.feature.tv

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.aiyifan.app.R
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.EpisodeTitles
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.ui.FadingHorizontalScrollView
import com.aiyifan.app.core.ui.attachPressFeedback
import kotlin.math.roundToInt

internal fun ComponentActivity.cinemaRoot(): FrameLayout {
    WindowCompat.setDecorFitsSystemWindows(window, false)
    WindowCompat.getInsetsController(window, window.decorView).apply {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        hide(WindowInsetsCompat.Type.systemBars())
    }
    return FrameLayout(this).apply {
        setBackgroundColor(0xff0c0d10.toInt())
        setContentView(this)
    }
}

internal fun Context.cinemaDp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

internal fun Context.cinemaText(size: Int, bold: Boolean = false) = TextView(this).apply {
    textSize = size.toFloat()
    setTextColor(Color.WHITE)
    if (bold) setTypeface(typeface, Typeface.BOLD)
    maxLines = 1
    ellipsize = TextUtils.TruncateAt.END
    includeFontPadding = false
}

internal fun Context.cinemaButton(label: String, icon: Int = 0, click: () -> Unit) =
    cinemaText(16, true).apply {
        id = View.generateViewId()
        text = label
        gravity = Gravity.CENTER
        minWidth = cinemaDp(64)
        minHeight = cinemaDp(48)
        setPadding(cinemaDp(18), 0, cinemaDp(18), 0)
        compoundDrawablePadding = cinemaDp(6)
        if (icon != 0) setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
        isFocusable = true
        isFocusableInTouchMode = true
        defaultFocusHighlightEnabledCompat()
        val orange = getColor(R.color.accent)
        fun pill(fill: Int, stroke: Int, width: Int = 1) = GradientDrawable().apply {
            cornerRadius = cinemaDp(24).toFloat()
            setColor(fill)
            setStroke(cinemaDp(width), stroke)
        }
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pill(orange, Color.WHITE, 3))
            addState(intArrayOf(android.R.attr.state_focused), pill(orange, Color.WHITE, 2))
            addState(intArrayOf(android.R.attr.state_selected), pill(0xff492d1f.toInt(), orange))
            addState(intArrayOf(), pill(0xe622252e.toInt(), 0x40ffffff))
        }
        setOnClickListener { click() }
        attachPressFeedback()
    }

private fun View.defaultFocusHighlightEnabledCompat() {
    if (android.os.Build.VERSION.SDK_INT >= 26) setDefaultFocusHighlightEnabled(false)
}

internal fun Context.cinemaRail(items: List<TextView>): FadingHorizontalScrollView {
    val rail = FadingHorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        isFocusable = false
    }
    val row = LinearLayout(this)
    rail.addView(row, WRAP_CONTENT, MATCH_PARENT)
    items.forEachIndexed { index, item ->
        row.addView(item, LinearLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT).apply {
            if (index > 0) marginStart = cinemaDp(10)
        })
        item.setOnFocusChangeListener { view, focused ->
            if (focused) rail.smoothCenterChild(view)
        }
    }
    return rail
}

internal fun Context.cinemaEpisodes(
    detail: VideoDetail,
    current: String?,
    onSelected: (Episode) -> Unit,
) = detail.episodes.mapIndexed { index, episode ->
    val label = EpisodeTitles.number(episode.episodeTitle, index).orEmpty()
    cinemaButton(label) { onSelected(episode) }.apply {
        contentDescription = episode.episodeTitle.ifBlank { label }
        isSelected = episode.episodeKey == current
    }
}
