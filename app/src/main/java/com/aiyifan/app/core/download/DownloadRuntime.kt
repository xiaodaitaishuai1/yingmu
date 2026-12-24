@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.aiyifan.app.core.download

import android.content.Context
import android.os.Looper
import android.util.Log
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.hls.offline.HlsDownloader
import com.aiyifan.app.core.media.HlsAdPlaylistParserFactory
import androidx.media3.exoplayer.offline.DefaultDownloadIndex
import androidx.media3.exoplayer.offline.DefaultDownloaderFactory
import androidx.media3.exoplayer.offline.Downloader
import androidx.media3.exoplayer.offline.DownloaderFactory
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

/** Exactly one cache and manager per application process, also if a second repository is requested. */
internal class DownloadRuntime private constructor(context: Context) {
    val policy = DownloadNetworkPolicy(context)
    val upstream = newHttpDataSourceFactory(mediaUrl = null, headers = emptyMap())
    fun upstreamFor(id: String, headers: Map<String, String>, mediaUrl: String? = null) =
        policy.upstream(id, if (headers.isEmpty() && mediaUrl == null) upstream else newHttpDataSourceFactory(mediaUrl, headers))
    private val database = StandaloneDatabaseProvider(context)
    val cache = SimpleCache(File(context.filesDir, "offline_downloads"), NoOpCacheEvictor(), database)
    val snapshots = DownloadSnapshotStore(File(context.filesDir, "offline_download_metadata"))
    val downloadCache = DownloadCache(cache, snapshots)
    val mutations = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
    private val removalScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val pendingRemovals = MutableStateFlow<Set<String>>(emptySet())
    val pendingCompletedRemovals = pendingRemovals.asStateFlow()
    private val filmMutations = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
    fun filmMutation(mediaKey: String) = filmMutations.getOrPut(mediaKey) { Mutex() }
    var defaultPreparer: (suspend (DownloadRequest) -> DownloadRequest)? = null
    val preparers = java.util.concurrent.ConcurrentHashMap<String, suspend (DownloadRequest) -> DownloadRequest>()
    private val executor = Executors.newFixedThreadPool(3)
    val manager = DownloadManager(context, DefaultDownloadIndex(database), DownloaderFactory { request ->
        val createDownloader: (DownloadRequest) -> Downloader = { prepared ->
            val decoded = DownloadMetadata.decode(prepared.data)
            val headers = decoded?.episode?.playbackHeaders.orEmpty()
            val upstream = upstreamFor(request.id, headers, prepared.uri.toString())
            val keys = if (isDeferred(request)) snapshots.source(request.id)?.keys else null
            val cacheSource = CacheDataSource.Factory().setCache(cache)
                .setUpstreamDataSourceFactory(validatingUpstream(cache, upstream, prepared.isHls()))
                .setCacheKeyFactory(taskCacheKeys(request.id, keys))
            val version = decoded?.hlsAdFilterVersion
            if (version != null) {
                HlsDownloader(
                    prepared.toMediaItem(), HlsAdPlaylistParserFactory(version).downloadParser(), cacheSource, executor,
                    androidx.media3.exoplayer.offline.SegmentDownloader.DEFAULT_MAX_MERGED_SEGMENT_START_TIME_DIFF_MS,
                )
            } else {
                DefaultDownloaderFactory(cacheSource, executor).createDownloader(prepared)
            }
        }
        if (isDeferred(request)) DeferredDownloader(request, snapshots,
            { queued -> requireNotNull(preparers[queued.id] ?: defaultPreparer).invoke(queued) },
            createDownloader,
            downloadCache)
        else createDownloader(request)
    }).apply {
        maxParallelDownloads = policy.prefs.getInt("parallel_downloads", 2).coerceIn(1, 4)
        minRetryCount = 4
    }
    val queue = DownloadQueue(manager, policy).also {
        manager.addListener(it)
        policy.attach(manager, it)
    }

    fun removeCompleted(targets: List<DownloadTask>, remove: suspend (DownloadTask) -> Unit): Deferred<Boolean> {
        val remaining = targets.mapTo(mutableSetOf(), DownloadTask::id)
        pendingRemovals.value = pendingRemovals.value + remaining
        return removalScope.async {
            var succeeded = true
            try {
                for (task in targets) {
                    try {
                        remove(task)
                    } catch (error: Exception) {
                        // A timeout from one removal leaves this batch active.
                        ensureActive()
                        Log.w("OfflineDownloads", "Could not remove offline episode", error)
                        succeeded = false
                    } finally {
                        remaining.remove(task.id)
                        pendingRemovals.value = pendingRemovals.value - task.id
                    }
                }
            } finally {
                pendingRemovals.value = pendingRemovals.value - remaining
            }
            succeeded
        }
    }

    companion object {
        private var instance: DownloadRuntime? = null
        @Synchronized fun get(context: Context): DownloadRuntime {
            check(Looper.myLooper() == Looper.getMainLooper())
            return instance ?: DownloadRuntime(context).also { instance = it }
        }
    }
}

internal fun taskCacheKeys(id: String, keys: DownloadCacheKeys? = null) = CacheKeyFactory { spec ->
    val key = CacheKeyFactory.DEFAULT.buildCacheKey(spec)
    taskCachePrefix(id) + (keys?.resolve(key) ?: key)
}

internal fun taskCachePrefix(id: String) = "${id.length}:$id:"

internal fun isDeferred(request: DownloadRequest) = request.uri.scheme == "offline-task"

private const val DEFAULT_DOWNLOAD_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

private val sharedDownloadHttpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
}

internal fun newHttpDataSourceFactory(
    mediaUrl: String? = null,
    headers: Map<String, String> = emptyMap(),
): HttpDataSource.Factory {
    val cookie = headers.entries.firstOrNull { it.key.equals("Cookie", ignoreCase = true) }?.value
    val userAgent = headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value
        ?.takeIf(String::isNotBlank)
        ?: DEFAULT_DOWNLOAD_USER_AGENT
    val requestHeaders = headers.filterKeys {
        !it.equals("Cookie", ignoreCase = true) && !it.equals("User-Agent", ignoreCase = true)
    }
    val target = mediaUrl?.toHttpUrlOrNull()
    val client = if (cookie.isNullOrBlank() || target == null) {
        sharedDownloadHttpClient
    } else {
        // 与在线播放器保持一致：仅向同源主机注入 Cookie，避免跨站重定向到 CDN 时因源站 Cookie 触发 403。
        sharedDownloadHttpClient.newBuilder().addNetworkInterceptor { chain ->
            val request = chain.request()
            val address = request.url
            val sameOrigin = address.scheme == target.scheme && address.host == target.host && address.port == target.port
            val builder = request.newBuilder().removeHeader("Cookie")
            if (sameOrigin) builder.header("Cookie", cookie)
            chain.proceed(builder.build())
        }.build()
    }
    return OkHttpDataSource.Factory(client)
        .setUserAgent(userAgent)
        .apply {
            if (requestHeaders.isNotEmpty()) setDefaultRequestProperties(requestHeaders)
        }
}
