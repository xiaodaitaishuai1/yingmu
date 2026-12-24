package com.aiyifan.app.feature.collection

import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.data.readHistoryOrNull
import com.aiyifan.app.core.data.anime.isAnimeKey
import com.aiyifan.app.core.model.FavoriteTracking
import com.aiyifan.app.core.model.FavoriteVideo
import com.aiyifan.app.core.model.WatchHistory
import com.aiyifan.app.core.startup.AppMode
import com.aiyifan.app.core.startup.StartupSession
import com.aiyifan.app.core.ui.AppBottomSheetDialog
import com.aiyifan.app.core.ui.PeekMenuAction
import com.aiyifan.app.core.ui.PressFeedbackTier
import com.aiyifan.app.core.ui.RichOptionItem
import com.aiyifan.app.core.ui.StaggeredEntranceAnimator
import com.aiyifan.app.core.ui.applySystemBarsPadding
import com.aiyifan.app.core.ui.attachPressFeedback
import com.aiyifan.app.core.ui.calculateListDiff
import com.aiyifan.app.core.ui.cancelStaggeredEntrance
import com.aiyifan.app.core.ui.catalogChip
import com.aiyifan.app.core.ui.clipToRoundedOutline
import com.aiyifan.app.core.ui.setRichOptionsContent
import com.aiyifan.app.core.ui.setupEdgeToEdge
import com.aiyifan.app.core.ui.showDestructiveConfirmation
import com.aiyifan.app.core.ui.showPeekContextMenu
import com.aiyifan.app.databinding.ActivityCollectionBinding
import com.aiyifan.app.databinding.ItemCollectionPosterBinding
import com.aiyifan.app.feature.download.renderSelection
import com.aiyifan.app.feature.startup.StartupActivity
import com.aiyifan.app.feature.video.VideoPlayerActivity
import com.bumptech.glide.Glide
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.text.Collator
import java.util.Locale

class CollectionActivity : AppCompatActivity() {
    private lateinit var binding: ActivityCollectionBinding
    private val repository get() = AppGraph.catalogRepository
    private val adapter = CollectionAdapter()
    private val history = mutableMapOf<String, WatchHistory>()
    private var historyJob: Job? = null
    private var unsubscribeHistory: (() -> Unit)? = null
    private var checkJob: Job? = null
    private var checkGeneration = 0L
    private var onlyUpdated = false
    private var sortOrder = SortOrder.FAV_TIME
    private var editing = false
    private val selected = linkedSetOf<String>()
    private var currentRows = emptyList<CollectionRow>()
    private val failedKeys = mutableSetOf<String>()
    private val editBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            editing = false
            selected.clear()
            render()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        if (StartupSession.mode != AppMode.ONLINE) {
            super.onCreate(null)
            StartupActivity.restart(this)
            return
        }
        super.onCreate(savedInstanceState)
        setupEdgeToEdge()
        binding = ActivityCollectionBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.root.applySystemBarsPadding(left = true, right = true, bottom = false)
        binding.topBar.applySystemBarsPadding(top = true, growHeight = true)
        binding.recycler.applySystemBarsPadding(bottom = true)
        binding.editActions.root.applySystemBarsPadding(bottom = true)

        onlyUpdated = savedInstanceState?.getBoolean(KEY_ONLY_UPDATED) ?: false
        sortOrder = savedInstanceState?.getString(KEY_SORT)
            ?.let { name -> SortOrder.entries.firstOrNull { it.name == name } }
            ?: SortOrder.FAV_TIME
        editing = savedInstanceState?.getBoolean(KEY_EDITING) ?: false
        savedInstanceState?.getStringArrayList(KEY_SELECTED)?.let(selected::addAll)

        onBackPressedDispatcher.addCallback(this, editBackCallback)

        binding.backButton.attachPressFeedback(PressFeedbackTier.ICON)
        binding.sortButton.attachPressFeedback(PressFeedbackTier.BUTTON)
        binding.editButton.attachPressFeedback(PressFeedbackTier.BUTTON)
        binding.checkStatus.attachPressFeedback(PressFeedbackTier.LINK)
        binding.editActions.selectAll.attachPressFeedback(PressFeedbackTier.BUTTON)
        binding.editActions.removeSelected.attachPressFeedback(PressFeedbackTier.BUTTON)

        binding.backButton.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        binding.sortButton.setOnClickListener { showSortSheet() }
        binding.editButton.setOnClickListener {
            editing = !editing
            if (!editing) selected.clear()
            render()
        }
        binding.editActions.selectAll.setOnClickListener {
            val allKeys = currentRows.map { it.video.mediaKey }
            if (selected.size == allKeys.size && allKeys.isNotEmpty()) {
                selected.clear()
            } else {
                selected.clear()
                selected.addAll(allKeys)
            }
            render()
        }
        binding.editActions.removeSelected.setOnClickListener { confirmRemoveSelected() }

        val spanCount = if (resources.configuration.smallestScreenWidthDp >= 600) 5 else 3
        binding.recycler.layoutManager = GridLayoutManager(this, spanCount)
        binding.recycler.adapter = adapter
        binding.recycler.itemAnimator = null

        listOf(
            false to R.string.collection_all,
            true to R.string.collection_updated,
        ).forEach { (updatedOnly, labelRes) ->
            binding.filterBar.addView(
                catalogChip(getString(labelRes)) {
                    if (onlyUpdated != updatedOnly) {
                        onlyUpdated = updatedOnly
                        render()
                    }
                }.apply { tag = updatedOnly },
            )
        }

        binding.swipeRefresh.setOnChildScrollUpCallback { _, _ -> binding.recycler.canScrollVertically(-1) }
        binding.swipeRefresh.setOnRefreshListener { checkUpdates(force = true) }
        binding.checkStatus.setOnClickListener { checkUpdates(force = true, retryOnly = failedKeys.isNotEmpty()) }
    }

    override fun onStart() {
        super.onStart()
        if (!::binding.isInitialized) return
        val changes = Channel<Set<String>?>(Channel.UNLIMITED)
        changes.trySend(null)
        unsubscribeHistory = repository.addHistoryListener { keys -> changes.trySend(keys) }
        historyJob = lifecycleScope.launch {
            for (changed in changes) {
                val keys = changed?.filterTo(mutableSetOf(), repository::isFavorite)
                    ?: repository.getFavorites().mapTo(mutableSetOf()) { it.mediaKey }
                val latest = readHistoryOrNull { repository.latestHistory(keys) } ?: continue
                // A full invalidation can also reflect a synced favorite with no watch history.
                var dirty = changed == null
                if (dirty) history.keys.retainAll(keys)
                keys.forEach { key ->
                    val updated = latest[key]
                    if (history[key] != updated) {
                        if (updated == null) history.remove(key) else history[key] = updated
                        dirty = true
                    }
                }
                if (dirty) render()
            }
        }
        render()
        checkUpdates(force = false)
    }

    override fun onStop() {
        if (!::binding.isInitialized) {
            super.onStop()
            return
        }
        unsubscribeHistory?.invoke()
        unsubscribeHistory = null
        historyJob?.cancel()
        checkGeneration++
        checkJob?.cancel()
        checkJob = null
        binding.swipeRefresh.isRefreshing = false
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(KEY_ONLY_UPDATED, onlyUpdated)
        outState.putString(KEY_SORT, sortOrder.name)
        outState.putBoolean(KEY_EDITING, editing)
        outState.putStringArrayList(KEY_SELECTED, ArrayList(selected))
        super.onSaveInstanceState(outState)
    }

    private fun checkUpdates(force: Boolean, retryOnly: Boolean = false) {
        val generation = ++checkGeneration
        checkJob?.cancel()
        checkJob = lifecycleScope.launch {
            if (force) binding.swipeRefresh.isRefreshing = true
            val favorites = repository.getFavorites().map { it.mediaKey }
            val keys = favorites.filter { !retryOnly || it in failedKeys }
            var dirty = failedKeys.retainAll(favorites.toSet())
            var lastRender = android.os.SystemClock.elapsedRealtime()
            try {
                for (key in keys) {
                    val before = repository.getFavoriteTracking(key)
                    val failedBefore = key in failedKeys
                    try {
                        repository.checkFavoriteUpdates(key, force)
                        failedKeys.remove(key)
                    } catch (exception: CancellationException) {
                        throw exception
                    } catch (_: Exception) {
                        if (repository.isFavorite(key)) failedKeys.add(key)
                    }
                    val after = repository.getFavoriteTracking(key)
                    if (failedBefore != (key in failedKeys) || before?.hasUpdates != after?.hasUpdates ||
                        before?.latestEpisodeTitle != after?.latestEpisodeTitle
                    ) dirty = true
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (dirty && now - lastRender >= 250L) {
                        render()
                        lastRender = now
                        dirty = false
                    }
                }
                if (dirty) render()
            } finally {
                if (generation == checkGeneration) binding.swipeRefresh.isRefreshing = false
            }
        }
    }

    private fun showSortSheet() {
        val options = SortOrder.entries
        AppBottomSheetDialog(this).apply {
            setRichOptionsContent(
                title = getString(R.string.collection_sort_sheet_title),
                subtitle = getString(R.string.collection_sort_sheet_sub),
                items = options.map { option ->
                    RichOptionItem(
                        title = getString(option.labelRes),
                        subtitle = getString(option.descRes),
                    )
                },
                selectedIndex = options.indexOf(sortOrder),
                onSelected = { index ->
                    sortOrder = options[index]
                    render()
                },
            )
            show()
        }
    }

    private fun confirmRemoveSelected() {
        val targets = selected.toSet()
        if (targets.isEmpty()) return
        showDestructiveConfirmation(
            R.string.collection_remove_title,
            getString(R.string.collection_remove_confirmation, targets.size),
            R.string.collection_remove,
        ) {
            repository.removeFavorites(targets)
            failedKeys.removeAll(targets)
            selected.clear()
            editing = false
            render()
        }
    }

    private fun openVideo(video: FavoriteVideo) {
        startActivity(VideoPlayerActivity.intent(this, video.mediaKey, autoPlayAnime = video.mediaKey.isAnimeKey()))
    }

    private fun render() {
        val allFavorites = repository.getFavorites()
        val rawRows = allFavorites.mapNotNull { video ->
            val tracking = repository.getFavoriteTracking(video.mediaKey)
            if (onlyUpdated && tracking?.hasUpdates != true) null
            else CollectionRow(video, tracking, history[video.mediaKey])
        }
        val sortedRows = sortRows(rawRows)
        currentRows = sortedRows

        if (allFavorites.isEmpty()) {
            editing = false
            selected.clear()
        } else {
            selected.retainAll(sortedRows.mapTo(mutableSetOf()) { it.video.mediaKey })
        }

        editBackCallback.isEnabled = editing

        binding.pageTitle.text = when {
            !editing -> getString(R.string.collection_title)
            selected.isEmpty() -> getString(R.string.collection_edit_title)
            else -> getString(R.string.collection_selected_count, selected.size)
        }

        val hasAny = allFavorites.isNotEmpty()
        binding.sortButton.isVisible = hasAny && !editing
        binding.sortButtonLabel.setText(sortOrder.shortLabelRes)

        binding.editButton.isVisible = hasAny
        binding.editButton.setText(if (editing) R.string.download_done else R.string.download_edit)
        binding.editButton.setBackgroundResource(if (editing) R.drawable.bg_accent_pill else R.drawable.bg_chip)
        binding.editButton.setTextColor(getColor(if (editing) R.color.text_on_accent else R.color.text_primary))

        binding.filterScroll.isVisible = !editing
        for (index in 0 until binding.filterBar.childCount) {
            val child = binding.filterBar.getChildAt(index)
            val isSelected = child.tag == onlyUpdated
            child.isSelected = isSelected
            if (isSelected) binding.filterScroll.smoothCenterChild(child)
        }

        binding.checkStatus.isVisible = !editing && failedKeys.isNotEmpty()
        if (binding.checkStatus.isVisible) {
            binding.checkStatus.setText(R.string.collection_check_failed)
        }

        binding.swipeRefresh.isEnabled = !editing
        binding.editActions.renderSelection(
            editing = editing,
            selected = selected.size,
            total = sortedRows.size,
            removeLabel = if (selected.isEmpty()) R.string.collection_remove else R.string.collection_remove_count,
        )

        val uiRows = sortedRows.map { row ->
            CollectionUiRow(
                row = row,
                editing = editing,
                selected = row.video.mediaKey in selected,
            )
        }
        adapter.submitList(uiRows)

        val empty = sortedRows.isEmpty()
        binding.emptyView.isVisible = empty
        binding.recycler.isVisible = !empty
        if (empty) {
            val filteredEmpty = onlyUpdated && allFavorites.isNotEmpty()
            binding.emptyTitle.setText(if (filteredEmpty) R.string.collection_no_updates else R.string.collection_empty_title)
            binding.emptyDesc.setText(if (filteredEmpty) R.string.collection_empty_filtered_desc else R.string.collection_empty_desc)
        }
    }

    private fun sortRows(rows: List<CollectionRow>): List<CollectionRow> = when (sortOrder) {
        SortOrder.FAV_TIME -> rows.sortedByDescending { it.video.createdAt }
        SortOrder.UPDATE_FIRST -> rows.sortedWith(
            compareByDescending<CollectionRow> { it.tracking?.hasUpdates == true }
                .thenByDescending { it.video.createdAt },
        )
        SortOrder.WATCH_TIME -> rows.sortedWith(
            compareByDescending<CollectionRow> { it.history?.updatedAt ?: 0L }
                .thenByDescending { it.video.createdAt },
        )
        SortOrder.TITLE -> {
            val collator = Collator.getInstance(Locale.CHINA)
            rows.sortedWith { a, b -> collator.compare(a.video.title, b.video.title) }
        }
    }

    private enum class SortOrder(
        val labelRes: Int,
        val shortLabelRes: Int,
        val descRes: Int,
    ) {
        FAV_TIME(
            R.string.collection_sort_fav_time,
            R.string.collection_sort_fav_time_short,
            R.string.collection_sort_fav_time_desc,
        ),
        UPDATE_FIRST(
            R.string.collection_sort_update,
            R.string.collection_sort_update_short,
            R.string.collection_sort_update_desc,
        ),
        WATCH_TIME(
            R.string.collection_sort_watch,
            R.string.collection_sort_watch_short,
            R.string.collection_sort_watch_desc,
        ),
        TITLE(
            R.string.collection_sort_title,
            R.string.collection_sort_title_short,
            R.string.collection_sort_title_desc,
        ),
    }

    private data class CollectionRow(
        val video: FavoriteVideo,
        val tracking: FavoriteTracking?,
        val history: WatchHistory?,
    )

    private data class CollectionUiRow(
        val row: CollectionRow,
        val editing: Boolean,
        val selected: Boolean,
    )

    private inner class CollectionAdapter : RecyclerView.Adapter<CollectionAdapter.Holder>() {
        private var items = emptyList<CollectionUiRow>()
        private val entrance = StaggeredEntranceAnimator()

        fun submitList(updated: List<CollectionUiRow>) {
            if (items.isEmpty() && updated.isNotEmpty()) entrance.reset()
            val diff = calculateListDiff(items, updated, sameItem = { old, new ->
                old.row.video.mediaKey == new.row.video.mediaKey
            })
            items = updated
            diff.dispatchUpdatesTo(this)
        }

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
            ItemCollectionPosterBinding.inflate(LayoutInflater.from(parent.context), parent, false).apply {
                posterContainer.clipToRoundedOutline(root.resources.getDimension(R.dimen.radius_md))
                root.attachPressFeedback(PressFeedbackTier.CARD)
            },
        )

        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.bind(items[position])
            entrance.animateIfNeeded(holder.itemView, position)
        }

        override fun onViewRecycled(holder: Holder) {
            holder.itemView.cancelStaggeredEntrance()
            super.onViewRecycled(holder)
        }

        inner class Holder(private val row: ItemCollectionPosterBinding) : RecyclerView.ViewHolder(row.root) {
            fun bind(uiRow: CollectionUiRow) {
                val (video, snapshot, watchHistory) = uiRow.row
                row.title.text = video.title
                Glide.with(row.poster)
                    .load(video.coverUrl.takeIf { it.isNotBlank() })
                    .placeholder(R.color.poster_placeholder)
                    .centerCrop()
                    .into(row.poster)

                row.updateBadge.isVisible = snapshot?.hasUpdates == true
                row.selection.isVisible = uiRow.editing
                row.selection.isChecked = uiRow.selected

                val latestTitle = snapshot?.latestEpisodeTitle?.takeIf { it.isNotBlank() }
                row.posterPill.isVisible = latestTitle != null
                row.posterPill.text = latestTitle.orEmpty()

                row.status.text = watchHistory?.let {
                    getString(R.string.collection_watched, it.episodeTitle ?: getString(R.string.collection_unknown_episode))
                } ?: getString(R.string.collection_not_watched)

                row.root.setOnClickListener {
                    if (uiRow.editing) {
                        if (!selected.add(video.mediaKey)) selected.remove(video.mediaKey)
                        render()
                    } else {
                        openVideo(video)
                    }
                }
                row.root.setOnLongClickListener {
                    if (uiRow.editing) return@setOnLongClickListener false
                    showPeekContextMenu(
                        anchorCard = row.root,
                        actions = listOf(
                            PeekMenuAction(
                                label = getString(R.string.collection_peek_play),
                                iconRes = R.drawable.ic_play,
                                onClick = { openVideo(video) },
                            ),
                            PeekMenuAction(
                                label = getString(R.string.collection_remove),
                                iconRes = R.drawable.ic_trash,
                                danger = true,
                                onClick = {
                                    repository.removeFavorite(video.mediaKey)
                                    failedKeys.remove(video.mediaKey)
                                    render()
                                },
                            ),
                        ),
                    )
                    true
                }
            }
        }
    }

    private companion object {
        const val KEY_ONLY_UPDATED = "onlyUpdated"
        const val KEY_SORT = "sortOrder"
        const val KEY_EDITING = "editing"
        const val KEY_SELECTED = "selected"
    }
}
