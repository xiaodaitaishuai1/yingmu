package com.aiyifan.app.feature.history

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.aiyifan.app.BuildConfig
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.data.ShortDramaDiscovery
import com.aiyifan.app.core.data.anime.isAnimeKey
import com.aiyifan.app.core.data.readHistoryOrNull
import com.aiyifan.app.core.model.WatchHistory
import com.aiyifan.app.core.startup.AppMode
import com.aiyifan.app.core.startup.StartupSession
import com.aiyifan.app.core.ui.ContentStatusKind
import com.aiyifan.app.core.ui.PeekMenuAction
import com.aiyifan.app.core.ui.PressFeedbackTier
import com.aiyifan.app.core.ui.applySystemBarsPadding
import com.aiyifan.app.core.ui.attachPressFeedback
import com.aiyifan.app.core.ui.catalogChip
import com.aiyifan.app.core.ui.renderContentStatus
import com.aiyifan.app.core.ui.setupEdgeToEdge
import com.aiyifan.app.core.ui.showDestructiveConfirmation
import com.aiyifan.app.core.ui.showPeekContextMenu
import com.aiyifan.app.databinding.ActivitySimpleListBinding
import com.aiyifan.app.feature.startup.StartupActivity
import com.aiyifan.app.feature.video.VideoPlayerActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Calendar

class HistoryActivity : AppCompatActivity() {
    private lateinit var binding: ActivitySimpleListBinding
    private lateinit var adapter: WatchHistoryAdapter
    private var items = emptyList<WatchHistory>()
    private var allItems = emptyList<WatchHistory>()
    private var scope = Scope.ALL
    private var readFailed = false
    private var historyJob: Job? = null
    private var removeListener: (() -> Unit)? = null
    private val repository get() = AppGraph.catalogRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        if (StartupSession.mode != AppMode.ONLINE) {
            super.onCreate(null)
            StartupActivity.restart(this)
            return
        }
        super.onCreate(savedInstanceState)
        setupEdgeToEdge()
        binding = ActivitySimpleListBinding.inflate(layoutInflater)
        scope = (savedInstanceState?.getString(SCOPE) ?: intent.getStringExtra(SCOPE))
            ?.let { name -> Scope.entries.firstOrNull { it.name == name } } ?: Scope.ALL
        setContentView(binding.root)
        binding.root.applySystemBarsPadding(left = true, right = true, bottom = false)
        binding.topBar.applySystemBarsPadding(top = true, growHeight = true)
        binding.recycler.applySystemBarsPadding(bottom = true)
        binding.title.setText(R.string.hardcoded_text_039)
        binding.actionButtonLabel.setText(R.string.history_clear)

        binding.backButton.attachPressFeedback(PressFeedbackTier.ICON)
        binding.actionButton.attachPressFeedback(PressFeedbackTier.BUTTON)
        binding.backButton.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        binding.actionButton.setOnClickListener { confirmClear() }

        adapter = WatchHistoryAdapter(
            onOpen = ::openVideo,
            onSwipeRemove = { record ->
                repository.removeHistory(setOf(record.mediaKey))
            },
            onLongPress = { cardView, record ->
                showPeekContextMenu(
                    anchorCard = cardView,
                    actions = listOf(
                        PeekMenuAction(
                            label = getString(R.string.history_peek_continue),
                            iconRes = R.drawable.ic_play,
                            onClick = { openVideo(record) },
                        ),
                        PeekMenuAction(
                            label = getString(R.string.history_peek_delete),
                            iconRes = R.drawable.ic_trash,
                            danger = true,
                            onClick = { repository.removeHistory(setOf(record.mediaKey)) },
                        ),
                    ),
                )
            },
        )
        binding.recycler.layoutManager = LinearLayoutManager(this)
        binding.recycler.adapter = adapter
        binding.recycler.itemAnimator = null

        Scope.entries.filter { it != Scope.ANIME || BuildConfig.ANIME_ENABLED }.forEach { option ->
            val chip = catalogChip(getString(option.label)) {
                if (scope != option) {
                    scope = option
                    adapter.closeSwipe()
                    applyScope()
                    render()
                }
            }.apply { tag = option }
            binding.scopeBar.addView(chip)
        }
    }

    override fun onStart() {
        super.onStart()
        if (!::binding.isInitialized) return
        removeListener = repository.addHistoryListener { runOnUiThread { if (removeListener != null) loadHistory() } }
        loadHistory()
    }

    override fun onStop() {
        historyJob?.cancel()
        removeListener?.invoke()
        removeListener = null
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(SCOPE, scope.name)
        super.onSaveInstanceState(outState)
    }

    private fun loadHistory() {
        historyJob?.cancel()
        historyJob = lifecycleScope.launch {
            binding.historyError.retryButton.isEnabled = false
            val records = readHistoryOrNull { repository.getHistory() }
            readFailed = records == null
            if (records != null) allItems = records
            binding.historyError.retryButton.isEnabled = true
            applyScope()
            render()
        }
    }

    private fun openVideo(record: WatchHistory) {
        startActivity(VideoPlayerActivity.intent(this, record.mediaKey, autoPlayAnime = record.mediaKey.isAnimeKey()))
    }

    private fun confirmClear() {
        if (items.isEmpty()) return
        val scopedKeys = items.map(WatchHistory::mediaKey).toSet().takeIf { scope != Scope.ALL }
        val message = if (scopedKeys == null) R.string.history_clear_confirmation else R.string.catalog_history_clear_visible
        showDestructiveConfirmation(
            R.string.history_clear_title,
            getString(message),
            R.string.history_clear,
        ) {
            adapter.closeSwipe()
            if (scopedKeys == null) repository.clearHistory() else repository.removeHistory(scopedKeys)
        }
    }

    private fun applyScope() {
        items = when (scope) {
            Scope.ALL -> allItems
            Scope.VIDEO -> allItems.filter { !it.mediaKey.isAnimeKey() && !ShortDramaDiscovery.contains(this, it.mediaKey) }
            Scope.ANIME -> allItems.filter { it.mediaKey.isAnimeKey() }
            Scope.SHORT_DRAMA -> allItems.filter { ShortDramaDiscovery.contains(this, it.mediaKey) }
        }
    }

    private fun render() {
        for (index in 0 until binding.scopeBar.childCount) {
            val child = binding.scopeBar.getChildAt(index)
            val selected = child.tag == scope
            child.isSelected = selected
            if (selected) binding.scopeScroll.smoothCenterChild(child)
        }
        binding.actionButton.isVisible = items.isNotEmpty()
        adapter.submitList(buildGroupedItems(items))
        val empty = items.isEmpty()
        binding.historyContent.isVisible = !readFailed || !empty
        if (readFailed) {
            binding.historyError.root.updateLayoutParams<LinearLayout.LayoutParams> {
                weight = if (empty) 1f else 0f
            }
        }
        binding.historyError.renderContentStatus(
            message = if (readFailed) R.string.history_load_failed else null,
            kind = ContentStatusKind.ERROR,
            compact = !empty,
            detectOffline = false,
            onAction = if (readFailed) ::loadHistory else null,
        )
        binding.emptyView.isVisible = empty && !readFailed
        binding.recycler.isVisible = !empty
        if (empty) {
            val filteredEmpty = allItems.isNotEmpty() && scope != Scope.ALL
            binding.emptyTitle.setText(if (filteredEmpty) R.string.history_empty_filtered_title else R.string.history_empty_title)
            binding.emptyDesc.setText(if (filteredEmpty) R.string.history_empty_filtered_desc else R.string.history_empty_desc)
        }
    }

    private fun buildGroupedItems(records: List<WatchHistory>): List<HistoryListItem> {
        if (records.isEmpty()) return emptyList()
        val nowMs = System.currentTimeMillis()
        val todayStart = startOfDayMillis(nowMs, 0)
        val yesterdayStart = startOfDayMillis(nowMs, -1)
        val weekStart = startOfDayMillis(nowMs, -6)

        val buckets = linkedMapOf<TimeGroup, MutableList<WatchHistory>>()
        TimeGroup.entries.forEach { buckets[it] = mutableListOf() }
        records.forEach { record ->
            val group = when {
                record.updatedAt >= todayStart -> TimeGroup.TODAY
                record.updatedAt >= yesterdayStart -> TimeGroup.YESTERDAY
                record.updatedAt >= weekStart -> TimeGroup.WEEK
                else -> TimeGroup.EARLIER
            }
            buckets.getValue(group).add(record)
        }

        val result = ArrayList<HistoryListItem>(records.size + 4)
        buckets.forEach { (group, list) ->
            if (list.isNotEmpty()) {
                result.add(HistoryListItem.Header(group.name, getString(group.labelRes), list.size))
                list.forEach { result.add(HistoryListItem.Record(it)) }
            }
        }
        return result
    }

    private fun startOfDayMillis(nowMs: Long, dayOffset: Int): Long = Calendar.getInstance().apply {
        timeInMillis = nowMs
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        if (dayOffset != 0) add(Calendar.DAY_OF_YEAR, dayOffset)
    }.timeInMillis

    private enum class TimeGroup(val labelRes: Int) {
        TODAY(R.string.history_group_today),
        YESTERDAY(R.string.history_group_yesterday),
        WEEK(R.string.history_group_week),
        EARLIER(R.string.history_group_earlier),
    }

    private enum class Scope(val label: Int) {
        ALL(R.string.catalog_all),
        VIDEO(R.string.history_scope_video),
        ANIME(R.string.anime_entry),
        SHORT_DRAMA(R.string.tab_short_drama),
    }

    companion object {
        private const val SCOPE = "history_scope"
        internal fun forAnime(context: Context) = scoped(context, Scope.ANIME)
        internal fun forShortDrama(context: Context) = scoped(context, Scope.SHORT_DRAMA)

        private fun scoped(context: Context, scope: Scope) =
            Intent(context, HistoryActivity::class.java).putExtra(SCOPE, scope.name)
    }
}
