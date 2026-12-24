package com.aiyifan.app.core.ui

import android.app.Dialog
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.RadioButton
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import com.aiyifan.app.R
import com.aiyifan.app.databinding.ItemSheetOptionCardBinding
import com.aiyifan.app.databinding.SheetOptionsBinding
import com.aiyifan.app.feature.video.PlayerSidePanel

internal data class OptionsSheetToggle(
    @param:StringRes val label: Int,
    val checked: Boolean,
    val onChanged: (Boolean) -> Unit,
)

internal data class RichOptionItem(
    val title: CharSequence,
    val subtitle: CharSequence? = null,
    val badge: CharSequence? = null,
)

internal fun Context.createOptionsSheet(
    title: CharSequence,
    options: List<CharSequence>,
    selectedIndex: Int? = null,
    @StringRes closeLabel: Int? = null,
    toggle: OptionsSheetToggle? = null,
    onSelected: (Int) -> Unit,
): AppBottomSheetDialog =
    AppBottomSheetDialog(this).apply { setOptionsContent(title, options, selectedIndex, closeLabel, toggle, onSelected = onSelected) }

internal fun Dialog.setOptionsContent(
    title: CharSequence,
    options: List<CharSequence>,
    selectedIndex: Int? = null,
    @StringRes closeLabel: Int? = null,
    toggle: OptionsSheetToggle? = null,
    onChoose: ((() -> Unit) -> Unit)? = null,
    header: ((ViewGroup) -> View)? = null,
    compact: Boolean = false,
    onSelected: (Int) -> Unit,
) {
    val contentContext = (this as? PlayerSidePanel)?.contentContext ?: context
    val inflater = LayoutInflater.from(contentContext)
    val binding = SheetOptionsBinding.inflate(inflater)
    binding.sheetHandle.isVisible = this !is PlayerSidePanel
    binding.title.text = title
    ViewCompat.setAccessibilityHeading(binding.title, true)
    if (toggle != null) {
        binding.optionSwitch.apply {
            setText(toggle.label)
            isChecked = toggle.checked
            isVisible = true
            setOnCheckedChangeListener { _, checked -> toggle.onChanged(checked) }
        }
        val params = binding.choices.layoutParams as ViewGroup.MarginLayoutParams
        params.topMargin = 0
        binding.choices.layoutParams = params
    }
    if (header != null) {
        val container = binding.optionSwitch.parent as ViewGroup
        container.addView(header(container), container.indexOfChild(binding.optionSwitch))
    }
    if (compact) {
        val padding = contentContext.resources.getDimensionPixelSize(R.dimen.dp_16)
        val topPadding = contentContext.resources.getDimensionPixelSize(
            if (this is PlayerSidePanel) R.dimen.dp_16 else R.dimen.dp_10,
        )
        binding.optionsContent.updatePadding(padding, topPadding, padding, padding)
        if (toggle == null) {
            binding.choices.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                topMargin = contentContext.resources.getDimensionPixelSize(R.dimen.dp_10)
            }
        }
    }
    options.forEachIndexed { index, label ->
        val layout = if (selectedIndex == null) R.layout.item_sheet_action else R.layout.item_sheet_choice
        val row = inflater.inflate(layout, binding.choices, false) as TextView
        row.id = View.generateViewId()
        row.text = label
        row.attachPressFeedback(PressFeedbackTier.CARD)
        binding.choices.addView(row)
        if (row is RadioButton && index == selectedIndex) binding.choices.check(row.id)
        row.setOnClickListener {
            if (onChoose != null) {
                onChoose { onSelected(index) }
            } else if (this is AppBottomSheetDialog) {
                dismissAfter { onSelected(index) }
            } else {
                dismiss()
                onSelected(index)
            }
        }
    }
    binding.closeButton.isVisible = closeLabel != null
    closeLabel?.let(binding.closeButton::setText)
    binding.closeButton.attachPressFeedback(PressFeedbackTier.BUTTON)
    binding.closeButton.setOnClickListener { dismiss() }
    if (this is AppBottomSheetDialog) setAppSheetContent(binding.root) else setContentView(binding.root)
}

internal fun Dialog.setRichOptionsContent(
    title: CharSequence,
    items: List<RichOptionItem>,
    subtitle: CharSequence? = null,
    selectedIndex: Int? = null,
    @StringRes closeLabel: Int? = null,
    onChoose: ((() -> Unit) -> Unit)? = null,
    onSelected: (Int) -> Unit,
) {
    val contentContext = (this as? PlayerSidePanel)?.contentContext ?: context
    val inflater = LayoutInflater.from(contentContext)
    val binding = SheetOptionsBinding.inflate(inflater)
    binding.sheetHandle.isVisible = this !is PlayerSidePanel
    binding.title.text = title
    ViewCompat.setAccessibilityHeading(binding.title, true)
    binding.subtitle.text = subtitle
    binding.subtitle.isVisible = !subtitle.isNullOrBlank() && this !is PlayerSidePanel
    val sidePadding = contentContext.resources.getDimensionPixelSize(R.dimen.dp_16)
    val topPadding = contentContext.resources.getDimensionPixelSize(
        if (this is PlayerSidePanel) R.dimen.dp_16 else R.dimen.dp_10,
    )
    binding.optionsContent.updatePadding(sidePadding, topPadding, sidePadding, sidePadding)

    items.forEachIndexed { index, item ->
        val card = ItemSheetOptionCardBinding.inflate(inflater, binding.choices, false)
        val selected = selectedIndex == index
        card.root.isSelected = selected
        card.optionTitle.text = item.title
        card.optionSubtitle.text = item.subtitle
        card.optionSubtitle.isVisible = !item.subtitle.isNullOrBlank()
        val badgeText = item.badge ?: if (selectedIndex != null) {
            contentContext.getString(if (selected) R.string.sheet_badge_current else R.string.sheet_badge_select)
        } else null
        card.optionBadge.text = badgeText
        card.optionBadge.isVisible = !badgeText.isNullOrBlank()
        card.root.attachPressFeedback(PressFeedbackTier.CARD)
        card.root.setOnClickListener {
            if (onChoose != null) {
                onChoose { onSelected(index) }
            } else if (this is AppBottomSheetDialog) {
                dismissAfter { onSelected(index) }
            } else {
                dismiss()
                onSelected(index)
            }
        }
        binding.choices.addView(card.root)
    }

    binding.closeButton.isVisible = closeLabel != null
    closeLabel?.let(binding.closeButton::setText)
    binding.closeButton.attachPressFeedback(PressFeedbackTier.BUTTON)
    binding.closeButton.setOnClickListener { dismiss() }
    if (this is AppBottomSheetDialog) setAppSheetContent(binding.root) else setContentView(binding.root)
}
