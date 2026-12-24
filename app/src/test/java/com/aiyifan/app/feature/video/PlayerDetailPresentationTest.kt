package com.aiyifan.app.feature.video

import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerDetailPresentationTest {

    private fun ep(key: String, title: String) = Episode(
        episodeKey = key,
        uniqueId = key.hashCode(),
        episodeTitle = title,
        mediaUrl = "",
    )

    @Test
    fun `classifies anime, movie, tv, and short drama from real VideoDetail fields`() {
        val anime = VideoDetail(
            mediaKey = "bangumi:400602",
            title = "葬送的芙莉莲",
            coverUrl = "",
            videoType = 2,
            episodes = listOf(ep("ep1", "1 · 冒险的终点")),
        )
        val movie = VideoDetail(
            mediaKey = "movie_1",
            title = "九龙城寨之围城",
            coverUrl = "",
            videoType = 1,
            typeName = "电影",
            episodes = listOf(ep("ep1", "正片")),
        )
        val tv = VideoDetail(
            mediaKey = "tv_1",
            title = "庆余年 第二季",
            coverUrl = "",
            videoType = 2,
            typeName = "电视剧",
            totalEpisodes = 36,
            episodes = listOf(ep("ep1", "01"), ep("ep2", "02")),
        )
        val shortDrama = VideoDetail(
            mediaKey = "sd_1",
            title = "我在八零年代当后妈",
            coverUrl = "",
            videoType = 3,
            typeName = "短剧",
            totalEpisodes = 82,
            episodes = listOf(ep("ep1", "01"), ep("ep2", "02")),
        )

        assertEquals(PlayerMediaKind.ANIME, PlayerDetailPresentation.classify(anime))
        assertEquals(PlayerMediaKind.MOVIE, PlayerDetailPresentation.classify(movie))
        assertEquals(PlayerMediaKind.TV, PlayerDetailPresentation.classify(tv))
        assertEquals(PlayerMediaKind.SHORT_DRAMA, PlayerDetailPresentation.classify(shortDrama))
    }

    @Test
    fun `formats score and play count while hiding zero values`() {
        assertEquals("9.4", PlayerDetailPresentation.formatScore("9.4"))
        assertNull(PlayerDetailPresentation.formatScore("0"))
        assertNull(PlayerDetailPresentation.formatScore("0.0"))
        assertNull(PlayerDetailPresentation.formatScore(" "))

        assertNull(PlayerDetailPresentation.formatPlayCount(0))
        assertEquals("8,420次播放", PlayerDetailPresentation.formatPlayCount(8420))
        assertEquals("12.8万次播放", PlayerDetailPresentation.formatPlayCount(128_000))
        assertEquals("218.5万次播放", PlayerDetailPresentation.formatPlayCount(2_185_000))
    }

    @Test
    fun `intro facts omit play count and tailor fields per media kind`() {
        val anime = VideoDetail(
            mediaKey = "bangumi:400602",
            title = "葬送的芙莉莲",
            coverUrl = "",
            videoType = 2,
            score = "9.4",
            playCount = 2_185_000,
            totalEpisodes = 28,
            updateMsg = "28 集全",
            publishTime = "2023-09-29",
            director = "斋藤圭一郎",
            sourceOriginalTitle = "葬送のフリーレン",
        )
        val animeFacts = PlayerDetailPresentation.buildIntroFacts(anime, PlayerMediaKind.ANIME)
        assertEquals(listOf("评分", "原名", "集数", "开播", "导演"), animeFacts.map { it.label })
        assertTrue(animeFacts.first().accent)
        assertEquals("★ 9.4", animeFacts.first().value)
        assertFalse(animeFacts.any { it.label.contains("播放") })

        val shortDrama = VideoDetail(
            mediaKey = "sd_1",
            title = "我在八零年代当后妈",
            coverUrl = "",
            videoType = 3,
            typeName = "短剧",
            score = "0",
            playCount = 452_000,
            region = "中国大陆",
            language = "普通话",
            director = "忽略",
            actor = "忽略",
            totalEpisodes = 82,
            publishTime = "2024-02-12",
        )
        val sdFacts = PlayerDetailPresentation.buildIntroFacts(shortDrama, PlayerMediaKind.SHORT_DRAMA)
        assertEquals(listOf("集数", "地区", "年份"), sdFacts.map { it.label })
        assertEquals("2024", sdFacts.last().value)
    }

    @Test
    fun `compact episode number pads single digits to two digits`() {
        assertEquals("01", PlayerDetailPresentation.compactEpisodeNumberLabel(ep("e1", "1"), 0))
        assertEquals("09", PlayerDetailPresentation.compactEpisodeNumberLabel(ep("e9", "第9集"), 8))
        assertEquals("14", PlayerDetailPresentation.compactEpisodeNumberLabel(ep("e14", "14"), 13))
    }

    @Test
    fun `formats local offline cache sizes cleanly`() {
        assertEquals("0 B", PlayerOfflineRelatedHelper.formatByteSize(0L))
        assertEquals("128.0 MB", PlayerOfflineRelatedHelper.formatByteSize(128L * 1024L * 1024L))
        assertEquals("1.50 GB", PlayerOfflineRelatedHelper.formatByteSize((1.5 * 1024.0 * 1024.0 * 1024.0).toLong()))
    }
}
