package com.aiyifan.app.feature.video

import android.app.Dialog
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.DefaultTrackNameProvider
import androidx.media3.ui.PlayerView
import androidx.media3.ui.R as MediaR
import com.aiyifan.app.R
import com.aiyifan.app.core.ui.AppBottomSheetDialog
import com.aiyifan.app.core.ui.OptionsSheetToggle
import com.aiyifan.app.core.ui.RichOptionItem
import com.aiyifan.app.core.ui.PressFeedbackTier
import com.aiyifan.app.core.ui.attachPressFeedback
import com.aiyifan.app.core.ui.setOptionsContent
import com.aiyifan.app.core.ui.setRichOptionsContent
import com.aiyifan.app.databinding.SheetPlayerMenuBinding
import kotlin.math.abs

@androidx.annotation.OptIn(UnstableApi::class)
internal enum class PlayerPictureMode(val label: Int, val resizeMode: Int) {
    FIT(R.string.player_picture_fit, AspectRatioFrameLayout.RESIZE_MODE_FIT),
    FILL(R.string.player_picture_fill, AspectRatioFrameLayout.RESIZE_MODE_FILL),
    CROP(R.string.player_picture_crop, AspectRatioFrameLayout.RESIZE_MODE_ZOOM),
}

/** Routes Media3 control buttons to bottom sheets while keeping the player's selection rules. */
@UnstableApi
internal class PlayerSettingsSheet(
    private val activity: AppCompatActivity,
    private val playerView: PlayerView,
    private val toggleOption: () -> OptionsSheetToggle? = { null },
    private val autoAdvanceOption: (() -> OptionsSheetToggle)? = null,
    private val portraitTimer: (() -> Unit)? = null,
    private val sleepTimerSummary: (() -> CharSequence)? = null,
    private val sidePanel: () -> PlayerSidePanel? = { null },
    private val present: (Dialog) -> Unit = Dialog::show,
    private val extraOption: () -> Pair<Int, () -> Unit>? = { null },
    private val skipSummary: (() -> CharSequence?)? = null,
    private val pictureMode: (() -> PlayerPictureMode)? = null,
    private val onPictureModeChanged: (PlayerPictureMode) -> Unit = {},
    private val onFeedback: (CharSequence) -> Unit = {},
) : DefaultLifecycleObserver {
    private var dialog: Dialog? = null

    init {
        activity.lifecycle.addObserver(this)
        playerView.findViewById<View>(MediaR.id.exo_settings)?.setOnClickListener {
            showSettings()
        }
        playerView.findViewById<View>(MediaR.id.exo_subtitle)?.setOnClickListener {
            playerView.player?.let { player -> showTracks(player, C.TRACK_TYPE_TEXT) }
        }
    }

    override fun onStop(owner: LifecycleOwner) {
        when (val current = dialog) {
            is PlayerSidePanel -> current.dismissImmediately()
            is AppBottomSheetDialog -> current.dismissImmediately()
            else -> current?.dismiss()
        }
        dialog = null
    }

    fun showSettings() {
        val player = playerView.player
        val panel = sidePanel()
        val autoAdvance = autoAdvanceOption?.invoke()
        val autoSkip = toggleOption()
        val manualSkip = extraOption()
        val inlineSpeed = panel == null && portraitTimer != null &&
            player?.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH) == true
        val hasAudioTracks = player != null &&
            player.isCommandAvailable(Player.COMMAND_GET_TRACKS) &&
            player.isCommandAvailable(Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS)
        val showTimer = panel == null && portraitTimer != null
        val currentPictureMode = pictureMode?.invoke()
        val hasPlayback = autoAdvance != null || autoSkip != null || manualSkip != null
        val hasDisplay = showTimer || currentPictureMode != null || hasAudioTracks
        if (!inlineSpeed && !hasPlayback && !hasDisplay) return

        val sheet: Dialog = panel ?: AppBottomSheetDialog(activity)
        val contentContext = panel?.contentContext ?: activity
        val inflater = LayoutInflater.from(contentContext)
        val binding = SheetPlayerMenuBinding.inflate(inflater)
        binding.sheetHandle.isVisible = panel == null
        binding.menuTitle.setText(if (portraitTimer == null) R.string.player_settings else R.string.player_menu)
        ViewCompat.setAccessibilityHeading(binding.menuTitle, true)
        binding.menuSubtitle.isVisible = panel == null && portraitTimer != null
        if (panel != null) {
            val pad = contentContext.resources.getDimensionPixelSize(R.dimen.dp_16)
            binding.menuContent.updatePadding(pad, pad, pad, pad)
        }

        val invokeAction: (() -> Unit) -> Unit = { action ->
            when (sheet) {
                is PlayerSidePanel -> sheet.dismissAfter(action)
                is AppBottomSheetDialog -> sheet.dismissAfter(action)
                else -> {
                    sheet.dismiss()
                    action()
                }
            }
        }

        // 1. 播放倍速
        binding.speedSection.isVisible = inlineSpeed
        if (inlineSpeed && player != null) {
            val selected = MENU_SPEEDS.indices.minBy { abs(MENU_SPEEDS[it] - player.playbackParameters.speed) }
            for ((index, speed) in MENU_SPEEDS.withIndex()) {
                val choice = inflater.inflate(R.layout.item_player_speed, binding.inlineSpeeds, false) as RadioButton
                choice.id = View.generateViewId()
                choice.text = formatSpeedLabel(speed)
                choice.attachPressFeedback(PressFeedbackTier.BUTTON)
                binding.inlineSpeeds.addView(choice)
                if (index == selected) binding.inlineSpeeds.check(choice.id)
            }
            binding.inlineSpeeds.setOnCheckedChangeListener { group, id ->
                val idx = group.indexOfChild(group.findViewById(id))
                if (idx !in MENU_SPEEDS.indices) return@setOnCheckedChangeListener
                val speed = MENU_SPEEDS[idx]
                if (playerView.player === player && player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)) {
                    player.setPlaybackSpeed(speed)
                    onFeedback(activity.getString(R.string.player_feedback_speed, formatSpeedLabel(speed)))
                }
            }
            binding.inlineSpeedScroll.doOnLayout { scroll ->
                val choice = binding.inlineSpeeds.getChildAt(selected) ?: return@doOnLayout
                binding.inlineSpeedScroll.scrollTo(choice.left - (scroll.width - choice.width) / 2, 0)
            }
        }

        // 2. 连播与跳过
        binding.playbackSection.isVisible = hasPlayback
        if (autoAdvance != null) {
            binding.autoAdvanceCard.isVisible = true
            binding.autoAdvanceTitle.setText(autoAdvance.label)
            binding.autoAdvanceSwitch.isChecked = autoAdvance.checked
            binding.autoAdvanceSwitch.setOnCheckedChangeListener { _, checked -> autoAdvance.onChanged(checked) }
            binding.autoAdvanceCard.setOnClickListener { binding.autoAdvanceSwitch.toggle() }
        }
        if (autoSkip != null) {
            binding.autoSkipCard.isVisible = true
            binding.autoSkipTitle.setText(autoSkip.label)
            binding.autoSkipSwitch.isChecked = autoSkip.checked
            binding.autoSkipSwitch.setOnCheckedChangeListener { _, checked -> autoSkip.onChanged(checked) }
            binding.autoSkipCard.setOnClickListener { binding.autoSkipSwitch.toggle() }
        }
        if (manualSkip != null) {
            binding.manualSkipCard.isVisible = true
            val skipDesc = skipSummary?.invoke()
            binding.manualSkipSubtitle.text = skipDesc
            binding.manualSkipSubtitle.isVisible = !skipDesc.isNullOrBlank()
            binding.manualSkipCard.attachPressFeedback(PressFeedbackTier.CARD)
            binding.manualSkipCard.setOnClickListener { invokeAction(manualSkip.second) }
        }

        // 3. 画面与定时
        binding.displaySection.isVisible = hasDisplay
        if (showTimer && portraitTimer != null) {
            binding.sleepTimerCard.isVisible = true
            val status = sleepTimerSummary?.invoke() ?: activity.getString(R.string.sleep_timer_off)
            binding.sleepTimerSubtitle.text = activity.getString(R.string.player_sleep_timer_desc, status)
            binding.sleepTimerCard.attachPressFeedback(PressFeedbackTier.CARD)
            binding.sleepTimerCard.setOnClickListener { invokeAction(portraitTimer) }
        }
        if (currentPictureMode != null) {
            binding.pictureModeRow.isVisible = true
            bindPictureModeChips(contentContext, binding.pictureModeChips, currentPictureMode)
        }
        if (hasAudioTracks && player != null) {
            binding.audioTracksCard.isVisible = true
            binding.audioTracksCard.attachPressFeedback(PressFeedbackTier.CARD)
            binding.audioTracksCard.setOnClickListener { invokeAction { showTracks(player, C.TRACK_TYPE_AUDIO) } }
        }

        if (sheet is AppBottomSheetDialog) sheet.setAppSheetContent(binding.root) else sheet.setContentView(binding.root)
        presentManaged(sheet)
    }

    private fun bindPictureModeChips(
        contentContext: android.content.Context,
        container: LinearLayout,
        initial: PlayerPictureMode,
    ) {
        container.removeAllViews()
        var active = initial
        val chips = mutableListOf<Pair<PlayerPictureMode, TextView>>()
        val gap = contentContext.resources.getDimensionPixelSize(R.dimen.dp_6)
        val padH = contentContext.resources.getDimensionPixelSize(R.dimen.dp_9)
        val padV = contentContext.resources.getDimensionPixelSize(R.dimen.dp_4)
        val textColor = ContextCompat.getColorStateList(contentContext, R.color.sheet_option_text)

        PlayerPictureMode.entries.forEachIndexed { index, mode ->
            val chip = TextView(contentContext).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (index > 0) marginStart = gap
                }
                setBackgroundResource(R.drawable.bg_sheet_option_card)
                setPadding(padH, padV, padH, padV)
                setText(mode.label)
                setTextColor(textColor)
                textSize = 11f
                isSingleLine = true
                includeFontPadding = false
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                isSelected = mode == active
                attachPressFeedback(PressFeedbackTier.BUTTON)
                setOnClickListener {
                    if (active == mode) return@setOnClickListener
                    active = mode
                    onPictureModeChanged(mode)
                    chips.forEach { (m, view) -> view.isSelected = m == active }
                }
            }
            chips += mode to chip
            container.addView(chip)
        }
    }

    fun showSpeed() {
        val player = playerView.player ?: return
        val panel = sidePanel()
        val selected = MENU_SPEEDS.indices.minBy { abs(MENU_SPEEDS[it] - player.playbackParameters.speed) }
        val items = MENU_SPEEDS.map { speed ->
            RichOptionItem(
                title = formatSpeedLabel(speed),
                subtitle = activity.getString(speedDescription(speed)),
            )
        }
        val sheet: Dialog = panel ?: AppBottomSheetDialog(activity)
        sheet.setRichOptionsContent(
            title = activity.getString(R.string.player_speed_sheet_title),
            items = items,
            subtitle = activity.getString(R.string.player_speed_sheet_subtitle),
            selectedIndex = selected,
            onChoose = panel?.let { it::dismissAfter },
        ) { index ->
            if (playerView.player === player && player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)) {
                val speed = MENU_SPEEDS[index]
                player.setPlaybackSpeed(speed)
                onFeedback(activity.getString(R.string.player_feedback_speed, formatSpeedLabel(speed)))
            }
        }
        presentManaged(sheet)
    }

    private fun showTracks(player: Player, type: Int) {
        if (!player.isCommandAvailable(Player.COMMAND_GET_TRACKS) ||
            !player.isCommandAvailable(Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS)
        ) return
        val subtitles = type == C.TRACK_TYPE_TEXT
        val nameProvider = DefaultTrackNameProvider(activity.resources)
        val choices = buildList {
            player.currentTracks.groups.filter { it.type == type }.forEach { group ->
                for (index in 0 until group.length) {
                    val format = group.getTrackFormat(index)
                    if (group.isTrackSupported(index) && format.selectionFlags and C.SELECTION_FLAG_FORCED == 0) {
                        add(TrackChoice(group, index, nameProvider.getTrackName(format)))
                    }
                }
            }
        }
        val parameters = player.trackSelectionParameters
        val selection = choices.indexOfFirst {
            it.group.isTrackSelected(it.index) && (subtitles || parameters.overrides.containsKey(it.group.mediaTrackGroup))
        } + 1
        val title = if (subtitles) R.string.player_subtitle_tracks else R.string.player_audio_tracks
        val default = if (subtitles || choices.isEmpty()) R.string.player_track_none else R.string.player_track_auto
        val panel = sidePanel()
        val sheet: Dialog = panel ?: AppBottomSheetDialog(activity)
        sheet.setOptionsContent(
            activity.getString(title),
            listOf(activity.getString(default)) + choices.map(TrackChoice::label),
            selectedIndex = selection,
            onChoose = panel?.let { it::dismissAfter },
            compact = portraitTimer != null || panel != null,
        ) { index ->
            if (playerView.player !== player ||
                !player.isCommandAvailable(Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS)
            ) return@setOptionsContent
            val builder = player.trackSelectionParameters.buildUpon().clearOverridesOfType(type)
            val choice = choices.getOrNull(index - 1)
            if (choice != null) {
                builder.setOverrideForType(TrackSelectionOverride(choice.group.mediaTrackGroup, choice.index))
                    .setTrackTypeDisabled(type, false)
            } else if (subtitles) {
                // Keep forced subtitles available when the user turns regular subtitles off.
                builder.setIgnoredTextSelectionFlags(C.SELECTION_FLAG_FORCED.inv())
            } else {
                builder.setTrackTypeDisabled(type, false)
            }
            player.trackSelectionParameters = builder.build()
            val label = choice?.label ?: activity.getString(default)
            onFeedback(
                activity.getString(
                    if (subtitles) R.string.player_feedback_subtitle_changed else R.string.player_feedback_audio_track_changed,
                    label,
                ),
            )
        }
        presentManaged(sheet)
    }

    private fun presentManaged(sheet: Dialog) {
        dialog?.dismiss()
        dialog = sheet
        val clear = { if (dialog === sheet) dialog = null }
        if (sheet is PlayerSidePanel) sheet.addOnClosed(clear) else sheet.setOnDismissListener { clear() }
        present(sheet)
    }

    private fun formatSpeedLabel(speed: Float): String =
        if (speed == 1f) activity.getString(R.string.player_speed_normal)
        else activity.getString(R.string.player_speed_choice, speed.toString().removeSuffix(".0"))

    private fun speedDescription(speed: Float): Int = when {
        speed < 1f -> R.string.player_speed_desc_slow
        speed == 1f -> R.string.player_speed_desc_normal
        speed <= 1.25f -> R.string.player_speed_desc_125
        speed <= 1.5f -> R.string.player_speed_desc_150
        else -> R.string.player_speed_desc_200
    }

    private data class TrackChoice(val group: Tracks.Group, val index: Int, val label: String)

    private companion object {
        val MENU_SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
    }
}
