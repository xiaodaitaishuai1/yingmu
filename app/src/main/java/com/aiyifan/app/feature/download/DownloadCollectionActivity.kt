@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.aiyifan.app.feature.download

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.format.Formatter
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.download.DownloadTask
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.model.WatchHistory
import com.aiyifan.app.core.ui.AppBottomSheetDialog
import com.aiyifan.app.core.ui.PeekMenuAction
import com.aiyifan.app.core.ui.PressFeedbackTier
import com.aiyifan.app.core.ui.RichOptionItem
import com.aiyifan.app.core.ui.applySystemBarsPadding
import com.aiyifan.app.core.ui.attachPressFeedback
import com.aiyifan.app.core.ui.clipToRoundedOutline
import com.aiyifan.app.core.ui.setRichOptionsContent
import com.aiyifan.app.core.ui.setupEdgeToEdge
import com.aiyifan.app.core.ui.showDestructiveConfirmation
import com.aiyifan.app.core.ui.showPeekContextMenu
import com.aiyifan.app.databinding.ActivityDownloadCollectionBinding
import com.aiyifan.app.feature.history.WatchProgressPresentation
import com.aiyifan.app.feature.video.VideoPlayerActivity
import com.bumptech.glide.Glide
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class DownloadCollectionActivity : AppCompatActivity() {
    private enum class CollectionSort(
        @param:StringRes val labelRes: Int,
        @param:StringRes val shortLabelRes: Int,
        @param:StringRes val descRes: Int,
    ) {
        EP_ASC(R.string.download_col_sort_asc, R.string.download_col_sort_asc_short, R.string.download_col_sort_asc_desc),
        EP_DESC(R.string.download_col_sort_desc, R.string.download_col_sort_desc_short, R.string.download_col_sort_desc_desc),
        UNWATCHED_FIRST(R.string.download_col_sort_unwatched, R.string.download_col_sort_unwatched_short, R.string.download_col_sort_unwatched_desc),
        SIZE_DESC(R.string.download_col_sort_size, R.string.download_col_sort_size_short, R.string.download_col_sort_size_desc),
    }

    private lateinit var binding: ActivityDownloadCollectionBinding
    private lateinit var mediaKey: String
    private val repository get() = AppGraph.downloadRepository
    private var currentFilm: DownloadFilm? = null
    private var completed = emptyList<LibraryDownload>()
    private var histories = emptyMap<String, WatchHistory>()
    private val cachedDurations = mutableMapOf<String, Long>()
    private val attemptedDurationIds = mutableSetOf<String>()
    private var scanningDurationIds = emptySet<String>()
    private var durationLoadJob: Job? = null
    private var sortOrder = CollectionSort.EP_ASC
    private val selected = linkedSetOf<String>()
    private var editing = false
    private val exitEdit = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = setEditing(false)
    }
    private val adapter = DownloadCollectionAdapter(
        click = ::clickEpisode,
        onSwipeRemove = { id -> removeEpisodes(listOf(id)) },
        longPress = ::longPressEpisode,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mediaKey = intent.getStringExtra(EXTRA_KEY)?.takeIf(String::isNotBlank) ?: run {
            finish()
            return
        }
        editing = savedInstanceState?.getBoolean(STATE_EDITING) ?: false
        savedInstanceState?.getString(STATE_SORT)?.let { name ->
            sortOrder = CollectionSort.entries.firstOrNull { it.name == name } ?: CollectionSort.EP_ASC
        }
        savedInstanceState?.getStringArrayList(STATE_SELECTED)?.let(selected::addAll)
        setupEdgeToEdge()
        binding = ActivityDownloadCollectionBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarsPadding(left = true, top = true, right = true, bottom = false)
        binding.contentScroll.applySystemBarsPadding(bottom = true)
        binding.editActions.root.applySystemBarsPadding(bottom = true)
        val initialTitle = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        binding.heroTitle.text = initialTitle
        ViewCompat.setAccessibilityHeading(binding.collectionTitle, true)
        binding.heroPoster.clipToRoundedOutline(resources.getDimension(R.dimen.radius_md))
        binding.backButton.attachPressFeedback(PressFeedbackTier.ICON)
        binding.backButton.setOnClickListener { finish() }
        binding.sortButton.attachPressFeedback(PressFeedbackTier.BUTTON)
        binding.sortButton.setOnClickListener { showSortSheet() }
        binding.editButton.attachPressFeedback(PressFeedbackTier.BUTTON)
        binding.editButton.setOnClickListener { setEditing(!editing) }
        binding.cleanWatchedBar.cleanWatchedButton.attachPressFeedback(PressFeedbackTier.BUTTON)
        binding.cleanWatchedBar.cleanWatchedButton.setOnClickListener { cleanWatchedEpisodes() }
        binding.resumePlayButton.attachPressFeedback(PressFeedbackTier.BUTTON)
        binding.resumePlayButton.setOnClickListener { resumeOfflinePlayback() }
        binding.editActions.selectAll.attachPressFeedback(PressFeedbackTier.BUTTON)
        binding.editActions.removeSelected.attachPressFeedback(PressFeedbackTier.BUTTON)
        onBackPressedDispatcher.addCallback(this, exitEdit)
        exitEdit.isEnabled = editing
        binding.episodes.layoutManager = LinearLayoutManager(this)
        binding.episodes.adapter = adapter
        binding.episodes.itemAnimator = null
        binding.editActions.selectAll.setOnClickListener {
            val available = selectableIds()
            if (selected.size == available.size) selected.clear() else selected.addAll(available)
            render()
        }
        binding.editActions.removeSelected.setOnClickListener { confirmRemoval() }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                try {
                    repository.awaitLoaded()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "Could not load downloads", error)
                    showFailure()
                }
                try {
                    histories = AppGraph.catalogRepository.episodeHistories(mediaKey).associateBy { it.episodeKey }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "Could not load offline watch progress", error)
                }
                combine(repository.tasks, repository.pendingCompletedRemovals) { tasks, _ -> tasks }
                    .collect(::refreshEpisodes)
            }
        }
    }

    private fun refreshEpisodes(tasks: List<DownloadTask>) {
        val entries = tasks.filter { it.metadata?.detail?.mediaKey == mediaKey }
            .mapNotNull(DownloadTask::completedLibraryDownload)
        val film = downloadFilms(entries, repository::filmSnapshot).singleOrNull()
        currentFilm = film
        completed = film?.completed.orEmpty()
        val hasContent = completed.isNotEmpty()
        binding.heroCard.isVisible = hasContent
        binding.episodesHeader.isVisible = hasContent
        binding.emptyEpisodes.isVisible = !hasContent
        if (film != null) {
            binding.heroTitle.text = film.detail.title
            binding.collectionSummary.text = getString(
                R.string.download_library_summary,
                completed.size,
                Formatter.formatShortFileSize(this, film.totalBytes),
            )
            val metaText = listOfNotNull(film.detail.typeName, film.detail.publishTime, film.detail.updateMsg)
                .filter { it.isNotBlank() }
                .joinToString(" · ")
            binding.heroMeta.text = metaText
            binding.heroMeta.isVisible = metaText.isNotEmpty()
            Glide.with(binding.heroPoster)
                .load(repository.posterFile(mediaKey))
                .placeholder(R.drawable.bg_poster)
                .error(R.drawable.bg_poster)
                .centerCrop()
                .into(binding.heroPoster)
        }
        if (completed.isEmpty()) editing = false
        render()
        loadMissingDurations(completed)
    }

    private fun loadMissingDurations(items: List<LibraryDownload>) {
        val missing = items.filter { item ->
            val historyDuration = histories[item.episode.episodeKey]?.durationMs ?: 0L
            historyDuration <= 0L && item.id !in cachedDurations && item.id !in attemptedDurationIds
        }
        if (missing.isEmpty()) return
        val missingIds = missing.mapTo(linkedSetOf()) { it.id }
        if (durationLoadJob?.isActive == true && scanningDurationIds.containsAll(missingIds)) return
        durationLoadJob?.cancel()
        scanningDurationIds = missingIds
        durationLoadJob = lifecycleScope.launch {
            var updated = false
            try {
                for (item in missing) {
                    val duration = repository.cachedDurationMs(item.id)
                    attemptedDurationIds.add(item.id)
                    if (duration != null && duration > 0L) {
                        cachedDurations[item.id] = duration
                        updated = true
                    }
                }
            } finally {
                if (scanningDurationIds == missingIds) {
                    scanningDurationIds = emptySet()
                }
            }
            if (updated && !isFinishing && !isDestroyed) render()
        }
    }

    private fun resumeOfflinePlayback() {
        val film = currentFilm ?: return
        val latestEpisodeKey = histories.values.maxByOrNull { it.updatedAt }?.episodeKey
        val targetId = film.playId(latestEpisodeKey) ?: return
        if (repository.playableDownload(targetId) != null) {
            startActivity(VideoPlayerActivity.offlineIntent(this, targetId, mediaKey))
        }
    }

    private fun selectableIds(): Set<String> =
        completed.mapNotNullTo(linkedSetOf()) { it.id.takeUnless(repository.pendingCompletedRemovals.value::contains) }

    private fun sortedEpisodes(): List<LibraryDownload> = when (sortOrder) {
        CollectionSort.EP_ASC -> completed
        CollectionSort.EP_DESC -> completed.reversed()
        CollectionSort.UNWATCHED_FIRST -> completed.sortedWith(
            compareBy<LibraryDownload> { item ->
                val history = histories[item.episode.episodeKey]
                when {
                    history == null -> 1
                    WatchProgressPresentation.completed(history.progressMs, history.durationMs) -> 2
                    else -> 0
                }
            }.thenBy { it.order },
        )
        CollectionSort.SIZE_DESC -> completed.sortedByDescending { it.bytes.coerceAtLeast(0L) }
    }

    private fun watchedEpisodes(): List<LibraryDownload> = completed.filter { item ->
        val history = histories[item.episode.episodeKey]
        history != null && WatchProgressPresentation.completed(history.progressMs, history.durationMs)
    }

    private fun render() {
        val available = selectableIds()
        selected.retainAll(available)
        exitEdit.isEnabled = editing
        binding.collectionTitle.text = when {
            !editing -> getString(R.string.download_collection_title)
            selected.isNotEmpty() -> getString(R.string.download_col_selected_episodes, selected.size)
            else -> getString(R.string.download_col_edit_title)
        }
        binding.sortButton.isVisible = !editing && available.isNotEmpty()
        binding.sortButtonLabel.setText(sortOrder.shortLabelRes)
        binding.editButton.isVisible = available.isNotEmpty() || editing
        binding.editButton.setText(if (editing) R.string.download_done else R.string.download_edit)
        binding.editButton.setBackgroundResource(if (editing) R.drawable.bg_accent_pill else R.drawable.bg_chip)
        binding.editButton.setTextColor(
            getColor(if (editing) R.color.download_primary_label else R.color.text_primary),
        )
        val showCleanWatched = editing && available.isNotEmpty()
        val watched = if (showCleanWatched) watchedEpisodes().filter { it.id in available } else emptyList()
        binding.cleanWatchedBar.renderCleanWatched(
            visible = showCleanWatched,
            watchedCount = watched.size,
            watchedBytes = watched.sumOf { it.bytes.coerceAtLeast(0L) },
            activeDesc = getString(R.string.download_clean_col_watched_desc, watched.size),
        )
        val totalBytes = completed.sumOf { it.bytes.coerceAtLeast(0L) }
        binding.episodesHint.text = if (totalBytes > 0L) {
            getString(
                R.string.download_col_episode_count_with_size,
                completed.size,
                Formatter.formatShortFileSize(this, totalBytes),
            )
        } else {
            getString(R.string.download_col_episode_count, completed.size)
        }
        binding.editActions.renderSelection(editing, selected.size, available.size,
            if (selected.isEmpty()) R.string.download_delete else R.string.download_library_delete_count)
        val posterFile = repository.posterFile(mediaKey)
        adapter.submitList(sortedEpisodes().map { item ->
            val history = histories[item.episode.episodeKey]
            val durationMs = history?.durationMs?.takeIf { it > 0L } ?: cachedDurations[item.id]?.takeIf { it > 0L } ?: 0L
            val progressMs = history?.progressMs?.coerceAtLeast(0L) ?: 0L
            val percent = if (history != null && durationMs > 0L) watchPercentage(progressMs, durationMs) else null
            val timeLabel = when {
                history != null && WatchProgressPresentation.completed(progressMs, durationMs) ->
                    getString(R.string.episode_completed)
                durationMs > 0L ->
                    "${WatchProgressPresentation.format(progressMs)}/${WatchProgressPresentation.format(durationMs)}"
                progressMs > 0L ->
                    WatchProgressPresentation.format(progressMs)
                else ->
                    null
            }
            DownloadCollectionRow(
                download = item,
                poster = posterFile,
                watchPercent = percent,
                timeLabel = timeLabel,
                editing = editing,
                selected = item.id in selected,
                removing = item.id !in available,
            )
        })
    }

    private fun showSortSheet() {
        val options = CollectionSort.entries
        AppBottomSheetDialog(this).apply {
            setRichOptionsContent(
                title = getString(R.string.download_col_sort_sheet_title),
                subtitle = getString(R.string.download_col_sort_sheet_sub),
                items = options.map { RichOptionItem(getString(it.labelRes), getString(it.descRes)) },
                selectedIndex = options.indexOf(sortOrder),
            ) { index ->
                val chosen = options.getOrNull(index) ?: return@setRichOptionsContent
                if (sortOrder != chosen) {
                    sortOrder = chosen
                    render()
                }
            }
        }.show()
    }

    private fun cleanWatchedEpisodes() {
        val available = selectableIds()
        val watched = watchedEpisodes().filter { it.id in available }
        if (watched.isEmpty()) return
        val bytes = watched.sumOf { it.bytes.coerceAtLeast(0L) }
        val ids = watched.map { it.id }
        val removal = repository.removeCompleted(ids)
        setEditing(false)
        lifecycleScope.launch {
            if (removal.await()) {
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(
                        this@DownloadCollectionActivity,
                        getString(R.string.download_clean_watched_toast, ids.size, Formatter.formatShortFileSize(this@DownloadCollectionActivity, bytes)),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            } else if (!isFinishing) {
                showFailure()
            }
        }
    }

    private fun clickEpisode(id: String) {
        if (id !in selectableIds()) return
        if (editing) {
            if (!selected.add(id)) selected.remove(id)
            render()
        } else if (repository.playableDownload(id) != null) {
            startActivity(VideoPlayerActivity.offlineIntent(this, id, mediaKey))
        }
    }

    private fun longPressEpisode(anchorCard: View, row: DownloadCollectionRow): Boolean {
        val id = row.download.id
        if (editing || id !in selectableIds()) return false
        showPeekContextMenu(
            anchorCard = anchorCard,
            actions = listOf(
                PeekMenuAction(
                    label = getString(R.string.download_peek_play_offline),
                    iconRes = R.drawable.ic_play,
                    onClick = {
                        if (repository.playableDownload(id) != null) {
                            startActivity(VideoPlayerActivity.offlineIntent(this, id, mediaKey))
                        }
                    },
                ),
                PeekMenuAction(
                    label = getString(R.string.download_peek_delete_episode),
                    iconRes = R.drawable.ic_trash,
                    danger = true,
                    onClick = {
                        showDestructiveConfirmation(
                            R.string.download_library_delete_title,
                            getString(R.string.download_library_delete_confirmation, 1),
                            R.string.download_delete,
                        ) { removeEpisodes(listOf(id)) }
                    },
                ),
            ),
        )
        return true
    }

    private fun setEditing(enabled: Boolean) {
        adapter.closeOpenSwipe()
        editing = enabled
        selected.clear()
        render()
    }

    private fun confirmRemoval() {
        val ids = selected.toList()
        if (ids.isEmpty()) return
        showDestructiveConfirmation(
            R.string.download_library_delete_title,
            getString(R.string.download_library_delete_confirmation, ids.size),
            R.string.download_delete,
        ) { removeEpisodes(ids) }
    }

    private fun removeEpisodes(ids: List<String>) {
        val removal = repository.removeCompleted(ids)
        setEditing(false)
        lifecycleScope.launch {
            if (!removal.await() && !isFinishing) showFailure()
        }
    }

    private fun showFailure() {
        Toast.makeText(this, R.string.download_operation_failed, Toast.LENGTH_LONG).show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_EDITING, editing)
        outState.putString(STATE_SORT, sortOrder.name)
        outState.putStringArrayList(STATE_SELECTED, ArrayList(selected))
    }

    companion object {
        private const val TAG = "DownloadCollection"
        private const val EXTRA_KEY = "collectionKey"
        private const val EXTRA_TITLE = "collectionTitle"
        private const val STATE_EDITING = "editing"
        private const val STATE_SORT = "sortOrder"
        private const val STATE_SELECTED = "selected"

        internal fun intent(context: Context, detail: VideoDetail): Intent =
            Intent(context, DownloadCollectionActivity::class.java)
                .putExtra(EXTRA_KEY, detail.mediaKey)
                .putExtra(EXTRA_TITLE, detail.title)
    }
}
