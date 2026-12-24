@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.aiyifan.app.core.download

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UriUtil
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.upstream.ParsingLoadable
import com.aiyifan.app.core.media.HlsAdPlaylistParserFactory
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Compare the same selected VOD playlists that HlsDownloader reads, including the ad filter. */
internal class HlsResume(
    private val cache: Cache,
    private val upstream: DataSource.Factory,
    private val previous: DownloadSnapshotStore.PreparedSource,
    private val fresh: DownloadRequest,
    scope: String,
) {
    private val oldSource = CacheDataSource.Factory().setCache(cache)
        .setCacheKeyFactory(taskCacheKeys(fresh.id, previous.keys))
        .setCacheWriteDataSinkFactory(null)
    private val newSource = CacheDataSource.Factory().setCache(cache)
        .setCacheKeyFactory(taskCacheKeys(fresh.id, DownloadCacheKeys(scope)))
        .setUpstreamDataSourceFactory(upstream)
    private val aliases = mutableMapOf<String, String>()
    private val rejected = mutableSetOf<String>()
    private val checkedKeys = mutableMapOf<Pair<Uri, Uri>, Boolean>()

    suspend fun validatedAliases(): Map<String, String> {
        val old = try {
            playlists(previous.request, oldSource)
        } catch (_: IOException) {
            // Missing or incomplete manifests cannot establish segment identity.
            return emptyMap()
        }
        val updated = playlists(fresh, newSource)
        if (old.formats != updated.formats || old.media.size != updated.media.size) return emptyMap()
        for ((index, playlist) in updated.media.withIndex()) {
            val before = old.media[index]
            if (!before.hasEndTag || !playlist.hasEndTag) return emptyMap()
            for ((i, segment) in playlist.segments.withIndex()) {
                currentCoroutineContext().ensureActive()
                val prior = before.segments.getOrNull(i)
                val init = segment.initializationSegment
                val oldInit = prior?.initializationSegment
                val compatibleInit = if (init == null) oldInit == null else {
                    match(before, oldInit, playlist, init, true)
                }
                val compatible = compatibleInit && before.mediaSequence == playlist.mediaSequence &&
                    before.discontinuitySequence == playlist.discontinuitySequence
                match(before, prior, playlist, segment, compatible)
            }
        }
        return aliases
    }

    private data class Selection(val formats: List<Format>, val media: List<HlsMediaPlaylist>)

    private fun playlists(request: DownloadRequest, factory: DataSource.Factory): Selection {
        val version = DownloadMetadata.decode(request.data)?.hlsAdFilterVersion
        val parser = version?.let { HlsAdPlaylistParserFactory(it).downloadParser() } ?: HlsPlaylistParser()
        fun read(uri: Uri): HlsPlaylist =
            ParsingLoadable.load(factory.createDataSource(), parser, uri, C.DATA_TYPE_MANIFEST)
        val root = read(request.uri)
        if (root is HlsMediaPlaylist) return Selection(emptyList(), listOf(root))
        if (root !is HlsMultivariantPlaylist) throw IOException("Invalid HLS playlist")
        val selected = if (request.streamKeys.isEmpty()) root else root.copy(request.streamKeys)
        val formats = selected.variants.map { it.format } + selected.audios.map { it.format } +
            selected.videos.map { it.format } + listOfNotNull(selected.muxedAudioFormat)
        val media = selected.mediaPlaylistUrls.map { uri ->
            read(uri) as? HlsMediaPlaylist ?: throw IOException("Invalid HLS media playlist")
        }
        return Selection(formats, media)
    }

    private fun match(
        before: HlsMediaPlaylist,
        old: HlsMediaPlaylist.Segment?,
        after: HlsMediaPlaylist,
        segment: HlsMediaPlaylist.Segment,
        compatible: Boolean,
    ): Boolean {
        val uri = UriUtil.resolveToUri(after.baseUri, segment.url)
        val name = uri.toString()
        if (name in rejected) return false
        val oldUri = old?.let { UriUtil.resolveToUri(before.baseUri, it.url) }
        val key = oldUri?.let { previous.keys.resolve(it.toString()) }
        val valid = compatible && old != null && oldUri != null && key != null &&
            old.durationUs == segment.durationUs && old.relativeStartTimeUs == segment.relativeStartTimeUs &&
            old.relativeDiscontinuitySequence == segment.relativeDiscontinuitySequence &&
            old.byteRangeOffset == segment.byteRangeOffset && old.byteRangeLength == segment.byteRangeLength &&
            old.encryptionIV == segment.encryptionIV && old.drmInitData == segment.drmInitData &&
            sameEncryption(before, old, after, segment) &&
            (aliases[name] == null || aliases[name] == key) &&
            (aliases[name] == key || verifiedResource(oldUri, uri, key))
        // Byte-range segments share one physical resource. A conflict invalidates every range.
        if (!valid || key == null) {
            aliases.remove(name)
            rejected.add(name)
            return false
        }
        aliases[name] = key
        return true
    }

    private fun sameEncryption(
        before: HlsMediaPlaylist,
        old: HlsMediaPlaylist.Segment,
        after: HlsMediaPlaylist,
        segment: HlsMediaPlaylist.Segment,
    ): Boolean {
        val oldKey = old.fullSegmentEncryptionKeyUri
        val newKey = segment.fullSegmentEncryptionKeyUri
        if (oldKey == null || newKey == null) return oldKey == newKey
        val a = UriUtil.resolveToUri(before.baseUri, oldKey)
        val b = UriUtil.resolveToUri(after.baseUri, newKey)
        return checkedKeys.getOrPut(a to b) {
            val original = try { readKey(oldSource, a) } catch (_: IOException) { return@getOrPut false }
            original.contentEquals(readKey(newSource, b))
        }
    }

    private fun readKey(factory: DataSource.Factory, uri: Uri): ByteArray {
        return DataSourceInputStream(factory.createDataSource(), DataSpec(uri)).use { input ->
            val key = ByteArray(16)
            java.io.DataInputStream(input).readFully(key)
            if (input.read() != -1) throw IOException("Invalid AES-128 key")
            key
        }
    }

    private fun verifiedResource(old: Uri, freshUri: Uri, relativeKey: String): Boolean {
        val physical = taskCachePrefix(fresh.id) + relativeKey
        if (cache.getCachedSpans(physical).isEmpty()) return false
        if (old.buildUpon().clearQuery().build() != freshUri.buildUpon().clearQuery().build()) return false
        val version = cache.resourceVersion(physical) ?: return old == freshUri
        return upstream.matchesVersion(freshUri, version)
    }
}
