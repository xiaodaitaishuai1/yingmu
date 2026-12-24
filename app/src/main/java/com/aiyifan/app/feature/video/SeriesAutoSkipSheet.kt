package com.aiyifan.app.feature.video

import android.app.Dialog
import android.content.Context
import android.graphics.Rect
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.doOnAttach
import androidx.core.view.doOnDetach
import androidx.core.view.doOnNextLayout
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.widget.doAfterTextChanged
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.TimeBar
import com.aiyifan.app.R
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.ui.AppBottomSheetDialog
import com.aiyifan.app.core.ui.requestSheetExpandForContent
import com.aiyifan.app.databinding.SheetSeriesAutoSkipBinding

@androidx.annotation.OptIn(UnstableApi::class)
internal object SeriesAutoSkipSheet {
    data class Playback(
        val episode: Episode?,
        val durationMs: Long,
        val positionMs: Long,
        val supportsSeeking: Boolean = false,
    )

    fun show(
        context: Context,
        times: SeriesSkipTimes,
        playback: () -> Playback?,
        observePlayback: ((() -> Unit) -> (() -> Unit))? = null,
        beginSeekPreview: (() -> VideoPlaybackController.SeekPreview?)? = null,
        sidePanel: PlayerSidePanel? = null,
        present: (Dialog) -> Unit = Dialog::show,
        onSave: (SeriesSkipTimes) -> Unit,
    ): Dialog {
        val sheet = sidePanel ?: AppBottomSheetDialog(context)
        val binding = SheetSeriesAutoSkipBinding.inflate(LayoutInflater.from(sidePanel?.contentContext ?: sheet.context))
        ViewCompat.setAccessibilityHeading(binding.title, true)
        binding.closeButton.setOnClickListener { sheet.dismiss() }
        binding.skipTrack.clipToOutline = true
        var currentPlayback: Playback? = null
        var scrubOrigin: Playback? = null
        var seekPreview: VideoPlaybackController.SeekPreview? = null
        var lastSeekAt: Long? = null
        var markers: SeriesSkipMarkers? = null
        bindTime(binding.introMinutes, binding.introSeconds, times.introSeconds)
        bindTime(binding.outroMinutes, binding.outroSeconds, times.outroSeconds)

        fun renderPreview() {
            val current = currentPlayback ?: return
            val intro = readTime(binding.introMinutes, binding.introSeconds)
            val outro = readTime(binding.outroMinutes, binding.outroSeconds)
            val track = SeriesSkipLabels.track(
                current.durationMs, current.episode?.opSecond, current.episode?.epSecond,
                SeriesSkipTimes(intro ?: 0L, outro ?: 0L),
            ) ?: return
            val introMs = if (intro != null) track.introMs else 0L
            val outroMs = if (outro != null) track.outroMs else 0L
            setWeight(binding.trackIntro, introMs)
            setWeight(binding.trackMain, current.durationMs - introMs - outroMs)
            setWeight(binding.trackOutro, outroMs)
            val introLabel = rangeLabel(
                context, R.string.series_skip_intro_label, intro?.let { introMs / 1_000L },
            )
            val outroLabel = rangeLabel(
                context, R.string.series_skip_outro_label, outro?.let { outroMs / 1_000L },
            )
            if (binding.trackIntroLabel.text != introLabel) binding.trackIntroLabel.text = introLabel
            if (binding.trackOutroLabel.text != outroLabel) binding.trackOutroLabel.text = outroLabel
            binding.rangeWarning.isVisible = intro != null && outro != null &&
                ((intro > 0L && intro * 1_000L != introMs) || (outro > 0L && outro * 1_000L != outroMs))
        }

        fun renderPosition(current: Playback) {
            val time = context.getString(
                R.string.series_skip_playback_time,
                SeriesSkipLabels.duration(current.positionMs / 1_000L),
                SeriesSkipLabels.duration(current.durationMs / 1_000L),
            )
            if (binding.playbackTime.text != time) binding.playbackTime.text = time
            val availableMarks = SeriesSkipMarkers.fromPlayback(current.positionMs, current.durationMs)
            if (markers != availableMarks) {
                markers = availableMarks
                renderMark(binding.markIntroButton, binding.markIntroTitle, binding.markIntroDuration, availableMarks.introSeconds)
                renderMark(binding.markOutroButton, binding.markOutroTitle, binding.markOutroDuration, availableMarks.outroSeconds)
            }
        }

        fun refreshPlayback() {
            if (scrubOrigin != null) return
            val current = playback()
            val previous = currentPlayback
            currentPlayback = current
            binding.playbackTimeBar.isEnabled = current?.supportsSeeking == true && beginSeekPreview != null
            if (current == null) {
                binding.markCard.isVisible = false
                binding.rangeWarning.isVisible = false
                return
            }
            if (previous?.episode != current.episode || previous?.durationMs != current.durationMs) {
                binding.playbackTimeBar.setDuration(current.durationMs)
                renderPreview()
            }
            if (previous?.positionMs != current.positionMs) binding.playbackTimeBar.setPosition(current.positionMs)
            renderPosition(current)
            binding.markCard.isVisible = true
        }

        val scrubListener = object : TimeBar.OnScrubListener {
            override fun onScrubStart(timeBar: TimeBar, position: Long) {
                scrubOrigin = currentPlayback ?: return
                seekPreview = beginSeekPreview?.invoke()
                if (seekPreview == null) {
                    scrubOrigin = null
                    return
                }
                lastSeekAt = null
                onScrubMove(timeBar, position)
            }

            override fun onScrubMove(timeBar: TimeBar, position: Long) {
                val origin = scrubOrigin ?: return
                renderPosition(origin.copy(positionMs = position))
                val now = SystemClock.uptimeMillis()
                val last = lastSeekAt
                if (last == null || now - last >= 150L) {
                    lastSeekAt = now
                    seekPreview?.moveTo(position)
                }
            }

            override fun onScrubStop(timeBar: TimeBar, position: Long, canceled: Boolean) {
                if (scrubOrigin == null) return
                seekPreview?.finish(position.takeUnless { canceled })
                seekPreview = null
                scrubOrigin = null
                refreshPlayback()
            }
        }
        binding.playbackTimeBar.addListener(scrubListener)

        fun setManualExpanded(expanded: Boolean) {
            if (!expanded && binding.manualFields.hasFocus()) {
                sheet.window?.let {
                    WindowCompat.getInsetsController(it, binding.root).hide(WindowInsetsCompat.Type.ime())
                }
                binding.manualToggle.requestFocus()
            }
            val expanding = expanded && !binding.manualFields.isVisible
            binding.manualFields.isVisible = expanded
            binding.manualChevron.rotation = if (expanded) 90f else 0f
            if (expanding) {
                binding.manualFields.requestSheetExpandForContent(binding.manualFields)
            }
            ViewCompat.setStateDescription(binding.manualToggle, context.getString(
                if (expanded) R.string.series_skip_manual_expanded else R.string.series_skip_manual_collapsed,
            ))
        }

        val buttonAccessibility = object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Button::class.java.name
            }
        }
        for (button in listOf(binding.manualToggle, binding.markIntroButton, binding.markOutroButton)) {
            ViewCompat.setAccessibilityDelegate(button, buttonAccessibility)
        }
        binding.markIntroButton.clipToOutline = true
        binding.markOutroButton.clipToOutline = true
        binding.manualToggle.setOnClickListener { setManualExpanded(!binding.manualFields.isVisible) }
        setManualExpanded(false)
        val fields = listOf(binding.introMinutes, binding.introSeconds, binding.outroMinutes, binding.outroSeconds)
        fields.forEach { field ->
            field.doAfterTextChanged {
                field.error = null
                renderPreview()
            }
        }
        binding.markIntroButton.setOnClickListener {
            if (scrubOrigin != null || currentPlayback == null) return@setOnClickListener
            markers?.introSeconds
                ?.let { bindTime(binding.introMinutes, binding.introSeconds, it) }
        }
        binding.markOutroButton.setOnClickListener {
            if (scrubOrigin != null || currentPlayback == null) return@setOnClickListener
            markers?.outroSeconds
                ?.let { bindTime(binding.outroMinutes, binding.outroSeconds, it) }
        }
        binding.saveButton.setOnClickListener {
            val intro = readTime(binding.introMinutes, binding.introSeconds, showError = true)
            val outro = readTime(binding.outroMinutes, binding.outroSeconds, showError = true)
            if (intro != null && outro != null) {
                onSave(SeriesSkipTimes(intro, outro))
                sheet.dismiss()
            } else {
                setManualExpanded(true)
                fields.firstOrNull { it.error != null }?.requestFocus()
            }
        }
        binding.resetButton.setOnClickListener {
            bindTime(binding.introMinutes, binding.introSeconds, 0L)
            bindTime(binding.outroMinutes, binding.outroSeconds, 0L)
        }
        if (sheet is AppBottomSheetDialog) sheet.setAppSheetContent(binding.root) else sheet.setContentView(binding.root)
        sheet.window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
        )
        refreshPlayback()
        binding.root.doOnAttach { root ->
            val stopObserving = observePlayback?.invoke(::refreshPlayback)
            root.doOnDetach {
                binding.playbackTimeBar.removeListener(scrubListener)
                stopObserving?.invoke()
                seekPreview?.finish(null)
            }
        }
        present(sheet)
        binding.root.requestFocus()
        return sheet
    }

    private fun setWeight(view: View, value: Long) {
        view.updateLayoutParams<LinearLayout.LayoutParams> { weight = value.toFloat() }
    }

    private fun rangeLabel(context: Context, @StringRes label: Int, seconds: Long?): String {
        val range = when (seconds) {
            null -> context.getString(R.string.series_skip_range_invalid)
            0L -> context.getString(R.string.series_skip_range_default)
            else -> context.getString(R.string.series_skip_mark_duration, SeriesSkipLabels.duration(seconds))
        }
        return context.getString(R.string.series_skip_range_label, context.getString(label), range)
    }

    private fun renderMark(button: View, title: TextView, duration: TextView, seconds: Long?) {
        val durationLabel = seconds?.let {
            button.context.getString(R.string.series_skip_mark_duration, SeriesSkipLabels.duration(it))
        }
        button.isEnabled = durationLabel != null
        duration.isVisible = durationLabel != null
        duration.text = durationLabel
        button.contentDescription = if (durationLabel != null) {
            button.context.getString(R.string.series_skip_range_label, title.text, durationLabel)
        } else title.text
    }

    private fun bindTime(minutes: EditText, seconds: EditText, totalSeconds: Long) {
        minutes.setText((totalSeconds / 60L).takeIf { it > 0L }?.toString().orEmpty())
        seconds.setText((totalSeconds % 60L).takeIf { it > 0L }?.toString()?.padStart(2, '0').orEmpty())
    }

    private fun readTime(minutes: EditText, seconds: EditText, showError: Boolean = false): Long? {
        val minutesValue = readNumber(minutes, SeriesSkipMarkers.MAX_MINUTES)
        val secondsValue = readNumber(seconds, 59L)
        if (showError) {
            minutes.error = if (minutesValue == null) minutes.context.getString(R.string.series_skip_minutes_error) else null
            seconds.error = if (secondsValue == null) seconds.context.getString(R.string.series_skip_seconds_error) else null
        }
        return if (minutesValue != null && secondsValue != null) minutesValue * 60L + secondsValue else null
    }

    private fun readNumber(field: EditText, max: Long): Long? =
        field.text.toString().trim().ifEmpty { "0" }.toLongOrNull()?.takeIf { it in 0L..max }
}
