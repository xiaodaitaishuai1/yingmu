package com.aiyifan.app.feature.video

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.R
import com.aiyifan.app.core.model.VideoSummary
import com.aiyifan.app.core.ui.PressFeedbackTier
import com.aiyifan.app.core.ui.StaggeredEntranceAnimator
import com.aiyifan.app.core.ui.attachPressFeedback
import com.aiyifan.app.core.ui.cancelStaggeredEntrance
import com.aiyifan.app.core.ui.clipToRoundedOutline
import com.aiyifan.app.databinding.ItemRelatedSeriesVideoBinding
import com.bumptech.glide.RequestManager

internal class RelatedSeriesAdapter(
    private val images: RequestManager,
    private val onOpen: (VideoSummary) -> Unit,
) : ListAdapter<VideoSummary, RelatedSeriesAdapter.Holder>(DiffCallback) {

    private val entrance = StaggeredEntranceAnimator()

    class Holder(val binding: ItemRelatedSeriesVideoBinding) : RecyclerView.ViewHolder(binding.root)

    override fun submitList(list: List<VideoSummary>?) {
        val isNewFeed = currentList.isEmpty() ||
            (!list.isNullOrEmpty() && currentList.firstOrNull()?.mediaKey != list.firstOrNull()?.mediaKey)
        if (isNewFeed && !list.isNullOrEmpty()) entrance.reset()
        super.submitList(list)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemRelatedSeriesVideoBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        binding.seriesCardPoster.clipToRoundedOutline()
        binding.root.attachPressFeedback(PressFeedbackTier.CARD)
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = getItem(position)
        with(holder.binding) {
            seriesCardTitle.text = item.title
            val rating = item.score?.trim()
                ?.takeIf { it.toDoubleOrNull()?.let { v -> v > 0 && v <= 10 } == true }
            seriesCardScoreBadge.text = rating?.let { "★ $it" }.orEmpty()
            seriesCardScoreBadge.isVisible = rating != null

            val relation = item.updateStatus?.trim().orEmpty()
            seriesCardRelationBadge.text = relation
            seriesCardRelationBadge.isVisible = relation.isNotEmpty()

            val year = item.releaseDate?.take(4)?.takeIf(YEAR_PREFIX::matches) ?: item.year
            val kindText = item.contentType?.substringBefore('·')?.trim()
                ?.takeIf(String::isNotEmpty)
                ?: item.mediaType?.trim()
            val caption = listOfNotNull(year, kindText).filter(String::isNotBlank).joinToString(" · ")
            seriesCardMeta.text = caption
            seriesCardMeta.isVisible = caption.isNotEmpty()

            images.load(item.coverUrl.ifBlank { null })
                .placeholder(R.drawable.bg_poster)
                .error(R.drawable.bg_poster)
                .centerCrop()
                .into(seriesCardPoster)

            root.setOnClickListener { onOpen(item) }
            entrance.animateIfNeeded(root, position)
        }
    }

    override fun onViewRecycled(holder: Holder) {
        holder.binding.root.cancelStaggeredEntrance()
        images.clear(holder.binding.seriesCardPoster)
        super.onViewRecycled(holder)
    }

    private object DiffCallback : DiffUtil.ItemCallback<VideoSummary>() {
        override fun areItemsTheSame(oldItem: VideoSummary, newItem: VideoSummary): Boolean =
            oldItem.mediaKey == newItem.mediaKey

        override fun areContentsTheSame(oldItem: VideoSummary, newItem: VideoSummary): Boolean =
            oldItem == newItem
    }

    private companion object {
        val YEAR_PREFIX = Regex("""\d{4}""")
    }
}
