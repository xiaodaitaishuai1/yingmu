package com.aiyifan.app.core.download

import com.aiyifan.app.core.data.InMemoryWatchHistoryStore
import com.aiyifan.app.core.media.HlsAdFilter
import com.aiyifan.app.core.model.WatchHistory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OfflineHlsDurationReaderTest {
    @Test
    fun `reads duration from multivariant playlist when non-first variant is cached`() {
        val masterUrl = "https://cdn.example.com/video/master.m3u8"
        val master = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000
            360p/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2500000
            1080p/index.m3u8
        """.trimIndent()
        val highVariant = """
            #EXTM3U
            #EXT-X-TARGETDURATION:10
            #EXTINF:9.5,
            seg0.ts
            #EXTINF:10.5,
            seg1.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        val cache = mapOf(
            masterUrl to master,
            "https://cdn.example.com/video/1080p/index.m3u8" to highVariant,
        )

        val durationMs = OfflineHlsDurationReader.readDurationMs(
            rootUriString = masterUrl,
            hlsAdFilterVersion = null,
            selectedVariantIndex = 1,
            readCachedText = cache::get,
        )

        assertEquals(20_000L, durationMs)
    }

    @Test
    fun `applies hls ad filter when computing cached anime playlist duration`() {
        val mediaUrl = "https://cdn.example.com/anime/ep1/index.m3u8"
        val playlistWithAd = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-TARGETDURATION:10
            #EXTINF:10.0,
            https://cdn.example.com/anime/ep1/001.ts
            # ppvod-ad-injected v1
            #EXT-X-DISCONTINUITY
            #EXTINF:5.0,
            https://cdn.example.com/ads/ad1.ts
            #EXT-X-DISCONTINUITY
            #EXTINF:12.0,
            https://cdn.example.com/anime/ep1/002.ts
            #EXT-X-ENDLIST
        """.trimIndent()

        val durationMs = OfflineHlsDurationReader.readDurationMs(
            rootUriString = mediaUrl,
            hlsAdFilterVersion = HlsAdFilter.VERSION,
            selectedVariantIndex = null,
            readCachedText = { if (it == mediaUrl) playlistWithAd else null },
        )

        assertEquals(22_000L, durationMs)
    }

    @Test
    fun `returns null when manifest is missing from offline cache`() {
        assertNull(
            OfflineHlsDurationReader.readDurationMs(
                rootUriString = "https://cdn.example.com/video/index.m3u8",
                hlsAdFilterVersion = null,
                selectedVariantIndex = null,
                readCachedText = { null },
            ),
        )
    }

    @Test
    fun `batch episodeHistories returns all completed episodes for downloaded series`() {
        val store = InMemoryWatchHistoryStore()
        store.save(WatchHistory("drama-1", "ep-1", "剧集", "", 1, 100_000L, 100_000L, 10L))
        store.save(WatchHistory("drama-1", "ep-2", "剧集", "", 1, 100_000L, 100_000L, 20L))
        store.save(WatchHistory("other", "ep-1", "其他", "", 1, 100_000L, 100_000L, 30L))

        assertEquals(1, store.getHistory().count { it.mediaKey == "drama-1" })
        assertEquals(
            setOf("ep-1", "ep-2"),
            store.episodeHistories(setOf("drama-1")).mapTo(linkedSetOf()) { it.episodeKey },
        )
    }

    @Test
    fun `skips hls ad filter on single-variant master with separate audio rendition`() {
        val masterUrl = "https://cdn.example.com/anime/ep2/master.m3u8"
        val masterWithAudio = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aac",NAME="Main",DEFAULT=YES,URI="audio.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=1800000,AUDIO="aac"
            video.m3u8
        """.trimIndent()
        val mediaWithDiscontinuity = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-TARGETDURATION:10
            #EXTINF:10.0,
            https://cdn.example.com/anime/ep2/001.ts
            # ppvod-ad-injected v1
            #EXT-X-DISCONTINUITY
            #EXTINF:5.0,
            https://cdn.example.com/ads/ad1.ts
            #EXT-X-DISCONTINUITY
            #EXTINF:12.0,
            https://cdn.example.com/anime/ep2/002.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        val cache = mapOf(
            masterUrl to masterWithAudio,
            "https://cdn.example.com/anime/ep2/video.m3u8" to mediaWithDiscontinuity,
        )

        val durationMs = OfflineHlsDurationReader.readDurationMs(
            rootUriString = masterUrl,
            hlsAdFilterVersion = HlsAdFilter.VERSION,
            selectedVariantIndex = 0,
            readCachedText = cache::get,
        )

        assertEquals(27_000L, durationMs)
    }

    @Test
    fun `resolves relative variant against redirected master uri`() {
        val entryUrl = "https://entry.example.com/redirect/play.m3u8"
        val redirectedMasterUrl = "https://edge.cdn.example.com/hls/sub/master.m3u8"
        val master = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=2500000
            1080p/index.m3u8
        """.trimIndent()
        val variant = """
            #EXTM3U
            #EXT-X-TARGETDURATION:10
            #EXTINF:9.5,
            seg0.ts
            #EXTINF:10.5,
            seg1.ts
            #EXT-X-ENDLIST
        """.trimIndent()

        val durationMs = OfflineHlsDurationReader.readDurationMsWithRedirect(
            rootUriString = entryUrl,
            hlsAdFilterVersion = null,
            selectedVariantIndex = 0,
            readCachedResource = { requested ->
                when (requested) {
                    entryUrl -> OfflineHlsDurationReader.CachedPlaylist(redirectedMasterUrl, master)
                    "https://edge.cdn.example.com/hls/sub/1080p/index.m3u8" ->
                        OfflineHlsDurationReader.CachedPlaylist(requested, variant)
                    else -> null
                }
            },
        )

        assertEquals(20_000L, durationMs)
    }
}
