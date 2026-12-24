package com.aiyifan.app.core.ui

import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import com.aiyifan.app.R

data class ChipAppearance(
    @param:DrawableRes val backgroundRes: Int,
    @param:ColorRes val textColorRes: Int,
)

object ChipAppearanceResolver {
    fun forSelection(isSelected: Boolean): ChipAppearance =
        if (isSelected) {
            // Dark ink on the accent fill stays legible; white on this orange fails contrast.
            ChipAppearance(R.drawable.bg_chip_selected, R.color.download_primary_ink)
        } else {
            ChipAppearance(R.drawable.bg_chip, R.color.text_primary)
        }
}
