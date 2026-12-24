package com.aiyifan.app.feature.navigation

import android.content.Context
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.isNotEmpty
import com.aiyifan.app.R
import com.aiyifan.app.core.data.anime.ANIME_GENRE_CATEGORIES
import com.aiyifan.app.core.data.anime.AnimeBrowseQuery
import com.aiyifan.app.core.ui.AppBottomSheetDialog
import com.aiyifan.app.core.ui.FadingHorizontalScrollView
import com.aiyifan.app.core.ui.catalogChip
import com.aiyifan.app.databinding.ViewCatalogFilterActionsBinding
import java.util.Calendar

internal class CatalogFilterSheet<T>(
    private val context: Context,
    private val initial: T,
    private val reset: T,
    private val onApply: (T) -> Unit,
) {
    private val dialog = AppBottomSheetDialog(context)
    private val padding = context.resources.getDimensionPixelSize(R.dimen.dp_16)
    private val groupSpacing = context.resources.getDimensionPixelSize(R.dimen.dp_8)
    private val groups = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private var draft = initial
    private val refreshers = mutableListOf<(Boolean) -> Unit>()

    fun <V> row(title: Int, options: List<Pair<V, String>>, value: (T) -> V, update: (T, V) -> T,
                enabled: (T) -> Boolean = { true }) {
        val group = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        group.addView(TextView(context).apply {
            setText(title)
            textSize = 14f
            setTextColor(context.getColor(R.color.text_primary))
            ViewCompat.setAccessibilityHeading(this, true)
        })
        val scroll = FadingHorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val choices = LinearLayout(context)
        scroll.addView(choices, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        group.addView(scroll)
        groups.addView(group, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            if (groups.isNotEmpty()) topMargin = groupSpacing
        })
        val chips = options.map { (option, label) ->
            context.catalogChip(label) {
                draft = update(draft, option)
                refreshers.forEach { refresh -> refresh(false) }
                scroll.smoothCenterChild(it)
            }.also(choices::addView)
        }
        refreshers += { center ->
            group.visibility = if (enabled(draft)) View.VISIBLE else View.GONE
            options.indices.forEach { index ->
                val selected = options[index].first == value(draft)
                chips[index].isSelected = selected
                if (center && selected) scroll.post { scroll.smoothCenterChild(chips[index]) }
            }
        }
    }

    fun show() {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, padding)
        }
        container.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply {
                setText(R.string.catalog_filter)
                textSize = 20f
                setTextColor(context.getColor(R.color.text_primary))
                ViewCompat.setAccessibilityHeading(this, true)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val size = context.resources.getDimensionPixelSize(R.dimen.dp_48)
            addView(ImageButton(context).apply {
                setImageResource(R.drawable.ic_close)
                setColorFilter(context.getColor(R.color.text_primary))
                contentDescription = context.getString(android.R.string.cancel)
                val ripple = android.util.TypedValue()
                if (context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)) {
                    setBackgroundResource(ripple.resourceId)
                }
                setOnClickListener { dialog.dismiss() }
            }, LinearLayout.LayoutParams(size, size))
        })
        container.addView(androidx.core.widget.NestedScrollView(context).apply { addView(groups) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        container.addView(ViewCatalogFilterActionsBinding.inflate(LayoutInflater.from(context), container, false).apply {
            resetFilters.setOnClickListener {
                draft = reset
                refreshers.forEach { it(true) }
            }
            applyFilters.setOnClickListener {
                val selection = draft
                dialog.dismissAfter { onApply(selection) }
            }
        }.root)
        dialog.setAppSheetContent(container)
        dialog.show()
        refreshers.forEach { it(true) }
    }
}

internal fun Context.showAnimeBrowseFilters(query: AnimeBrowseQuery, onApply: (AnimeBrowseQuery) -> Unit) {
    val sheet = CatalogFilterSheet(this, query, AnimeBrowseQuery(sort = query.sort), onApply)
    val currentYear = Calendar.getInstance().get(Calendar.YEAR)
    val all = getString(R.string.catalog_all)
    sheet.row(R.string.catalog_year, numberChoices(currentYear + 1 downTo 1960, R.string.catalog_year_value),
        AnimeBrowseQuery::year, { state, year -> state.copy(year = year, season = state.season?.takeIf { year != null }) })
    sheet.row(R.string.catalog_season, numberChoices(1..4, R.string.catalog_season_value),
        AnimeBrowseQuery::season, { state, season -> state.copy(season = season) }, { it.year != null })
    sheet.row(R.string.catalog_minimum_score, numberChoices(7..9, R.string.catalog_minimum_score_value),
        AnimeBrowseQuery::minimumScore, { state, score -> state.copy(minimumScore = score) })
    sheet.row(R.string.catalog_genre, listOf(null to all) + ANIME_GENRE_CATEGORIES.map { it to it },
        AnimeBrowseQuery::genre, { state, genre -> state.copy(genre = genre) })
    sheet.show()
}

internal fun Context.numberChoices(values: Iterable<Int>, label: Int): List<Pair<Int?, String>> =
    listOf(null to getString(R.string.catalog_all)) + values.map { it to getString(label, it) }
