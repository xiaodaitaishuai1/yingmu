@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.aiyifan.app.core.download

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.ContentMetadataMutations
import java.io.IOException

private const val ETAG = "custom_strong_etag"
private const val TOTAL = "custom_resource_length"

internal data class ResourceVersion(val etag: String, val total: Long)

internal fun DataSource.Factory.matchesVersion(uri: Uri, version: ResourceVersion): Boolean {
    val probe = createDataSource()
    try {
        probe.open(DataSpec.Builder().setUri(uri).setLength(1).build())
        val headers = probe.responseHeaders
        return headers.keys.any { it.equals("Content-Range", true) } && headers.resourceVersion(0L) == version
    } catch (error: HttpDataSource.InvalidResponseCodeException) {
        if (error.responseCode == 416) return false
        throw error
    } finally {
        probe.close()
    }
}

internal fun Cache.resourceVersion(key: String): ResourceVersion? {
    val metadata = getContentMetadata(key)
    val etag = metadata.get(ETAG, "")?.takeIf { it.isNotEmpty() } ?: return null
    val total = metadata.get(TOTAL, -1L)
    return if (total > 0) ResourceVersion(etag, total) else null
}

private val byteRange = Regex("""bytes (\d+)-(\d+)/(\d+)""", RegexOption.IGNORE_CASE)
private val strongTag = Regex("\"[!#-~\\x80-\\xff]*\"")

internal fun Map<String, List<String>>.resourceVersion(position: Long): ResourceVersion? {
    fun header(name: String) = entries.firstOrNull { it.key.equals(name, true) }?.value?.singleOrNull()?.trim()
    val etag = header("ETag") ?: return null
    if (!strongTag.matches(etag)) return null
    val range = header("Content-Range")
    val total = if (range == null) {
        if (position != 0L) return null
        header("Content-Length")?.toLongOrNull()
    } else {
        val match = byteRange.matchEntire(range)?.groupValues ?: return null
        if (match[1].toLongOrNull() != position) return null
        val end = match[2].toLongOrNull() ?: return null
        val size = match[3].toLongOrNull() ?: return null
        if (end !in position until size) return null
        if (header("Content-Length")?.toLongOrNull()?.let { it != end - position + 1 } == true) return null
        size
    }
    return if (total != null && total > 0) ResourceVersion(etag, total) else null
}

internal class ResourceChanged(val key: String) : IOException("Resource no longer supports safe resume")

// CacheDataSource passes the physical cache key to the upstream before opening its cache sink.
internal fun validatingUpstream(cache: Cache, factory: DataSource.Factory, hls: Boolean) = DataSource.Factory {
    val source = factory.createDataSource()
    object : DataSource by source {
        override fun open(dataSpec: DataSpec): Long {
            val key = dataSpec.key ?: return source.open(dataSpec)
            val previous = cache.resourceVersion(key)
            val resume = if (dataSpec.position > 0 && !hls) previous ?: throw ResourceChanged(key) else null
            val spec = resume?.let { dataSpec.withAdditionalHeaders(mapOf("If-Range" to it.etag)) } ?: dataSpec
            val length = try {
                source.open(spec)
            } catch (error: HttpDataSource.InvalidResponseCodeException) {
                if (resume != null && error.responseCode == 416) throw ResourceChanged(key)
                throw error
            }
            val version = source.responseHeaders.resourceVersion(dataSpec.position)
            if (resume != null && (resume != version || length != resume.total - dataSpec.position)) {
                throw ResourceChanged(key)
            }
            if (hls && previous != null && version != previous && cache.getCachedSpans(key).isNotEmpty()) {
                throw ResourceChanged(key)
            }
            if (version != null && previous != version) {
                cache.applyContentMetadataMutations(key, ContentMetadataMutations()
                    .set(ETAG, version.etag).set(TOTAL, version.total))
            }
            return length
        }
    }
}
