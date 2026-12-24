package com.aiyifan.app.feature.download

import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail

internal fun downloadPercent(bytes: Long, length: Long, segmentPercent: Float): Int? =
    if (length > 0) ((bytes.coerceAtLeast(0).toDouble() / length) * 100).toInt().coerceIn(0, 100)
    else segmentPercent.takeIf { it.isFinite() && it >= 0 }?.toInt()?.coerceIn(0, 100)

internal enum class LibraryEpisodeState {
    DOWNLOADED, DOWNLOADING, WAITING_WIFI, WAITING_NETWORK, QUEUED, PAUSED, FAILED, REMOVING, PREPARING,
}

internal data class LibraryDownload(
    val id: String,
    val detail: VideoDetail,
    val episode: Episode,
    val order: Int,
    val bytes: Long,
)

internal fun watchPercentage(progressMs: Long, durationMs: Long): Int? =
    if (progressMs >= 0 && durationMs > 0) {
        (progressMs.toDouble() / durationMs * 100).toInt().coerceIn(0, 100)
    } else null

internal data class DownloadFilm(val detail: VideoDetail, val completed: List<LibraryDownload>) {
    val totalBytes: Long get() = completed.sumOf { it.bytes.coerceAtLeast(0) }
    fun playId(historyEpisodeKey: String?): String? =
        completed.firstOrNull { it.episode.episodeKey == historyEpisodeKey }?.id ?: completed.firstOrNull()?.id
}

internal fun downloadFilms(
    entries: List<LibraryDownload>,
    snapshot: (String) -> VideoDetail?,
): List<DownloadFilm> =
    entries.groupBy { it.detail.mediaKey }.map { (key, tasks) ->
        val sorted = tasks.sortedWith(compareBy<LibraryDownload> { it.order }.thenBy { it.episode.episodeKey })
        DownloadFilm(snapshot(key) ?: sorted.first().detail, sorted)
    }
