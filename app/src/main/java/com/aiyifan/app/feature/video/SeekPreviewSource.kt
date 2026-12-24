package com.aiyifan.app.feature.video

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import android.util.LruCache
import androidx.core.graphics.scale
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** A separate, read-only input so preview work never seeks or buffers the playback engine. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class SeekPreviewSource private constructor(
    private val context: Context,
    private val uri: Uri,
    private val openInput: ((CancellationSignal) -> MediaDataSource)?,
) {
    fun frameAt(positionMs: Long, cancellation: CancellationSignal = CancellationSignal()): Bitmap? {
        if (cancellation.isCanceled) return null
        val retriever = MediaMetadataRetriever()
        var input: MediaDataSource? = null
        try {
            input = openInput?.invoke(cancellation)
            if (cancellation.isCanceled) return null
            if (input == null) retriever.setDataSource(context, uri) else retriever.setDataSource(input)
            val timestampUs = positionMs * 1_000L
            val option = MediaMetadataRetriever.OPTION_CLOSEST
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                return retriever.getScaledFrameAtTime(timestampUs, option, THUMBNAIL_WIDTH, THUMBNAIL_HEIGHT)
            }
            val frame = retriever.getFrameAtTime(timestampUs, option) ?: return null
            val scale = minOf(THUMBNAIL_WIDTH / frame.width.toFloat(), THUMBNAIL_HEIGHT / frame.height.toFloat(), 1f)
            return frame.scale(
                (frame.width * scale).toInt().coerceAtLeast(1),
                (frame.height * scale).toInt().coerceAtLeast(1),
            ).also { if (it !== frame) frame.recycle() }
        } finally {
            try {
                retriever.release()
            } finally {
                input?.close()
            }
        }
    }

    companion object {
        private const val THUMBNAIL_WIDTH = 320
        private const val THUMBNAIL_HEIGHT = 180

        fun create(
            context: Context,
            uri: Uri,
            mimeType: String?,
            httpClient: OkHttpClient? = null,
            headers: Map<String, String> = emptyMap(),
            offline: DataSource.Factory? = null,
        ): SeekPreviewSource? {
            val format = mimeType?.substringBefore(';')?.trim()
            val mp4 = format.equals("video/mp4", ignoreCase = true) ||
                (format.isNullOrEmpty() || format.equals("application/octet-stream", ignoreCase = true)) &&
                uri.path?.endsWith(".mp4", ignoreCase = true) == true
            if (!mp4) return null
            if (offline != null) {
                return SeekPreviewSource(context, uri) { openOfflineMp4(uri, offline, it) }
            }
            return when (uri.scheme) {
                "file", "content" -> SeekPreviewSource(context, uri, null)
                "http", "https" -> {
                    val client = httpClient?.newBuilder()?.callTimeout(1_500, TimeUnit.MILLISECONDS)?.build()
                        ?: return null
                    SeekPreviewSource(context, uri) { openRemoteMp4(uri, client, headers, it) }
                }
                else -> null
            }
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
private fun openOfflineMp4(uri: Uri, factory: DataSource.Factory, cancellation: CancellationSignal): MediaDataSource {
    val lengthReader = factory.createDataSource()
    val length = try {
        lengthReader.open(DataSpec(uri))
    } finally {
        lengthReader.close()
    }
    if (length <= 0L) throw IOException("Missing cached MP4 length")
    return PreviewMp4Input(length, cancellation) { position, count ->
        val source = factory.createDataSource()
        try {
            source.open(DataSpec.Builder().setUri(uri).setPosition(position).setLength(count.toLong()).build())
            val buffer = ByteArray(count)
            var offset = 0
            while (offset < count) {
                val read = source.read(buffer, offset, count - offset)
                if (read <= 0) throw IOException("Incomplete cached MP4 range")
                offset += read
            }
            buffer
        } finally {
            source.close()
        }
    }
}

private fun openRemoteMp4(
    uri: Uri,
    client: OkHttpClient,
    headers: Map<String, String>,
    cancellation: CancellationSignal,
): MediaDataSource {
    val request = Request.Builder().url(uri.toString()).apply {
        headers.forEach { (name, value) -> if (!name.equals("Cookie", ignoreCase = true)) header(name, value) }
        header("Accept-Encoding", "identity")
    }.build()
    val (length, firstBlock) = requestRange(client, request, 0, PreviewMp4Input.BLOCK_SIZE, cancellation)
    return PreviewMp4Input(length, cancellation, firstBlock) { position, count ->
        val (currentLength, data) = requestRange(client, request, position, count, cancellation)
        if (currentLength != length) throw IOException("MP4 length changed")
        data
    }
}

private val contentRangePattern = Regex("bytes (\\d+)-(\\d+)/(\\d+)", RegexOption.IGNORE_CASE)

private fun requestRange(
    client: OkHttpClient,
    request: Request,
    position: Long,
    count: Int,
    cancellation: CancellationSignal,
): Pair<Long, ByteArray> {
    val lastPosition = position + count - 1
    val rangeRequest = request.newBuilder().header("Range", "bytes=$position-$lastPosition").build()
    val call = client.newCall(rangeRequest)
    cancellation.setOnCancelListener(call::cancel)
    try {
        call.execute().use { response ->
            val range = response.header("Content-Range")?.let(contentRangePattern::matchEntire)
            val start = range?.groupValues?.get(1)?.toLongOrNull()
            val end = range?.groupValues?.get(2)?.toLongOrNull()
            val length = range?.groupValues?.get(3)?.toLongOrNull()
            if (response.code != 206 || start != position || end == null || length == null ||
                length <= position || end != minOf(lastPosition, length - 1)
            ) throw IOException("MP4 byte ranges unavailable")
            val expected = (end - position + 1).toInt()
            val body = response.body ?: throw IOException("Missing MP4 range")
            if (body.contentLength() >= 0 && body.contentLength() != expected.toLong()) {
                throw IOException("Invalid MP4 range length")
            }
            return length to body.source().readByteArray(expected.toLong())
        }
    } finally {
        cancellation.setOnCancelListener(null)
    }
}

private class PreviewMp4Input(
    private val length: Long,
    private val cancellation: CancellationSignal,
    firstBlock: ByteArray? = null,
    private val loadBlock: (Long, Int) -> ByteArray,
) : MediaDataSource() {
    private val blocks = LruCache<Long, ByteArray>(16)
    private val deadline = SystemClock.elapsedRealtime() + 2_000L
    private var bytesRead = 0
    private var closed = false

    init {
        firstBlock?.let {
            blocks.put(0, it)
            bytesRead = it.size
        }
    }

    override fun getSize(): Long = length

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (closed || position !in 0 until length) return -1
        val available = minOf(size.toLong(), length - position).toInt()
        var copied = 0
        while (copied < available) {
            if (cancellation.isCanceled) return -1
            val cursor = position + copied
            val block = try {
                blockAt(cursor)
            } catch (error: IOException) {
                if (cancellation.isCanceled) return -1
                throw error
            }
            val start = (cursor % BLOCK_SIZE).toInt()
            val count = minOf(available - copied, block.size - start)
            block.copyInto(buffer, offset + copied, start, start + count)
            copied += count
        }
        return copied
    }

    private fun blockAt(position: Long): ByteArray {
        val blockPosition = position - position % BLOCK_SIZE
        blocks.get(blockPosition)?.let { return it }
        val count = minOf(BLOCK_SIZE.toLong(), length - blockPosition).toInt()
        if (bytesRead + count > 8 * 1024 * 1024 || SystemClock.elapsedRealtime() >= deadline) {
            throw IOException("MP4 preview read limit reached")
        }
        bytesRead += count
        return loadBlock(blockPosition, count).also { blocks.put(blockPosition, it) }
    }

    @Synchronized
    override fun close() {
        closed = true
        blocks.evictAll()
    }

    companion object {
        const val BLOCK_SIZE = 64 * 1024
    }
}
