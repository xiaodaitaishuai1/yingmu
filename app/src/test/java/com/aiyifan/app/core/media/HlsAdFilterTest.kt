package com.aiyifan.app.core.media

import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HlsAdFilterTest {
    private val uri = URI("https://media.example.com/show/hls/mixed.m3u8")
    private val ppvod = """
        #EXTM3U
        #EXT-X-VERSION:3
        #EXT-X-TARGETDURATION:8
        #EXT-X-MEDIA-SEQUENCE:0
        #EXTINF:4.16,
        main0.ts
        # ppvod-ad-injected v1
        #EXT-X-DISCONTINUITY
        #EXTINF:4,
        /ad/hls/ad0.ts
        #EXTINF:1.76,
        /ad/hls/ad1.ts
        #EXT-X-DISCONTINUITY
        #EXTINF:4.04,
        main1.ts
        #EXT-X-ENDLIST
    """.trimIndent()

    @Test fun ppvodRemovesOnlyBoundedForeignSegmentsAndMapsResume() {
        val filtered = requireNotNull(HlsAdFilter.filter(uri, ppvod))
        assertFalse(filtered.playlist.contains("/ad/"))
        assertTrue(filtered.playlist.contains("#EXT-X-DISCONTINUITY\n#EXTINF:4.04,\nmain1.ts"))
        assertEquals(13960L, filtered.timeline.originalDurationMs)
        assertEquals(4160L, filtered.timeline.resume(6000, 13960))
        assertEquals(4240L, filtered.timeline.resume(10000, 13960))
        assertEquals(6000L, filtered.timeline.resume(6000, 8200))
    }

    @Test fun incompleteBoundariesAndUnsupportedLayoutsPassThrough() {
        assertNull(HlsAdFilter.filter(uri, ppvod.replace("#EXT-X-DISCONTINUITY\n#EXTINF:4.04", "#EXTINF:4.04")))
        assertNull(HlsAdFilter.filter(uri, ppvod.replace("/ad/hls/", "")))
        assertNull(HlsAdFilter.filter(uri, ppvod.replace("#EXT-X-ENDLIST", "")))
        assertNull(HlsAdFilter.filter(uri, ppvod.replace("#EXTINF:4.16", "#EXT-X-KEY:METHOD=AES-128,URI=\"key\"\n#EXTINF:4.16")))
        assertNull(HlsAdFilter.filter(uri, ppvod.replace("# ppvod-ad-injected v1", "")))
    }

    @Test fun exactFingerprintPreservesOtherDiscontinuities() {
        val variant = """
            #EXTM3U
            #EXT-X-TARGETDURATION:8
            #EXT-X-PLAYLIST-TYPE:VOD
            #EXT-X-DISCONTINUITY
            #EXTINF:4.171333,
            main0.ts
            #EXT-X-DISCONTINUITY
            #EXTINF:6.633333,
            d057f5022e44233d5f8649896dbe99b9.ts
            #EXTINF:3.333333,
            1661e54c8fbe25943e6f5af3c2e41b58.ts
            #EXTINF:4.800,
            011bf9b14e7178dc43135fbad46daea8.ts
            #EXTINF:1.700,
            472abf75d651cd7135745fb6159da17c.ts
            #EXT-X-DISCONTINUITY
            #EXTINF:4.088,
            main1.ts
            #EXT-X-DISCONTINUITY
            #EXTINF:4,
            main2.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        val filtered = requireNotNull(HlsAdFilter.filter(uri, variant))
        assertFalse(filtered.playlist.contains("d057f502"))
        assertEquals(4172L, filtered.timeline.resume(5000L, filtered.timeline.originalDurationMs))
        assertEquals(3, filtered.playlist.lineSequence().count { it == "#EXT-X-DISCONTINUITY" })
        assertNull(HlsAdFilter.filter(uri, variant.replace("4.800", "4.801")))
    }
}
