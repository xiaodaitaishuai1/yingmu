package com.aiyifan.app.feature.download

import android.content.Context
import android.text.format.Formatter
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.R
import com.aiyifan.app.databinding.ItemDownloadBinding
import com.aiyifan.app.databinding.ItemDownloadFilmBinding
import com.aiyifan.app.core.ui.PressFeedbackTier
import com.aiyifan.app.core.ui.StaggeredEntranceAnimator
import com.aiyifan.app.core.ui.SwipeRevealCoordinator
import com.aiyifan.app.core.ui.SwipeRevealLayout
import com.aiyifan.app.core.ui.attachPressFeedback
import com.aiyifan.app.core.ui.cancelStaggeredEntrance
import com.aiyifan.app.core.ui.clipToRoundedOutline
import com.bumptech.glide.Glide
import java.io.File

internal data class DownloadRow(
    val id: String, val title: String, val subtitle: String, val status: String,
    val statusColor: Int, val size: String, val sizeColor: Int, val percent: Int, val action: Int,
    val badgeText: String, val isRunning: Boolean, val isQueued: Boolean, val isFailed: Boolean, val showPauseIcon: Boolean,
    val enabled: Boolean, val canDelete: Boolean, val poster: File?, val editing: Boolean, val selected: Boolean,
)

internal class DownloadAdapter(
    private val click: (String) -> Unit,
    private val onSwipeRemove: (String) -> Unit,
    private val longPress: (android.view.View, DownloadRow, SwipeRevealLayout) -> Unit,
) :
    ListAdapter<DownloadRow, DownloadAdapter.Holder>(object : DiffUtil.ItemCallback<DownloadRow>() {
        override fun areItemsTheSame(oldItem: DownloadRow, newItem: DownloadRow) = oldItem.id == newItem.id
        override fun areContentsTheSame(oldItem: DownloadRow, newItem: DownloadRow) = oldItem == newItem
    }) {
    private val entrance = StaggeredEntranceAnimator()
    private val swipeCoordinator = SwipeRevealCoordinator()

    class Holder(val binding: ItemDownloadBinding) : RecyclerView.ViewHolder(binding.root)

    fun closeOpenSwipe() = swipeCoordinator.closeOpen()

    override fun submitList(list: List<DownloadRow>?) {
        if (currentList.isEmpty() && !list.isNullOrEmpty()) entrance.reset()
        super.submitList(list)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemDownloadBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        binding.posterContainer.clipToRoundedOutline(parent.resources.getDimension(R.dimen.radius_sm))
        binding.actionButton.attachPressFeedback(PressFeedbackTier.ICON)
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val row = getItem(position)
        val adapterPos = holder.bindingAdapterPosition.takeIf { it >= 0 } ?: position
        with(holder.binding) {
            swipeCoordinator.bind(
                swipeLayout = swipeLayout,
                removeButton = swipeRemove.root,
                enabled = !row.editing && row.canDelete,
                onRemove = { onSwipeRemove(row.id) },
            )
            title.text = row.title
            subtitle.text = row.subtitle
            subtitle.isVisible = row.subtitle.isNotBlank()
            coverBadge.text = row.badgeText
            coverBadge.setBackgroundResource(
                when {
                    row.isFailed -> R.drawable.bg_task_badge_failed
                    row.isRunning -> R.drawable.bg_task_badge_active
                    else -> R.drawable.bg_task_badge_idle
                },
            )
            taskCard.setBackgroundResource(
                if (row.isFailed) R.drawable.bg_surface_failed else R.drawable.bg_surface_selectable,
            )
            status.text = row.status
            status.setTextColor(root.context.getColor(row.statusColor))
            size.text = row.size
            size.setTextColor(root.context.getColor(row.sizeColor))
            progress.isVisible = true
            progress.setIndicatorColor(
                root.context.getColor(
                    when {
                        row.isFailed -> R.color.destructive_text
                        row.isRunning -> R.color.accent
                        else -> R.color.text_secondary
                    },
                ),
            )
            progress.alpha = if (row.isRunning || row.isFailed) 1f else 0.65f
            progress.setProgressCompat(row.percent.coerceIn(0, 100), false)
            selection.isVisible = row.editing
            selection.isChecked = row.selected
            taskCard.isSelected = row.editing && row.selected
            actionButton.isVisible = !row.editing && row.enabled
            actionButton.setBackgroundResource(
                when {
                    row.isFailed -> R.drawable.bg_dl_retry_btn
                    row.isQueued -> R.drawable.bg_dl_start_btn
                    else -> R.drawable.bg_download_play_circle
                },
            )
            actionButton.imageTintList = android.content.res.ColorStateList.valueOf(
                root.context.getColor(
                    when {
                        row.isFailed -> R.color.destructive_text
                        row.isQueued -> R.color.text_primary
                        else -> R.color.white
                    },
                ),
            )
            actionButton.setImageResource(
                when {
                    row.isFailed -> R.drawable.ic_retry
                    row.showPauseIcon -> R.drawable.ic_pause
                    else -> R.drawable.ic_play
                },
            )
            actionButton.contentDescription = root.context.getString(row.action)
            actionButton.setOnClickListener {
                closeOpenSwipe()
                click(row.id)
            }
            taskCard.setOnClickListener {
                if (swipeCoordinator.consumeIfOpen(swipeLayout)) return@setOnClickListener
                click(row.id)
            }
            taskCard.isClickable = if (row.editing) row.canDelete else row.enabled
            taskCard.setOnLongClickListener {
                swipeCoordinator.consumeIfOpen(swipeLayout)
                longPress(taskCard, row, swipeLayout)
                true
            }
            taskCard.isLongClickable = row.canDelete
            ViewCompat.replaceAccessibilityAction(taskCard, AccessibilityActionCompat.ACTION_CLICK,
                if (!row.editing && row.enabled) root.context.getString(row.action) else null, null)
            poster.loadLocalPoster(row.poster)
            entrance.animateIfNeeded(root, adapterPos)
        }
    }

    override fun onViewRecycled(holder: Holder) {
        swipeCoordinator.recycle(holder.binding.swipeLayout)
        holder.binding.root.cancelStaggeredEntrance()
        super.onViewRecycled(holder)
    }
}

internal data class DownloadFilmRow(val film: DownloadFilm, val poster: File?, val editing: Boolean, val selected: Boolean)

internal class DownloadFilmAdapter(
    private val play: (String) -> Unit,
    private val click: (String) -> Unit,
    private val onSwipeRemove: (DownloadFilm) -> Unit,
    private val longPress: (android.view.View, DownloadFilm) -> Unit,
) : ListAdapter<DownloadFilmRow, DownloadFilmAdapter.Holder>(object : DiffUtil.ItemCallback<DownloadFilmRow>() {
    override fun areItemsTheSame(oldItem: DownloadFilmRow, newItem: DownloadFilmRow) = oldItem.film.detail.mediaKey == newItem.film.detail.mediaKey
    override fun areContentsTheSame(oldItem: DownloadFilmRow, newItem: DownloadFilmRow) = oldItem == newItem
}) {
    private val entrance = StaggeredEntranceAnimator()
    private val swipeCoordinator = SwipeRevealCoordinator()
    class Holder(val binding: ItemDownloadFilmBinding) : RecyclerView.ViewHolder(binding.root)

    fun closeOpenSwipe() = swipeCoordinator.closeOpen()

    override fun submitList(list: List<DownloadFilmRow>?) {
        if (currentList.isEmpty() && !list.isNullOrEmpty()) entrance.reset()
        super.submitList(list)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemDownloadFilmBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        binding.posterContainer.clipToRoundedOutline(parent.resources.getDimension(R.dimen.radius_sm))
        binding.playButton.attachPressFeedback(PressFeedbackTier.ICON)
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val row = getItem(position)
        val film = row.film
        val context = holder.itemView.context
        val adapterPos = holder.bindingAdapterPosition.takeIf { it >= 0 } ?: position
        with(holder.binding) {
            swipeCoordinator.bind(
                swipeLayout = swipeLayout,
                removeButton = swipeRemove.root,
                enabled = !row.editing,
                onRemove = { onSwipeRemove(film) },
            )
            title.text = film.detail.title
            meta.text = listOfNotNull(film.detail.typeName, film.detail.publishTime, film.detail.updateMsg)
                .filter { it.isNotBlank() }.joinToString(" · ")
            meta.isVisible = meta.text.isNotEmpty()
            episodeBadge.text = context.getString(R.string.download_episode_badge, film.completed.size)
            summary.text = Formatter.formatShortFileSize(context, film.totalBytes)
            poster.loadLocalPoster(row.poster)
            selection.isVisible = row.editing
            selection.isChecked = row.selected
            filmCard.isSelected = row.editing && row.selected
            filmCard.setOnClickListener {
                if (swipeCoordinator.consumeIfOpen(swipeLayout)) return@setOnClickListener
                click(film.detail.mediaKey)
            }
            filmCard.setOnLongClickListener {
                closeOpenSwipe()
                longPress(filmCard, film)
                true
            }
            playButton.isVisible = !row.editing
            playButton.setOnLongClickListener {
                closeOpenSwipe()
                longPress(filmCard, film)
                true
            }
            playButton.contentDescription = context.getString(R.string.download_play_film, film.detail.title)
            playButton.setOnClickListener {
                closeOpenSwipe()
                play(film.detail.mediaKey)
            }
            entrance.animateIfNeeded(root, adapterPos)
        }
    }

    override fun onViewRecycled(holder: Holder) {
        swipeCoordinator.recycle(holder.binding.swipeLayout)
        holder.binding.root.cancelStaggeredEntrance()
        super.onViewRecycled(holder)
    }
}

internal fun LibraryEpisodeState.label(): Int = when (this) {
    LibraryEpisodeState.DOWNLOADED -> R.string.download_library_downloaded
    LibraryEpisodeState.DOWNLOADING -> R.string.download_running
    LibraryEpisodeState.WAITING_WIFI -> R.string.download_waiting_wifi
    LibraryEpisodeState.WAITING_NETWORK -> R.string.download_waiting_network
    LibraryEpisodeState.QUEUED -> R.string.download_queued
    LibraryEpisodeState.PAUSED -> R.string.download_paused
    LibraryEpisodeState.FAILED -> R.string.download_failed
    LibraryEpisodeState.REMOVING -> R.string.download_removing
    LibraryEpisodeState.PREPARING -> R.string.download_library_preparing
}

private fun ImageView.loadLocalPoster(file: File?) {
    Glide.with(this).load(file).placeholder(R.drawable.bg_poster).error(R.drawable.bg_poster).into(this)
}

internal fun Context.dp(value: Int) = (value * resources.displayMetrics.density).toInt()
