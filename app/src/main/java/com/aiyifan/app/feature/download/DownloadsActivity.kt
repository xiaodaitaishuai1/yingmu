package com.aiyifan.app.feature.download

import com.aiyifan.app.core.startup.AppMode
import com.aiyifan.app.core.startup.StartupSession
import com.aiyifan.app.feature.startup.StartupActivity

import android.os.Bundle
import android.text.format.Formatter
import android.view.View
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.recyclerview.widget.LinearLayoutManager
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import androidx.activity.OnBackPressedCallback
import com.aiyifan.app.core.download.DownloadQueueAction
import com.aiyifan.app.core.download.DownloadTask
import com.aiyifan.app.core.download.OfflineDownloadRepository
import com.aiyifan.app.core.download.STOP_REASON_QUEUE
import com.aiyifan.app.core.ui.PeekMenuAction
import com.aiyifan.app.core.ui.SwipeRevealLayout
import com.aiyifan.app.core.ui.PressFeedbackTier
import com.aiyifan.app.core.ui.applySystemBarsPadding
import com.aiyifan.app.core.ui.attachPressFeedback
import com.aiyifan.app.core.ui.clipToRoundedOutline
import com.aiyifan.app.core.ui.setupEdgeToEdge
import com.aiyifan.app.core.ui.showDestructiveConfirmation
import com.aiyifan.app.core.ui.showPeekContextMenu
import com.aiyifan.app.databinding.ActivityDownloadsBinding
import com.bumptech.glide.Glide
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class DownloadsActivity : AppCompatActivity() {
    private lateinit var binding: ActivityDownloadsBinding
    private val repository get() = AppGraph.downloadRepository
    private val busy = mutableSetOf<String>()
    private val selected = linkedSetOf<String>()
    private var editing = false
    private var loaded = false
    private val exitEdit = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = setEditing(false)
    }
    private val activeAdapter = DownloadAdapter(
        click = ::clickTask,
        onSwipeRemove = { id ->
            if (repository.get(id)?.inQueue == true) {
                operation(id) { repository.remove(id) }
            }
        },
        longPress = ::onLongPressTask,
    )

    private fun onLongPressTask(anchorCard: View, row: DownloadRow, swipeLayout: SwipeRevealLayout) {
        if (row.id !in selectableIds()) return
        if (editing) {
            if (!selected.add(row.id)) selected.remove(row.id)
            render()
            return
        }
        val primaryLabel = when {
            row.isFailed -> getString(R.string.download_peek_retry)
            row.showPauseIcon -> getString(R.string.download_peek_pause)
            else -> getString(R.string.download_peek_start)
        }
        val primaryIcon = when {
            row.isFailed -> R.drawable.ic_retry
            row.showPauseIcon -> R.drawable.ic_pause
            else -> R.drawable.ic_play
        }
        val actions = buildList {
            if (row.enabled) {
                add(
                    PeekMenuAction(
                        label = primaryLabel,
                        iconRes = primaryIcon,
                        onClick = { performAction(row.id) },
                    ),
                )
            }
            if (row.canDelete) {
                add(
                    PeekMenuAction(
                        label = getString(R.string.download_peek_delete_task),
                        iconRes = R.drawable.ic_trash,
                        danger = true,
                        onClick = {
                            swipeLayout.animateRemoveAndCollapse {
                                if (repository.get(row.id)?.inQueue == true) {
                                    operation(row.id) { repository.remove(row.id) }
                                }
                            }
                        },
                    ),
                )
            }
        }
        if (actions.isNotEmpty()) {
            showPeekContextMenu(anchorCard, actions)
        }
    }

    private fun clickTask(id: String) {
        if (editing) {
            if (id !in selectableIds()) return
            if (!selected.add(id)) selected.remove(id)
            render()
        } else if (id !in busy && repository.get(id)?.canBatchControl == true) {
            performAction(id)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        if (StartupSession.mode != AppMode.ONLINE) {
            super.onCreate(null)
            StartupActivity.restart(this, openDownloads = intent.getBooleanExtra(EXTRA_FROM_NOTIFICATION, false))
            return
        }
        super.onCreate(savedInstanceState)
        setupEdgeToEdge()
        binding = ActivityDownloadsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarsPadding(left = true, right = true, bottom = false)
        binding.topBar.applySystemBarsPadding(top = true, growHeight = true)
        binding.editActions.root.applySystemBarsPadding(bottom = true)
        binding.storage.applySystemBarsPadding(bottom = true)
        binding.backButton.attachPressFeedback(PressFeedbackTier.ICON)
        binding.backButton.setOnClickListener { finish() }
        editing = savedInstanceState?.getBoolean("editing") == true
        savedInstanceState?.getStringArrayList("selected")?.let(selected::addAll)
        onBackPressedDispatcher.addCallback(this, exitEdit)
        binding.editButton.attachPressFeedback(PressFeedbackTier.BUTTON)
        binding.editButton.setOnClickListener { setEditing(!editing) }
        binding.queueBannerMeta.setOnClickListener { showDownloadCountDialog(::render) }
        binding.viewLibraryButton.attachPressFeedback(PressFeedbackTier.LINK)
        binding.viewLibraryButton.setOnClickListener { finish() }
        binding.editActions.selectAll.attachPressFeedback(PressFeedbackTier.BUTTON)
        binding.editActions.removeSelected.attachPressFeedback(PressFeedbackTier.BUTTON)
        binding.startAllButton.attachPressFeedback(PressFeedbackTier.BUTTON)
        binding.parallelButton.attachPressFeedback(PressFeedbackTier.BUTTON)
        binding.editActions.selectAll.setOnClickListener {
            val ids = selectableIds()
            if (selected.containsAll(ids)) selected.clear() else selected.addAll(ids)
            render()
        }
        binding.editActions.removeSelected.setOnClickListener {
            val ids = selected.toList()
            showDestructiveConfirmation(R.string.download_delete_title, getString(R.string.download_remove_confirm, ids.size),
                R.string.download_delete) {
                setEditing(false)
                ids.filter { repository.get(it)?.inQueue == true }.forEach { id -> operation(id) { repository.remove(id) } }
            }
        }
        binding.parallelButton.setOnClickListener { showDownloadCountDialog(::render) }
        binding.recycler.layoutManager = LinearLayoutManager(this)
        binding.recycler.itemAnimator = null
        binding.recycler.adapter = activeAdapter
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                try {
                    repository.recoverFromForeground()
                } catch (error: CancellationException) { throw error }
                catch (_: Exception) { showOperationFailure() }
                loaded = true
                val storageTicker = flow {
                    while (true) {
                        delay(1_000)
                        emit(Unit)
                    }
                }
                // Completion and removal refresh storage immediately. The ticker also picks up disk changes
                // that don't emit a task update, such as space freed by other apps.
                val taskChanges = repository.tasks.onEach { render() }.map { Unit }
                merge(taskChanges, storageTicker).conflate().collect { renderStorage() }
            }
        }
        render()
    }

    companion object {
        internal const val EXTRA_FROM_NOTIFICATION = "downloadNotification"
    }

    private suspend fun renderStorage() {
        val (used, remaining) = repository.storageBytes()
        val text = getString(
            R.string.download_storage,
            Formatter.formatShortFileSize(this, used),
            Formatter.formatShortFileSize(this, remaining),
        )
        if (binding.storage.text != text) binding.storage.text = text
    }

    private fun render() {
        val active = repository.tasks.value.orderedQueue()
        val ids = selectableIds()
        if (loaded) selected.retainAll(ids)
        exitEdit.isEnabled = editing
        binding.backButton.isVisible = !editing
        binding.queueTitle.text = when {
            !editing -> getString(R.string.download_queue_title)
            selected.isNotEmpty() -> getString(R.string.download_queue_selected_count, selected.size)
            else -> getString(R.string.download_queue_edit_title)
        }
        binding.editButton.setText(if (editing) R.string.download_done else R.string.download_edit)
        binding.editButton.setBackgroundResource(if (editing) R.drawable.bg_accent_pill else R.drawable.bg_chip)
        binding.editButton.setTextColor(
            getColor(if (editing) R.color.download_primary_label else R.color.text_primary),
        )
        binding.editButton.isEnabled = editing || ids.isNotEmpty()
        binding.batchActions.isVisible = !editing
        binding.storage.isVisible = !editing
        binding.editActions.renderSelection(editing, selected.size, ids.size)
        val batch = active.filter { it.canBatchControl }
        val pauseAll = batch.isNotEmpty() && batch.none { it.canStart }
        binding.startAllButton.apply {
            setText(if (pauseAll) R.string.download_pause_all else R.string.download_start_all)
            setIconResource(if (pauseAll) R.drawable.ic_pause else R.drawable.ic_play)
            isEnabled = batch.isNotEmpty() && batch.none { it.id in busy }
            setOnClickListener {
                val targets = batch.map { it.id }.toSet()
                if (pauseAll) repository.applyQueueAction(DownloadQueueAction.PAUSE, targets) else startTasks(targets)
            }
        }
        binding.parallelButton.text = getString(R.string.download_parallel, repository.parallelDownloads)
        val runningCount = active.count { repository.episodeState(it) == LibraryEpisodeState.DOWNLOADING }
        binding.queueBannerStatus.text = when {
            active.isEmpty() -> getString(R.string.download_queue_banner_idle)
            runningCount > 0 -> getString(R.string.download_queue_banner_running, runningCount)
            else -> getString(R.string.download_queue_banner_paused)
        }
        val netLabel = getString(
            if (repository.mobileDataAllowed) R.string.download_queue_net_mobile else R.string.download_queue_net_wifi,
        )
        binding.queueBannerMeta.text = getString(R.string.download_queue_banner_meta, active.size, netLabel)
        val queueBytes = active.sumOf { task ->
            task.download.contentLength.takeIf { it > 0L }
                ?: task.usableEstimatedTotalBytes
                ?: task.bytesDownloaded.coerceAtLeast(0L)
        }
        binding.activeHint.text = if (queueBytes > 0L) {
            getString(
                R.string.download_queue_count_with_size,
                active.size,
                Formatter.formatShortFileSize(this, queueBytes),
            )
        } else {
            getString(R.string.download_queue_count, active.size)
        }
        binding.activeSectionHeader.isVisible = active.isNotEmpty()
        activeAdapter.submitList(active.map(::row))
        binding.emptyView.isVisible = active.isEmpty()
        renderRecentCompleted()
    }

    private fun renderRecentCompleted() {
        val pending = repository.pendingCompletedRemovals.value
        val entries = repository.tasks.value
            .filterNot { it.id in pending }
            .mapNotNull(DownloadTask::completedLibraryDownload)
        val films = downloadFilms(entries, repository::filmSnapshot).take(2)
        binding.recentCompletedSection.isVisible = !editing && films.isNotEmpty()
        binding.recentCompletedContainer.removeAllViews()
        if (editing || films.isEmpty()) return
        val density = resources.displayMetrics.density
        val pad = (10 * density).toInt()
        val gap = (10 * density).toInt()
        val coverW = (50 * density).toInt()
        val coverH = (64 * density).toInt()
        films.forEach { film ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(pad, pad, pad, pad)
                setBackgroundResource(R.drawable.bg_surface)
                isClickable = true
                isFocusable = true
                attachPressFeedback(PressFeedbackTier.CARD)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = gap }
                setOnClickListener {
                    startActivity(DownloadCollectionActivity.intent(this@DownloadsActivity, film.detail))
                }
                setOnLongClickListener {
                    showPeekContextMenu(
                        anchorCard = this,
                        actions = listOf(
                            PeekMenuAction(
                                label = getString(R.string.download_peek_enter_collection),
                                iconRes = R.drawable.ic_play,
                                onClick = {
                                    startActivity(DownloadCollectionActivity.intent(this@DownloadsActivity, film.detail))
                                },
                            ),
                            PeekMenuAction(
                                label = getString(R.string.download_peek_delete_film),
                                iconRes = R.drawable.ic_trash,
                                danger = true,
                                onClick = {
                                    val removeIds = film.completed.map { it.id }
                                    if (removeIds.isNotEmpty()) {
                                        showDestructiveConfirmation(
                                            R.string.download_library_delete_title,
                                            getString(R.string.download_remove_films, 1, removeIds.size),
                                            R.string.download_delete,
                                        ) {
                                            val removal = repository.removeCompleted(removeIds)
                                            lifecycleScope.launch {
                                                if (!removal.await()) showOperationFailure()
                                            }
                                        }
                                    }
                                },
                            ),
                        ),
                    )
                    true
                }
            }
            val poster = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundResource(R.drawable.bg_poster)
                layoutParams = LinearLayout.LayoutParams(coverW, coverH)
                clipToRoundedOutline(resources.getDimension(R.dimen.radius_sm))
            }
            Glide.with(poster)
                .load(repository.posterFile(film.detail.mediaKey))
                .placeholder(R.drawable.bg_poster)
                .error(R.drawable.bg_poster)
                .centerCrop()
                .into(poster)
            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = (11 * density).toInt()
                    marginEnd = (8 * density).toInt()
                }
            }
            info.addView(TextView(this).apply {
                text = film.detail.title
                textSize = 13.5f
                setTextColor(getColor(R.color.text_primary))
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            info.addView(TextView(this).apply {
                text = getString(
                    R.string.download_library_summary,
                    film.completed.size,
                    Formatter.formatShortFileSize(this@DownloadsActivity, film.totalBytes),
                )
                textSize = 11.5f
                setTextColor(getColor(R.color.text_secondary))
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = (3 * density).toInt() }
            })
            val badge = TextView(this).apply {
                text = getString(R.string.download_queue_completed_badge)
                textSize = 10.5f
                setTextColor(getColor(R.color.accent_text))
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setBackgroundResource(R.drawable.bg_mine_icon)
                setPadding((8 * density).toInt(), (3 * density).toInt(), (8 * density).toInt(), (3 * density).toInt())
            }
            card.addView(poster)
            card.addView(info)
            card.addView(badge)
            binding.recentCompletedContainer.addView(card)
        }
    }

    private fun row(task: DownloadTask): DownloadRow {
        val download = task.download
        val metadata = task.metadata
        val state = repository.episodeState(task)
        val status = when {
            metadata == null -> R.string.download_unreadable
            download.stopReason == OfflineDownloadRepository.STOP_REASON_TIMEOUT -> R.string.download_timeout_paused
            download.state == Download.STATE_FAILED -> task.failure.queueMessage()
            state == LibraryEpisodeState.QUEUED -> R.string.download_row_queued
            state == LibraryEpisodeState.WAITING_WIFI -> R.string.download_row_wait_wifi
            state == LibraryEpisodeState.DOWNLOADING -> R.string.download_row_running
            else -> state.label()
        }
        val action = when (download.state) {
            Download.STATE_FAILED -> R.string.download_retry
            Download.STATE_STOPPED -> if (task.queueAction == DownloadQueueAction.PAUSE) R.string.download_pause else R.string.download_resume
            else -> R.string.download_pause
        }
        val statusColor = when {
            metadata == null || download.state == Download.STATE_FAILED -> R.color.destructive_text
            state == LibraryEpisodeState.QUEUED -> R.color.download_queued_text
            state == LibraryEpisodeState.DOWNLOADING -> R.color.accent
            else -> R.color.text_secondary
        }
        val percent = downloadPercent(task.bytesDownloaded, download.contentLength, task.percentDownloaded) ?: 0
        val running = state == LibraryEpisodeState.DOWNLOADING
        val failed = metadata == null || download.state == Download.STATE_FAILED
        val queued = !running && !failed && state != LibraryEpisodeState.PAUSED
        val badgeText = when {
            failed -> getString(R.string.download_queue_badge_failed_full)
            running -> getString(R.string.download_queue_badge_active)
            state == LibraryEpisodeState.PAUSED -> getString(R.string.download_queue_badge_paused)
            else -> getString(R.string.download_queue_badge_unstarted)
        }
        val statusText = when {
            failed -> "${getString(R.string.download_queue_badge_failed)} · ${getString(R.string.download_row_percent, percent)}"
            running -> "${getString(status)} · ${getString(R.string.download_row_percent, percent)}"
            state == LibraryEpisodeState.PAUSED -> "${getString(R.string.download_paused)} · ${getString(R.string.download_row_percent, percent)}"
            else -> "${getString(status)} · ${getString(R.string.download_row_percent, percent)}"
        }
        val sizeText = when {
            failed -> getString(status)
            task.bytesDownloaded > 0 && download.contentLength > 0 ->
                "${Formatter.formatShortFileSize(this, task.bytesDownloaded)} / ${Formatter.formatShortFileSize(this, download.contentLength)}"
            task.bytesDownloaded > 0 -> Formatter.formatShortFileSize(this, task.bytesDownloaded)
            else -> getString(R.string.download_queue_badge_unstarted)
        }
        val sizeColor = if (failed) R.color.destructive_text else R.color.text_secondary
        val showPauseIcon = task.queueAction == DownloadQueueAction.PAUSE
        return DownloadRow(
            id = task.id,
            title = metadata?.detail?.title ?: getString(R.string.download_unknown_title),
            subtitle = metadata?.episode?.episodeTitle.orEmpty(),
            status = statusText,
            statusColor = statusColor,
            size = sizeText,
            sizeColor = sizeColor,
            percent = percent,
            action = action,
            badgeText = badgeText,
            isRunning = running,
            isQueued = queued,
            isFailed = failed,
            showPauseIcon = showPauseIcon,
            enabled = metadata != null && task.id !in busy && download.state !in listOf(Download.STATE_REMOVING, Download.STATE_RESTARTING, Download.STATE_COMPLETED),
            canDelete = task.id !in busy && download.state != Download.STATE_REMOVING,
            poster = metadata?.detail?.mediaKey?.let(repository::posterFile),
            editing = editing,
            selected = task.id in selected,
        )
    }

    private fun performAction(id: String) {
        val task = repository.get(id) ?: return
        if (task.queueAction == DownloadQueueAction.PAUSE) operation(id) { repository.pause(id) }
        else if (task.canStart) startTasks(setOf(id))
    }

    private fun setEditing(enabled: Boolean) {
        activeAdapter.closeOpenSwipe()
        editing = enabled
        selected.clear()
        render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("editing", editing)
        outState.putStringArrayList("selected", ArrayList(selected))
    }

    private fun selectableIds() = repository.tasks.value.filter {
        it.inQueue && it.download.state != Download.STATE_REMOVING && it.id !in busy
    }.map { it.id }.toSet()

    private val DownloadTask.canBatchControl: Boolean
        get() = queueAction != null || (metadata != null && download.state == Download.STATE_FAILED)

    private val DownloadTask.canStart: Boolean
        get() = metadata != null && download.stopReason != STOP_REASON_QUEUE &&
            download.state in listOf(Download.STATE_FAILED, Download.STATE_STOPPED)

    private fun startTasks(ids: Set<String>) {
        fun startable(id: String) = id !in busy && repository.get(id)?.canStart == true
        val targets = ids.filterTo(linkedSetOf(), ::startable)
        confirmDownloadNetwork(targets, ::startable) { once ->
            val current = targets.filter(::startable)
            busy.addAll(current)
            render()
            lifecycleScope.launch {
                try {
                    // A retry reads the index asynchronously. Finish submitting it before later resumes.
                    for (id in current) {
                        if (once) repository.allowOnce(listOf(id))
                        runOperation {
                            when (repository.get(id)?.download?.state) {
                                Download.STATE_FAILED -> repository.retry(id)
                                Download.STATE_STOPPED -> repository.resume(id)
                            }
                        }
                    }
                } finally {
                    busy.removeAll(current.toSet())
                    render()
                }
            }
        }
    }

    private fun operation(id: String, block: suspend () -> Unit) {
        if (!busy.add(id)) return
        render()
        lifecycleScope.launch {
            try { runOperation(block) }
            finally { busy.remove(id); render() }
        }
    }

    private suspend fun runOperation(block: suspend () -> Unit) {
        try { block() }
        catch (error: CancellationException) { throw error }
        catch (_: com.aiyifan.app.core.download.DownloadNetworkUnavailableException) {
            Toast.makeText(this, R.string.download_retry_network_unavailable, Toast.LENGTH_LONG).show()
        }
        catch (_: Exception) { showOperationFailure() }
    }

    private fun showOperationFailure() {
        Toast.makeText(this, R.string.download_operation_failed, Toast.LENGTH_LONG).show()
    }
}
