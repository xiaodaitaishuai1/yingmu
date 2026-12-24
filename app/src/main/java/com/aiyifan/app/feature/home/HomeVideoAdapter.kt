package com.aiyifan.app.feature.home

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.R
import com.aiyifan.app.core.data.withReleaseDate
import com.aiyifan.app.core.model.VideoSummary
import com.aiyifan.app.databinding.ItemHomeLoadingBinding
import com.aiyifan.app.databinding.ItemHomeVideoBinding
import com.aiyifan.app.core.ui.PressFeedbackTier
import com.aiyifan.app.core.ui.StaggeredEntranceAnimator
import com.aiyifan.app.core.ui.attachPressFeedback
import com.aiyifan.app.core.ui.bindPosterCaption
import com.aiyifan.app.core.ui.calculateListDiff
import com.aiyifan.app.core.ui.cancelStaggeredEntrance
import com.aiyifan.app.core.ui.clipToRoundedOutline
import com.bumptech.glide.RequestManager
import com.bumptech.glide.Priority
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions

class HomeVideoAdapter(
    private val images: RequestManager,
    private val onClick: (VideoSummary) -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private val items = mutableListOf<HomeFeedItem>()
    private var videos = emptyList<VideoSummary>()
    private var isLoadingMore = false
    private val entrance = StaggeredEntranceAnimator()

    fun resetEntrance() {
        entrance.reset()
    }

    fun isVideoCard(holder: RecyclerView.ViewHolder): Boolean = holder is CardViewHolder

    fun submitList(videos: List<VideoSummary>) {
        val isNewFeed = this.videos.isEmpty() ||
            (videos.isNotEmpty() && this.videos.firstOrNull()?.mediaKey != videos.firstOrNull()?.mediaKey)
        if (isNewFeed && videos.isNotEmpty()) entrance.reset()
        this.videos = videos
        isLoadingMore = false
        rebuildItems()
    }

    internal fun updateReleaseDates(dates: Map<String, String>) {
        videos = videos.mapIndexed { index, video ->
            val updated = video.withReleaseDate(dates)
            if (updated !== video) {
                items[index] = HomeFeedItem.Card(updated)
                notifyItemChanged(index, RELEASE_DATE_PAYLOAD)
            }
            updated
        }
    }

    fun setLoadMoreLoading(isLoading: Boolean) {
        if (isLoadingMore == isLoading) return
        isLoadingMore = isLoading
        rebuildItems()
    }

    private fun rebuildItems() {
        val updated = buildList {
            addAll(videos.map(HomeFeedItem::Card))
            if (videos.isNotEmpty() && isLoadingMore) add(HomeFeedItem.Loading)
        }
        val diff = calculateListDiff(items, updated, sameItem = { old, new ->
            if (old is HomeFeedItem.Card && new is HomeFeedItem.Card) old.video.mediaKey == new.video.mediaKey
            else old == new
        }) { old, new ->
            items[old] == updated[new] && (old < HIGH_PRIORITY_ITEM_COUNT) == (new < HIGH_PRIORITY_ITEM_COUNT)
        }
        items.clear()
        items.addAll(updated)
        diff.dispatchUpdatesTo(this)
    }

    fun spanSizeAt(position: Int, spanCount: Int): Int = when (items.getOrNull(position)) {
        is HomeFeedItem.Card -> 1
        else -> spanCount
    }

    override fun getItemViewType(position: Int): Int = when (items[position]) {
        is HomeFeedItem.Card -> CARD_VIEW_TYPE
        HomeFeedItem.Loading -> LOADING_VIEW_TYPE
        is HomeFeedItem.Banner -> error("Banner belongs to HomeBannerAdapter")
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder = when (viewType) {
        CARD_VIEW_TYPE -> {
            val binding = ItemHomeVideoBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            // 圆角海报靠代码裁剪：XML 的 android:clipToOutline 在 minSdk 24 上不生效
            binding.cardPoster.clipToRoundedOutline()
            binding.root.attachPressFeedback(PressFeedbackTier.CARD)
            CardViewHolder(images, binding, onClick)
        }
        LOADING_VIEW_TYPE -> LoadingViewHolder(
            ItemHomeLoadingBinding.inflate(LayoutInflater.from(parent.context), parent, false),
        )
        else -> error("Unknown home view type: $viewType")
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (holder) {
            is CardViewHolder -> {
                holder.bind(
                    (items[position] as HomeFeedItem.Card).video,
                    isHighPriority = position < HIGH_PRIORITY_ITEM_COUNT,
                )
                entrance.animateIfNeeded(holder.itemView, position)
            }
            is LoadingViewHolder -> Unit
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (holder is CardViewHolder && RELEASE_DATE_PAYLOAD in payloads) {
            holder.bindCaption((items[position] as HomeFeedItem.Card).video)
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    override fun getItemCount(): Int = items.size

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        holder.itemView.cancelStaggeredEntrance()
        if (holder is CardViewHolder) holder.recycle()
        super.onViewRecycled(holder)
    }

    private class CardViewHolder(
        private val images: RequestManager,
        private val binding: ItemHomeVideoBinding,
        private val onClick: (VideoSummary) -> Unit,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(video: VideoSummary, isHighPriority: Boolean) {
            bindCardPoster(binding.cardPoster, video.coverUrl, isHighPriority, images)
            bindCaption(video)
            binding.root.setOnClickListener { onClick(video) }
        }

        fun bindCaption(video: VideoSummary) = binding.bindPosterCaption(video)

        fun recycle() {
            binding.cardPoster.tag = null
            images.clear(binding.cardPoster)
        }
    }

    private class LoadingViewHolder(binding: ItemHomeLoadingBinding) : RecyclerView.ViewHolder(binding.root)

    private companion object {
        const val CARD_VIEW_TYPE = 2
        const val LOADING_VIEW_TYPE = 3
        const val RELEASE_DATE_PAYLOAD = "release_date"
        const val HIGH_PRIORITY_ITEM_COUNT = 6

        fun bindCardPoster(view: android.widget.ImageView, coverUrl: String, isHighPriority: Boolean, images: RequestManager) =
            bindPoster(view, coverUrl, images, isHighPriority, HomePosterSizePolicy::card)

        private fun bindPoster(
            view: android.widget.ImageView,
            coverUrl: String,
            images: RequestManager,
            isHighPriority: Boolean,
            sizeForWidth: (Int) -> HomeImageSize,
        ) {
            if (!canLoadPoster(view)) return
            view.tag = coverUrl
            if (coverUrl.isBlank()) {
                images.clear(view)
            } else {
                view.post {
                    if (view.tag != coverUrl || !canLoadPoster(view)) return@post
                    val size = sizeForWidth(view.width)
                    images
                        .load(coverUrl)
                        .placeholder(R.drawable.bg_poster)
                        .error(R.drawable.bg_poster)
                        .diskCacheStrategy(DiskCacheStrategy.ALL)
                        .priority(if (isHighPriority) Priority.HIGH else Priority.NORMAL)
                        .override(size.width, size.height)
                        .transition(DrawableTransitionOptions.withCrossFade(160))
                        .centerCrop()
                        .into(view)
                }
            }
        }

        private fun canLoadPoster(view: View): Boolean {
            var context = view.context
            while (context is android.content.ContextWrapper) {
                if (context is android.app.Activity) return !context.isDestroyed && !context.isFinishing
                val base = context.baseContext
                if (base === context) break
                context = base
            }
            return true
        }
    }
}
