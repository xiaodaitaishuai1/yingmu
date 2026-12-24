package com.aiyifan.app.core.data

import com.aiyifan.app.core.data.anime.AnimeExploreRepository
import com.aiyifan.app.core.data.anime.AnimeHttpException
import com.aiyifan.app.core.data.anime.AnimeSubjectRelationsClient
import com.aiyifan.app.core.data.anime.AnimeTransport
import com.aiyifan.app.core.data.anime.BangumiClient
import com.aiyifan.app.core.data.remote.ChannelNavigationRepository
import com.aiyifan.app.core.data.remote.HttpFetcher
import com.aiyifan.app.core.data.remote.HttpResponse
import com.aiyifan.app.core.data.remote.RemoteConfigResolver
import com.aiyifan.app.core.model.Category
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.FavoriteVideo
import com.aiyifan.app.core.model.PlaybackLanguage
import com.aiyifan.app.core.model.SearchSuggestion
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.model.VideoSummary
import com.aiyifan.app.core.model.WatchHistory
import com.aiyifan.app.feature.video.PlayerMediaKind
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RelatedVideosRepositoryTest {

    @Test
    fun `series title extractor identifies prequels sequels and rejects false prefix matches`() {
        assertEquals("庆余年", SeriesTitleExtractor.extractStem("庆余年第二季"))
        assertEquals("前作", SeriesTitleExtractor.matchSeriesRelation("庆余年第二季", 2024, "庆余年", 2019))
        assertEquals("续集", SeriesTitleExtractor.matchSeriesRelation("庆余年", 2019, "庆余年第二季", 2024))
        assertEquals("续集", SeriesTitleExtractor.matchSeriesRelation("唐人街探案2", 2018, "唐人街探案3 (国语版)", 2021))
        assertEquals("剧场版", SeriesTitleExtractor.matchSeriesRelation("鬼灭之刃", 2019, "鬼灭之刃 剧场版 无限列车篇", 2020))
        assertEquals("前作", SeriesTitleExtractor.matchSeriesRelation("鬼吹灯之龙岭迷窟", 2020, "鬼吹灯之精绝古城", 2016))
        assertEquals("同系列", SeriesTitleExtractor.matchSeriesRelation("鬼吹灯之龙岭迷窟", null, "鬼吹灯之精绝古城", null))

        assertNull(SeriesTitleExtractor.matchSeriesRelation("爱情公寓", 2009, "爱情而已", 2023))
        assertNull(SeriesTitleExtractor.matchSeriesRelation("天空之城", 1986, "天空之眼", 2015))
        assertNull(SeriesTitleExtractor.matchSeriesRelation("庆余年 (国语版)", 2019, "庆余年", 2019))
    }

    @Test
    fun `anime feed splits ordered series relations from ad-free recommendations beyond six items`() = runBlocking {
        val transport = AnimeTransport { url, _, _ ->
            when {
                url.endsWith("/v2/subjects/400602/related-subjects") -> """
                    [
                      {"id":459283,"relation":11,"name":"葬送のフリーレン ～●●の魔法～","nameCn":"葬送的芙莉莲 ～●●的魔法～","imageLarge":"https://static.myani.org/subjects/459283/cover/thumb"},
                      {"id":515759,"relation":3,"name":"葬送のフリーレン 第2期","nameCn":"葬送的芙莉莲 第二季","imageLarge":"https://static.myani.org/subjects/515759/cover/thumb"},
                      {"id":399999,"relation":2,"name":"前伝","nameCn":"芙莉莲 前传","imageLarge":"https://static.myani.org/subjects/399999/cover/thumb"}
                    ]
                """.trimIndent()
                url.contains("/v2/subjects/400602/recommendations") -> {
                    val rows = buildList {
                        // 与 related-subjects 重合的条目必须去重，不能在下方相关推荐重复出现
                        add("""{"subjectId":515759,"subjectName":"S2","subjectNameCn":"葬送的芙莉莲 第二季","imageUrl":"https://static.myani.org/subjects/515759/cover/thumb","desc1":"2026 年 1 月","desc2":"5 万收藏 · 7.5 分"}""")
                        // 负数 ID + 外部 uri 广告必须被彻底拦截
                        add("""{"subjectId":-390592,"subjectName":"","subjectNameCn":"91短剧","imageUrl":"https://static.myani.org/ad-images/ad.jpg","desc1":"免费观看","desc2":"广告","uri":"https://ad.example.com"}""")
                        for (i in 1..10) {
                            add("""{"subjectId":${500000 + i},"subjectName":"Rec$i","subjectNameCn":"推荐番剧$i","imageUrl":"https://static.myani.org/subjects/${500000 + i}/cover/thumb","desc1":"2024 年 10 月","desc2":"2 万收藏 · 8.${i % 10} 分"}""")
                        }
                    }
                    "[${rows.joinToString(",")}]"
                }
                else -> throw AnimeHttpException(404)
            }
        }
        val repo = createRepository(animeTransport = transport)
        val detail = VideoDetail(
            mediaKey = "bangumi:400602",
            title = "葬送的芙莉莲",
            coverUrl = "https://example.com/c.jpg",
            videoType = 2,
            genres = listOf("奇幻", "冒险"),
        )

        val feed = repo.load(detail, PlayerMediaKind.ANIME, maxRecommendations = 12)

        assertEquals(
            listOf("bangumi:399999", "bangumi:515759", "bangumi:459283"),
            feed.seriesItems.map(VideoSummary::mediaKey),
        )
        assertEquals(listOf("前传", "续集", "衍生"), feed.seriesItems.map(VideoSummary::updateStatus))
        assertTrue(feed.seriesItems.all { it.coverUrl.endsWith("/cover/large") })

        assertEquals(10, feed.recommendations.size)
        assertFalse(feed.recommendations.any { it.mediaKey == "bangumi:515759" })
        assertFalse(feed.recommendations.any { it.title.contains("91短剧") })
        assertEquals("8.1", feed.recommendations.first().score)
    }

    @Test
    fun `anime related subjects fall back to Bangumi animation-only entries when animeko fails`() = runBlocking {
        val transport = AnimeTransport { url, _, _ ->
            when {
                url.contains("api.animeko.org") -> throw AnimeHttpException(503)
                url.endsWith("/v0/subjects/400602/subjects") -> """
                    [
                      {"id":101,"type":1,"relation":"书籍","name":"原作漫画","name_cn":"原作漫画","images":{"large":"https://lain.bgm.tv/book.jpg"}},
                      {"id":102,"type":3,"relation":"原声集","name":"OST","name_cn":"原声集","images":{"large":"https://lain.bgm.tv/ost.jpg"}},
                      {"id":103,"type":2,"relation":"续集","name":"S2","name_cn":"动画第二季","images":{"large":"https://lain.bgm.tv/s2.jpg"}},
                      {"id":104,"type":2,"relation":"番外篇","name":"OVA","name_cn":"动画OVA","images":{"large":"https://lain.bgm.tv/ova.jpg"}}
                    ]
                """.trimIndent()
                url.contains("/v0/search/subjects") -> """
                    {"total":2,"data":[
                      {"id":201,"type":2,"name":"奇幻A","name_cn":"奇幻番A","date":"2023-04-01","images":{"large":"https://lain.bgm.tv/a.jpg"},"rating":{"score":"8.2"}},
                      {"id":202,"type":2,"name":"奇幻B","name_cn":"奇幻番B","date":"2022-10-01","images":{"large":"https://lain.bgm.tv/b.jpg"},"rating":{"score":"7.9"}}
                    ]}
                """.trimIndent()
                else -> throw AnimeHttpException(404)
            }
        }
        val repo = createRepository(animeTransport = transport)
        val detail = VideoDetail(
            mediaKey = "bangumi:400602",
            title = "测试番剧",
            coverUrl = "",
            videoType = 2,
            genres = listOf("奇幻"),
        )

        val feed = repo.load(detail, PlayerMediaKind.ANIME)
        assertEquals(listOf("bangumi:103", "bangumi:104"), feed.seriesItems.map(VideoSummary::mediaKey))
        assertEquals(listOf("续集", "番外"), feed.seriesItems.map(VideoSummary::updateStatus))
        assertEquals(listOf("bangumi:201", "bangumi:202"), feed.recommendations.map(VideoSummary::mediaKey))
    }

    @Test
    fun `catalog feed separates same-series items excludes language variants and tailors by genre and creator`() = runBlocking {
        val searchByKeyword = mapOf(
            "唐人街探案" to listOf(
                VideoSummary(mediaKey = "det1", title = "唐人街探案", coverUrl = "", videoType = 0, mediaType = "电影", year = "2015"),
                VideoSummary(mediaKey = "det2-yue", title = "唐人街探案2 (粤语)", coverUrl = "", videoType = 0, mediaType = "电影", year = "2018"),
                VideoSummary(mediaKey = "det3", title = "唐人街探案3", coverUrl = "", videoType = 0, mediaType = "电影", year = "2021"),
            ),
            "陈思诚" to listOf(
                VideoSummary(mediaKey = "creator1", title = "误杀", coverUrl = "", videoType = 0, contentType = "悬疑·犯罪", mediaType = "电影", area = "大陆", director = "陈思诚", score = "8.5"),
            ),
        )
        val fetcher = object : HttpFetcher {
            override suspend fun get(url: String): HttpResponse = HttpResponse(200, """{"api":"https://catalog.example/"}""")
            override suspend fun postJson(url: String, body: String): HttpResponse = when {
                url.endsWith("api/Home/GetChannelNavigation") -> HttpResponse(
                    200,
                    """{"ret":200,"data":{"list":[
                        {"categoryId":"3","name":"电影","list":[
                            {"classifyId":"32","classifyName":"悬疑","classType":1,"index":1},
                            {"classifyId":"19","classifyName":"喜剧","classType":1,"index":1},
                            {"classifyId":"1","classifyName":"大陆","classType":1,"index":2}
                        ]}
                    ]}}""",
                )
                url.endsWith("api/List/GetConditionFilterData") -> {
                    val ids = JSONObject(body).optString("ids")
                    val listJson = if (ids.startsWith("0,32")) {
                        (1..10).joinToString(",") { idx ->
                            """{"mediaKey":"mys-$idx","title":"悬疑片$idx","coverImgUrl":"","videoType":0,"contentType":"悬疑","mediaType":"电影","regional":"大陆","score":"7.$idx","publishTime":"2023-01-01"}"""
                        }
                    } else {
                        (1..4).joinToString(",") { idx ->
                            """{"mediaKey":"com-$idx","title":"喜剧片$idx","coverImgUrl":"","videoType":0,"contentType":"喜剧","mediaType":"电影","regional":"大陆","score":"7.$idx","publishTime":"2022-01-01"}"""
                        }
                    }
                    HttpResponse(200, """{"ret":200,"data":{"list":[$listJson]}}""")
                }
                else -> HttpResponse(404, "{}")
            }
        }

        val repo = createRepository(
            searchResults = searchByKeyword,
            fetcher = fetcher,
        )
        val detail = VideoDetail(
            mediaKey = "det2",
            title = "唐人街探案2",
            coverUrl = "",
            videoType = 0,
            typeName = "电影",
            genres = listOf("悬疑", "喜剧"),
            region = "大陆",
            director = "陈思诚",
            publishTime = "2018-02-16",
            languages = listOf(
                PlaybackLanguage(mediaKey = "det2", name = "国语"),
                PlaybackLanguage(mediaKey = "det2-yue", name = "粤语"),
            ),
        )

        val feed = repo.load(detail, PlayerMediaKind.MOVIE, maxRecommendations = 12)

        assertEquals(listOf("det1", "det3"), feed.seriesItems.map(VideoSummary::mediaKey))
        assertEquals(listOf("前作", "续集"), feed.seriesItems.map(VideoSummary::updateStatus))
        assertFalse(feed.seriesItems.any { it.mediaKey == "det2-yue" })

        assertEquals(12, feed.recommendations.size)
        assertEquals("creator1", feed.recommendations.first().mediaKey)
        assertFalse(feed.recommendations.any { it.mediaKey in setOf("det1", "det2", "det2-yue", "det3") })
    }

    @Test
    fun `videoType 2 alone does not identify anime or override catalog labels`() {
        val tv = VideoSummary(
            mediaKey = "tv_1", title = "庆余年 第二季", coverUrl = "", videoType = 2, mediaType = "电视剧",
        )
        fun classify(item: VideoSummary) = CatalogRelatedScorer.classifyCandidateMediaKind(item)

        assertEquals(PlayerMediaKind.TV, classify(tv))
        assertEquals(PlayerMediaKind.TV, classify(tv.copy(mediaType = null, contentType = "电视剧")))
        assertEquals(PlayerMediaKind.TV, classify(tv.copy(mediaType = null, updateStatus = "共 36 集")))
        assertEquals(PlayerMediaKind.MOVIE, classify(tv.copy(mediaType = "电影")))
        assertEquals(PlayerMediaKind.SHORT_DRAMA, classify(tv.copy(mediaType = "短剧")))
        assertNull(classify(tv.copy(mediaType = null)))
        assertEquals(PlayerMediaKind.ANIME, classify(tv.copy(mediaKey = "bangumi:400602")))
        assertEquals(PlayerMediaKind.ANIME, classify(tv.copy(mediaType = "动漫")))
        assertEquals(PlayerMediaKind.ANIME, classify(tv.copy(mediaType = "动画")))
    }

    @Test
    fun `short drama and tv scoring handles videoType 0 unlabeled dramas and videoType 1 films accurately`() = runBlocking {
        val unlabeledShortDrama = VideoSummary(
            mediaKey = "sd-unlabeled",
            title = "逆袭人生",
            coverUrl = "",
            videoType = 0, // 短剧接口常返回 videoType = 0 且无 mediaType
        )
        val labeledShortDrama = VideoSummary(
            mediaKey = "sd-labeled",
            title = "战神归来",
            coverUrl = "",
            videoType = 0,
            mediaType = "短剧",
            contentType = "逆袭",
        )
        val explicitMovieType1 = VideoSummary(
            mediaKey = "mv-type1",
            title = "科幻大片",
            coverUrl = "",
            videoType = 1, // 真实样例中存在 videoType = 1 的电影
            mediaType = "电影",
            contentType = "科幻",
        )
        val multiEpisodeTv = VideoSummary(
            mediaKey = "tv-multi",
            title = "长篇连续剧",
            coverUrl = "",
            videoType = 1,
            updateStatus = "更新到24集",
            contentType = "逆袭",
        )

        assertNull(CatalogRelatedScorer.classifyCandidateMediaKind(unlabeledShortDrama))
        assertEquals(PlayerMediaKind.SHORT_DRAMA, CatalogRelatedScorer.classifyCandidateMediaKind(labeledShortDrama))
        assertEquals(PlayerMediaKind.MOVIE, CatalogRelatedScorer.classifyCandidateMediaKind(explicitMovieType1))
        assertEquals(PlayerMediaKind.TV, CatalogRelatedScorer.classifyCandidateMediaKind(multiEpisodeTv))

        val shortDetail = VideoDetail(
            mediaKey = "sd-cur",
            title = "当前短剧",
            coverUrl = "",
            videoType = 3,
            typeName = "短剧",
            genres = listOf("逆袭"),
        )
        val unlabeledScore = CatalogRelatedScorer.scoreCandidate(
            detail = shortDetail,
            kind = PlayerMediaKind.SHORT_DRAMA,
            currentYear = 2026,
            targetGenres = setOf("逆袭"),
            creators = emptySet(),
            fromCreatorSearch = false,
            fromStemSearch = false,
            candidate = unlabeledShortDrama,
        )
        val crossMovieScore = CatalogRelatedScorer.scoreCandidate(
            detail = shortDetail,
            kind = PlayerMediaKind.SHORT_DRAMA,
            currentYear = 2026,
            targetGenres = setOf("逆袭"),
            creators = emptySet(),
            fromCreatorSearch = false,
            fromStemSearch = false,
            candidate = explicitMovieType1,
        )
        assertTrue("无标签短剧不应被误判为电影扣分", unlabeledScore > crossMovieScore)

        val repo = createRepository(
            shortDramaFallback = listOf(unlabeledShortDrama),
            hotVideos = listOf(explicitMovieType1, multiEpisodeTv),
        )
        val sdFeed = repo.load(shortDetail, PlayerMediaKind.SHORT_DRAMA, maxRecommendations = 6)
        assertEquals(listOf("sd-unlabeled"), sdFeed.recommendations.map(VideoSummary::mediaKey))

        val tvDetail = VideoDetail(mediaKey = "tv-cur", title = "测试剧集", coverUrl = "", videoType = 1, typeName = "电视剧")
        val tvFeed = repo.load(tvDetail, PlayerMediaKind.TV, maxRecommendations = 6)
        assertEquals("tv-multi", tvFeed.recommendations.first().mediaKey)
    }

    @Test
    fun `cache respects ttl coalesces concurrent requests skips empty results and propagates cancellation`() = runBlocking {
        var nowMs = 1_000L
        var requestCount = 0
        var shouldFail = true
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()

        val transport = AnimeTransport { url, _, _ ->
            if (url.contains("/subjects/100/recommendations")) {
                requestCount++
                gate.await()
                if (shouldFail) throw AnimeHttpException(503)
                """[{"subjectId":5001,"subjectName":"R1","subjectNameCn":"推荐1","imageUrl":"https://static.myani.org/subjects/5001/cover/thumb","desc1":"2024","desc2":"8.0 分"}]"""
            } else {
                throw AnimeHttpException(404)
            }
        }
        val repo = createRepository(animeTransport = transport, clock = { nowMs })
        val detail = VideoDetail(mediaKey = "bangumi:100", title = "测试", coverUrl = "", videoType = 2)

        // 1. 失败导致空结果时不应写入缓存，同一实例恢复后可立即成功拉取
        gate.complete(Unit)
        val emptyFeed = repo.load(detail, PlayerMediaKind.ANIME, maxRecommendations = 1)
        assertTrue(emptyFeed.isEmpty)
        assertEquals(1, requestCount)
        shouldFail = false
        val recoveredFeed = repo.load(detail, PlayerMediaKind.ANIME, maxRecommendations = 1)
        assertEquals("bangumi:5001", recoveredFeed.recommendations.single().mediaKey)
        assertEquals(2, requestCount)

        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val gate2 = kotlinx.coroutines.CompletableDeferred<Unit>()
        var concurrentCalls = 0
        val coalescingTransport = AnimeTransport { url, _, _ ->
            if (url.contains("/subjects/100/recommendations")) {
                concurrentCalls++
                entered.complete(Unit)
                gate2.await()
                """[{"subjectId":5002,"subjectName":"R2","subjectNameCn":"推荐2","imageUrl":"https://static.myani.org/subjects/5002/cover/thumb","desc1":"2024","desc2":"8.5 分"}]"""
            } else {
                throw AnimeHttpException(404)
            }
        }
        val coalescingRepo = createRepository(animeTransport = coalescingTransport, clock = { nowMs })

        // 2. 同 Key 并发请求合并，底层只发 1 次推荐请求
        val d1 = async { coalescingRepo.load(detail, PlayerMediaKind.ANIME, maxRecommendations = 1) }
        val d2 = async { coalescingRepo.load(detail, PlayerMediaKind.ANIME, maxRecommendations = 1) }
        entered.await()
        kotlinx.coroutines.yield()
        gate2.complete(Unit)
        assertEquals("bangumi:5002", d1.await().recommendations.single().mediaKey)
        assertEquals("bangumi:5002", d2.await().recommendations.single().mediaKey)
        assertEquals(1, concurrentCalls)

        // 3. TTL 内命中内存缓存，不再请求；超过 15 分钟 TTL 后重新请求
        coalescingRepo.load(detail, PlayerMediaKind.ANIME, maxRecommendations = 1)
        assertEquals(1, concurrentCalls)
        nowMs += 16 * 60_000L
        coalescingRepo.load(detail, PlayerMediaKind.ANIME, maxRecommendations = 1)
        assertEquals(2, concurrentCalls)

        // 4. CancellationException 必须原样向上传播，绝不静默吞没
        val cancellingRepo = createRepository(
            animeTransport = AnimeTransport { _, _, _ -> throw kotlinx.coroutines.CancellationException("cancelled") },
        )
        var cancelled = false
        try {
            cancellingRepo.load(detail, PlayerMediaKind.ANIME)
        } catch (_: kotlinx.coroutines.CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
    }

    private fun createRepository(
        animeTransport: AnimeTransport = AnimeTransport { _, _, _ -> throw AnimeHttpException(404) },
        searchResults: Map<String, List<VideoSummary>> = emptyMap(),
        hotVideos: List<VideoSummary> = emptyList(),
        shortDramaFallback: List<VideoSummary> = emptyList(),
        clock: () -> Long = System::currentTimeMillis,
        fetcher: HttpFetcher = object : HttpFetcher {
            override suspend fun get(url: String) = HttpResponse(404, "{}")
            override suspend fun postJson(url: String, body: String) = HttpResponse(404, "{}")
        },
    ): RelatedVideosRepository {
        val fakeCatalog = object : CatalogRepository {
            override suspend fun getShortDramaPage(page: Int, size: Int) = HomeVideoPage(shortDramaFallback, false)
            override suspend fun getCategories(): List<Category> = emptyList()
            override suspend fun getHomeVideos(categoryId: String): List<VideoSummary> = emptyList()
            override suspend fun getHomeVideoPage(category: Category, page: Int, size: Int) = HomeVideoPage(emptyList(), false)
            override suspend fun refreshHome() = Unit
            override suspend fun getHotVideos(refresh: Boolean): List<VideoSummary> = hotVideos
            override suspend fun searchVideos(keyword: String): List<VideoSummary> = searchResults[keyword].orEmpty()
            override suspend fun searchSuggestions(keyword: String): List<SearchSuggestion> = emptyList()
            override suspend fun getVideoDetail(mediaKey: String): VideoDetail = error("Unused")
            override suspend fun resolvePlayback(detail: VideoDetail, episode: Episode, forceRefresh: Boolean) = episode
            override fun saveHistory(detail: VideoDetail, episode: Episode, progressMs: Long, durationMs: Long) = Unit
            override suspend fun getHistory(): List<WatchHistory> = emptyList()
            override fun clearHistory() = Unit
            override fun toggleFavorite(detail: VideoDetail): Boolean = false
            override fun isFavorite(mediaKey: String): Boolean = false
            override fun getFavorites(): List<FavoriteVideo> = emptyList()
        }
        val resolver = RemoteConfigResolver(fetcher)
        return RelatedVideosRepository(
            catalogRepository = fakeCatalog,
            channelNavigation = ChannelNavigationRepository(fetcher = fetcher, resolver = resolver, clock = clock),
            animeRelations = AnimeSubjectRelationsClient(animeTransport),
            animeExplore = AnimeExploreRepository(animeTransport),
            bangumiClient = BangumiClient(animeTransport),
            clock = clock,
        )
    }
}
