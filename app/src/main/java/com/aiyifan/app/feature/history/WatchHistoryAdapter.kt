package com.aiyifan.app.feature.history

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.R
import com.aiyifan.app.core.model.WatchHistory
import com.aiyifan.app.core.ui.StaggeredEntranceAnimator
import com.aiyifan.app.core.ui.SwipeRevealCoordinator
import com.aiyifan.app.core.ui.cancelStaggeredEntrance
import com.aiyifan.app.core.ui.clipToRoundedOutline
import com.aiyifan.app.databinding.ItemWatchHistoryBinding
import com.aiyifan.app.databinding.ItemWatchHistoryHeaderBinding
import com.bumptech.glide.Glide
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

internal sealed interface HistoryListItem {
    data class Header(
        val groupId: String,
        val title: String,
        val count: Int,
    ) : HistoryListItem

    data class Record(
        val record: WatchHistory,
    ) : HistoryListItem
}

internal class WatchHistoryAdapter(
    private val onOpen: (WatchHistory) -> Unit,
    private val onSwipeRemove: (WatchHistory) -> Unit,
    private val onLongPress: (View, WatchHistory) -> Unit,
) : ListAdapter<HistoryListItem, RecyclerView.ViewHolder>(DIFF) {
    private val entrance = StaggeredEntranceAnimator()
    private val swipeCoordinator = SwipeRevealCoordinator()

    override fun submitList(list: List<HistoryListItem>?) {
        if (currentList.isEmpty() && !list.isNullOrEmpty()) entrance.reset()
        super.submitList(list)
    }

    fun closeSwipe() {
        swipeCoordinator.closeOpen()
    }

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        is HistoryListItem.Header -> VIEW_TYPE_HEADER
        is HistoryListItem.Record -> VIEW_TYPE_RECORD
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_TYPE_HEADER -> HeaderHolder(ItemWatchHistoryHeaderBinding.inflate(inflater, parent, false))
            else -> RecordHolder(
                ItemWatchHistoryBinding.inflate(inflater, parent, false).apply {
                    thumbContainer.clipToRoundedOutline(root.resources.getDimension(R.dimen.radius_sm))
                },
            )
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = getItem(position)) {
            is HistoryListItem.Header -> (holder as HeaderHolder).bind(item)
            is HistoryListItem.Record -> (holder as RecordHolder).bind(item.record)
        }
        entrance.animateIfNeeded(holder.itemView, position)
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        holder.itemView.cancelStaggeredEntrance()
        if (holder is RecordHolder) {
            swipeCoordinator.recycle(holder.binding.swipeLayout)
        }
        super.onViewRecycled(holder)
    }

    private class HeaderHolder(
        private val binding: ItemWatchHistoryHeaderBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: HistoryListItem.Header) {
            binding.groupTitle.text = item.title
            binding.groupCount.text = binding.root.context.getString(R.string.history_group_count, item.count)
        }
    }

    inner class RecordHolder(
        val binding: ItemWatchHistoryBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(record: WatchHistory) {
            val context = binding.root.context
            binding.title.text = record.title
            binding.episode.text = record.episodeTitle ?: context.getString(R.string.history_episode_unknown)
            binding.timeTag.text = if (WatchProgressPresentation.completed(record.progressMs, record.durationMs)) {
                context.getString(R.string.episode_completed)
            } else {
                WatchProgressPresentation.time(record.progressMs, record.durationMs)
            }
            binding.progress.progress = WatchProgressPresentation.percent(record.progressMs, record.durationMs)
            binding.time.text = formatRelativeWatchTime(context, record.updatedAt)

            Glide.with(binding.poster)
                .load(record.coverUrl.ifBlank { null })
                .placeholder(R.color.poster_placeholder)
                .centerCrop()
                .into(binding.poster)

            swipeCoordinator.bind(
                swipeLayout = binding.swipeLayout,
                removeButton = binding.swipeRemove.root,
                enabled = true,
                onRemove = { onSwipeRemove(record) },
            )

            binding.historyCard.setOnClickListener {
                if (swipeCoordinator.consumeIfOpen(binding.swipeLayout)) return@setOnClickListener
                onOpen(record)
            }
            binding.historyCard.setOnLongClickListener {
                if (swipeCoordinator.consumeIfOpen(binding.swipeLayout)) return@setOnLongClickListener true
                onLongPress(binding.historyCard, record)
                true
            }
        }
    }

    private companion object {
        const val VIEW_TYPE_HEADER = 0
        const val VIEW_TYPE_RECORD = 1
        const val MINUTE_MS = 60_000L
        const val HOUR_MS = 3_600_000L

        val DIFF = object : DiffUtil.ItemCallback<HistoryListItem>() {
            override fun areItemsTheSame(oldItem: HistoryListItem, newItem: HistoryListItem): Boolean = when {
                oldItem is HistoryListItem.Header && newItem is HistoryListItem.Header -> oldItem.groupId == newItem.groupId
                oldItem is HistoryListItem.Record && newItem is HistoryListItem.Record -> oldItem.record.mediaKey == newItem.record.mediaKey
                else -> false
            }

            override fun areContentsTheSame(oldItem: HistoryListItem, newItem: HistoryListItem): Boolean = oldItem == newItem
        }

        fun formatRelativeWatchTime(context: Context, updatedAt: Long, nowMs: Long = System.currentTimeMillis()): String {
            if (updatedAt <= 0L) return ""
            val diff = (nowMs - updatedAt).coerceAtLeast(0L)
            if (diff < MINUTE_MS) return context.getString(R.string.history_time_just_now)
            if (diff < HOUR_MS) return context.getString(R.string.history_time_minutes_ago, (diff / MINUTE_MS).toInt())

            val todayStart = startOfDayMillis(nowMs, 0)
            val yesterdayStart = startOfDayMillis(nowMs, -1)
            val hm = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(updatedAt))
            return when {
                updatedAt >= todayStart -> context.getString(R.string.history_time_today, hm)
                updatedAt >= yesterdayStart -> context.getString(R.string.history_time_yesterday, hm)
                else -> SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(updatedAt))
            }
        }

        fun startOfDayMillis(nowMs: Long, dayOffset: Int): Long = Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (dayOffset != 0) add(Calendar.DAY_OF_YEAR, dayOffset)
        }.timeInMillis
    }
}
