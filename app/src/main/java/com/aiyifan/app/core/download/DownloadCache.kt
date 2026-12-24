@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.aiyifan.app.core.download

import androidx.media3.common.C
import androidx.media3.common.util.Util
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.offline.DownloadRequest
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

// Aliases point directly to physical keys relative to this task, even after multiple refreshes.
internal data class DownloadCacheKeys(
    val scope: String = "",
    val aliases: Map<String, String> = emptyMap(),
) {
    fun resolve(key: String) = aliases[key] ?: scope + key
}

internal fun DownloadRequest.isHls() =
    Util.inferContentTypeForUriAndMimeType(uri, mimeType) == C.CONTENT_TYPE_HLS

internal fun sameDownloadSource(old: DownloadMetadata, fresh: DownloadMetadata): Boolean {
    val a = old.episode
    val b = fresh.episode
    return old.detail.mediaKey == fresh.detail.mediaKey && a.episodeKey == b.episodeKey &&
        a.uniqueId == b.uniqueId && a.resolution == b.resolution && a.lang == b.lang &&
        a.playbackSourceId == b.playbackSourceId && a.playbackChannel == b.playbackChannel &&
        a.playbackEntryId == b.playbackEntryId && old.hlsAdFilterVersion == fresh.hlsAdFilterVersion
}

internal class DownloadCache(
    private val cache: Cache,
    private val store: DownloadSnapshotStore,
) {
    fun clear(id: String) {
        cache.keys.filter { it.startsWith(taskCachePrefix(id)) }.forEach(cache::removeResource)
    }

    fun discard(key: String) = cache.removeResource(key)

    suspend fun prepare(
        request: DownloadRequest,
        upstream: DataSource.Factory,
        selectTracks: suspend (DataSource.Factory) -> DownloadRequest,
    ): DownloadRequest {
        val generation = requireNotNull(DownloadMetadata.decode(request.data)).generation
        val previous = store.source(request.id)
        val prefix = taskCachePrefix(request.id)
        if (previous == null) {
            val prepared = selectTracks(upstream)
            currentCoroutineContext().ensureActive()
            // A lost source snapshot cannot identify orphaned spans.
            clear(request.id)
            store.saveSource(generation, prepared)
            return prepared
        }
        val scope = UUID.randomUUID().toString() + ":"
        val prepared: DownloadRequest
        val keys = try {
            val aliases = reusableKeys(previous, request, scope, upstream)
            val candidate = DownloadCacheKeys(scope, aliases)
            val source = CacheDataSource.Factory().setCache(cache)
                .setCacheKeyFactory(taskCacheKeys(request.id, candidate))
                .setCacheWriteDataSinkFactory(null)
                .setUpstreamDataSourceFactory(upstream)
            prepared = selectTracks(source)
            currentCoroutineContext().ensureActive()
            val selected = if (previous.request.streamKeys == prepared.streamKeys) candidate else DownloadCacheKeys(scope)
            store.saveSource(generation, prepared, selected)
            selected
        } catch (error: Throwable) {
            cache.keys.filter { it.startsWith(prefix + scope) }.forEach(cache::removeResource)
            throw error
        }
        // Only prune the old generation after committing the new manifests and mapping together.
        val keep = keys.aliases.values.toSet()
        for (key in cache.keys) {
            if (key.startsWith(prefix) && !key.startsWith(prefix + scope) && key.removePrefix(prefix) !in keep) {
                cache.removeResource(key)
            }
        }
        return prepared
    }

    private suspend fun reusableKeys(
        previous: DownloadSnapshotStore.PreparedSource,
        fresh: DownloadRequest,
        scope: String,
        upstream: DataSource.Factory,
    ): Map<String, String> {
        val old = previous.request
        val oldMetadata = DownloadMetadata.decode(old.data) ?: return emptyMap()
        val newMetadata = DownloadMetadata.decode(fresh.data) ?: return emptyMap()
        if (!sameDownloadSource(oldMetadata, newMetadata) || old.isHls() != fresh.isHls()) return emptyMap()
        if (fresh.isHls()) {
            return HlsResume(cache, upstream, previous, fresh, scope).validatedAliases()
        }
        val key = previous.keys.resolve(old.customCacheKey ?: old.uri.toString())
        val physical = taskCachePrefix(old.id) + key
        // The actual Range response must also match before a single byte can be appended.
        if (old.uri.buildUpon().clearQuery().build() != fresh.uri.buildUpon().clearQuery().build()) return emptyMap()
        val version = cache.resourceVersion(physical) ?: return emptyMap()
        if (!upstream.matchesVersion(fresh.uri, version)) return emptyMap()
        return mapOf((fresh.customCacheKey ?: fresh.uri.toString()) to key)
    }
}
