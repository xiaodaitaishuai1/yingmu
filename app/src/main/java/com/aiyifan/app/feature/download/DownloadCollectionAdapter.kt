package com.aiyifan.app.feature.download

import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.R
import com.aiyifan.app.core.model.EpisodeTitles
import com.aiyifan.app.core.ui.StaggeredEntranceAnimator
import com.aiyifan.app.core.ui.SwipeRevealCoordinator
import com.aiyifan.app.core.ui.cancelStaggeredEntrance
import com.aiyifan.app.core.ui.clipToRoundedOutline
import com.aiyifan.app.databinding.ItemDownloadCollectionEpisodeBinding
import com.bumptech.glide.Glide
import java.io.File

private val bangumiDecimalOrdinal = Regex("""\d+\.\d+""")

internal data class DownloadCollectionRow(
    val download: LibraryDownload,
    val poster: File?,
    val watchPercent: Int?,
    val timeLabel: String?,
    val editing: Boolean,
    val selected: Boolean,
    val removing: Boolean,
)

internal class DownloadCollectionAdapter(
    private val click: (String) -> Unit,
    private val onSwipeRemove: (String) -> Unit,
    private val longPress: (View, DownloadCollectionRow) -> Boolean,
) : ListAdapter<DownloadCollectionRow, DownloadCollectionAdapter.Holder>(object : DiffUtil.ItemCallback<DownloadCollectionRow>() {
    override fun areItemsTheSame(old: DownloadCollectionRow, new: DownloadCollectionRow) = old.download.id == new.download.id
    override fun areContentsTheSame(old: DownloadCollectionRow, new: DownloadCollectionRow) = old == new
}) {
    private val entrance = StaggeredEntranceAnimator()
    private val swipeCoordinator = SwipeRevealCoordinator()

    class Holder(val binding: ItemDownloadCollectionEpisodeBinding) : RecyclerView.ViewHolder(binding.root)

    fun closeOpenSwipe() = swipeCoordinator.closeOpen()

    init {
        stateRestorationPolicy = StateRestorationPolicy.PREVENT_WHEN_EMPTY
    }

    override fun submitList(list: List<DownloadCollectionRow>?) {
        if (currentList.isEmpty() && !list.isNullOrEmpty()) entrance.reset()
        super.submitList(list)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemDownloadCollectionEpisodeBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        binding.thumbContainer.clipToRoundedOutline(parent.resources.getDimension(R.dimen.radius_sm))
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val row = getItem(position)
        val item = row.download
        with(holder.binding) {
            val context = root.context
            swipeCoordinator.bind(
                swipeLayout = swipeLayout,
                removeButton = swipeRemove.root,
                enabled = !row.editing && !row.removing,
                onRemove = { onSwipeRemove(item.id) },
            )
            val rawTitle = item.episode.episodeTitle
            val decimal = rawTitle.substringBefore(" · ").trim().takeIf(bangumiDecimalOrdinal::matches)
            val number = decimal ?: EpisodeTitles.number(rawTitle, item.order)?.trimStart('0')?.ifEmpty { "0" }
            val episodeLabel = number?.let { context.getString(R.string.episode_card_number, it) }
            val name = if (decimal != null) rawTitle.substringAfter(" · ", "")
                else EpisodeTitles.title(rawTitle).ifBlank { rawTitle.takeIf { EpisodeTitles.number(it) == null }.orEmpty() }
            episodeTitle.text = listOfNotNull(episodeLabel, name.takeIf(String::isNotBlank)).joinToString(" · ")
            val size = Formatter.formatShortFileSize(context, item.bytes.coerceAtLeast(0))
            episodeMeta.text = if (row.removing) context.getString(R.string.download_removing) else size
            episodeTimeTag.text = row.timeLabel ?: context.getString(R.string.download_collection_cached_tag)
            episodeProgress.progress = (row.watchPercent ?: 0).coerceIn(0, 100)
            episodeProgress.isVisible = (row.watchPercent ?: 0) > 0
            Glide.with(episodeThumb)
                .load(row.poster)
                .placeholder(R.drawable.bg_poster)
                .error(R.drawable.bg_poster)
                .centerCrop()
                .into(episodeThumb)
            selection.isVisible = row.editing
            selection.isChecked = row.selected
            episodeCard.isSelected = row.editing && row.selected
            episodeCard.contentDescription = "${episodeTitle.text}，${episodeMeta.text}"
            episodeCard.setOnClickListener {
                if (swipeCoordinator.consumeIfOpen(swipeLayout)) return@setOnClickListener
                click(item.id)
            }
            episodeCard.setOnLongClickListener {
                closeOpenSwipe()
                longPress(episodeCard, row)
            }
            episodeCard.isEnabled = !row.removing
            episodeCard.isLongClickable = !row.editing && !row.removing
            ViewCompat.setAccessibilityDelegate(episodeCard, object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    if (row.editing) {
                        info.className = "android.widget.CheckBox"
                        info.isCheckable = true
                        info.isChecked = row.selected
                    }
                }
            })
            ViewCompat.replaceAccessibilityAction(episodeCard, AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
                if (episodeCard.isLongClickable) context.getString(R.string.download_library_manage_title) else null, null)
        }
        val adapterPos = holder.bindingAdapterPosition
        if (adapterPos != RecyclerView.NO_POSITION) {
            entrance.animateIfNeeded(holder.binding.root, adapterPos)
        }
    }

    override fun onViewRecycled(holder: Holder) {
        swipeCoordinator.recycle(holder.binding.swipeLayout)
        holder.binding.root.cancelStaggeredEntrance()
        super.onViewRecycled(holder)
    }
}
