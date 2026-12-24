package com.aiyifan.app.feature.video

import android.app.Dialog
import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import com.aiyifan.app.R
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.ui.AppBottomSheetDialog
import com.aiyifan.app.core.ui.PressFeedbackTier
import com.aiyifan.app.core.ui.attachPressFeedback
import com.aiyifan.app.databinding.SheetVideoIntroBinding

internal object VideoIntroSheet {
    fun show(
        context: Context,
        detail: VideoDetail,
        present: (Dialog) -> Unit = Dialog::show,
    ): Dialog {
        val kind = PlayerDetailPresentation.classify(detail)
        val dialog = AppBottomSheetDialog(context)
        val binding = SheetVideoIntroBinding.inflate(LayoutInflater.from(dialog.context))
        val res = dialog.context.resources
        val density = res.displayMetrics.density
        val dp = { value: Int -> (value * density).toInt() }

        ViewCompat.setAccessibilityHeading(binding.introSheetTitle, true)
        binding.introSheetTitle.text = detail.title
        binding.introSheetSubtitle.text = subtitleFor(dialog.context, detail, kind)
        binding.introSheetClose.attachPressFeedback(PressFeedbackTier.ICON)
        binding.introSheetClose.setOnClickListener { dialog.dismiss() }

        val tags = PlayerDetailPresentation.buildTags(detail)
        binding.introTagsGroup.removeAllViews()
        tags.forEach { tag ->
            val chip = TextView(dialog.context).apply {
                text = tag
                textSize = 11f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(dialog.context.getColor(R.color.text_secondary))
                setBackgroundResource(R.drawable.bg_intro_tag_chip)
                setPadding(dp(9), dp(3), dp(9), dp(3))
                gravity = Gravity.CENTER
            }
            binding.introTagsGroup.addView(chip)
        }
        binding.introTagsGroup.isVisible = tags.isNotEmpty()

        val facts = PlayerDetailPresentation.buildIntroFacts(detail, kind)
        binding.introFactsCard.removeAllViews()
        facts.forEachIndexed { index, fact ->
            val row = LinearLayout(dialog.context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (index > 0) topMargin = dp(7)
                }
            }
            val labelView = TextView(dialog.context).apply {
                text = fact.label
                textSize = 12f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(dialog.context.getColor(R.color.text_secondary))
                layoutParams = LinearLayout.LayoutParams(dp(38), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(10)
                }
            }
            val valueView = TextView(dialog.context).apply {
                text = fact.value
                textSize = 12f
                fontFeatureSettings = "tnum"
                setTextColor(dialog.context.getColor(if (fact.accent) R.color.accent_text else R.color.text_primary))
                if (fact.accent) setTypeface(typeface, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            row.addView(labelView)
            row.addView(valueView)
            binding.introFactsCard.addView(row)
        }
        binding.introFactsCard.isVisible = facts.isNotEmpty()

        val synopsis = detail.introduce?.trim()?.takeIf(String::isNotEmpty)
        binding.introSynopsisText.text = synopsis ?: dialog.context.getString(R.string.video_intro_empty)

        dialog.setAppSheetContent(binding.root)
        present(dialog)
        return dialog
    }

    private fun subtitleFor(context: Context, detail: VideoDetail, kind: PlayerMediaKind): String {
        if (kind == PlayerMediaKind.ANIME) {
            detail.sourceOriginalTitle?.trim()?.takeIf { it.isNotEmpty() && it != detail.title }?.let { return it }
            return context.getString(R.string.video_intro_subtitle_anime)
        }
        return when (kind) {
            PlayerMediaKind.MOVIE -> context.getString(R.string.video_intro_subtitle_movie)
            PlayerMediaKind.TV -> context.getString(R.string.video_intro_subtitle_tv)
            PlayerMediaKind.SHORT_DRAMA -> context.getString(R.string.video_intro_subtitle_short_drama)
            PlayerMediaKind.ANIME -> context.getString(R.string.video_intro_subtitle_anime)
        }
    }
}
