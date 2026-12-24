package com.aiyifan.app.feature.video

import android.util.Log
import android.view.LayoutInflater
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.data.RelatedContentFeed
import com.aiyifan.app.core.data.RelatedVideosRepository
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.model.VideoSummary
import com.aiyifan.app.core.ui.PressFeedbackTier
import com.aiyifan.app.core.ui.VideoPosterAdapter
import com.aiyifan.app.core.ui.attachPressFeedback
import com.aiyifan.app.core.ui.clipToRoundedOutline
import com.aiyifan.app.databinding.ActivityVideoPlayerBinding
import com.bumptech.glide.Glide
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * 统一管理播放详情页底部的三种互斥状态：
 * 1. 在线态：「系列作品」横向渐隐海报轨 + 「相关推荐」响应式海报网格（最多 12 部）；
 * 2. 中途断网态：无网络虚线占位提示；
 * 3. 纯离线态：「其他已下载影片」列表。
 */
internal class PlayerRelatedSectionController(
    private val activity: AppCompatActivity,
    private val binding: ActivityVideoPlayerBinding,
    private val isLargeScreen: () -> Boolean,
    private val currentMediaKey: () -> String?,
    private val isPureOffline: () -> Boolean,
    private val isNetworkLost: () -> Boolean,
    private val onOpenOnlineVideo: (VideoSummary) -> Unit,
    private val onOpenOfflineVideo: (OfflineLibraryItem) -> Unit,
) {
    private val glide = Glide.with(activity)
    private val seriesAdapter = RelatedSeriesAdapter(glide, onOpenOnlineVideo)
    private val recommendationsAdapter = VideoPosterAdapter(glide, onOpen = onOpenOnlineVideo)
    private var relatedJob: Job? = null
    private var loadedMediaKey: String? = null

    fun setup() {
        binding.relatedSeriesRecycler.apply {
            layoutManager = LinearLayoutManager(activity, RecyclerView.HORIZONTAL, false)
            itemAnimator = null
            adapter = seriesAdapter
        }
        binding.relatedVideosRecycler.apply {
            layoutManager = GridLayoutManager(activity, recommendationSpanCount())
            itemAnimator = null
            adapter = recommendationsAdapter
        }
    }

    fun updateGridSpansIfNeeded() {
        val grid = binding.relatedVideosRecycler.layoutManager as? GridLayoutManager ?: return
        val expected = recommendationSpanCount()
        if (grid.spanCount != expected) {
            grid.spanCount = expected
        }
    }

    fun reset() {
        relatedJob?.cancel()
        loadedMediaKey = null
        seriesAdapter.submitList(emptyList())
        recommendationsAdapter.submitList(emptyList())
        binding.relatedSeriesSection.isVisible = false
        binding.relatedVideosSection.isVisible = false
    }

    fun cancel() {
        relatedJob?.cancel()
    }

    fun render(detail: VideoDetail, kind: PlayerMediaKind) {
        updateGridSpansIfNeeded()
        val pureOffline = isPureOffline()
        val lost = !pureOffline && isNetworkLost()
        binding.networkLostBanner.isVisible = lost
        binding.animeSourceSummary.alpha = if (lost) 0.56f else 1f

        if (pureOffline) {
            binding.relatedOfflineEmptySection.isVisible = false
            binding.relatedSeriesSection.isVisible = false
            binding.relatedVideosSection.isVisible = false
            renderOtherDownloadedVideos(detail.mediaKey)
            return
        }
        binding.offlineOtherVideosSection.isVisible = false
        if (lost) {
            binding.relatedSeriesSection.isVisible = false
            binding.relatedVideosSection.isVisible = false
            binding.relatedOfflineEmptySection.isVisible = true
            return
        }
        binding.relatedOfflineEmptySection.isVisible = false
        loadOnlineFeedIfNeeded(detail, kind)
    }

    private fun loadOnlineFeedIfNeeded(detail: VideoDetail, kind: PlayerMediaKind) {
        val hasLoadedContent = seriesAdapter.itemCount > 0 || recommendationsAdapter.itemCount > 0
        if (loadedMediaKey == detail.mediaKey && hasLoadedContent) {
            binding.relatedSeriesSection.isVisible = seriesAdapter.itemCount > 0
            binding.relatedVideosSection.isVisible = recommendationsAdapter.itemCount > 0
            return
        }
        relatedJob?.cancel()
        relatedJob = activity.lifecycleScope.launch {
            val feed = try {
                PlayerOfflineRelatedHelper.loadRelatedFeed(
                    detail = detail,
                    kind = kind,
                    maxRecommendations = RelatedVideosRepository.DEFAULT_RECOMMENDATION_LIMIT,
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Related feed load failed for ${detail.mediaKey}: ${error.javaClass.simpleName}")
                RelatedContentFeed()
            }
            ensureActive()
            if (currentMediaKey() != detail.mediaKey || isPureOffline() || isNetworkLost()) {
                return@launch
            }
            loadedMediaKey = detail.mediaKey
            applyOnlineFeed(feed)
        }
    }

    private fun applyOnlineFeed(feed: RelatedContentFeed) {
        seriesAdapter.submitList(feed.seriesItems)
        if (feed.seriesItems.isNotEmpty()) {
            binding.relatedSeriesCount.text = activity.getString(R.string.player_series_count, feed.seriesItems.size)
            binding.relatedSeriesRecycler.scrollToPosition(0)
        }
        binding.relatedSeriesSection.isVisible = feed.seriesItems.isNotEmpty()

        recommendationsAdapter.submitList(feed.recommendations)
        binding.relatedVideosSection.isVisible = feed.recommendations.isNotEmpty()
    }

    private fun renderOtherDownloadedVideos(mediaKey: String) {
        val others = PlayerOfflineRelatedHelper.otherDownloadedVideos(AppGraph.downloadRepository, mediaKey)
        binding.offlineOtherVideosList.removeAllViews()
        binding.offlineOtherVideosSection.isVisible = others.isNotEmpty()
        if (others.isEmpty()) return
        val inflater = LayoutInflater.from(activity)
        val radiusPx = activity.resources.getDimension(R.dimen.dp_8)
        others.forEach { item ->
            val row = inflater.inflate(R.layout.item_offline_library_row, binding.offlineOtherVideosList, false)
            val cover = row.findViewById<ImageView>(R.id.offlineLibCover)
            cover.clipToRoundedOutline(radiusPx)
            val posterSource: Any? = item.posterFile ?: item.coverUrl.takeIf(String::isNotBlank)
            glide.load(posterSource)
                .placeholder(R.drawable.bg_poster)
                .error(R.drawable.bg_poster)
                .centerCrop()
                .into(cover)
            row.findViewById<TextView>(R.id.offlineLibTitle).text = item.title
            val countText = activity.getString(R.string.player_offline_cached_count, item.episodeCount)
            val metaText = if (item.totalBytes > 0L) {
                "$countText · ${PlayerOfflineRelatedHelper.formatByteSize(item.totalBytes)}"
            } else {
                countText
            }
            row.findViewById<TextView>(R.id.offlineLibMeta).text = metaText
            row.attachPressFeedback(PressFeedbackTier.CARD)
            row.setOnClickListener { onOpenOfflineVideo(item) }
            binding.offlineOtherVideosList.addView(row)
        }
    }

    private fun recommendationSpanCount(): Int = if (isLargeScreen()) 4 else 3

    private companion object {
        const val TAG = "PlayerRelatedSection"
    }
}
