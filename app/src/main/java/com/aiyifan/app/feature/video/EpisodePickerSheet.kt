package com.aiyifan.app.feature.video

import android.app.Dialog
import android.content.Context
import android.view.Gravity
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.R
import com.aiyifan.app.core.data.anime.isAnimeKey
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.ui.EpisodeAdapter
import com.aiyifan.app.core.ui.PressFeedbackTier
import com.aiyifan.app.core.ui.attachPressFeedback
import com.aiyifan.app.core.ui.setEpisodeStatusDrawable
import com.aiyifan.app.core.ui.AppBottomSheetDialog
import com.aiyifan.app.databinding.SheetEpisodePickerBinding
import androidx.core.view.doOnLayout

/**
 * 全部集数弹窗：一次看全，点一集就切过去。
 *
 * 横向轨的代价是集数一多就要滑很久，所以详情页保留这个出口。
 *
 * 列数按弹窗真实宽度算，不按屏幕宽度——平板上弹窗限宽 640dp，
 * 用屏幕宽度会多算出一倍的列。
 */
internal object EpisodePickerSheet {

    fun show(
        context: Context,
        detail: VideoDetail,
        currentEpisode: Episode?,
        downloadedKeys: Set<String>,
        sidePanel: PlayerSidePanel? = null,
        offlineOnly: Boolean = false,
        networkLost: Boolean = false,
        present: (Dialog) -> Unit = Dialog::show,
        onSelect: (Episode) -> Boolean,
    ): Dialog {
        val sheet = if (sidePanel == null) AppBottomSheetDialog(context) else null
        val dialog = sidePanel ?: requireNotNull(sheet)
        val sideways = sidePanel != null
        val binding = SheetEpisodePickerBinding.inflate(LayoutInflater.from(sidePanel?.contentContext ?: dialog.context))
        val episodes = if (offlineOnly) {
            detail.episodes.filter { it.episodeKey in downloadedKeys }.ifEmpty { detail.episodes }
        } else {
            detail.episodes
        }
        val originalIndices = detail.episodes.withIndex().associate { it.value.episodeKey to it.index }
        val titled = detail.hasTitledEpisodes
        fun maxColumns() = EpisodePickerLayout.maxColumns(
            binding.root.resources.configuration.smallestScreenWidthDp, titled, detail.mediaKey.isAnimeKey(),
        )

        binding.title.text = context.getString(
            if (offlineOnly) R.string.player_offline_episodes_picker_title else R.string.episode_picker_title,
            episodes.size,
        )
        binding.subtitle.text = listOfNotNull(detail.title, detail.updateMsg).filter { it.isNotBlank() }.joinToString(" · ")
        binding.meta.text = if (offlineOnly) {
            context.getString(R.string.player_offline_episodes_picker_meta, episodes.size)
        } else {
            context.getString(
                R.string.episode_picker_meta,
                episodes.size,
                episodes.count { it.episodeKey in downloadedKeys },
            )
        }
        if (sideways) {
            binding.handle.isVisible = false
            binding.meta.isVisible = false
            binding.closeButton.isVisible = false
            binding.subtitle.text = currentEpisode?.let { episode ->
                val index = originalIndices[episode.episodeKey]
                    ?: episodes.indexOfFirst { it.episodeKey == episode.episodeKey }.coerceAtLeast(0)
                context.getString(R.string.player_current_episode, EpisodeAdapter.episodeNumberLabel(episode, index))
            }.orEmpty()
        }
        binding.closeButton.contentDescription = context.getString(R.string.episode_picker_close)
        binding.closeButton.setOnClickListener { dialog.dismiss() }

        val adapter = PickerAdapter(episodes, originalIndices, currentEpisode, downloadedKeys, titled, sideways, networkLost) { episode ->
            if (onSelect(episode)) dialog.dismiss()
        }
        val recycler = binding.episodeGrid
        val columns = if (sideways) 1 else EpisodePickerLayout.columns(context, titled, maxColumns())
        val manager = GridLayoutManager(context, columns)
        recycler.layoutManager = manager
        recycler.adapter = adapter
        if (sideways && !titled) {
            recycler.setPaddingRelative(
                recycler.paddingStart - (4 * recycler.resources.displayMetrics.density).toInt(),
                recycler.paddingTop,
                recycler.paddingEnd - (4 * recycler.resources.displayMetrics.density).toInt(),
                recycler.paddingBottom,
            )
            val minimumCellWidth = minimumNumberedCellWidth(dialog.context, episodes, originalIndices)
            recycler.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
                val measuredColumns = EpisodePickerLayout.sideColumns(
                    right - left - recycler.paddingLeft - recycler.paddingRight,
                    minimumCellWidth,
                    titled = false,
                )
                if (manager.spanCount != measuredColumns) recycler.post {
                    manager.spanCount = measuredColumns
                    adapter.notifyItemRangeChanged(0, adapter.itemCount)
                }
            }
        }

        if (sheet != null) {
            recycler.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
                val measuredColumns = EpisodePickerLayout.columnsFor(
                    widthPx = right - left - recycler.paddingLeft - recycler.paddingRight,
                    titled = titled,
                    density = recycler.resources.displayMetrics.density,
                    maxColumns = maxColumns(),
                )
                if (manager.spanCount != measuredColumns) {
                    manager.spanCount = measuredColumns
                    // Rebind cached cells when the measured column count differs.
                    adapter.notifyItemRangeChanged(0, adapter.itemCount)
                }
            }
            sheet.setAppSheetContent(binding.root)
            val currentIndex = episodes.indexOfFirst { it.episodeKey == currentEpisode?.episodeKey }
            if (currentIndex > 0) binding.episodeGrid.doOnLayout { manager.scrollToPosition(currentIndex) }
            present(sheet)
        } else {
            binding.episodeGrid.layoutParams = (binding.episodeGrid.layoutParams as android.widget.LinearLayout.LayoutParams)
                .apply { height = 0; weight = 1f }
            dialog.setContentView(binding.root)
            val currentIndex = episodes.indexOfFirst { it.episodeKey == currentEpisode?.episodeKey }
            if (currentIndex > 0) binding.episodeGrid.doOnLayout { manager.scrollToPosition(currentIndex) }
            present(dialog)
        }
        return dialog
    }

    private fun minimumNumberedCellWidth(
        context: Context,
        episodes: List<Episode>,
        originalIndices: Map<String, Int>,
    ): Int {
        val density = context.resources.displayMetrics.density
        val numberPaint = android.text.TextPaint().apply {
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13f, context.resources.displayMetrics)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
        }
        val numberWidth = episodes.withIndex().maxOfOrNull { (index, episode) ->
            val labelIndex = originalIndices[episode.episodeKey] ?: index
            numberPaint.measureText(EpisodeAdapter.episodeNumberLabel(episode, labelIndex))
        } ?: 0f
        // Leave room for the current/downloaded glyph, cell margins, and rounding across grid spans.
        val horizontalInsets = with(context.resources) {
            2 * getDimensionPixelSize(R.dimen.dp_4) + 2 * getDimensionPixelSize(R.dimen.dp_8) +
                getDimensionPixelSize(R.dimen.dp_12) + getDimensionPixelSize(R.dimen.dp_5)
        }
        return kotlin.math.ceil(numberWidth + horizontalInsets + 6f * density).toInt()
    }

    private class PickerAdapter(
        private val episodes: List<Episode>,
        private val originalIndices: Map<String, Int>,
        private val current: Episode?,
        private val downloadedKeys: Set<String>,
        private val titled: Boolean,
        private val sideways: Boolean,
        private val networkLost: Boolean,
        private val onSelect: (Episode) -> Unit,
    ) : RecyclerView.Adapter<PickerAdapter.Holder>() {

        class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val number: TextView = view.findViewById(R.id.pickNumber)
            val title: TextView = view.findViewById(R.id.pickTitle)

            init {
                view.attachPressFeedback(PressFeedbackTier.BUTTON)
            }
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_episode_pick, parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val episode = episodes[position]
            val ctx = holder.itemView.context
            val labelIndex = originalIndices[episode.episodeKey] ?: position
            val ordinal = EpisodeAdapter.episodeNumberLabel(episode, labelIndex)
            val isCurrent = episode.episodeKey == current?.episodeKey
            val isDownloaded = episode.episodeKey in downloadedKeys
            val isBlocked = networkLost && !isDownloaded
            val title = EpisodeAdapter.episodeTitleLabel(episode)

            holder.number.text = if (sideways && !titled) ordinal else ctx.getString(R.string.episode_card_number, ordinal)
            holder.title.isVisible = isBlocked || (titled && title.isNotEmpty())
            holder.title.text = if (isBlocked) ctx.getString(R.string.player_episode_offline_label) else title
            if (sideways && !titled) {
                val padding = ctx.resources.getDimensionPixelSize(R.dimen.dp_8)
                holder.itemView.setPaddingRelative(padding, holder.itemView.paddingTop, padding, holder.itemView.paddingBottom)
            }
            if (sideways && titled) {
                (holder.number.layoutParams as android.widget.LinearLayout.LayoutParams).gravity = Gravity.START
                holder.title.gravity = Gravity.START
            }

            holder.itemView.isSelected = isCurrent && !isBlocked
            holder.itemView.alpha = if (isBlocked) 0.46f else 1f
            // 当前集的播放三角优先；已下载且非当前集才显示对勾。
            val showCheck = isDownloaded && !isCurrent
            holder.number.setEpisodeStatusDrawable(isCurrent && !isBlocked, showCheck)
            holder.number.setTextColor(
                ContextCompat.getColor(
                    ctx,
                    when {
                        isCurrent && !isBlocked -> R.color.accent_text
                        isDownloaded -> R.color.text_secondary
                        else -> R.color.text_primary
                    },
                ),
            )
            holder.number.setTypeface(null, if (isCurrent && !isBlocked) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            holder.itemView.setBackgroundResource(
                when {
                    isBlocked -> R.drawable.bg_episode_card_uncached_offline
                    isCurrent -> R.drawable.bg_episode_card
                    else -> R.drawable.bg_episode_pick
                },
            )
            holder.itemView.contentDescription = buildString {
                append(ctx.getString(R.string.episode_card_number, ordinal))
                if (titled && title.isNotEmpty()) append("，").append(title)
                if (isDownloaded) append("，").append(ctx.getString(R.string.download_library_downloaded))
                if (isCurrent) append("，").append(ctx.getString(R.string.download_episode_selected))
            }
            holder.itemView.setOnClickListener { onSelect(episode) }
        }

        override fun getItemCount(): Int = episodes.size
    }
}

/**
 * 选集弹窗的列数与列宽规则。
 *
 * 抽成纯函数是为了能单测：列数算错的表现是「序号贴边」，在真机上很难一眼看出来。
 */
internal object EpisodePickerLayout {
    /** 有标题：两行文字，上限 4 列。 */
    private const val TITLED_MAX_COLUMNS = 4
    /** 只有序号：手机最多 3 列，和预览「手机一屏约 2.5 张、短剧 3 列」一致。 */
    private const val UNTITLED_MAX_COLUMNS_PHONE = 3
    /** 只有序号：平板最多 5 列（用户确认），不与手机共用上限。 */
    private const val UNTITLED_MAX_COLUMNS_TABLET = 5
    /** 与 VideoPlayerActivity.isLargeScreen() 同一标准：600dp 起算平板。 */
    private const val LARGE_SCREEN_MIN_WIDTH_DP = 600
    private const val MIN_COLUMNS = 2
    private const val GAP_DP = 8f
    /** 网格左右内边距：布局写 16dp，格子自身再补 4dp margin，合计与标题行的 20dp 对齐。 */
    private const val PADDING_DP = 16f
    private const val TITLED_MAX_WIDTH_DP = 248f
    private const val UNTITLED_MAX_WIDTH_DP = 148f
    /** 短剧格子里的「第 72 集」加对勾、内边距、边框后的最小可用宽度（dp）。 */
    private const val UNTITLED_MIN_WIDTH_DP = 84f
    /**
     * 窄屏下的列宽下限：手机最多 3 列是设计基线，不能再因为「一格里放不下 84dp」退回 2 列。
     * 320dp 屏扣掉弹窗内边距与列间距后每格约 88dp，用 84dp 判断会失败，用 76dp 才稳。
     * 低于 76dp 时序号真的会贴边，此时才允许退列。
     */
    private const val UNTITLED_MIN_WIDTH_COMPACT_DP = 76f

    fun sideColumns(widthPx: Int, minimumCellWidthPx: Int, titled: Boolean): Int =
        if (titled) 1 else (widthPx / minimumCellWidthPx).coerceIn(1, 3)

    fun maxColumns(smallestWidthDp: Int, titled: Boolean, anime: Boolean): Int = when {
        smallestWidthDp >= LARGE_SCREEN_MIN_WIDTH_DP ->
            if (titled) TITLED_MAX_COLUMNS else UNTITLED_MAX_COLUMNS_TABLET
        titled || anime -> MIN_COLUMNS
        else -> UNTITLED_MAX_COLUMNS_PHONE
    }

    fun columns(context: Context, titled: Boolean, maxColumns: Int): Int {
        val density = context.resources.displayMetrics.density
        // 弹窗限宽 640dp；取窗口与上限的较小值再减去网格左右的 16dp 内边距。
        // 必须和布局里的 paddingHorizontal 保持一致，否则初始列数会和布局监听算出的不一致、跳一下。
        val windowDp = context.resources.displayMetrics.widthPixels / density
        val widthDp = minOf(windowDp, 640f) - PADDING_DP * 2
        return columnsFor(
            widthPx = (widthDp * density).toInt(),
            titled = titled,
            density = density,
            maxColumns = maxColumns,
        )
    }

    /**
     * 一行卡片的高度（dp）。
     *
     * 无标题：minHeight 52dp 加上下 padding 12dp×2 = 76dp，再加条目 margin 4dp×2 = 86dp。
     * 有标题：第二行 12sp 剧名占 16dp + 3dp 间距 = 19dp，所以 86 + 19 = 105dp。
     * 之前把两者都写成 86dp 是错的——有标题的行会被截掉第二行。
     */
    private const val ROW_HEIGHT_TITLED_DP = 105f
    private const val ROW_HEIGHT_UNTITLED_DP = 86f
    /** 网格上下内边距（dp）。 */
    private const val GRID_PADDING_DP = 20f

    /**
     * 网格需要的高度：行数 × 行高，再夹在 [一行, 可用高度的一半]。
     *
     * 集数少时不留死白，集数多时在网格内部滚动而不是把弹窗顶出屏幕。
     * 抽成纯函数是为了能单测——高度算错的表现是底部被裁，回归时很难发现。
     */
    fun gridHeight(
        density: Float,
        spots: Int,
        columns: Int,
        titled: Boolean,
        availableHeight: Int,
    ): Int {
        if (spots <= 0) return 0
        val rowHeight = (if (titled) ROW_HEIGHT_TITLED_DP else ROW_HEIGHT_UNTITLED_DP) * density
        val padding = GRID_PADDING_DP * density
        val rows = (spots + columns - 1) / columns
        val oneRow = (rowHeight + padding).toInt()
        val desired = (rows * rowHeight + padding).toInt()
        // 上限取可用高度的一半：弹窗还要留出标题、状态行和底部按钮的位置。
        val cap = (availableHeight * 0.5f).toInt().coerceAtLeast(oneRow)
        return desired.coerceIn(oneRow, cap)
    }

    /**
     * 从多到少试列数，取第一个「放得下最窄内容、又不超列宽上限」的方案。
     *
     * 直接用「可用宽 ÷ 最小宽」估算会算多：那只是理论上限，
     * 实际还要减去列间距，否则每列被压窄，文字就顶到边框。
     *
     * 注意上限是「列宽」上限而不是「列数」上限：可用宽度很大时，
     * 若按列宽上限反推会得到比 maxColumns 更多的列，这里必须先被列数夹住，
     * 再退化成「用满 maxColumns、格子留白」——否则超宽窗口会一路退到 2 列。
     */
    fun columnsFor(
        widthPx: Int,
        titled: Boolean,
        density: Float,
        maxColumns: Int = if (titled) TITLED_MAX_COLUMNS else UNTITLED_MAX_COLUMNS_TABLET,
    ): Int {
        if (widthPx <= 0) return MIN_COLUMNS
        val gap = GAP_DP * density
        val minCell = (if (titled) 96f else UNTITLED_MIN_WIDTH_DP) * density
        val compactCell = UNTITLED_MIN_WIDTH_COMPACT_DP * density
        val maxCell = (if (titled) TITLED_MAX_WIDTH_DP else UNTITLED_MAX_WIDTH_DP) * density

        var fallback = MIN_COLUMNS
        for (columns in maxColumns.coerceAtLeast(MIN_COLUMNS) downTo MIN_COLUMNS) {
            val cell = (widthPx - gap * (columns - 1)) / columns
            if (cell >= minCell && cell <= maxCell) return columns
            // 放得下但超上限：说明这个宽度用满列数也不挤，取最大列数
            if (cell > maxCell && columns == maxColumns) fallback = maxColumns
        }
        // 一列都没落在舒适区间时：手机最多 3 列是设计基线，只要每格还不至于贴边（compactCell），
        // 就按设备上限排，而不是静默退到 2 列——那会让「短剧 3 列」在窄屏上直接失效。
        // 有标题的两行卡片不适用：标题会折行，4 列在窄屏上确实放不下。
        if (!titled && maxColumns > MIN_COLUMNS) {
            val widest = (widthPx - gap * (maxColumns - 1)) / maxColumns
            if (widest >= compactCell) return maxColumns
        }
        return fallback
    }
}
