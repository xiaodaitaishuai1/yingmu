@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.aiyifan.app.feature.download

import androidx.activity.OnBackPressedCallback
import androidx.annotation.StringRes
import com.aiyifan.app.core.model.WatchHistory
import com.aiyifan.app.core.ui.AppBottomSheetDialog
import com.aiyifan.app.core.ui.PeekMenuAction
import com.aiyifan.app.core.ui.PressFeedbackTier
import com.aiyifan.app.core.ui.RichOptionItem
import com.aiyifan.app.core.ui.applySystemBarsPadding
import com.aiyifan.app.core.ui.attachPressFeedback
import com.aiyifan.app.core.ui.replayStaggeredEntrance
import com.aiyifan.app.core.ui.setRichOptionsContent
import com.aiyifan.app.core.ui.showDestructiveConfirmation
import com.aiyifan.app.core.ui.showPeekContextMenu
import com.aiyifan.app.feature.history.WatchProgressPresentation
import android.content.Intent
import android.os.Bundle
import android.text.format.Formatter
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.data.readHistoryOrNull
import com.aiyifan.app.core.download.DownloadTask
import com.aiyifan.app.databinding.FragmentDownloadLibraryBinding
import com.aiyifan.app.feature.main.MainActivity
import com.aiyifan.app.feature.video.VideoPlayerActivity
import com.google.android.material.appbar.AppBarLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class DownloadLibraryFragment : Fragment(R.layout.fragment_download_library) {
    private enum class LibrarySort(
        @param:StringRes val labelRes: Int,
        @param:StringRes val shortLabelRes: Int,
        @param:StringRes val descRes: Int,
    ) {
        DOWNLOAD_TIME(R.string.download_sort_time, R.string.download_sort_time_short, R.string.download_sort_time_desc),
        WATCH_TIME(R.string.download_sort_watch, R.string.download_sort_watch_short, R.string.download_sort_watch_desc),
        SIZE_DESC(R.string.download_sort_size, R.string.download_sort_size_short, R.string.download_sort_size_desc),
        TITLE(R.string.download_sort_title, R.string.download_sort_title_short, R.string.download_sort_title_desc),
    }

    private val repository get() = AppGraph.downloadRepository
    private var films = emptyList<DownloadFilm>()
    private var watchHistories = emptyList<WatchHistory>()
    private var sortOrder = LibrarySort.DOWNLOAD_TIME

    private var views: FragmentDownloadLibraryBinding? = null
    private var queueEntryController: DownloadQueueEntryController? = null
    private var editing = false
    private val selected = linkedSetOf<String>()
    private val exitEdit = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = setEditing(false)
    }
    private val adapter = DownloadFilmAdapter(
        play = ::playFilm,
        click = ::clickFilm,
        onSwipeRemove = { film ->
            val ids = film.completed.map { it.id }
            if (ids.isNotEmpty()) remove(ids)
        },
        longPress = { cardView, film ->
            val key = film.detail.mediaKey
            if (films.none { it.detail.mediaKey == key }) return@DownloadFilmAdapter
            if (editing) {
                if (!selected.add(key)) selected.remove(key)
                render()
            } else {
                showFilmPeekMenu(cardView, film)
            }
        },
    )

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = FragmentDownloadLibraryBinding.bind(view)
        views = binding
        editing = savedInstanceState?.getBoolean("editing") ?: editing
        savedInstanceState?.getString("sortOrder")?.let { name ->
            sortOrder = LibrarySort.entries.firstOrNull { it.name == name } ?: LibrarySort.DOWNLOAD_TIME
        }
        savedInstanceState?.getStringArrayList("selectedFilms")?.let { selected.addAll(it) }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, exitEdit)
        binding.sortLibrary.attachPressFeedback(PressFeedbackTier.BUTTON)
        binding.sortLibrary.setOnClickListener { showSortSheet() }
        binding.editLibrary.attachPressFeedback(PressFeedbackTier.BUTTON)
        binding.editLibrary.setOnClickListener { setEditing(!editing) }
        binding.cleanWatchedBar.cleanWatchedButton.attachPressFeedback(PressFeedbackTier.BUTTON)
        binding.cleanWatchedBar.cleanWatchedButton.setOnClickListener { cleanWatchedEpisodes() }
        binding.editActions.root.applySystemBarsPadding(bottom = true)
        binding.editActions.selectAll.attachPressFeedback(PressFeedbackTier.BUTTON)
        binding.editActions.removeSelected.attachPressFeedback(PressFeedbackTier.BUTTON)
        binding.editActions.selectAll.setOnClickListener {
            if (selected.size == films.size) selected.clear() else selected.addAll(films.map { it.detail.mediaKey })
            render()
        }
        binding.editActions.removeSelected.setOnClickListener { confirmRemoveFilms() }
        val layoutManager = LinearLayoutManager(requireContext())
        binding.films.applySystemBarsPadding(bottom = true)
        binding.emptyState.applySystemBarsPadding(bottom = true)
        binding.films.setRootDockBottomFade(true)
        binding.films.layoutManager = layoutManager
        binding.films.adapter = adapter
        binding.films.itemAnimator = null
        configureAppBar(binding, layoutManager)
        queueEntryController = DownloadQueueEntryController(
            binding = binding,
            scope = viewLifecycleOwner.lifecycleScope,
            isHostInteractive = { isResumed && !isHidden },
        )
        binding.queueEntry.attachPressFeedback(PressFeedbackTier.CARD)
        binding.queueEntry.setOnClickListener { startActivity(Intent(requireContext(), DownloadsActivity::class.java)) }
        binding.browseHome.attachPressFeedback(PressFeedbackTier.BUTTON)
        binding.browseHome.setOnClickListener { (requireActivity() as MainActivity).selectHome() }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                try {
                    repository.awaitLoaded()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    showFailure()
                }
                var previous: List<DownloadTask>? = null
                var previousRemovals: Set<String>? = null
                combine(repository.tasks, repository.pendingCompletedRemovals) { tasks, pending -> tasks to pending }
                    .collect { (tasks, pending) ->
                        val old = previous
                        // 只有下载进度变动时，已完成的影片及其观看记录无需重新查询、排序。
                        val progressOnly = old != null && previousRemovals == pending && old.size == tasks.size &&
                            tasks.indices.all { index -> old[index].download === tasks[index].download }
                        if (progressOnly) renderQueue(tasks, pending) else renderDownloads(tasks)
                        previous = tasks
                        previousRemovals = pending
                    }
            }
        }
    }

    private fun configureAppBar(binding: FragmentDownloadLibraryBinding, layoutManager: LinearLayoutManager) {
        val appBar = binding.downloadAppBar
        val list = binding.films
        fun contentOverflows(): Boolean {
            if (!list.isVisible) return false
            if (list.canScrollVertically(-1) || list.canScrollVertically(1)) return true
            val lastRow = layoutManager.findViewByPosition(layoutManager.itemCount - 1) ?: return false
            // ScrollingViewBehavior includes any collapsible app bar height in the list viewport.
            val expandedListBottom = list.height - appBar.totalScrollRange - list.paddingBottom
            return layoutManager.getDecoratedBottom(lastRow) > expandedListBottom
        }

        var collapsible = false
        binding.downloadScrollArea.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val overflows = contentOverflows()
            if (overflows == collapsible) return@addOnLayoutChangeListener
            collapsible = overflows
            // Material uses the same scroll flags for layout, gestures and accessibility actions.
            val flags = if (overflows) {
                AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL or AppBarLayout.LayoutParams.SCROLL_FLAG_ENTER_ALWAYS or
                    AppBarLayout.LayoutParams.SCROLL_FLAG_SNAP
            } else {
                AppBarLayout.LayoutParams.SCROLL_FLAG_NO_SCROLL
            }
            appBar.children.forEach { (it.layoutParams as AppBarLayout.LayoutParams).scrollFlags = flags }
            appBar.setExpanded(true, false)
        }
    }

    private suspend fun renderDownloads(tasks: List<DownloadTask>) {
        val pending = repository.pendingCompletedRemovals.value
        val entries = tasks.filterNot { it.id in pending }.mapNotNull(DownloadTask::completedLibraryDownload)
        films = downloadFilms(entries, repository::filmSnapshot)
        val mediaKeys = films.mapTo(linkedSetOf()) { it.detail.mediaKey }
        try {
            watchHistories = if (mediaKeys.isEmpty()) {
                emptyList()
            } else {
                AppGraph.catalogRepository.episodeHistories(mediaKeys)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // 观看记录加载失败不影响离线列表展示
        }
        selected.retainAll(mediaKeys)
        if (films.isEmpty()) editing = false
        render()
    }

    private fun sortedFilms(): List<DownloadFilm> = when (sortOrder) {
        LibrarySort.DOWNLOAD_TIME -> films
        LibrarySort.WATCH_TIME -> {
            val latestByMedia = watchHistories.groupBy { it.mediaKey }
                .mapValues { (_, list) -> list.maxOf { it.updatedAt } }
            films.sortedByDescending { latestByMedia[it.detail.mediaKey] ?: 0L }
        }
        LibrarySort.SIZE_DESC -> films.sortedByDescending { it.totalBytes }
        LibrarySort.TITLE -> films.sortedBy { it.detail.title }
    }

    private fun watchedCompletedEpisodes(): List<LibraryDownload> {
        val historyByEpisode = watchHistories.associateBy { it.mediaKey to it.episodeKey }
        return films.flatMap { film ->
            film.completed.filter { ep ->
                val history = historyByEpisode[film.detail.mediaKey to ep.episode.episodeKey]
                history != null && WatchProgressPresentation.completed(history.progressMs, history.durationMs)
            }
        }
    }

    private fun render() {
        val binding = views ?: return
        val context = requireContext()
        val pending = repository.pendingCompletedRemovals.value
        val ordered = sortedFilms()
        adapter.submitList(ordered.map {
            val key = it.detail.mediaKey
            DownloadFilmRow(it, repository.posterFile(key), editing, key in selected)
        })
        exitEdit.isEnabled = editing && !isHidden
        (activity as? MainActivity)?.setFloatingDockVisible(!(editing && !isHidden))
        binding.films.setRootDockBottomFade(!editing)
        binding.pageTitle.text = when {
            !editing -> getString(R.string.download_action)
            selected.isNotEmpty() -> getString(R.string.download_batch_selected_films, selected.size)
            else -> getString(R.string.download_batch_manage_title)
        }
        binding.sortLibrary.isVisible = !editing && films.isNotEmpty()
        binding.sortLibraryLabel.setText(sortOrder.shortLabelRes)
        binding.editLibrary.isVisible = films.isNotEmpty()
        binding.editLibrary.setText(if (editing) R.string.download_done else R.string.download_edit)
        binding.editLibrary.setBackgroundResource(if (editing) R.drawable.bg_accent_pill else R.drawable.bg_chip)
        binding.editLibrary.setTextColor(
            context.getColor(if (editing) R.color.download_primary_label else R.color.text_primary),
        )
        binding.editActions.renderSelection(editing, selected.size, films.size)
        val showCleanWatched = editing && films.isNotEmpty()
        val watched = if (showCleanWatched) watchedCompletedEpisodes() else emptyList()
        binding.cleanWatchedBar.renderCleanWatched(
            visible = showCleanWatched,
            watchedCount = watched.size,
            watchedBytes = watched.sumOf { it.bytes.coerceAtLeast(0L) },
            activeDesc = getString(R.string.download_clean_watched_desc),
        )
        binding.libraryHeader.isVisible = films.isNotEmpty()
        val totalBytes = films.sumOf { it.totalBytes }
        binding.filmCount.text = if (totalBytes > 0L) {
            getString(R.string.download_film_count_with_size, films.size, Formatter.formatShortFileSize(context, totalBytes))
        } else {
            getString(R.string.download_film_count, films.size)
        }
        binding.films.isVisible = films.isNotEmpty()
        binding.emptyScroll.isVisible = films.isEmpty()
        renderQueue(repository.tasks.value, pending)
    }

    private fun renderQueue(tasks: List<DownloadTask>, pending: Set<String>) {
        val binding = views ?: return
        val queue = tasks.orderedQueue().filterNot { it.id in pending }
        queueEntryController?.submit(queue.map(::toQueueEntryCandidate), editing)
        binding.browseHome.isVisible = queue.isEmpty()
        binding.emptyMessage.setText(if (queue.isEmpty()) R.string.download_library_empty else R.string.download_library_pending)
    }

    private fun showSortSheet() {
        val options = LibrarySort.entries
        AppBottomSheetDialog(requireContext()).apply {
            setRichOptionsContent(
                title = getString(R.string.download_sort_sheet_title),
                subtitle = getString(R.string.download_sort_sheet_sub),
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
        val watched = watchedCompletedEpisodes()
        if (watched.isEmpty()) return
        val bytes = watched.sumOf { it.bytes.coerceAtLeast(0L) }
        val ids = watched.map { it.id }
        val removal = repository.removeCompleted(ids)
        viewLifecycleOwner.lifecycleScope.launch {
            if (removal.await()) {
                context?.let { ctx ->
                    Toast.makeText(
                        ctx,
                        ctx.getString(R.string.download_clean_watched_toast, ids.size, Formatter.formatShortFileSize(ctx, bytes)),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            } else {
                showFailure()
            }
        }
    }

    private fun showFilmPeekMenu(anchorCard: View, film: DownloadFilm) {
        showPeekContextMenu(
            anchorCard = anchorCard,
            actions = listOf(
                PeekMenuAction(
                    label = getString(R.string.download_peek_enter_collection),
                    iconRes = R.drawable.ic_play,
                    onClick = { showEpisodes(film.detail.mediaKey) },
                ),
                PeekMenuAction(
                    label = getString(R.string.download_peek_delete_film),
                    iconRes = R.drawable.ic_trash,
                    danger = true,
                    onClick = { confirmRemoveSingleFilm(film) },
                ),
            ),
        )
    }

    private fun confirmRemoveSingleFilm(film: DownloadFilm) {
        val ids = film.completed.map { it.id }
        if (ids.isEmpty()) return
        (requireActivity() as AppCompatActivity).showDestructiveConfirmation(
            R.string.download_library_delete_title,
            getString(R.string.download_remove_films, 1, ids.size),
            R.string.download_delete,
        ) {
            remove(ids)
        }
    }

    private fun clickFilm(key: String) {
        if (editing) {
            if (films.none { it.detail.mediaKey == key }) return
            if (!selected.add(key)) selected.remove(key)
            render()
        } else showEpisodes(key)
    }

    private fun setEditing(enabled: Boolean) {
        adapter.closeOpenSwipe()
        editing = enabled
        selected.clear()
        render()
    }

    private fun confirmRemoveFilms() {
        val targets = films.filter { it.detail.mediaKey in selected }
        val ids = targets.flatMap { film -> film.completed.map { it.id } }
        if (ids.isEmpty()) return
        (requireActivity() as AppCompatActivity).showDestructiveConfirmation(
            R.string.download_library_delete_title,
            getString(R.string.download_remove_films, targets.size, ids.size),
            R.string.download_delete,
        ) {
            setEditing(false)
            remove(ids)
        }
    }

    override fun onResume() {
        super.onResume()
        queueEntryController?.onHostVisibilityChanged()
    }

    override fun onPause() {
        queueEntryController?.onHostVisibilityChanged()
        super.onPause()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (hidden) {
            if (editing) setEditing(false)
            (activity as? MainActivity)?.setFloatingDockVisible(true)
        } else {
            (activity as? MainActivity)?.setFloatingDockVisible(!editing)
            view?.let { FragmentDownloadLibraryBinding.bind(it).films.replayStaggeredEntrance() }
        }
        queueEntryController?.onHostVisibilityChanged()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("editing", editing)
        outState.putString("sortOrder", sortOrder.name)
        outState.putStringArrayList("selectedFilms", ArrayList(selected))
    }

    private fun toQueueEntryCandidate(task: DownloadTask): QueueEntryCandidate = QueueEntryCandidate(
        id = task.id,
        mediaTitle = task.metadata?.detail?.title,
        episodeTitle = task.metadata?.episode?.episodeTitle,
        state = repository.episodeState(task),
        readable = task.metadata != null,
        bytesDownloaded = task.bytesDownloaded,
        contentLength = task.download.contentLength,
        segmentPercent = task.percentDownloaded,
    )

    private fun playFilm(mediaKey: String) {
        val film = films.firstOrNull { it.detail.mediaKey == mediaKey } ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val history = readHistoryOrNull { AppGraph.catalogRepository.latestHistory(setOf(mediaKey)) }?.get(mediaKey)
            val available = film.completed.filter { repository.playableDownload(it.id) != null }
            if (isResumed) film.copy(completed = available).playId(history?.episodeKey)?.let(::play)
        }
    }

    private fun play(id: String) {
        repository.playableDownload(id)?.metadata?.let {
            startActivity(VideoPlayerActivity.offlineIntent(requireContext(), id, it.detail.mediaKey))
        }
    }

    private fun showEpisodes(mediaKey: String) {
        val film = films.firstOrNull { it.detail.mediaKey == mediaKey } ?: return
        startActivity(DownloadCollectionActivity.intent(requireContext(), film.detail))
    }

    private fun remove(ids: List<String>) {
        val removal = repository.removeCompleted(ids)
        viewLifecycleOwner.lifecycleScope.launch {
            if (!removal.await()) showFailure()
        }
    }

    private fun showFailure() {
        Toast.makeText(requireContext(), R.string.download_operation_failed, Toast.LENGTH_LONG).show()
    }

    override fun onDestroyView() {
        (activity as? MainActivity)?.setFloatingDockVisible(true)
        queueEntryController?.release()
        queueEntryController = null
        views?.films?.adapter = null
        views = null
        super.onDestroyView()
    }
}
