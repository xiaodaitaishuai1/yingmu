package com.aiyifan.app.feature.tv

import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.flowWithLifecycle
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.model.WatchHistory
import com.aiyifan.app.core.sync.TvSync
import com.aiyifan.app.core.ui.FadingHorizontalScrollView
import com.aiyifan.app.feature.video.PlaybackResumePolicy
import com.aiyifan.app.feature.video.PlayerDetailPresentation
import com.bumptech.glide.Glide
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class TvDetailActivity : ComponentActivity() {
    private lateinit var root: FrameLayout
    private val repository get() = AppGraph.catalogRepository
    private val key by lazy { intent.getStringExtra(MEDIA).orEmpty() }
    private var detail: VideoDetail? = null
    private var request: Job? = null
    private var autoPlay = false
    private var chosen: String? = null
    private var opening = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = cinemaRoot()
        autoPlay = savedInstanceState == null && intent.getBooleanExtra(AUTO, false)
        chosen = savedInstanceState?.getString(EPISODE)
    }

    override fun onStart() {
        super.onStart()
        opening = false
        load()
    }

    override fun onStop() {
        request?.cancel()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(EPISODE, chosen)
        super.onSaveInstanceState(outState)
    }

    private fun load(refresh: Boolean = false) {
        request?.cancel()
        if (detail == null || refresh) {
            root.removeAllViews()
            layoutInflater.inflate(R.layout.tv_detail_loading, root, true)
        }
        request = lifecycleScope.launch {
            try {
                val video = if (refresh) repository.refreshVideoDetail(key)
                    else detail ?: repository.getVideoDetail(key)
                detail = video
                var controls: Controls? = null
                TvSync.changes.flowWithLifecycle(lifecycle, Lifecycle.State.RESUMED).collectLatest {
                    val history = runCatching { repository.latestHistory(setOf(key))[key] }.getOrNull()
                    currentCoroutineContext().ensureActive()
                    val initial = controls == null
                    val views = controls ?: render(video).also { controls = it }
                    updateControls(views, video, history, initial)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                root.removeAllViews()
                val retry = cinemaButton("详情加载失败，按确认重试") { load(refresh) }
                root.addView(retry, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
                retry.requestFocus()
            }
        }
    }

    private class Controls(
        val play: TextView,
        val favorite: TextView,
        val items: List<TextView>,
        val rail: FadingHorizontalScrollView?,
    ) {
        fun updateFavorite(active: Boolean) {
            favorite.isSelected = active
            favorite.text = if (active) "已收藏" else "收藏"
        }
    }

    private fun render(video: VideoDetail): Controls {
        root.removeAllViews()
        val cover = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        root.addView(cover, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT).apply {
            marginStart = resources.displayMetrics.widthPixels / 3
        })
        Glide.with(cover).load(video.coverUrl).centerCrop().into(cover)
        val dark = 0xff0c0d10.toInt()
        fun shade(direction: GradientDrawable.Orientation, vararg colors: Int) {
            root.addView(View(this).apply { background = GradientDrawable(direction, colors) })
        }
        shade(GradientDrawable.Orientation.LEFT_RIGHT, dark, dark, 0xc00c0d10.toInt(), 0x200c0d10)
        shade(GradientDrawable.Orientation.BOTTOM_TOP, dark, 0xcc0c0d10.toInt(), 0x280c0d10, 0x100c0d10)

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(cinemaDp(48), cinemaDp(20), cinemaDp(48), cinemaDp(32))
        }
        root.addView(column)
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        column.addView(hero, LinearLayout.LayoutParams(resources.displayMetrics.widthPixels * 55 / 100, 0, 1f))
        val compact = resources.configuration.screenHeightDp < 460
        val kind = PlayerDetailPresentation.classify(video)
        val metadata = listOfNotNull(
            PlayerDetailPresentation.formatScore(video.score)?.let { "★ $it" },
            video.typeName, video.region, PlayerDetailPresentation.statusText(video, kind),
            video.genres.take(2).joinToString(" / "),
        ).filter { it.isNotBlank() }.distinct().joinToString("   ·   ")
        if (metadata.isNotEmpty()) hero.addView(cinemaText(15, true).apply {
            text = metadata
            setTextColor(0xffffa05c.toInt())
        })
        hero.addView(cinemaText(if (compact) 30 else 38, true).apply {
            text = video.title
            setPadding(0, cinemaDp(8), 0, cinemaDp(12))
        })
        hero.addView(cinemaText(16).apply {
            text = video.introduce?.trim().orEmpty().ifBlank { "暂无简介" }
            maxLines = if (compact) 2 else 3
            setLineSpacing(cinemaDp(4).toFloat(), 1f)
            setTextColor(0xffd3d6dd.toInt())
        })
        val actions = LinearLayout(this).apply { setPadding(0, cinemaDp(if (compact) 14 else 24), 0, 0) }
        hero.addView(actions)
        val play = cinemaButton("", if (video.episodes.isEmpty()) 0 else R.drawable.ic_play) {}
        actions.addView(play)
        val favorite = cinemaButton("", R.drawable.ic_heart) {}
        actions.addView(favorite, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            marginStart = cinemaDp(12)
        })
        val items = if (video.episodes.size > 1) cinemaEpisodes(video, null) { open(it, true) } else emptyList()
        val rail = if (items.isEmpty()) null else cinemaRail(items)
        if (rail != null) {
            column.addView(cinemaText(18, true).apply {
                text = "选集    ·    共 ${video.episodes.size} 集"
                setPadding(0, 0, 0, cinemaDp(12))
            })
            column.addView(rail, MATCH_PARENT, cinemaDp(48))
        }
        val views = Controls(play, favorite, items, rail)
        var saving = false
        favorite.setOnClickListener {
            if (saving) return@setOnClickListener
            saving = true
            val desired = !favorite.isSelected
            lifecycleScope.launch {
                try {
                    views.updateFavorite(AppGraph.setTvFavorite(video, desired))
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    Toast.makeText(this@TvDetailActivity, "收藏更新失败，请重试", Toast.LENGTH_SHORT).show()
                } finally {
                    saving = false
                }
            }
        }
        return views
    }

    private fun updateControls(views: Controls, video: VideoDetail, history: WatchHistory?, initial: Boolean) {
        runCatching { repository.isFavorite(key) }.onSuccess(views::updateFavorite)
        val resume = PlaybackResumePolicy.target(video, history)
        val current = resume?.episode
        val index = video.episodes.indexOf(current)
        views.play.text = when {
            resume == null -> "暂无剧集，刷新"
            resume.positionMs == 0L -> "立即播放"
            views.rail != null -> "继续播放  ·  第${index + 1}集"
            else -> "继续播放  ·  ${TvPlayerPolicy.time(resume.positionMs)}"
        }
        views.play.setOnClickListener {
            if (current == null) load(true) else open(current, false)
        }
        if (initial) views.play.requestFocus()
        if (views.rail != null) {
            views.items.forEachIndexed { position, item -> item.isSelected = position == index }
            val fallback = video.episodes.indexOfFirst { it.episodeKey == chosen }
            val focus = if (initial && history == null && fallback >= 0) fallback else index.coerceAtLeast(0)
            val selected = views.items[focus]
            views.play.nextFocusDownId = selected.id
            views.favorite.nextFocusDownId = selected.id
            if (initial) {
                views.rail.smoothCenterChild(selected)
                if (chosen != null) selected.requestFocus()
            }
        }
        if (autoPlay && current != null) {
            autoPlay = false
            open(current, false)
        }
    }

    private fun open(episode: Episode, fromRail: Boolean) {
        if (opening) return
        opening = true
        chosen = episode.episodeKey.takeIf { fromRail }
        startActivity(TvPlayerActivity.intent(this, key, episode.episodeKey))
    }

    companion object {
        private const val MEDIA = "tv_detail_media"
        private const val AUTO = "tv_detail_auto"
        private const val EPISODE = "tv_detail_episode"

        fun intent(context: Context, mediaKey: String, autoPlay: Boolean = false) =
            Intent(context, TvDetailActivity::class.java).putExtra(MEDIA, mediaKey).putExtra(AUTO, autoPlay)
    }
}
