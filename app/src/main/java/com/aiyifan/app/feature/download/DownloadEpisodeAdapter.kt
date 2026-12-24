package com.aiyifan.app.feature.download

import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.R
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.ui.EpisodeAdapter
import com.aiyifan.app.databinding.ItemDownloadEpisodeBinding
import com.aiyifan.app.databinding.ItemDownloadEpisodeRowBinding

/**
 * 下载弹窗的选集列表：有真实剧名用单列，只有序号用网格。
 *
 * 与详情页共用同一套条目布局与标签解析（[EpisodeAdapter]），区别只在勾选状态：
 * 详情页是「点一下就播放」，这里是「点一下切换选中」。
 */
internal class EpisodeGridAdapter(
    private val episodes: List<Episode>,
    private val toggle: (String) -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private data class Row(
        val checked: Boolean,
        val existingStatus: Int?,
        val unavailable: Boolean,
        val enabled: Boolean,
    )
    private var rows = episodes.map { Row(false, null, false, false) }

    /** 有真实剧名时弹窗也用单列，与详情页同一套规则。 */
    fun setTitled(hasTitles: Boolean) {
        if (titled == hasTitles) return
        titled = hasTitles
        notifyItemRangeChanged(0, itemCount)
    }

    private var titled = false

    private companion object {
        /** 已下载行整体压暗，与可选行拉开差距；仍保持可读。 */
        const val DOWNLOADED_ALPHA = 0.55f
        const val TYPE_CELL = 0
        const val TYPE_ROW = 1
    }

    fun submitState(
        selected: Set<String>,
        existing: Map<String, Int>,
        loaded: Boolean,
        unavailable: Set<String> = emptySet(),
    ) {
        val updated = episodes.map { episode ->
            val key = episode.episodeKey
            val isDownloaded = key in existing
            val isUnavailable = !isDownloaded && key in unavailable
            val canSelect = loaded && !isDownloaded && !isUnavailable
            Row(
                checked = canSelect && key in selected,
                existingStatus = existing[key],
                unavailable = isUnavailable,
                enabled = canSelect,
            )
        }
        val previous = rows
        rows = updated
        updated.indices.filter { previous[it] != updated[it] }.forEach { notifyItemChanged(it) }
    }

    override fun getItemViewType(position: Int): Int = if (titled) TYPE_ROW else TYPE_CELL

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_ROW) {
            RowHolder(ItemDownloadEpisodeRowBinding.inflate(inflater, parent, false).root, toggle)
        } else {
            CellHolder(ItemDownloadEpisodeBinding.inflate(inflater, parent, false), toggle)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val episode = episodes[position]
        val row = rows[position]
        when (holder) {
            is RowHolder -> holder.bind(
                episode = episode,
                position = position,
                checked = row.checked,
                enabled = row.enabled,
                downloaded = row.existingStatus != null,
                unavailable = row.unavailable,
            )
            is CellHolder -> holder.bind(
                episode = episode,
                position = position,
                checked = row.checked,
                enabled = row.enabled,
                downloaded = row.existingStatus != null,
                unavailable = row.unavailable,
            )
        }
    }

    override fun getItemCount() = episodes.size

    /** 单列条目：标题独占宽度，集号与状态退为辅助信息。 */
    class RowHolder(
        root: ViewGroup,
        private val toggle: (String) -> Unit,
    ) : RecyclerView.ViewHolder(root) {
        private val binding = ItemDownloadEpisodeRowBinding.bind(root)
        fun bind(
            episode: Episode,
            position: Int,
            checked: Boolean,
            enabled: Boolean,
            downloaded: Boolean,
            unavailable: Boolean,
        ) {
            val context = binding.root.context
            val dimmed = downloaded || unavailable
            val activeChecked = checked && !dimmed
            binding.root.isEnabled = enabled
            binding.root.isSelected = activeChecked
            binding.checkBox.isVisible = !dimmed
            binding.checkMark.isVisible = activeChecked
            binding.downloadedMark.isVisible = downloaded
            binding.downloadedTag.isVisible = downloaded
            binding.episodeState.isVisible = unavailable
            if (unavailable) binding.episodeState.setText(R.string.anime_download_episode_unavailable)
            binding.checkBox.setBackgroundResource(
                if (activeChecked) R.drawable.bg_download_checkbox_checked else R.drawable.bg_download_checkbox,
            )
            binding.root.setCardBackgroundColor(
                ContextCompat.getColor(
                    context,
                    if (activeChecked) R.color.episode_card_current_bg else R.color.chip_bg,
                ),
            )
            binding.root.strokeColor = ContextCompat.getColor(
                context,
                if (activeChecked) R.color.accent else R.color.outline,
            )
            // Name the state for screen readers; sighted users read it from the shapes above.
            binding.root.contentDescription = "${episode.episodeTitle}，${context.getString(
                when {
                    downloaded -> R.string.download_library_downloaded
                    unavailable -> R.string.anime_download_episode_unavailable
                    activeChecked -> R.string.download_episode_selected
                    else -> R.string.download_episode_available
                },
            )}"
            // 单列条目的集号列在布局里默认隐藏（网格形态不用它），这里要显式打开。
            binding.episodeNumber.isVisible = true
            binding.episodeNumber.text = EpisodeAdapter.episodeNumberLabel(episode, position)
            binding.episodeTitle.text = EpisodeAdapter.episodeTitleLabel(episode)
            val titleColor = ContextCompat.getColor(
                context,
                when {
                    dimmed -> R.color.text_secondary
                    activeChecked -> R.color.accent_text
                    else -> R.color.text_primary
                },
            )
            binding.episodeNumber.setTextColor(
                ContextCompat.getColor(
                    context,
                    if (activeChecked) R.color.accent_text else R.color.text_secondary,
                ),
            )
            binding.episodeTitle.setTextColor(titleColor)
            binding.episodeTitle.setTypeface(null, if (activeChecked) Typeface.BOLD else Typeface.NORMAL)
            binding.root.alpha = if (dimmed) DOWNLOADED_ALPHA else 1f
            binding.root.setOnClickListener {
                if (enabled) toggle(episode.episodeKey)
            }
        }
    }

    /** 网格条目：只有序号，颜色与描边和选集弹窗保持一致，已选时同时显示右上角勾选角标。 */
    class CellHolder(
        private val binding: ItemDownloadEpisodeBinding,
        private val toggle: (String) -> Unit,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(
            episode: Episode,
            position: Int,
            checked: Boolean,
            enabled: Boolean,
            downloaded: Boolean,
            unavailable: Boolean,
        ) {
            val context = binding.root.context
            val dimmed = downloaded || unavailable
            val activeChecked = checked && !dimmed
            binding.episodeTitle.text = EpisodeAdapter.cellLabel(episode, position)
            binding.episodeTitle.isSelected = activeChecked
            binding.root.isChecked = activeChecked
            binding.root.isSelected = activeChecked
            binding.root.setCardBackgroundColor(
                ContextCompat.getColor(
                    context,
                    if (activeChecked) R.color.episode_card_current_bg else R.color.chip_bg,
                ),
            )
            binding.root.strokeColor = ContextCompat.getColor(
                context,
                if (activeChecked) R.color.accent else R.color.outline,
            )
            binding.episodeTitle.setTextColor(
                ContextCompat.getColor(
                    context,
                    when {
                        dimmed -> R.color.text_secondary
                        activeChecked -> R.color.accent_text
                        else -> R.color.text_primary
                    },
                ),
            )
            binding.episodeTitle.setTypeface(null, if (activeChecked) Typeface.BOLD else Typeface.NORMAL)
            binding.episodeDownloaded.isVisible = downloaded
            binding.episodeState.isVisible = unavailable
            if (unavailable) binding.episodeState.setText(R.string.anime_download_episode_unavailable)
            binding.root.alpha = if (dimmed) DOWNLOADED_ALPHA else 1f
            binding.root.isEnabled = enabled
            binding.root.contentDescription = buildString {
                append(episode.episodeTitle)
                when {
                    downloaded -> append("，").append(context.getString(R.string.download_library_downloaded))
                    unavailable -> append("，").append(context.getString(R.string.anime_download_episode_unavailable))
                    activeChecked -> append("，").append(context.getString(R.string.download_episode_selected))
                }
            }
            binding.root.setOnClickListener {
                if (enabled) toggle(episode.episodeKey)
            }
        }
    }
}
