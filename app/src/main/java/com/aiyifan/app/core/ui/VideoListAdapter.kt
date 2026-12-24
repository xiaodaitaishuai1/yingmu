package com.aiyifan.app.core.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.R
import com.aiyifan.app.core.model.FavoriteVideo
import com.aiyifan.app.core.model.VideoSummary
import com.aiyifan.app.core.model.WatchHistory
import com.aiyifan.app.databinding.ItemVideoCardBinding
import com.bumptech.glide.Glide

class VideoListAdapter(
    private val onClick: (VideoSummary) -> Unit,
) : RecyclerView.Adapter<VideoListAdapter.VideoViewHolder>() {
    private var items = emptyList<VideoSummary>()
    private val entrance = StaggeredEntranceAnimator()

    fun submitList(videos: List<VideoSummary>) {
        val updated = videos.toList()
        val isNewFeed = items.isEmpty() ||
            (updated.isNotEmpty() && items.firstOrNull()?.mediaKey != updated.firstOrNull()?.mediaKey)
        if (isNewFeed && updated.isNotEmpty()) entrance.reset()
        val diff = calculateListDiff(items, updated, sameItem = { old, new -> old.mediaKey == new.mediaKey })
        items = updated
        diff.dispatchUpdatesTo(this)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VideoViewHolder {
        val binding = ItemVideoCardBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        // 圆角海报靠代码裁剪：XML 的 android:clipToOutline 在 minSdk 24 上不生效
        binding.poster.clipToRoundedOutline()
        binding.root.attachPressFeedback(PressFeedbackTier.CARD)
        binding.playButton.attachPressFeedback(PressFeedbackTier.BUTTON)
        return VideoViewHolder(binding, onClick)
    }

    override fun onBindViewHolder(holder: VideoViewHolder, position: Int) {
        holder.bind(items[position])
        entrance.animateIfNeeded(holder.itemView, position)
    }

    override fun onViewRecycled(holder: VideoViewHolder) {
        holder.itemView.cancelStaggeredEntrance()
        super.onViewRecycled(holder)
    }

    override fun getItemCount(): Int = items.size

    class VideoViewHolder(
        private val binding: ItemVideoCardBinding,
        private val onClick: (VideoSummary) -> Unit,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(video: VideoSummary) {
            if (video.coverUrl.isBlank()) {
                Glide.with(binding.poster).clear(binding.poster)
            } else {
                Glide.with(binding.poster)
                    .load(video.coverUrl)
                    .centerCrop()
                    .into(binding.poster)
            }
            binding.title.text = video.title
            binding.meta.text = listOfNotNull(video.year, video.area, video.updateStatus).joinToString(" / ")
            binding.score.text = binding.root.context.getString(
                R.string.video_score_and_play_count,
                video.score ?: "-",
                video.playCount.toString(),
            )
            binding.root.setOnClickListener { onClick(video) }
            binding.playButton.setOnClickListener { onClick(video) }
        }
    }
}

fun WatchHistory.toVideoSummary(): VideoSummary =
    VideoSummary(
        mediaKey = mediaKey,
        title = title,
        coverUrl = coverUrl,
        videoType = videoType,
        updateStatus = "观看至 ${progressMs / 1000}s",
    )

fun FavoriteVideo.toVideoSummary(): VideoSummary =
    VideoSummary(
        mediaKey = mediaKey,
        title = title,
        coverUrl = coverUrl,
        videoType = videoType,
        updateStatus = "已收藏",
    )
