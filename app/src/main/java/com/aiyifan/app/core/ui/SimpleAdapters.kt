package com.aiyifan.app.core.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.R
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.EpisodeTitles
import com.aiyifan.app.databinding.ItemEpisodeCardBinding
import com.aiyifan.app.databinding.ItemEpisodeNumberChipBinding

/**
 * 选集轨适配器（横向滚动）。
 *
 * 卡片两行：上行「第 N 集」+ 状态图标，下行剧名。宽度随内容自适应，
 * 由布局的 minWidth / maxWidth 夹住（见 item_episode_card.xml）。
 *
 * 形态不再按内容分叉：番剧与影视/短剧共用同一种卡片，区别只是有没有第二行。
 * 有真实剧名时卡片自然变宽，只有序号时收到最小宽——这比维护两套
 * 完全不同的布局（单列列表 / 网格）更不容易出错。
 */
class EpisodeAdapter(
    private val onClick: (Episode) -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private val items = mutableListOf<Episode>()
    private var selectedKey: String? = null
    private var downloadedKeys: Set<String>? = null
    private var originalIndices: Map<String, Int>? = null
    private var titled = false
    private var selectionEnabled = true
    private var networkLost = false

    fun setSelectionEnabled(enabled: Boolean) {
        if (selectionEnabled == enabled) return
        selectionEnabled = enabled
        notifyItemRangeChanged(0, itemCount, SelectionEnabledChanged)
    }

    /** 中途断网态：未缓存剧集以低对比度虚线框呈现，已缓存剧集标示可离线观看。 */
    fun setNetworkLost(lost: Boolean) {
        if (networkLost == lost) return
        networkLost = lost
        notifyItemRangeChanged(0, itemCount)
    }

    /** 有真实剧集标题时使用双行选集卡；否则使用紧凑纯序号横向胶囊。 */
    fun setTitled(hasTitles: Boolean) {
        if (titled == hasTitles) return
        titled = hasTitles
        notifyDataSetChanged()
    }

    fun submitList(
        episodes: List<Episode>,
        selected: Episode?,
        downloadedEpisodeKeys: Set<String>? = null,
        originalIndices: Map<String, Int>? = null,
    ) {
        val newKey = selected?.episodeKey
        val previousKey = selectedKey
        val previousDownloaded = downloadedKeys
        val previousIndices = this.originalIndices
        selectedKey = newKey
        downloadedKeys = downloadedEpisodeKeys
        this.originalIndices = originalIndices
        if (items != episodes) {
            val diff = calculateListDiff(items, episodes, sameItem = { old, new -> old.episodeKey == new.episodeKey }) { old, new ->
                val key = episodes[new].episodeKey
                val oldLabelPos = previousIndices?.get(items[old].episodeKey) ?: old
                val newLabelPos = originalIndices?.get(key) ?: new
                // The fallback episode label includes its position.
                oldLabelPos == newLabelPos && items[old] == episodes[new] &&
                    (key == previousKey) == (key == newKey) &&
                    previousDownloaded?.contains(key) == downloadedKeys?.contains(key)
            }
            items.clear()
            items.addAll(episodes)
            diff.dispatchUpdatesTo(this)
        } else if (previousKey != newKey || previousDownloaded != downloadedKeys || previousIndices != originalIndices) {
            items.forEachIndexed { index, episode ->
                val key = episode.episodeKey
                if ((key == previousKey) != (key == newKey) ||
                    previousDownloaded?.contains(key) != downloadedKeys?.contains(key) ||
                    previousIndices?.get(key) != originalIndices?.get(key)
                ) notifyItemChanged(index)
            }
        }
    }

    /** 当前集在列表中的位置；用于把轨道滚到正中。 */
    fun selectedPosition(): Int = items.indexOfFirst { it.episodeKey == selectedKey }

    override fun getItemViewType(position: Int): Int =
        if (titled) VIEW_TYPE_TITLED else VIEW_TYPE_COMPACT_NUMBER

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == VIEW_TYPE_TITLED) {
            CardHolder(ItemEpisodeCardBinding.inflate(inflater, parent, false)) { episode ->
                if (selectionEnabled) onClick(episode)
            }
        } else {
            CompactChipHolder(ItemEpisodeNumberChipBinding.inflate(inflater, parent, false)) { episode ->
                if (selectionEnabled) onClick(episode)
            }
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val episode = items[position]
        val labelPosition = originalIndices?.get(episode.episodeKey) ?: position
        val selected = episode.episodeKey == selectedKey
        val downloaded = downloadedKeys?.contains(episode.episodeKey)
        when (holder) {
            is CardHolder -> holder.bind(episode, labelPosition, selected, downloaded, titled, networkLost)
            is CompactChipHolder -> holder.bind(episode, labelPosition, selected, downloaded, networkLost)
        }
        holder.itemView.isEnabled = selectionEnabled
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty() && payloads.all { it === SelectionEnabledChanged }) {
            holder.itemView.isEnabled = selectionEnabled
        } else {
            onBindViewHolder(holder, position)
        }
    }

    override fun getItemCount(): Int = items.size

    /**
     * 轨道卡片。
     *
     * 状态同时用形状和颜色表达：当前集换强调色描边 + 播放三角，
     * 已下载换对勾 + 降为次要色。只靠颜色的话，色弱与深色模式下分不出来。
     */
    class CardHolder(
        private val binding: ItemEpisodeCardBinding,
        private val onClick: (Episode) -> Unit,
    ) : RecyclerView.ViewHolder(binding.root) {
        init {
            binding.root.attachPressFeedback(PressFeedbackTier.BUTTON)
        }

        fun bind(
            episode: Episode,
            position: Int,
            selected: Boolean,
            downloaded: Boolean?,
            titled: Boolean,
            networkLost: Boolean,
        ) {
            val ctx = binding.root.context
            val numberLabel = cardNumberLabel(episode, position)
            binding.episodeNumber.text = numberLabel

            val isCached = downloaded == true
            val isBlocked = networkLost && !isCached
            val title = episodeTitleLabel(episode)
            val showTitle = isBlocked || (titled && title.isNotEmpty())
            binding.episodeTitle.isVisible = showTitle
            binding.episodeTitle.text = if (isBlocked) ctx.getString(R.string.player_episode_uncached_offline) else title

            binding.root.isSelected = selected && !isBlocked
            binding.root.setBackgroundResource(
                if (isBlocked) R.drawable.bg_episode_card_uncached_offline else R.drawable.bg_episode_card,
            )
            binding.root.alpha = if (isBlocked) 0.46f else 1f
            // 已下载且不是当前集时才显示对勾：当前集的播放三角优先，两个图标会打架。
            val showCheck = isCached && !selected
            binding.episodeNumber.setEpisodeStatusDrawable(selected && !isBlocked, showCheck)
            binding.episodeNumber.setTextColor(
                ctx.getColor(
                    when {
                        selected && !isBlocked -> R.color.accent_text
                        isCached -> R.color.text_secondary
                        else -> R.color.text_primary
                    },
                ),
            )
            // 当前集的集号加粗；setTypeface 比 fake bold 位运算更可控
            binding.episodeNumber.setTypeface(
                null,
                if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL,
            )

            binding.root.contentDescription = buildString {
                append(numberLabel)
                if (showTitle) append("，").append(title)
                if (showCheck) append("，").append(ctx.getString(R.string.download_library_downloaded))
                if (selected) append("，").append(ctx.getString(R.string.download_episode_selected))
            }
            binding.root.setOnClickListener { onClick(episode) }
        }
    }

    class CompactChipHolder(
        private val binding: ItemEpisodeNumberChipBinding,
        private val onClick: (Episode) -> Unit,
    ) : RecyclerView.ViewHolder(binding.root) {
        init {
            binding.episodeChipRoot.attachPressFeedback(PressFeedbackTier.BUTTON)
        }

        fun bind(
            episode: Episode,
            position: Int,
            selected: Boolean,
            downloaded: Boolean?,
            networkLost: Boolean,
        ) {
            val ctx = binding.root.context
            val rawOrdinal = episodeNumberLabel(episode, position)
            val numeric = rawOrdinal.toIntOrNull()
            val compactText = if (numeric != null && numeric in 1..9) "0$numeric" else rawOrdinal
            val isCached = downloaded == true
            val isBlocked = networkLost && !isCached
            val root = binding.episodeChipRoot
            val numberView: TextView = binding.episodeChipNumber
            val statusView: TextView = binding.episodeChipStatus
            numberView.text = compactText
            root.isSelected = selected && !isBlocked
            root.setBackgroundResource(
                if (isBlocked) R.drawable.bg_episode_card_uncached_offline else R.drawable.bg_episode_card,
            )
            root.alpha = if (isBlocked) 0.46f else 1f
            val showCheck = isCached && !selected
            numberView.setEpisodeStatusDrawable(false, showCheck && !networkLost)
            numberView.setTextColor(
                ctx.getColor(
                    when {
                        selected && !isBlocked -> R.color.accent_text
                        isCached && !networkLost -> R.color.text_secondary
                        else -> R.color.text_primary
                    },
                ),
            )
            statusView.isVisible = networkLost
            if (networkLost) {
                statusView.setText(if (isCached) R.string.player_episode_cached_short else R.string.player_episode_offline_short)
                statusView.setTextColor(
                    ctx.getColor(if (isCached) R.color.accent_text else R.color.text_secondary),
                )
            }
            root.contentDescription = buildString {
                append(cardNumberLabel(episode, position))
                if (showCheck) append("，").append(ctx.getString(R.string.download_library_downloaded))
                if (selected) append("，").append(ctx.getString(R.string.download_episode_selected))
                if (isBlocked) append("，").append(ctx.getString(R.string.player_episode_uncached_offline))
            }
            root.setOnClickListener { onClick(episode) }
        }
    }

    private object SelectionEnabledChanged

    companion object {
        private const val VIEW_TYPE_TITLED = 1
        private const val VIEW_TYPE_COMPACT_NUMBER = 2

        /** 「第 1 集 初次相遇」→ 集号列显示 01；标题里没有集号时用条目位置。 */
        internal fun episodeNumberLabel(episode: Episode, position: Int? = null): String =
            EpisodeTitles.number(episode.episodeTitle, position) ?: PLACEHOLDER_ORDINAL

        /**
         * 单列里标题去掉开头的集号，避免与左侧集号列重复。
         *
         * 上游只有序号时（如「01」），剥完是空串——这里必须返回空串，
         * 不能回落成原文，否则标题列会再显示一次「01」，和集号列重复。
         */
        internal fun episodeTitleLabel(episode: Episode): String =
            EpisodeTitles.title(episode.episodeTitle)

        /** 网格里只放序号；没有集号时用条目位置，绝不拿记录 ID 兜底。 */
        internal fun cellLabel(episode: Episode, position: Int? = null): String =
            EpisodeTitles.cellLabel(episode.episodeTitle, position)

        /** 卡片上行的完整文案：「第 12 集」；占位符原样返回。 */
        internal fun cardNumberLabel(episode: Episode, position: Int? = null): String {
            val ordinal = episodeNumberLabel(episode, position)
            return if (ordinal == PLACEHOLDER_ORDINAL) ordinal else "第 $ordinal 集"
        }

        private const val PLACEHOLDER_ORDINAL = "—"
    }
}
