package com.aiyifan.app.feature.tv

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.StateListDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.GradientDrawable.Orientation
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.addCallback
import androidx.core.view.doOnLayout
import androidx.core.view.doOnNextLayout
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import com.aiyifan.app.BuildConfig
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.data.HomeVideoPage
import com.aiyifan.app.core.data.remote.CatalogRegionException
import com.aiyifan.app.core.ui.FadingHorizontalScrollView
import com.aiyifan.app.core.ui.StaggeredEntranceAnimator
import com.aiyifan.app.core.ui.isMotionEnabled
import com.aiyifan.app.core.sync.TvSync
import com.aiyifan.app.databinding.TvBrowseMainBinding
import com.aiyifan.app.feature.search.SearchHistory
import com.aiyifan.app.feature.tv.TvBrowseSection.*
import com.bumptech.glide.Glide
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TvMainActivity : AppCompatActivity() {
    private lateinit var ui: TvBrowseMainBinding
    private val repo by lazy { AppGraph.catalogRepository }
    private val catalog by lazy { TvBrowseCatalog(repo) }
    private val recent by lazy { SearchHistory(this, anime = false) }
    private val nav = linkedMapOf<TvBrowseSection, TextView>()
    private var section = HOME
    private var job: Job? = null
    private var preview: Job? = null
    private var page = 0
    private var grid: TvBrowseGrid? = null
    private var input: EditText? = null
    private var homeRow = R.string.tv_browse_picks
    private var homeKey: String? = null
    private var homeColumn = 0
    private var history = emptyList<TvBrowseCard>()
    private val channels = linkedMapOf<TvBrowseSection, HomeVideoPage?>()
    private val homeViews = linkedMapOf<Int, List<View>>()
    private var loadingHome = false
    private var homeRegionBlocked = false
    private var columnWidth = 0
    private var wantsContent = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = TvBrowseMainBinding.inflate(layoutInflater, cinemaRoot(), true)
        ui.shade.background = GradientDrawable(Orientation.LEFT_RIGHT,
            intArrayOf(0xff0c0d10.toInt(), 0xf80c0d10.toInt(), 0x990c0d10.toInt(), 0x110c0d10))
        ui.fade.background = GradientDrawable(Orientation.BOTTOM_TOP,
            intArrayOf(0xff0c0d10.toInt(), 0xff0c0d10.toInt(), 0x990c0d10.toInt(), 0x100c0d10, Color.TRANSPARENT))
        val names = listOf(R.string.tv_browse_home, R.string.tv_browse_search, R.string.tv_browse_movies,
            R.string.tv_browse_series, R.string.tv_browse_favorites, R.string.tv_browse_history, R.string.tv_browse_settings)
        val icons = listOf(R.drawable.ic_home, R.drawable.ic_anime_search, R.drawable.ic_movie,
            R.drawable.ic_live_tv, R.drawable.ic_favorite, R.drawable.ic_catalog_history, R.drawable.tv_browse_settings)
        ui.nav.addView(cinemaText(23, true).apply {
            setText(R.string.tv_browse_brand)
            gravity = Gravity.CENTER
            val logo = getDrawable(R.drawable.ic_home_logo)
            logo?.setBounds(0, 0, cinemaDp(33), cinemaDp(33))
            compoundDrawablePadding = cinemaDp(8)
            setCompoundDrawablesRelative(logo, null, null, null)
            setPadding(cinemaDp(10), 0, cinemaDp(10), 0)
        }, -1, cinemaDp(62))
        TvBrowseSection.entries.forEachIndexed { i, item ->
            val button = cinemaButton(getString(names[i])) { select(item) }.apply {
                val icon = getDrawable(icons[i])?.mutate()
                icon?.setTint(Color.WHITE)
                icon?.setBounds(0, 0, cinemaDp(20), cinemaDp(20))
                setCompoundDrawablesRelative(icon, null, null, null)
                setPadding(cinemaDp(14), 0, cinemaDp(14), 0)
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                compoundDrawablePadding = cinemaDp(10)
                background = StateListDrawable().apply {
                    fun pill(color: Int) = GradientDrawable().apply {
                        cornerRadius = cinemaDp(24).toFloat()
                        setColor(color)
                    }
                    addState(intArrayOf(android.R.attr.state_focused), pill(getColor(R.color.accent)))
                    addState(intArrayOf(android.R.attr.state_selected), pill(0xff42291c.toInt()))
                    addState(intArrayOf(), pill(Color.TRANSPARENT))
                }
            }
            nav[item] = button
            ui.nav.addView(button, -1, cinemaDp(48))
        }
        onBackPressedDispatcher.addCallback(this) {
            when {
                section != HOME -> select(HOME)
                else -> finish()
            }
        }
        homeRow = savedInstanceState?.getInt("row") ?: homeRow
        homeKey = savedInstanceState?.getString("key")
        homeColumn = savedInstanceState?.getInt("column") ?: 0
        ui.root.doOnLayout {
            columnWidth = (ui.home.width - cinemaDp(24)) / TV_COLUMNS
            ui.hero.setPaddingRelative(cinemaDp(20), 0, (ui.home.width * .35f).toInt(), 0)
            ui.backdrop.layoutParams = ui.backdrop.layoutParams.apply {
                width = (it.width * .7f).toInt()
                height = (it.height * .74f).toInt()
            }
            select(HOME)
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    TvSync.changes.collect {
                        if (section == HOME || section == FAVORITES || section == HISTORY) loadLocal()
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("row", homeRow)
        outState.putString("key", homeKey)
        outState.putInt("column", homeColumn)
        super.onSaveInstanceState(outState)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)
        val selected = nav.entries.firstOrNull { it.value.isFocused }?.key
        if (selected != null) {
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (selected != SETTINGS) select(selected)
                return true
            }
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP || event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                wantsContent = false
                val delta = if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP) -1 else 1
                TvBrowseSection.entries.getOrNull(selected.ordinal + delta)?.let { nav[it]?.requestFocus() }
                return true
            }
        } else if (section == HOME) {
            val current = homeViews.values.indexOfFirst { it.contains(currentFocus) }
            val column = homeViews.values.elementAtOrNull(current)?.indexOf(currentFocus) ?: 0
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (column == 0) return focusMenu()
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    val delta = if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP) -1 else 1
                    homeViews.values.elementAtOrNull(current + delta)?.let { it[column.coerceAtMost(it.lastIndex)].requestFocus() }
                    return true
                }
            }
        } else if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
            if (currentFocus == input && (input?.selectionStart ?: 0) > 0) return super.dispatchKeyEvent(event)
            if (currentFocus == ui.tools.getChildAt(1)) input?.let { return it.requestFocus() }
            if (currentFocus?.parent is LinearLayout && currentFocus?.parent?.parent is FadingHorizontalScrollView &&
                (currentFocus?.parent as LinearLayout).indexOfChild(currentFocus) > 0
            ) return super.dispatchKeyEvent(event)
            val position = currentFocus?.let { ui.grid.findContainingViewHolder(it)?.bindingAdapterPosition } ?: -1
            if (position < 0 || position % TV_COLUMNS == 0 || position == grid?.cards?.size) return focusMenu()
        }
        return super.dispatchKeyEvent(event)
    }

    private fun focusMenu(): Boolean {
        wantsContent = false
        nav[section]?.requestFocus()
        return true
    }

    private fun select(target: TvBrowseSection) {
        if (target == SETTINGS) {
            startActivity(Intent(this, TvSettingsActivity::class.java))
            return
        }
        wantsContent = true
        if (target == section && target != HOME) {
            when {
                input != null -> input?.requestFocus()
                ui.grid.isVisible -> ui.grid.requestFocus()
                ui.status.isVisible -> ui.status.requestFocus()
            }
            return
        }
        job?.cancel()
        preview?.cancel()
        section = target
        nav.forEach { (item, view) -> view.isSelected = item == section }
        ui.home.isVisible = section == HOME
        ui.hero.isVisible = section == HOME
        ui.tools.isVisible = section != HOME
        ui.tools.removeAllViews()
        ui.status.isVisible = false
        ui.grid.isVisible = false
        ui.grid.adapter = null
        ui.backdrop.isVisible = section == HOME
        input = null
        grid = null
        page = 0
        if (section != SEARCH && section != HOME) {
            ui.tools.addView(cinemaText(23, true).apply { text = nav[target]?.text },
                LinearLayout.LayoutParams(0, cinemaDp(48), 1f))
        }
        when (section) {
            HOME -> {
                renderHome()
                if (channels.isEmpty()) loadHome()
                loadLocal()
            }
            MOVIES, SERIES -> loadPage()
            HISTORY, FAVORITES -> loadLocal()
            SEARCH -> search()
            SETTINGS -> Unit
        }
    }

    private suspend fun <T> read(onRestricted: () -> Unit = {}, block: suspend () -> T): T? = try {
        withContext(Dispatchers.IO) { block() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        if (failure is CatalogRegionException) onRestricted()
        if (BuildConfig.DEBUG) {
            // 仅打印异常种类、代码位置及 HTTP 状态，避免泄露查询词、地址或响应内容。
            val place = failure.stackTrace.firstOrNull { it.className.startsWith("com.aiyifan.app.") }
            val site = place?.let { "${it.fileName}:${it.lineNumber}" }.orEmpty()
            val status = Regex("^(Navigation|Home page) request failed: (\\d{3})$")
                .matchEntire(failure.message.orEmpty())?.value.orEmpty()
            Log.w("TvBrowse", "$section $site ${failure.javaClass.simpleName} $status")
        }
        null
    }

    private fun loadLocal() {
        val target = section
        job?.cancel()
        job = lifecycleScope.launch {
            val cards = read { if (target == FAVORITES) catalog.favorites() else catalog.history(target == HOME) }
            if (target == HOME) {
                if (cards != null && history != cards) {
                    history = cards
                    renderHome()
                }
                return@launch
            }
            if (target == HISTORY) {
                if (cards.isNullOrEmpty()) {
                    if (ui.tools.childCount > 1) ui.tools.removeViewAt(1)
                } else if (ui.tools.childCount == 1) {
                    ui.tools.addView(cinemaButton(getString(R.string.tv_browse_clear)) { confirmClear() })
                }
            }
            if (cards == null) return@launch status(R.string.tv_browse_error, ::loadLocal)
            if (cards.isEmpty()) status(if (target == FAVORITES) R.string.tv_browse_no_favorites else R.string.tv_browse_no_history)
            else if (grid?.cards != cards) showGrid(cards)
        }
    }

    private fun confirmClear() {
        val keys = grid?.cards?.historyKeys().orEmpty()
        if (keys.isEmpty()) return
        val dialog = android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(R.string.tv_browse_clear)
            .setMessage(getString(R.string.tv_browse_confirm, keys.size))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.tv_browse_clear) { _, _ ->
                lifecycleScope.launch {
                    if (read { catalog.removeHistory(keys) } != true) {
                        Toast.makeText(this@TvMainActivity, R.string.tv_browse_clear_failed, Toast.LENGTH_SHORT).show()
                    }
                    if (section == HISTORY) loadLocal()
                }
            }.show()
        dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).requestFocus()
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setTextColor(getColor(R.color.destructive_text))
    }

    private fun loadHome() {
        if (loadingHome) return
        loadingHome = true
        homeRegionBlocked = false
        lifecycleScope.launch {
            // 目录缓存本身串行化请求。明确的地区限制无需在另一个分类重复请求。
            for (channel in listOf(MOVIES, SERIES)) {
                if (channels[channel] != null) continue
                channels[channel] = if (homeRegionBlocked) null else read({ homeRegionBlocked = true }) {
                    catalog.page(channel, 1).content
                }
                if (section == HOME && channels.size == 1 && channels[channel] != null) renderHome()
            }
            loadingHome = false
            if (section == HOME) renderHome()
        }
    }

    private fun renderHome() {
        ui.rows.removeAllViews()
        homeViews.clear()
        ui.title.setTextColor(0xfff4f5f7.toInt())
        val movies = channels[MOVIES]?.videos.orEmpty()
        val shows = channels[SERIES]?.videos.orEmpty()
        val picks = (movies.take(5) + shows.take(5)).sortedByDescending { it.score?.toDoubleOrNull() }
        addRow(R.string.tv_browse_continue, history.take(12))
        addRow(R.string.tv_browse_picks, picks.distinctBy { it.mediaKey }.map { TvBrowseCard(it) })
        addRow(R.string.tv_browse_movies, movies.take(15).map { TvBrowseCard(it) })
        addRow(R.string.tv_browse_series, shows.take(15).map { TvBrowseCard(it) })
        if (channels.size < 2 || loadingHome) {
            if (homeViews.isEmpty()) ui.title.setText(R.string.tv_browse_loading)
            loading(ui.rows)
        } else if (channels.containsValue(null) || picks.isEmpty()) {
            val message = when {
                homeRegionBlocked -> R.string.tv_browse_restricted
                channels.containsValue(null) -> R.string.tv_browse_error
                else -> R.string.tv_browse_empty
            }
            if (homeViews.isEmpty()) {
                preview?.cancel()
                ui.kicker.text = null
                ui.intro.text = null
                ui.hint.text = null
                Glide.with(ui.backdrop).clear(ui.backdrop)
                ui.title.setText(message)
                if (channels.containsValue(null)) ui.title.setTextColor(getColor(R.color.destructive_text))
            } else {
                ui.rows.addView(cinemaText(16, true).apply {
                    setText(message)
                    if (channels.containsValue(null)) setTextColor(getColor(R.color.destructive_text))
                    setPadding(cinemaDp(20), 0, 0, 0)
                })
            }
            val action = if (homeRegionBlocked) {
                cinemaButton(getString(R.string.tv_browse_view_history)) { select(HISTORY) }
            } else {
                cinemaButton(getString(R.string.tv_browse_retry)) {
                    channels.entries.removeAll { it.value?.videos.isNullOrEmpty() }
                    loadHome()
                    renderHome()
                }
            }
            ui.rows.addView(action, LinearLayout.LayoutParams(-2, -2).apply {
                marginStart = cinemaDp(20)
                topMargin = cinemaDp(12)
            })
            homeViews[message] = listOf(action)
        }
        if (homeViews.isEmpty()) {
            ui.kicker.text = null
            ui.intro.text = null
            ui.hint.text = null
            Glide.with(ui.backdrop).clear(ui.backdrop)
            return
        }
        val row = homeViews[homeRow] ?: homeViews.values.first()
        val target = row.firstOrNull { it.tag == homeKey } ?: row[homeColumn.coerceIn(row.indices)]
        if (wantsContent) target.requestFocus()
    }

    private fun addRow(label: Int, cards: List<TvBrowseCard>) {
        if (cards.isEmpty()) return
        val heading = cinemaText(18, true).apply {
            setText(label)
            setPadding(cinemaDp(20), 0, 0, 0)
            gravity = Gravity.CENTER_VERTICAL
        }
        ui.rows.addView(heading, -1, cinemaDp(34))
        val rail = FadingHorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFocusable = false
        }
        val group = LinearLayout(this).apply { setPadding(cinemaDp(12), 0, cinemaDp(12), 0) }
        rail.addView(group)
        ui.rows.addView(rail, -1, -2)
        val entrance = StaggeredEntranceAnimator()
        homeViews[label] = cards.mapIndexed { index, card ->
            val poster = TvBrowsePoster(this, columnWidth)
            poster.tag = card.key
            group.addView(poster, columnWidth, -2)
            poster.bind(card, {
                heading.text = getString(label) + "    " + getString(R.string.tv_browse_position, index + 1, cards.size)
                homeRow = label
                homeColumn = index
                homeKey = card.key
                rail.smoothCenterChild(poster)
                ui.home.post {
                    if (poster.isFocused) ui.home.scrollTo(0, (heading.top - cinemaDp(18)).coerceAtLeast(0))
                }
                preview(card, label)
            }, { open(card) })
            if (index < TV_COLUMNS && label == homeRow) entrance.animateIfNeeded(poster, index)
            poster
        }
    }

    private fun preview(card: TvBrowseCard, label: Int) {
        preview?.cancel()
        val video = card.video
        val score = video.score?.takeIf { (it.toDoubleOrNull() ?: 0.0) > 0 }?.let { "★ $it" }
        val progress = card.progress?.let { getString(R.string.tv_browse_percent, (it * 100).toInt()) }
        ui.kicker.text = listOfNotNull(getString(label), score, video.year, video.area, video.updateStatus,
            card.history?.episodeTitle, progress).filter { it.isNotBlank() }.joinToString("   ·   ")
        ui.title.text = video.title
        ui.intro.text = video.actor ?: video.contentType
        ui.hint.setText(if (card.history != null) R.string.tv_browse_play else R.string.tv_browse_details)
        val image = channels.values.flatMap { it?.banners.orEmpty() }.firstOrNull { it.mediaKey == card.key }
        preview = lifecycleScope.launch {
            delay(120)
            Glide.with(ui.backdrop).load(image?.coverUrl ?: video.coverUrl)
                .override(ui.backdrop.width.coerceIn(480, 1280), ui.backdrop.height.coerceIn(270, 720))
                .centerCrop().transition(DrawableTransitionOptions.withCrossFade(if (isMotionEnabled(this@TvMainActivity)) 220 else 0))
                .into(ui.backdrop)
            delay(280)
            val detail = read { repo.getVideoDetail(card.key) } ?: return@launch
            ui.intro.text = detail.introduce?.takeIf { it.isNotBlank() } ?: detail.actor ?: ui.intro.text
        }
    }

    private fun open(card: TvBrowseCard) {
        startActivity(TvDetailActivity.intent(this, card.key, card.history != null))
    }

    private fun loadPage() {
        val target = section
        val previous = grid
        val displayed = previous?.cards.orEmpty().mapTo(hashSetOf()) { it.key }
        val next = page + 1
        if (previous == null) showLoading() else previous.footer = R.string.tv_browse_loading
        job = lifecycleScope.launch {
            var blocked = false
            val result = read({ blocked = true }) { catalog.page(target, next, displayed) }
            if (result == null) {
                when {
                    blocked && previous == null -> status(R.string.tv_browse_restricted)
                    blocked -> {
                        previous?.footer = null
                        Toast.makeText(this@TvMainActivity, R.string.tv_browse_restricted, Toast.LENGTH_LONG).show()
                    }
                    previous == null -> status(R.string.tv_browse_error, ::loadPage)
                    else -> previous.footer = R.string.tv_browse_retry
                }
                return@launch
            }
            page = result.number
            val cards = result.content.videos.map { TvBrowseCard(it) }
            val hasMore = result.content.hasMore
            if (previous == null) {
                if (cards.isEmpty()) {
                    if (hasMore) status(R.string.tv_browse_no_new, ::loadPage, R.string.tv_browse_more)
                    else status(R.string.tv_browse_empty)
                    return@launch
                }
                showGrid(cards)
            } else {
                val start = previous.cards.size
                val focused = currentFocus?.let { ui.grid.findContainingViewHolder(it)?.bindingAdapterPosition }
                previous.append(cards)
                if (focused == start) focusGrid(if (cards.isNotEmpty() || hasMore) start else start - 1)
            }
            grid?.footer = if (hasMore) R.string.tv_browse_more else null
        }
    }

    private fun showGrid(cards: List<TvBrowseCard>) {
        val position = currentFocus?.let { ui.grid.findContainingViewHolder(it)?.bindingAdapterPosition } ?: 0
        val key = grid?.cards?.getOrNull(position)?.key
        val adapter = TvBrowseGrid(columnWidth, { wantsContent = true }, ::open) {
            if (grid?.footer != R.string.tv_browse_loading) loadPage()
        }
        grid = adapter
        ui.status.isVisible = false
        ui.grid.isVisible = true
        ui.grid.itemAnimator = null
        ui.grid.layoutManager = GridLayoutManager(this, TV_COLUMNS).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int) = if (position == adapter.cards.size) TV_COLUMNS else 1
            }
        }
        ui.grid.adapter = adapter
        adapter.append(cards)
        if (section != HISTORY || !ui.tools.hasFocus()) focusGrid(cards.restoreColumn(key, position))
    }

    private fun focusGrid(position: Int) {
        if (!wantsContent || position < 0) return
        val adapter = grid ?: return
        ui.grid.scrollToPosition(position)
        ui.grid.doOnNextLayout {
            if (wantsContent && grid === adapter) {
                ui.grid.findViewHolderForAdapterPosition(position)?.itemView?.requestFocus()
            }
        }
    }

    private fun loading(parent: LinearLayout) {
        val skeleton = layoutInflater.inflate(R.layout.tv_browse_loading, parent, false) as LinearLayout
        repeat(TV_COLUMNS) {
            skeleton.addView(View(this).apply { setBackgroundResource(R.drawable.bg_loading_block) },
                LinearLayout.LayoutParams(columnWidth - cinemaDp(20), (columnWidth - cinemaDp(20)) * 3 / 2).apply {
                    setMargins(cinemaDp(10), cinemaDp(8), cinemaDp(10), cinemaDp(8))
                })
        }
        parent.addView(skeleton)
    }

    private fun showLoading() {
        ui.grid.isVisible = false
        ui.status.isVisible = true
        ui.status.removeAllViews()
        loading(ui.status)
    }

    private fun status(message: Int, action: (() -> Unit)? = null, label: Int = R.string.tv_browse_retry) {
        ui.grid.isVisible = false
        grid = null
        ui.status.isVisible = true
        ui.status.removeAllViews()
        ui.status.addView(cinemaText(18, true).apply {
            setText(message)
            if (message == R.string.tv_browse_error || message == R.string.tv_browse_restricted) {
                setTextColor(getColor(R.color.destructive_text))
            }
            gravity = Gravity.CENTER
        }, -1, cinemaDp(64))
        if (action != null) {
            val button = cinemaButton(getString(label), click = action)
            ui.status.addView(button)
            if (wantsContent) button.requestFocus()
        } else if (wantsContent) {
            input?.requestFocus() ?: focusMenu()
        }
    }

    private fun search() {
        val keyboard = getSystemService(InputMethodManager::class.java)
        val field = EditText(this).apply {
            setHint(R.string.tv_browse_hint)
            setTextColor(Color.WHITE)
            setHintTextColor(0xffaab0bc.toInt())
            setSingleLine()
            textSize = 18f
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            background = cinemaButton("") {}.background
            setPadding(cinemaDp(20), 0, cinemaDp(20), 0)
            showSoftInputOnFocus = false
            setOnClickListener {
                requestFocus()
                showSoftInputOnFocus = true
                keyboard?.showSoftInput(this, 0)
            }
            setOnFocusChangeListener { _, focused ->
                if (!focused) {
                    showSoftInputOnFocus = false
                    keyboard?.hideSoftInputFromWindow(windowToken, 0)
                }
            }
        }
        input = field
        ui.tools.addView(field, LinearLayout.LayoutParams(0, cinemaDp(50), 1f))
        ui.tools.addView(cinemaButton(getString(R.string.tv_browse_search)) { submit(field.text.toString()) })
        field.setOnEditorActionListener { _, action, event ->
            if (action == EditorInfo.IME_ACTION_SEARCH || action == EditorInfo.IME_ACTION_DONE ||
                event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN) {
                submit(field.text.toString())
                true
            } else false
        }
        field.setOnKeyListener { _, code, event ->
            if (code != KeyEvent.KEYCODE_DPAD_CENTER) false else {
                if (event.action == KeyEvent.ACTION_UP) field.performClick()
                true
            }
        }
        field.doAfterTextChanged { suggest(it?.toString().orEmpty().trim()) }
        field.requestFocus()
        suggest("")
    }

    private fun suggest(query: String) {
        job?.cancel()
        grid = null
        ui.grid.isVisible = false
        ui.status.isVisible = true
        ui.status.removeAllViews()
        job = lifecycleScope.launch {
            if (query.isNotEmpty()) delay(300)
            val words = read {
                if (query.isBlank()) recent.read() else repo.searchSuggestions(query).map { it.keyword }
            }.orEmpty()
            if (words.isEmpty()) {
                if (query.isEmpty()) {
                    ui.status.addView(cinemaText(17).apply {
                        setText(R.string.tv_browse_no_search_history)
                        gravity = Gravity.CENTER
                    }, -1, cinemaDp(54))
                }
                return@launch
            }
            ui.status.addView(cinemaText(17, true).apply {
                setText(if (query.isEmpty()) R.string.tv_browse_recent else R.string.tv_browse_suggest)
                gravity = Gravity.CENTER
            }, -1, cinemaDp(54))
            val buttons = words.take(12).map { word -> cinemaButton(word) { submit(word) } }
            ui.status.addView(cinemaRail(buttons), -1, cinemaDp(48))
        }
    }

    private fun submit(raw: String) {
        val query = raw.trim()
        if (query.isBlank()) {
            input?.performClick()
            return
        }
        wantsContent = true
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(ui.root.windowToken, 0)
        if (input?.text?.toString() != query) input?.setText(query)
        input?.setSelection(query.length)
        job?.cancel()
        grid = null
        showLoading()
        job = lifecycleScope.launch {
            read { recent.save(query) }
            var blocked = false
            val result = read({ blocked = true }) {
                repo.searchVideos(query).filter { it.visibleOnTv() }.distinctBy { it.mediaKey }
            }
            when {
                blocked -> status(R.string.tv_browse_restricted)
                result == null -> status(R.string.tv_browse_error, { submit(query) })
                result.isEmpty() -> status(R.string.tv_browse_no_results)
                else -> showGrid(result.map { TvBrowseCard(it) })
            }
        }
    }
}
