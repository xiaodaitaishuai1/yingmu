package com.aiyifan.app.feature.video

import android.app.Dialog
import android.content.Context
import android.view.ContextThemeWrapper
import android.widget.TextView
import com.aiyifan.app.R
import com.aiyifan.app.core.ui.AppBottomSheetDialog
import com.aiyifan.app.core.ui.RichOptionItem
import com.aiyifan.app.core.ui.setRichOptionsContent
import com.google.android.material.bottomsheet.BottomSheetDialog

object SleepTimerDialog {
    private val DISPLAY_ORDER = listOf(
        SleepTimerOption.OFF,
        SleepTimerOption.END_OF_EPISODE,
        SleepTimerOption.MINUTES_15,
        SleepTimerOption.MINUTES_30,
        SleepTimerOption.MINUTES_60,
    )

    fun label(context: Context, state: SleepTimerState): String = when (state.option) {
        SleepTimerOption.OFF -> context.getString(R.string.sleep_timer_title)
        SleepTimerOption.END_OF_EPISODE -> context.getString(R.string.sleep_timer_end_label)
        else -> {
            val seconds = ((state.remainingMs ?: 0L) + 999L) / 1_000L
            context.getString(R.string.sleep_timer_countdown, seconds / 60L, seconds % 60L)
        }
    }

    fun statusSummary(context: Context, state: SleepTimerState): String = when (state.option) {
        SleepTimerOption.OFF -> context.getString(R.string.sleep_timer_off)
        SleepTimerOption.END_OF_EPISODE -> context.getString(R.string.sleep_timer_end)
        else -> {
            val seconds = ((state.remainingMs ?: 0L) + 999L) / 1_000L
            context.getString(R.string.sleep_timer_countdown, seconds / 60L, seconds % 60L)
        }
    }

    fun show(context: Context, controller: VideoPlaybackController, windowType: Int? = null): BottomSheetDialog {
        return showTimer(context, controller, windowType, present = Dialog::show) as BottomSheetDialog
    }

    internal fun showTimer(
        context: Context,
        controller: VideoPlaybackController,
        windowType: Int? = null,
        panel: PlayerSidePanel? = null,
        inPlayer: Boolean = false,
        onSelectedOption: ((SleepTimerOption) -> Unit)? = null,
        present: (Dialog) -> Unit,
    ): Dialog {
        val themedContext = if (windowType == null) context else ContextThemeWrapper(context, R.style.AppTheme)
        val items = DISPLAY_ORDER.map { option ->
            val (labelRes, descRes) = optionCopy(option)
            RichOptionItem(context.getString(labelRes), context.getString(descRes))
        }
        val title = label(context, controller.sleepTimerState)
        val subtitle = context.getString(R.string.sleep_timer_subtitle)
        val selected = DISPLAY_ORDER.indexOf(controller.sleepTimerState.option).coerceAtLeast(0)
        val select: (Int) -> Unit = {
            val option = DISPLAY_ORDER[it]
            controller.setSleepTimer(option)
            onSelectedOption?.invoke(option)
        }
        val dialog = when {
            panel != null -> panel.apply {
                setRichOptionsContent(
                    title = title,
                    items = items,
                    subtitle = subtitle,
                    selectedIndex = selected,
                    onChoose = ::dismissAfter,
                    onSelected = select,
                )
            }
            else -> AppBottomSheetDialog(themedContext).apply {
                setRichOptionsContent(
                    title = title,
                    items = items,
                    subtitle = subtitle,
                    selectedIndex = selected,
                    onSelected = select,
                )
            }
        }
        windowType?.let { dialog.window?.setType(it) }
        val removeListener = controller.addStateListener {
            dialog.findViewById<TextView>(R.id.title)?.text = label(context, controller.sleepTimerState)
        }
        if (panel != null) panel.addOnClosed(removeListener)
        else dialog.setOnDismissListener { removeListener() }
        try {
            present(dialog)
        } catch (error: RuntimeException) {
            removeListener()
            throw error
        }
        return dialog
    }

    private fun optionCopy(option: SleepTimerOption): Pair<Int, Int> = when (option) {
        SleepTimerOption.OFF -> R.string.sleep_timer_off to R.string.sleep_timer_off_desc
        SleepTimerOption.END_OF_EPISODE -> R.string.sleep_timer_end to R.string.sleep_timer_end_desc
        SleepTimerOption.MINUTES_15 -> R.string.sleep_timer_15 to R.string.sleep_timer_15_desc
        SleepTimerOption.MINUTES_30 -> R.string.sleep_timer_30 to R.string.sleep_timer_30_desc
        SleepTimerOption.MINUTES_60 -> R.string.sleep_timer_60 to R.string.sleep_timer_60_desc
    }
}
