package com.aiyifan.app.feature.home

import com.aiyifan.app.core.model.VideoSummary
import kotlin.math.cos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomePosterSizePolicyTest {

    @Test
    fun `selected indicator width is fourteen dp at xxhdpi`() {
        assertEquals(42, HomePosterSizePolicy.pxFromDp(14, 3f))
    }

    @Test
    fun `banner and card retain their own aspect ratios`() {
        assertEquals(HomeImageSize(1080, 540), HomePosterSizePolicy.banner(1080))
        assertEquals(HomeImageSize(528, 792), HomePosterSizePolicy.card(528))
    }

    @Test
    fun `phone portrait banner layout enlarges focus card and keeps 3d wings inside screen edges`() {
        val spec = HomePosterSizePolicy.bannerLayout(
            containerWidthPx = 370,
            windowHeightDp = 800,
            pageInsetPx = 16,
            density = 1f,
        )

        assertEquals(288, spec.cardWidthPx)
        assertEquals(41, spec.sideInsetPx)
        assertEquals(212, spec.stageHeightPx)
        assertFalse(spec.showExtraSummary)
        val wingOuterFromCenter = wingOuterOffsetPx(spec)
        assertTrue("Expected peeking 3D wing beyond center card", wingOuterFromCenter > spec.cardWidthPx * 0.5f + 28f)
        assertTrue("Expected wing inside container edge", wingOuterFromCenter <= 370f * 0.5f - 8f)
    }

    @Test
    fun `phone landscape short window compresses stage height and caps card width`() {
        val spec = HomePosterSizePolicy.bannerLayout(
            containerWidthPx = 726,
            windowHeightDp = 370,
            pageInsetPx = 18,
            density = 1f,
        )

        assertEquals(452, spec.cardWidthPx)
        assertEquals(190, spec.stageHeightPx)
        assertFalse(spec.showExtraSummary)
        assertEquals(726f * 0.5f - 18f, wingOuterOffsetPx(spec), 1.5f)
    }

    @Test
    fun `tablet banner layout adapts portrait and landscape heights and shows third line summary`() {
        val portraitTablet = HomePosterSizePolicy.bannerLayout(
            containerWidthPx = 716,
            windowHeightDp = 1280,
            pageInsetPx = 24,
            density = 1f,
        )
        val landscapeTablet = HomePosterSizePolicy.bannerLayout(
            containerWidthPx = 942,
            windowHeightDp = 800,
            pageInsetPx = 24,
            density = 1f,
        )

        assertEquals(256, portraitTablet.stageHeightPx)
        assertTrue(portraitTablet.showExtraSummary)
        assertEquals(612, landscapeTablet.cardWidthPx)
        assertEquals(280, landscapeTablet.stageHeightPx)
        assertTrue(landscapeTablet.showExtraSummary)
        assertEquals(942f * 0.5f - 24f, wingOuterOffsetPx(landscapeTablet), 1.5f)
    }

    @Test
    fun `banner hud formatter deduplicates category badge and formats score and cast`() {
        val videoWithStatus = VideoSummary(
            mediaKey = "m1",
            title = "星际穿越：深空彼岸",
            coverUrl = "https://img/1.jpg",
            videoType = 1,
            contentType = "科幻 · 冒险",
            score = "9.3",
            updateStatus = "IMAX 4K",
            year = "2026",
            area = "美国",
            actor = "马修·麦康纳 / 安妮·海瑟薇",
        )
        val phoneHud = videoWithStatus.toBannerHudText(defaultBadge = "精选", showExtraSummary = false)
        assertEquals("IMAX 4K", phoneHud.badge)
        assertEquals("★ 9.3", phoneHud.score)
        assertEquals("2026 · 美国 · 科幻", phoneHud.subtitle)
        assertNull(phoneHud.extraSummary)

        val tabletHud = videoWithStatus.toBannerHudText(defaultBadge = "精选", showExtraSummary = true)
        assertEquals("主演：马修·麦康纳 / 安妮·海瑟薇", tabletHud.extraSummary)

        val videoWithoutStatus = VideoSummary(
            mediaKey = "m2",
            title = "长安诡事录",
            coverUrl = "https://img/2.jpg",
            videoType = 2,
            contentType = "悬疑/古装",
            score = "0.0",
            year = "2026",
            director = "路阳",
        )
        val dedupedHud = videoWithoutStatus.toBannerHudText(defaultBadge = "精选", showExtraSummary = true)
        assertEquals("悬疑", dedupedHud.badge)
        assertNull(dedupedHud.score)
        assertEquals("2026", dedupedHud.subtitle)
        assertEquals("导演：路阳", dedupedHud.extraSummary)
    }

    @Test
    fun `skia camera distance preserves three card widths focal length across screen densities`() {
        listOf(160, 320, 420, 560).forEach { dpi ->
            val focalPx = 452 * HomePosterSizePolicy.CAMERA_FOCAL_CARD_MULTIPLIER
            val viewCameraDistance = skiaCameraDistance(focalPx, dpi)
            val skiaFocalPx = (viewCameraDistance / dpi) * 72f
            assertEquals(focalPx, skiaFocalPx, 0.01f)
        }
    }

    private fun wingOuterOffsetPx(spec: HomeBannerLayoutSpec): Float {
        val sideCenter = spec.cardWidthPx * (1f - spec.overlapFactor)
        val projectedHalf = HomePosterSizePolicy.perspectiveHalfWidthPx(
            spec.cardWidthPx,
            spec.sideScale,
            spec.maxRotationDeg,
        )
        return sideCenter + projectedHalf
    }
}
