package com.aiyifan.app.core.ui

import android.graphics.Typeface
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.R
import com.aiyifan.app.core.model.SearchSuggestion
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.model.VideoSummary
import com.aiyifan.app.core.model.WatchHistory
import com.aiyifan.app.databinding.ItemSearchResultBinding
import com.aiyifan.app.databinding.ItemSearchSuggestionBinding
import com.bumptech.glide.Glide

class SearchSuggestionAdapter(
    private val onClick: (SearchSuggestion) -> Unit,
) : RecyclerView.Adapter<SearchSuggestionAdapter.SuggestionViewHolder>() {
    private var items: List<SearchSuggestion> = emptyList()

    fun submitList(suggestions: List<SearchSuggestion>) {
        val updated = suggestions.toList()
        val diff = calculateListDiff(items, updated, sameItem = { old, new -> old.keyword == new.keyword })
        items = updated
        diff.dispatchUpdatesTo(this)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SuggestionViewHolder {
        val binding = ItemSearchSuggestionBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        binding.root.attachPressFeedback(PressFeedbackTier.LINK)
        return SuggestionViewHolder(binding, onClick)
    }

    override fun onBindViewHolder(holder: SuggestionViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    class SuggestionViewHolder(
        private val binding: ItemSearchSuggestionBinding,
        private val onClick: (SearchSuggestion) -> Unit,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: SearchSuggestion) {
            binding.suggestionText.text = item.keyword
            binding.root.setOnClickListener { onClick(item) }
        }
    }
}

class SearchResultAdapter(
    private var anime: Boolean = false,
    private val onClick: (VideoSummary) -> Unit,
    private val onPlayClick: (VideoSummary) -> Unit,
    private val onDownloadClick: (VideoSummary, VideoDetail?) -> Unit = { _, _ -> },
    private val onEpisodeClick: (VideoSummary, Int?) -> Unit = { video, _ -> onClick(video) },
) : RecyclerView.Adapter<SearchResultAdapter.ResultViewHolder>() {
    private var items: List<VideoSummary> = emptyList()
    private val details = mutableMapOf<String, VideoDetail>()
    private val histories = mutableMapOf<String, WatchHistory>()
    private var highlightQuery: String = ""
    private val entrance = StaggeredEntranceAnimator()

    fun setAnimeMode(anime: Boolean) {
        this.anime = anime
    }

    fun setHighlightQuery(query: String) {
        val normalized = query.trim()
        if (highlightQuery == normalized) return
        highlightQuery = normalized
        if (items.isNotEmpty()) notifyItemRangeChanged(0, items.size, PAYLOAD_REFRESH)
    }

    fun submitList(results: List<VideoSummary>) {
        val updated = results.toList()
        val isNewFeed = items.isEmpty() ||
            (updated.isNotEmpty() && items.firstOrNull()?.mediaKey != updated.firstOrNull()?.mediaKey)
        if (isNewFeed && updated.isNotEmpty()) entrance.reset()
        val diff = calculateListDiff(items, updated, sameItem = { old, new -> old.mediaKey == new.mediaKey }) { old, new ->
            items[old] == updated[new] && items[old].mediaKey !in details
        }
        items = updated
        details.clear()
        diff.dispatchUpdatesTo(this)
    }

    fun detailKeysInRange(first: Int, last: Int): List<String> {
        if (first !in items.indices || last !in items.indices || first > last) return emptyList()
        return items.subList(first, last + 1).map(VideoSummary::mediaKey)
    }

    fun updateDetails(detail: VideoDetail) {
        details[detail.mediaKey] = detail
        items.forEachIndexed { index, item ->
            if (item.mediaKey == detail.mediaKey) notifyItemChanged(index, detail)
        }
    }

    fun updateHistories(updated: Map<String, WatchHistory>) {
        if (updated == histories) return
        val changedKeys = (histories.keys + updated.keys).filter { histories[it] != updated[it] }.toSet()
        histories.clear()
        histories.putAll(updated)
        if (changedKeys.isEmpty() || items.isEmpty()) return
        items.forEachIndexed { index, item ->
            if (item.mediaKey in changedKeys) notifyItemChanged(index, PAYLOAD_REFRESH)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ResultViewHolder {
        val binding = ItemSearchResultBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        binding.posterContainer.clipToRoundedOutline(parent.resources.getDimension(R.dimen.radius_md))
        binding.resultTop.attachPressFeedback(PressFeedbackTier.CARD)
        binding.playButton.attachPressFeedback(PressFeedbackTier.BUTTON)
        binding.downloadButton.attachPressFeedback(PressFeedbackTier.BUTTON)
        return ResultViewHolder(binding, onClick, onPlayClick, onDownloadClick, onEpisodeClick)
    }

    override fun onBindViewHolder(holder: ResultViewHolder, position: Int) {
        val item = items[position]
        holder.bind(item, details[item.mediaKey], histories[item.mediaKey], highlightQuery)
        entrance.animateIfNeeded(holder.itemView, position)
    }

    override fun onViewRecycled(holder: ResultViewHolder) {
        holder.itemView.cancelStaggeredEntrance()
        super.onViewRecycled(holder)
    }

    override fun onBindViewHolder(holder: ResultViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) {
            super.onBindViewHolder(holder, position, payloads)
            return
        }
        val item = items[position]
        holder.bindDynamic(item, details[item.mediaKey], histories[item.mediaKey], highlightQuery)
    }

    override fun getItemCount(): Int = items.size

    class ResultViewHolder(
        private val binding: ItemSearchResultBinding,
        private val onClick: (VideoSummary) -> Unit,
        private val onPlayClick: (VideoSummary) -> Unit,
        private val onDownloadClick: (VideoSummary, VideoDetail?) -> Unit,
        private val onEpisodeClick: (VideoSummary, Int?) -> Unit,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: VideoSummary, detail: VideoDetail?, history: WatchHistory?, highlightQuery: String) {
            if (item.coverUrl.isBlank()) {
                binding.poster.setImageDrawable(null)
            } else {
                Glide.with(binding.poster)
                    .load(item.coverUrl)
                    .placeholder(R.color.poster_placeholder)
                    .centerCrop()
                    .into(binding.poster)
            }
            binding.resultTop.setOnClickListener { onClick(item) }
            binding.playButton.setOnClickListener { onPlayClick(item) }
            bindDynamic(item, detail, history, highlightQuery)
        }

        fun bindDynamic(item: VideoSummary, detail: VideoDetail?, history: WatchHistory?, highlightQuery: String) {
            val context = binding.root.context
            val presentation = SearchResultPresentation.from(item, detail, history)

            binding.title.text = buildHighlightedTitle(item.title, highlightQuery, context.getColor(R.color.accent_text))

            binding.posterPill.setOptionalText(presentation.posterPill.orEmpty())

            val scoreText = presentation.score?.let { context.getString(R.string.search_score_pill, it) }.orEmpty()
            binding.scorePill.setOptionalText(scoreText)
            binding.categoryPill.setOptionalText(presentation.category.orEmpty())
            binding.badgesRow.isVisible = scoreText.isNotEmpty() || !presentation.category.isNullOrBlank()

            binding.metaText.setOptionalText(presentation.metaLine)
            val desc = presentation.description.ifBlank {
                if (presentation.metaLine.isNotEmpty()) context.getString(R.string.search_desc_fallback) else ""
            }
            binding.descText.setOptionalText(desc)

            binding.playButtonLabel.text = if (presentation.watchedEpisodeNumber > 0) {
                val base = context.getString(R.string.search_continue_play)
                val ep = context.getString(R.string.search_continue_episode, presentation.watchedEpisodeNumber)
                SpannableStringBuilder(base).append(" ").apply {
                    val start = length
                    append(ep)
                    setSpan(RelativeSizeSpan(0.92f), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            } else {
                context.getString(R.string.search_play_now)
            }

            binding.downloadButton.setOnClickListener { onDownloadClick(item, detail) }

            bindEpisodeGrid(item, presentation.episodeSlots)
        }

        private fun bindEpisodeGrid(item: VideoSummary, slots: List<SearchEpisodeSlot>) {
            val container = binding.episodeGrid
            container.removeAllViews()
            container.isVisible = slots.isNotEmpty()
            if (slots.isEmpty()) return

            val context = binding.root.context
            val density = context.resources.displayMetrics.density
            val tileHeight = (36 * density).toInt()
            val gapPx = (6 * density).toInt()
            val badgePadH = (4 * density).toInt()
            val badgePadV = (1 * density).toInt()

            for (column in 0 until EPISODE_GRID_COLUMNS) {
                val lp = LinearLayout.LayoutParams(0, tileHeight, 1f).apply {
                    if (column > 0) marginStart = gapPx
                }
                val slot = slots.getOrNull(column)
                if (slot == null) {
                    container.addView(Space(context).apply { layoutParams = lp })
                    continue
                }
                val tile = FrameLayout(context).apply {
                    layoutParams = lp
                    isClickable = true
                    isFocusable = true
                    clipToPadding = false
                    setBackgroundResource(
                        if (slot is SearchEpisodeSlot.Episode && slot.current) R.drawable.bg_search_ep_tile_current
                        else R.drawable.bg_search_ep_tile,
                    )
                    attachPressFeedback(PressFeedbackTier.BUTTON)
                }
                val label = TextView(context).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.CENTER,
                    )
                    includeFontPadding = false
                    textSize = 12.5f
                    typeface = Typeface.DEFAULT_BOLD
                    when (slot) {
                        is SearchEpisodeSlot.Episode -> {
                            text = slot.number.toString()
                            setTextColor(
                                context.getColor(
                                    if (slot.current) R.color.accent_text else R.color.text_primary,
                                ),
                            )
                        }
                        SearchEpisodeSlot.Ellipsis -> {
                            text = context.getString(R.string.search_ep_ellipsis)
                            setTextColor(context.getColor(R.color.text_secondary))
                            letterSpacing = 0.08f
                        }
                    }
                }
                tile.addView(label)

                if (slot is SearchEpisodeSlot.Episode && slot.isNew) {
                    val badge = TextView(context).apply {
                        layoutParams = FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.WRAP_CONTENT,
                            FrameLayout.LayoutParams.WRAP_CONTENT,
                            Gravity.TOP or Gravity.END,
                        )
                        setBackgroundResource(R.drawable.bg_search_ep_new_badge)
                        setPadding(badgePadH, badgePadV, badgePadH, badgePadV)
                        includeFontPadding = false
                        text = context.getString(R.string.search_ep_new_badge)
                        textSize = 8.5f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(context.getColor(R.color.text_on_accent))
                    }
                    tile.addView(badge)
                }

                tile.setOnClickListener {
                    when (slot) {
                        is SearchEpisodeSlot.Episode -> onEpisodeClick(item, slot.number)
                        SearchEpisodeSlot.Ellipsis -> onEpisodeClick(item, null)
                    }
                }
                container.addView(tile)
            }
        }
    }

    private companion object {
        const val EPISODE_GRID_COLUMNS = 6
        const val PAYLOAD_REFRESH = "refresh"

        fun buildHighlightedTitle(title: String, query: String, highlightColor: Int): CharSequence {
            val ranges = highlightMatchRanges(title, query)
            if (ranges.isEmpty()) return title
            val spannable = SpannableString(title)
            for (range in ranges) {
                val endExclusive = range.last + 1
                spannable.setSpan(ForegroundColorSpan(highlightColor), range.first, endExclusive, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                spannable.setSpan(StyleSpan(Typeface.BOLD), range.first, endExclusive, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            return spannable
        }
    }
}

internal fun highlightMatchRanges(title: String, query: String): List<IntRange> {
    if (query.isBlank() || title.isBlank()) return emptyList()
    val ranges = mutableListOf<IntRange>()
    var start = title.indexOf(query, startIndex = 0, ignoreCase = true)
    while (start >= 0 && start < title.length) {
        val end = (start + query.length).coerceAtMost(title.length)
        if (end <= start) break
        ranges += start until end
        start = title.indexOf(query, startIndex = end, ignoreCase = true)
    }
    return ranges
}

private fun TextView.setOptionalText(value: String) {
    text = value
    visibility = if (value.isBlank()) View.GONE else View.VISIBLE
}
