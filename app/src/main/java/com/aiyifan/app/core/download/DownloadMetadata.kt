@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.aiyifan.app.core.download

import androidx.media3.exoplayer.offline.Download
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import org.json.JSONObject

/** Length prefixes preserve both original keys without delimiter collisions or URL-dependent identity. */
fun downloadId(mediaKey: String, episodeKey: String): String =
    "${mediaKey.length}:$mediaKey${episodeKey.length}:$episodeKey"

data class DownloadTask(
    val download: Download,
    val metadata: DownloadMetadata?,
    // Media3 mutates DownloadProgress in place. Snapshots make StateFlow emit progress changes.
    val bytesDownloaded: Long = download.bytesDownloaded,
    val percentDownloaded: Float = download.percentDownloaded,
    val failure: DownloadFailure? = null,
    val preparing: Boolean = false,
) {
    val id: String get() = download.request.id
    internal val queueOrder: Long get() = metadata?.queueOrder ?: download.startTimeMs
    internal val usableEstimatedTotalBytes: Long?
        get() = metadata?.estimatedTotalBytes?.takeIf { it > bytesDownloaded.coerceAtLeast(0) }

    internal val remainingBytes: Long?
        get() {
            val total = download.contentLength.takeIf { it > 0 } ?: usableEstimatedTotalBytes ?: return null
            return (total - bytesDownloaded.coerceAtLeast(0)).coerceAtLeast(0)
        }

    internal val queueAction: DownloadQueueAction?
        get() = if (metadata == null) null else DownloadQueueAction.forDownload(download)
}

internal enum class DownloadQueueAction {
    PAUSE, RESUME;

    companion object {
        fun forDownload(download: Download): DownloadQueueAction? = when (download.state) {
            Download.STATE_QUEUED, Download.STATE_DOWNLOADING -> PAUSE
            Download.STATE_STOPPED -> when (download.stopReason) {
                STOP_REASON_WIFI, STOP_REASON_QUEUE -> PAUSE
                else -> RESUME
            }
            else -> null
        }
    }
}

/** Only an offline playback snapshot is stored; favorites, history and unrelated episodes stay out. */
data class DownloadMetadata(val detail: VideoDetail, val episode: Episode, val episodeOrder: Int,
    val generation: String? = null, val estimatedTotalBytes: Long? = null, val hlsAdFilterVersion: Int? = null,
    val queueOrder: Long? = null,
    val retryBytes: Long = 0,
    val retryPercent: Float = -1f,
) {
    fun encode(): ByteArray = JSONObject().apply {
        put("version", 2)
        put("generation", generation)
        put("estimatedTotalBytes", estimatedTotalBytes)
        put("hlsAdFilterVersion", hlsAdFilterVersion)
        put("mediaKey", detail.mediaKey)
        put("title", detail.title)
        put("coverUrl", detail.coverUrl)
        put("videoType", detail.videoType)
        put("episodeOrder", episodeOrder)
        put("queueOrder", queueOrder)
        if (retryBytes > 0) {
            put("retryBytes", retryBytes)
            put("retryPercent", retryPercent)
        }
        put("episode", JSONObject().apply {
            put("episodeKey", episode.episodeKey)
            put("episodeTitle", episode.episodeTitle)
            put("uniqueId", episode.uniqueId)
            put("mediaUrl", episode.mediaUrl)
            put("resolution", episode.resolution)
            put("lang", episode.lang)
            put("duration", episode.duration)
            put("watchProgressMs", episode.watchProgressMs)
            put("opSecond", episode.opSecond)
            put("epSecond", episode.epSecond)
            put("sourceEpisodeNumber", episode.sourceEpisodeNumber)
            put("playbackSourceId", episode.playbackSourceId)
            put("playbackChannel", episode.playbackChannel)
            put("playbackEntryId", episode.playbackEntryId)
            put("playbackMimeType", episode.playbackMimeType)
            if (episode.playbackHeaders.isNotEmpty()) {
                put("playbackHeaders", JSONObject().apply {
                    episode.playbackHeaders.forEach { (k, v) -> put(k, v) }
                })
            }
        })
    }.toString().toByteArray(Charsets.UTF_8)

    companion object {
        fun decode(data: ByteArray): DownloadMetadata? = runCatching {
            val json = JSONObject(data.toString(Charsets.UTF_8))
            require(json.getInt("version") in 1..2)
            val value = json.getJSONObject("episode")
            val episode = Episode(
                episodeKey = value.getString("episodeKey"),
                episodeTitle = value.getString("episodeTitle"),
                uniqueId = value.getInt("uniqueId"),
                mediaUrl = value.optionalString("mediaUrl"),
                resolution = value.optionalString("resolution"),
                lang = value.optionalString("lang"),
                duration = value.optionalString("duration"),
                watchProgressMs = value.optLong("watchProgressMs", 0),
                opSecond = value.optionalLong("opSecond"),
                epSecond = value.optionalLong("epSecond"),
                sourceEpisodeNumber = value.optionalString("sourceEpisodeNumber"),
                playbackSourceId = value.optionalString("playbackSourceId"),
                playbackChannel = value.optionalString("playbackChannel"),
                playbackEntryId = value.optionalString("playbackEntryId"),
                playbackHeaders = value.optionalStringMap("playbackHeaders"),
                playbackMimeType = value.optionalString("playbackMimeType"),
            )
            val detail = VideoDetail(
                mediaKey = json.getString("mediaKey"),
                title = json.getString("title"),
                coverUrl = json.getString("coverUrl"),
                videoType = json.getInt("videoType"),
                episodes = listOf(episode),
            )
            val generation = json.optionalString("generation")
            require(detail.mediaKey.isNotBlank() && episode.episodeKey.isNotBlank() &&
                (generation != null || !episode.mediaUrl.isNullOrBlank()))
            DownloadMetadata(detail, episode, json.getInt("episodeOrder"), generation,
                json.optionalLong("estimatedTotalBytes")?.takeIf { it > 0 },
                json.optInt("hlsAdFilterVersion").takeIf { it > 0 }, json.optionalLong("queueOrder"),
                json.optLong("retryBytes", 0), json.optDouble("retryPercent", -1.0).toFloat())
        }.getOrNull()

        private fun JSONObject.optionalString(key: String): String? =
            if (has(key) && !isNull(key)) getString(key) else null

        private fun JSONObject.optionalLong(key: String): Long? =
            if (has(key) && !isNull(key)) getLong(key) else null

        private fun JSONObject.optionalStringMap(key: String): Map<String, String> {
            if (!has(key) || isNull(key)) return emptyMap()
            val obj = getJSONObject(key)
            val result = LinkedHashMap<String, String>()
            val names = obj.keys()
            while (names.hasNext()) {
                val name = names.next()
                if (!obj.isNull(name)) result[name] = obj.getString(name)
            }
            return result
        }
    }
}
