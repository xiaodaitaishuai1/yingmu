package com.aiyifan.app.feature.anime

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.R
import com.aiyifan.app.core.ui.renderContentStatus
import com.aiyifan.app.core.ui.ContentStatusKind
import com.aiyifan.app.core.data.anime.AnimeExploreSubject
import com.aiyifan.app.core.model.WatchHistory
import com.aiyifan.app.databinding.ItemAnimeExploreHeaderBinding
import com.aiyifan.app.databinding.ViewContentStatusBinding
import com.aiyifan.app.databinding.ItemHomeVideoBinding
import com.aiyifan.app.core.ui.PeekMenuAction
import com.aiyifan.app.core.ui.PressFeedbackTier
import com.aiyifan.app.core.ui.StaggeredEntranceAnimator
import com.aiyifan.app.core.ui.attachPressFeedback
import com.aiyifan.app.core.ui.bindPosterCaption
import com.aiyifan.app.core.ui.cancelStaggeredEntrance
import com.aiyifan.app.core.ui.showPeekContextMenu
import com.aiyifan.app.databinding.ItemAnimeTrendCardBinding
import com.aiyifan.app.databinding.ItemContinueCardBinding
import com.aiyifan.app.feature.history.WatchProgressPresentation
import com.aiyifan.app.core.ui.clipToRoundedOutline
import com.bumptech.glide.Glide
import com.bumptech.glide.RequestManager

internal class AnimePosterAdapter(
    private val images: RequestManager,
    private val horizontal: Boolean = false,
    private val onOpen: (String) -> Unit,
) : ListAdapter<AnimeExploreSubject, AnimePosterAdapter.Holder>(byKey(AnimeExploreSubject::mediaKey) { old, new -> old == new }) {
    private val entrance = StaggeredEntranceAnimator()
    class Holder(val binding: ItemHomeVideoBinding) : RecyclerView.ViewHolder(binding.root)

    override fun submitList(list: List<AnimeExploreSubject>?) {
        if (currentList.isEmpty() && !list.isNullOrEmpty()) entrance.reset()
        super.submitList(list)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemHomeVideoBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        // 圆角海报靠代码裁剪：XML 的 android:clipToOutline 在 minSdk 24 上不生效
        binding.cardPoster.clipToRoundedOutline()
        binding.root.attachPressFeedback(PressFeedbackTier.CARD)
        if (horizontal) binding.root.layoutParams.width =
            parent.resources.getDimensionPixelSize(R.dimen.anime_trending_poster_width)
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val subject = getItem(position)
        with(holder.binding) {
            val year = extractAnimeYear(subject.releaseDate, subject.metadata)
            val captionType = subject.genre?.takeIf(String::isNotBlank)
                ?: root.context.getString(R.string.anime_card_type_label)
            val statusBadge = subject.rank?.let { "TOP $it" }
                ?: subject.episodeCount?.takeIf { it > 0 }?.let { "共 ${it} 集" }
            bindPosterCaption(subject.title, year, captionType, subject.score, statusBadge)
            cardPoster.loadAnimePoster(subject.coverUrl, images)
            root.setOnClickListener { onOpen(subject.mediaKey) }
            entrance.animateIfNeeded(root, position)
        }
    }

    override fun onViewRecycled(holder: Holder) {
        holder.binding.root.cancelStaggeredEntrance()
        images.clear(holder.binding.cardPoster)
        super.onViewRecycled(holder)
    }
}

private class AnimeTrendAdapter(
    private val images: RequestManager,
    private val onOpen: (String) -> Unit,
) : ListAdapter<AnimeExploreSubject, AnimeTrendAdapter.Holder>(byKey(AnimeExploreSubject::mediaKey) { old, new -> old == new }) {
    private val entrance = StaggeredEntranceAnimator()
    class Holder(val binding: ItemAnimeTrendCardBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemAnimeTrendCardBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        binding.root.clipToRoundedOutline()
        binding.root.attachPressFeedback(PressFeedbackTier.CARD)
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val subject = getItem(position)
        with(holder.binding) {
            trendPoster.loadAnimePoster(subject.coverUrl, images)
            trendTitle.text = subject.title
            val year = extractAnimeYear(subject.releaseDate, subject.metadata)
            val type = subject.genre?.takeIf(String::isNotBlank)
                ?: root.context.getString(R.string.anime_card_type_label)
            val meta = listOfNotNull(year, type)
                .filter(String::isNotBlank)
                .joinToString(" · ")
            trendMeta.text = meta
            trendMeta.isVisible = meta.isNotBlank()
            val badge = subject.score?.takeIf { it.isNotBlank() }?.let { "★ $it" }
                ?: "TOP ${position + 1}"
            trendBadge.text = badge
            root.setOnClickListener { onOpen(subject.mediaKey) }
            entrance.animateIfNeeded(root, position)
        }
    }

    override fun onViewRecycled(holder: Holder) {
        holder.binding.root.cancelStaggeredEntrance()
        images.clear(holder.binding.trendPoster)
        super.onViewRecycled(holder)
    }
}

internal class AnimeExploreHeaderAdapter(
    images: RequestManager,
    onOpen: (String) -> Unit,
    onRemoveHistory: (WatchHistory) -> Unit,
    private val onSchedule: () -> Unit,
    private val onRanking: () -> Unit,
    private val onRetry: () -> Unit,
) : RecyclerView.Adapter<AnimeExploreHeaderAdapter.Holder>() {
    private val trending = AnimeTrendAdapter(images, onOpen = onOpen)
    private val history = AnimeHistoryAdapter(images, onOpen, onRemoveHistory)
    private var trendingState = AnimePageState<AnimeExploreSubject>()
    private var hasHistory = false

    class Holder(val binding: ItemAnimeExploreHeaderBinding) : RecyclerView.ViewHolder(binding.root)

    fun renderTrending(state: AnimePageState<AnimeExploreSubject>) {
        if (trendingState == state) return
        trendingState = state
        trending.submitList(state.items)
        notifyItemChanged(0)
    }

    fun renderHistory(items: List<WatchHistory>) {
        history.submitList(items)
        if (hasHistory == items.isNotEmpty()) return
        hasHistory = items.isNotEmpty()
        notifyItemChanged(0)
    }

    override fun getItemCount() = 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemAnimeExploreHeaderBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        binding.animeTrendingList.setupHorizontal(trending)
        binding.animeContinueList.setupHorizontal(history)
        val posterWidth = parent.resources.getDimensionPixelSize(R.dimen.anime_trending_poster_width)
        repeat(10) {
            val tile = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_anime_poster_skeleton, binding.animeTrendingSkeleton, false)
            tile.layoutParams.width = posterWidth
            binding.animeTrendingSkeleton.addView(tile)
        }
        binding.animeSchedule.attachPressFeedback(PressFeedbackTier.CARD)
        binding.animeRanking.attachPressFeedback(PressFeedbackTier.CARD)
        binding.animeSchedule.setOnClickListener { onSchedule() }
        binding.animeRanking.setOnClickListener { onRanking() }
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        with(holder.binding) {
            animeTrendingList.isVisible = trendingState.items.isNotEmpty()
            val loading = trendingState.showInitialSkeleton()
            animeTrendingSkeleton.isVisible = loading
            val notice = if (loading) null else trendingState.notice(empty = R.string.anime_trending_empty)
            animeTrendingStatus.renderNotice(notice, onRetry)
            animeContinueList.isVisible = hasHistory
            animeHistoryEmpty.isVisible = !hasHistory
        }
    }

    private fun RecyclerView.setupHorizontal(items: RecyclerView.Adapter<*>) {
        layoutManager = LinearLayoutManager(context, RecyclerView.HORIZONTAL, false)
        adapter = items
        itemAnimator = null
    }
}

private class AnimeHistoryAdapter(
    private val images: RequestManager,
    private val onOpen: (String) -> Unit,
    private val onRemove: (WatchHistory) -> Unit,
) : ListAdapter<WatchHistory, AnimeHistoryAdapter.Holder>(byKey(WatchHistory::mediaKey) { old, new -> old == new }) {
    private val entrance = StaggeredEntranceAnimator()
    class Holder(val binding: ItemContinueCardBinding) : RecyclerView.ViewHolder(binding.root)

    override fun submitList(list: List<WatchHistory>?) {
        if (currentList.isEmpty() && !list.isNullOrEmpty()) entrance.reset()
        super.submitList(list)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        // 外层卡片负责四角圆角裁剪，内部 posterFrame 仅裁顶部圆角、底部直角
        val binding = ItemContinueCardBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        binding.root.clipToRoundedOutline()
        binding.root.attachPressFeedback(PressFeedbackTier.CARD)
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val record = getItem(position)
        with(holder.binding) {
            title.text = record.title
            val playbackTime = if (WatchProgressPresentation.completed(record.progressMs, record.durationMs)) {
                root.context.getString(R.string.episode_completed)
            } else {
                WatchProgressPresentation.compactTime(record.progressMs, record.durationMs)
            }
            time.text = listOfNotNull(record.episodeTitle, playbackTime).joinToString(" · ")
            progress.progress = WatchProgressPresentation.percent(record.progressMs, record.durationMs)
            poster.loadAnimePoster(record.coverUrl, images)
            root.setOnClickListener { onOpen(record.mediaKey) }
            root.setOnLongClickListener {
                showPeekContextMenu(
                    anchorCard = root,
                    actions = listOf(
                        PeekMenuAction(
                            label = root.context.getString(R.string.history_peek_continue),
                            iconRes = R.drawable.ic_play,
                            onClick = { onOpen(record.mediaKey) },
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

    override fun onViewRecycled(holder: Holder) {
        holder.binding.root.cancelStaggeredEntrance()
        images.clear(holder.binding.poster)
        super.onViewRecycled(holder)
    }
}

internal class AnimeLoadAdapter(private val onAction: () -> Unit) : RecyclerView.Adapter<AnimeLoadAdapter.Holder>() {
    class Holder(val binding: ViewContentStatusBinding) : RecyclerView.ViewHolder(binding.root)

    private var notice: AnimeNotice? = null

    fun show(message: AnimeNotice?) {
        if (notice == message) return
        val previous = notice
        notice = message
        when {
            previous == null -> notifyItemInserted(0)
            message == null -> notifyItemRemoved(0)
            else -> notifyItemChanged(0)
        }
    }

    override fun getItemCount() = if (notice == null) 0 else 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(ViewContentStatusBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.binding.renderNotice(notice, onAction)
    }
}

internal data class AnimeNotice(
    @param:StringRes val text: Int?,
    @param:StringRes val actionLabel: Int? = null,
    val kind: ContentStatusKind? = null,
    val compact: Boolean = false,
)

internal fun AnimePageState<*>.notice(
    @StringRes empty: Int = R.string.home_status_empty,
    canAppend: Boolean = false,
): AnimeNotice? = when {
    status == AnimeLoadStatus.FAILED -> AnimeNotice(
        if (items.isEmpty()) R.string.content_load_failed else R.string.content_append_failed,
        R.string.home_status_retry,
        ContentStatusKind.ERROR,
        compact = items.isNotEmpty(),
    )
    status == AnimeLoadStatus.LOADING || (items.isEmpty() && nextOffset == 0) ->
        AnimeNotice(R.string.home_status_loading)
    canAppend && nextOffset != null -> AnimeNotice(null, R.string.navigation_more)
    items.isEmpty() -> AnimeNotice(empty, kind = ContentStatusKind.EMPTY)
    else -> null
}

internal fun ViewContentStatusBinding.renderNotice(notice: AnimeNotice?, onAction: () -> Unit) {
    renderContentStatus(
        notice?.text,
        actionLabel = notice?.actionLabel ?: R.string.home_status_retry,
        kind = notice?.kind,
        compact = notice?.compact == true,
        onAction = onAction.takeIf { notice?.actionLabel != null },
    )
}

internal fun ImageView.loadAnimePoster(url: String?, glide: RequestManager = Glide.with(this)) {
    if (url.isNullOrBlank()) {
        glide.clear(this)
        setImageResource(R.color.poster_placeholder)
        return
    }
    glide.load(url)
        .placeholder(R.color.poster_placeholder)
        .error(R.color.poster_placeholder)
        .into(this)
}

internal fun <T : Any> byKey(
    key: (T) -> String,
    sameContent: (T, T) -> Boolean,
): DiffUtil.ItemCallback<T> = object : DiffUtil.ItemCallback<T>() {
    override fun areItemsTheSame(oldItem: T, newItem: T) = key(oldItem) == key(newItem)
    override fun areContentsTheSame(oldItem: T, newItem: T) = sameContent(oldItem, newItem)
}

internal fun RecyclerView.appendOnScroll(itemCount: () -> Int, hasMore: () -> Boolean, load: () -> Unit) {
    addOnScrollListener(object : RecyclerView.OnScrollListener() {
        override fun onScrolled(recycler: RecyclerView, dx: Int, dy: Int) {
            val layout = recycler.layoutManager as? LinearLayoutManager ?: return
            if (dy <= 0 || !hasMore() || layout.findLastVisibleItemPosition() < itemCount() - 6) return
            recycler.post { if (recycler.isAttachedToWindow && hasMore()) load() }
        }
    })
}

private val ANIME_YEAR_REGEX = Regex("""(19|20)\d{2}""")

private fun extractAnimeYear(releaseDate: String?, metadata: String?): String? {
    val raw = releaseDate?.takeIf(String::isNotBlank) ?: metadata?.takeIf(String::isNotBlank) ?: return null
    return ANIME_YEAR_REGEX.find(raw)?.value
}
