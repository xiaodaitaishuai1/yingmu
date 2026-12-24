package com.aiyifan.app.feature.video

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.data.RelatedContentFeed
import com.aiyifan.app.core.data.RelatedVideosRepository
import com.aiyifan.app.core.download.OfflineDownloadRepository
import com.aiyifan.app.core.model.VideoDetail
import java.io.File
import java.util.Locale

internal data class OfflineLibraryItem(
    val mediaKey: String,
    val firstDownloadId: String,
    val title: String,
    val coverUrl: String,
    val posterFile: File?,
    val episodeCount: Int,
    val totalBytes: Long,
)

internal object PlayerOfflineRelatedHelper {
    fun formatByteSize(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
            safe >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
            safe >= 1024L -> String.format(Locale.US, "%d KB", safe / 1024L)
            else -> "$safe B"
        }
    }

    fun isNetworkConnected(context: Context): Boolean {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val active = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(active) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    @OptIn(UnstableApi::class)
    fun otherDownloadedVideos(
        repository: OfflineDownloadRepository,
        excludeMediaKey: String,
    ): List<OfflineLibraryItem> {
        val completedByMedia = repository.tasks.value
            .filter { it.download.state == Download.STATE_COMPLETED && it.metadata != null }
            .groupBy { it.metadata!!.detail.mediaKey }
        return completedByMedia.entries
            .filter { (mediaKey, _) -> mediaKey != excludeMediaKey }
            .mapNotNull { (mediaKey, tasks) ->
                val sorted = tasks.sortedBy { it.metadata?.episodeOrder ?: Int.MAX_VALUE }
                val first = sorted.firstOrNull() ?: return@mapNotNull null
                val detail = repository.filmSnapshot(mediaKey) ?: first.metadata?.detail ?: return@mapNotNull null
                val bytes = sorted.sumOf { task ->
                    task.download.bytesDownloaded.takeIf { it > 0L }
                        ?: task.download.contentLength.takeIf { it > 0L }
                        ?: 0L
                }
                OfflineLibraryItem(
                    mediaKey = mediaKey,
                    firstDownloadId = first.id,
                    title = detail.title,
                    coverUrl = detail.coverUrl,
                    posterFile = repository.posterFile(mediaKey),
                    episodeCount = sorted.size,
                    totalBytes = bytes,
                )
            }
            .sortedByDescending { it.totalBytes }
    }

    suspend fun loadRelatedFeed(
        detail: VideoDetail,
        kind: PlayerMediaKind,
        maxRecommendations: Int = RelatedVideosRepository.DEFAULT_RECOMMENDATION_LIMIT,
    ): RelatedContentFeed = AppGraph.relatedVideosRepository.load(detail, kind, maxRecommendations)
}
