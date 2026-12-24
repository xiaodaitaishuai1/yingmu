package com.aiyifan.app.core.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.R
import com.aiyifan.app.core.model.VideoSummary
import com.aiyifan.app.databinding.ItemHomeVideoBinding
import com.bumptech.glide.RequestManager

internal fun ItemHomeVideoBinding.bindPosterCaption(
    title: String,
    date: String?,
    type: String?,
    score: String?,
    fallback: String? = null,
) {
    cardTitle.text = title
    val rating = score?.trim()?.takeIf { it.toDoubleOrNull()?.let { value -> value > 0 && value <= 10 } == true }
    cardScoreBadge.text = rating?.let { "★ $it" }.orEmpty()
    cardScoreBadge.isVisible = rating != null

    val statusText = fallback?.trim().orEmpty()
    cardStatusBadge.text = statusText
    cardStatusBadge.isVisible = statusText.isNotBlank()

    val parts = listOfNotNull(date, type).filter(String::isNotBlank)
    val caption = parts.joinToString(" · ")
    cardMeta.text = caption
    cardMeta.isVisible = caption.isNotBlank()
}

internal fun ItemHomeVideoBinding.bindPosterCaption(video: VideoSummary, typeFallback: String? = null) {
    bindPosterCaption(
        title = video.title,
        date = video.releaseDate?.take(4)?.takeIf { YEAR_PREFIX.matches(it) } ?: video.year,
        type = video.contentType?.substringBefore('·') ?: video.mediaType ?: typeFallback,
        score = video.score,
        fallback = video.updateStatus,
    )
}

private val YEAR_PREFIX = Regex("""\d{4}""")

internal class VideoPosterAdapter(
    private val images: RequestManager,
    private val typeFallback: String? = null,
    private val onOpen: (VideoSummary) -> Unit,
) : ListAdapter<VideoSummary, VideoPosterAdapter.Holder>(object : DiffUtil.ItemCallback<VideoSummary>() {
    override fun areItemsTheSame(oldItem: VideoSummary, newItem: VideoSummary) = oldItem.mediaKey == newItem.mediaKey
    override fun areContentsTheSame(oldItem: VideoSummary, newItem: VideoSummary) = oldItem == newItem
}) {
    private val entrance = StaggeredEntranceAnimator()

    class Holder(val binding: ItemHomeVideoBinding) : RecyclerView.ViewHolder(binding.root)

    override fun submitList(list: List<VideoSummary>?) {
        val isNewFeed = currentList.isEmpty() ||
            (!list.isNullOrEmpty() && currentList.firstOrNull()?.mediaKey != list.firstOrNull()?.mediaKey)
        if (isNewFeed && !list.isNullOrEmpty()) entrance.reset()
        super.submitList(list)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemHomeVideoBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        binding.cardPoster.clipToRoundedOutline()
        binding.root.attachPressFeedback(PressFeedbackTier.CARD)
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val video = getItem(position)
        with(holder.binding) {
            bindPosterCaption(video, typeFallback)
            images.load(video.coverUrl.ifBlank { null }).placeholder(R.drawable.bg_poster)
                .error(R.drawable.bg_poster).centerCrop().into(cardPoster)
            root.setOnClickListener { onOpen(video) }
            entrance.animateIfNeeded(root, position)
        }
    }

    override fun onViewRecycled(holder: Holder) {
        holder.binding.root.cancelStaggeredEntrance()
        images.clear(holder.binding.cardPoster)
        super.onViewRecycled(holder)
    }
}
