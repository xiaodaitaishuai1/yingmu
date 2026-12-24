package com.aiyifan.app.core.ui

import android.content.Context
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.aiyifan.app.R

internal fun Context.catalogChip(label: CharSequence, action: (TextView) -> Unit): TextView = TextView(this).apply {
    text = label
    textSize = 14f
    includeFontPadding = false
    gravity = Gravity.CENTER
    maxLines = 1
    isFocusable = true
    val horizontal = resources.getDimensionPixelSize(R.dimen.dp_12)
    minimumHeight = resources.getDimensionPixelSize(R.dimen.dp_48)
    setBackgroundResource(R.drawable.bg_catalog_chip)
    setPadding(horizontal, 0, horizontal, 0)
    setTextColor(getColorStateList(R.color.catalog_chip_text))
    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
        marginEnd = resources.getDimensionPixelSize(R.dimen.dp_8)
    }
    attachPressFeedback(PressFeedbackTier.BUTTON)
    setOnClickListener { action(this) }
}
