package com.aiyifan.app.feature.home

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.appcompat.content.res.AppCompatResources
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.R
import com.aiyifan.app.core.model.WatchHistory
import com.aiyifan.app.core.ui.PeekMenuAction
import com.aiyifan.app.core.ui.PressFeedbackTier
import com.aiyifan.app.core.ui.StaggeredEntranceAnimator
import com.aiyifan.app.core.ui.attachPressFeedback
import com.aiyifan.app.core.ui.cancelStaggeredEntrance
import com.aiyifan.app.core.ui.clipToRoundedOutline
import com.aiyifan.app.core.ui.showPeekContextMenu
import com.aiyifan.app.databinding.ItemContinueCardBinding
import com.aiyifan.app.databinding.ItemContinueWatchingBinding
import com.aiyifan.app.feature.history.WatchProgressPresentation
import com.bumptech.glide.RequestManager

class ContinueWatchingAdapter(
    private val images: RequestManager,
    private val onOpen: (WatchHistory) -> Unit,
    private val onRemove: (WatchHistory) -> Unit,
    private val onAll: () -> Unit,
) : RecyclerView.Adapter<ContinueWatchingAdapter.Holder>() {
    private var records = emptyList<WatchHistory>()

    fun submitRecords(values: List<WatchHistory>) {
        if (values == records) return
        val wasEmpty = records.isEmpty()
        records = values
        when {
            wasEmpty && values.isNotEmpty() -> notifyItemInserted(0)
            !wasEmpty && values.isEmpty() -> notifyItemRemoved(0)
            values.isNotEmpty() -> notifyItemChanged(0)
        }
    }

    override fun getItemCount(): Int = if (records.isEmpty()) 0 else 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
        ItemContinueWatchingBinding.inflate(LayoutInflater.from(parent.context), parent, false),
    )

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(records)

    inner class Holder(binding: ItemContinueWatchingBinding) : RecyclerView.ViewHolder(binding.root) {
        private val cards = Cards(images, onOpen, onRemove)

        init {
            binding.records.layoutManager = LinearLayoutManager(binding.root.context, RecyclerView.HORIZONTAL, false)
            binding.records.itemAnimator = null
            binding.records.adapter = cards
            binding.allButton.attachPressFeedback(PressFeedbackTier.LINK)
            binding.allButton.setOnClickListener { onAll() }
        }

        fun bind(records: List<WatchHistory>) {
            cards.submitList(records)
        }
    }

    private class Cards(
        private val images: RequestManager,
        val onOpen: (WatchHistory) -> Unit,
        val onRemove: (WatchHistory) -> Unit,
    ) : ListAdapter<WatchHistory, Card>(object : DiffUtil.ItemCallback<WatchHistory>() {
        override fun areItemsTheSame(oldItem: WatchHistory, newItem: WatchHistory) = oldItem.mediaKey == newItem.mediaKey
        override fun areContentsTheSame(oldItem: WatchHistory, newItem: WatchHistory) = oldItem == newItem
    }) {
        private val entrance = StaggeredEntranceAnimator()

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Card(
            ItemContinueCardBinding.inflate(LayoutInflater.from(parent.context), parent, false).apply {
                root.clipToRoundedOutline()
                root.attachPressFeedback(PressFeedbackTier.CARD)
            },
        )

        override fun onBindViewHolder(holder: Card, position: Int) {
            val record = getItem(position)
            with(holder.binding) {
                title.text = record.title
                progress.progress = WatchProgressPresentation.percent(record.progressMs, record.durationMs)
                time.text = if (WatchProgressPresentation.completed(record.progressMs, record.durationMs)) {
                    root.context.getString(R.string.episode_completed)
                } else {
                    WatchProgressPresentation.compactTime(record.progressMs, record.durationMs)
                }
                images.load(record.coverUrl.ifBlank { null }).placeholder(R.color.poster_placeholder).into(poster)
                root.setOnClickListener { onOpen(record) }
                root.setOnLongClickListener {
                    showPeekContextMenu(
                        anchorCard = root,
                        actions = listOf(
                            PeekMenuAction(
                                label = root.context.getString(R.string.history_peek_continue),
                                iconRes = R.drawable.ic_play,
                                onClick = { onOpen(record) },
                            ),
                            PeekMenuAction(
                                label = root.context.getString(R.string.history_peek_delete),
                                iconRes = R.drawable.ic_trash,
                                danger = true,
                                onClick = { onRemove(record) },
                            ),
                        ),
                    )
                    true
                }
                entrance.animateIfNeeded(root, position)
            }
        }

        override fun onViewRecycled(holder: Card) {
            holder.binding.root.cancelStaggeredEntrance()
            images.clear(holder.binding.poster)
            super.onViewRecycled(holder)
        }
    }

    private class Card(val binding: ItemContinueCardBinding) : RecyclerView.ViewHolder(binding.root) {
        init {
            val size = binding.time.resources.getDimensionPixelSize(R.dimen.dp_18)
            val playIcon = AppCompatResources.getDrawable(binding.time.context, R.drawable.ic_play)?.apply {
                setBounds(0, 0, size, size)
            }
            binding.time.setCompoundDrawablesRelative(playIcon, null, null, null)
        }
    }
}
