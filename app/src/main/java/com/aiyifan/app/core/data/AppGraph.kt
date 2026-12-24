package com.aiyifan.app.core.data

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import com.aiyifan.app.BuildConfig
import com.aiyifan.app.core.data.anime.AnimeCatalog
import com.aiyifan.app.core.data.anime.AnimeCatalogRepository
import com.aiyifan.app.core.data.anime.AnimeExploreRepository
import com.aiyifan.app.core.data.anime.AnimeOnlineSources
import com.aiyifan.app.core.data.anime.AnimeSourceProviders
import com.aiyifan.app.core.data.anime.AnimeSubjectRelationsClient
import com.aiyifan.app.core.data.anime.AnimeSubscription
import com.aiyifan.app.core.data.anime.BangumiClient
import com.aiyifan.app.core.data.anime.HttpsAnimeTransport
import com.aiyifan.app.core.data.anime.XifanSource
import com.aiyifan.app.core.data.anime.XIFAN_SOURCE_ID
import com.aiyifan.app.core.data.anime.WebAnimeSource
import com.aiyifan.app.core.data.anime.WebAnimeStreamExtractor
import com.aiyifan.app.core.data.anime.WebSelectorAnimeSourceProvider
import com.aiyifan.app.core.data.anime.XifanAnimeSourceProvider
import com.aiyifan.app.core.data.anime.xifanApiKey
import com.aiyifan.app.core.data.remote.ChannelNavigationRepository
import com.aiyifan.app.core.data.remote.RemoteCatalogRepository
import com.aiyifan.app.core.data.remote.SharedHttpFetcher
import com.aiyifan.app.core.data.remote.RemoteConfigResolver
import com.aiyifan.app.feature.video.VideoPlaybackController
import com.aiyifan.app.feature.video.VideoPlaybackControllerProvider

object AppGraph {
    private lateinit var applicationContext: Context

    // 配置解析有进程内缓存，必须全 App 共用同一个实例；每个仓库各建一个会让
    // 缓存退化成「每仓库各取一次」，首页冷启动仍会重复请求。
    // 走 SharedHttpFetcher 而不是自己 new：仓库的默认参数也指向它，
    // 这样「显式注入」与「用默认值」拿到的是同一个实例，连接池不会分裂。
    // 不启用 HTTP 磁盘缓存：上游对所有端点都返回 no-cache，缓存只会多一次判空，
    // 而片源解析一旦被缓存命中就是「点播黑屏」，不值得为此承担风险。
    private val httpFetcher by lazy { SharedHttpFetcher.get() }
    private val configResolver by lazy { RemoteConfigResolver(httpFetcher) }

    val channelNavigationRepository: ChannelNavigationRepository by lazy {
        ChannelNavigationRepository(fetcher = httpFetcher, resolver = configResolver)
    }

    private val animeTransport by lazy { HttpsAnimeTransport() }
    internal val bangumiClient by lazy { BangumiClient(animeTransport) }
    private val animeSubscription by lazy {
        val file = AtomicFile(File(applicationContext.noBackupFilesDir, "anime-subscription.json"))
        AnimeSubscription(
            animeTransport,
            readCache = { file.readFully().toString(Charsets.UTF_8) },
            writeCache = { raw ->
                val output = file.startWrite()
                try {
                    output.write(raw.toByteArray(Charsets.UTF_8))
                    output.fd.sync()
                    file.finishWrite(output)
                    check(file.readFully().toString(Charsets.UTF_8) == raw)
                } catch (error: Exception) {
                    file.failWrite(output)
                    throw error
                }
            },
            // 订阅解析需要按 factoryId 找提供者，而提供者又持有各自实现；
            // 用属性委托打破这个环：真正查表发生在解析配置时，那时两者都已就绪。
            providers = ::animeSourceProviders,
        )
    }
    private val animeSourceProvidersLazy by lazy {
        AnimeSourceProviders(
            listOf(
                WebSelectorAnimeSourceProvider(WebAnimeSource(WebAnimeStreamExtractor(applicationContext))),
                XifanAnimeSourceProvider(xifanSource),
            ),
        )
    }

    /** 以函数形式暴露，供构造期存在环依赖的订阅解析按需取用。 */
    private fun animeSourceProviders(): AnimeSourceProviders = animeSourceProvidersLazy
    private val xifanSource by lazy {
        XifanSource(animeTransport, apiKey = { animeSubscription.current().source(XIFAN_SOURCE_ID)?.search?.xifanApiKey() })
    }
    internal val animeSources by lazy {
        AnimeOnlineSources(
            animeSubscription, ::animeSourceProviders,
            applicationContext.getSharedPreferences("anime_sources", Context.MODE_PRIVATE),
        )
    }
    internal val animeCatalog by lazy {
        AnimeCatalog(bangumiClient, xifanSource, online = animeSources)
    }

    @androidx.annotation.VisibleForTesting
    internal var animePlaybackSourcesOverride: com.aiyifan.app.core.data.anime.AnimePlaybackSources? = null

    internal val animePlaybackSources: com.aiyifan.app.core.data.anime.AnimePlaybackSources
        get() = animePlaybackSourcesOverride ?: animeCatalog

    internal val animeExplore by lazy { AnimeExploreRepository(animeTransport) }
    internal val animeSubjectRelations by lazy { AnimeSubjectRelationsClient(animeTransport) }

    internal val relatedVideosRepository by lazy {
        RelatedVideosRepository(
            catalogRepository = catalogRepository,
            channelNavigation = channelNavigationRepository,
            animeRelations = animeSubjectRelations,
            animeExplore = animeExplore,
            bangumiClient = bangumiClient,
        )
    }

    private val historyWorker by lazy {
        Executors.newSingleThreadExecutor { task -> Thread(task, "watch-history") }.asCoroutineDispatcher()
    }
    private val history by lazy { SqliteWatchHistoryStore(applicationContext) }
    private val favorites by lazy {
        SharedPreferencesFavoriteStore(applicationContext.getSharedPreferences("favorites", Context.MODE_PRIVATE))
    }
    private val sync by lazy { com.aiyifan.app.core.sync.WatchSync(applicationContext, history, favorites) }

    internal suspend fun setTvFavorite(detail: com.aiyifan.app.core.model.VideoDetail, active: Boolean): Boolean =
        kotlinx.coroutines.withContext(historyWorker) {
            if (catalogRepository.isFavorite(detail.mediaKey) == active) active else catalogRepository.toggleFavorite(detail)
        }

    internal suspend fun exchangeTvData(input: String?, tv: Boolean, session: String, onChange: () -> Unit): String =
        kotlinx.coroutines.withContext(historyWorker) {
            sync.exchange(input, tv, session) {
                remote.notifyHistoryChanged()
                onChange()
            }
        }

    private val remote by lazy {
        RemoteCatalogRepository(
            configResolver = configResolver,
            fetcher = httpFetcher,
            favoriteStore = favorites,
            historyStore = history,
            channelNavigationRepository = channelNavigationRepository,
            historyDispatcher = historyWorker,
            snapshotStore = HomeFeedSnapshotStore(File(applicationContext.filesDir, "home_feed_snapshot.json")),
        )
    }

    val catalogRepository: CatalogRepository by lazy {
        AnimeCatalogRepository(remote, animeCatalog, favorites, BuildConfig.ANIME_ENABLED && BuildConfig.FLAVOR != "tv")
    }

    fun initialize(context: Context) {
        applicationContext = context.applicationContext
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    val downloadRepository: com.aiyifan.app.core.download.OfflineDownloadRepository by lazy {
        com.aiyifan.app.core.download.OfflineDownloadRepository(applicationContext, catalogRepository) { id ->
            videoPlaybackControllerProvider.stopOfflineDownload(id)
        }
    }

    private val videoPlaybackControllerProvider by lazy {
        VideoPlaybackControllerProvider {
            check(::applicationContext.isInitialized) {
                "AppGraph must be initialized from AiyifanApp before requesting the video controller."
            }
            VideoPlaybackController.create(
                applicationContext = applicationContext,
                repository = catalogRepository,
                downloads = downloadRepository,
                animeSources = animePlaybackSources,
            )
        }
    }

    val videoPlaybackController: VideoPlaybackController
        get() = videoPlaybackControllerProvider.get()
}
