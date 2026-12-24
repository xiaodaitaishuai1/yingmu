package com.aiyifan.app.feature.home

import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

data class HomeImageSize(
    val width: Int,
    val height: Int,
)

data class HomeBannerLayoutSpec(
    val cardWidthPx: Int,
    val sideInsetPx: Int,
    val stageHeightPx: Int,
    val sideScale: Float,
    val maxRotationDeg: Float,
    val overlapFactor: Float,
    val showExtraSummary: Boolean,
)

object HomePosterSizePolicy {
    fun pxFromDp(dp: Int, density: Float): Int = (dp * density).toInt().coerceAtLeast(1)

    fun banner(width: Int): HomeImageSize = sizeForRatio(width, 16, 8)

    fun card(width: Int): HomeImageSize = sizeForRatio(width, 2, 3)

    fun bannerLayout(
        containerWidthPx: Int,
        windowHeightDp: Int,
        pageInsetPx: Int,
        density: Float,
    ): HomeBannerLayoutSpec {
        val safeDensity = density.coerceAtLeast(0.5f)
        val safeWidthPx = containerWidthPx.coerceAtLeast(1)
        val widthDp = safeWidthPx / safeDensity
        fun dp(value: Float): Int = (value * safeDensity).roundToInt().coerceAtLeast(1)

        val isWide = widthDp >= 600f
        val isShortLandscape = isWide && windowHeightDp in 1 until 480
        val sideScale = 0.84f
        val cardWidthPx: Int
        val stageHeightPx: Int
        val maxRotationDeg: Float
        val targetOuterMarginPx: Int
        val showExtraSummary: Boolean

        when {
            !isWide -> {
                val maxCard = (safeWidthPx - dp(48f)).coerceAtLeast(dp(120f)).coerceAtMost(safeWidthPx)
                val minCard = dp(240f).coerceAtMost(maxCard)
                cardWidthPx = (safeWidthPx * 0.778f).roundToInt().coerceIn(minCard, maxCard)
                stageHeightPx = dp(212f)
                maxRotationDeg = 20f
                targetOuterMarginPx = dp(10f)
                showExtraSummary = false
            }
            isShortLandscape -> {
                val maxCard = (safeWidthPx - dp(96f)).coerceAtLeast(dp(200f)).coerceAtMost(safeWidthPx)
                val minCard = dp(360f).coerceAtMost(maxCard)
                val capCard = dp(480f).coerceAtMost(maxCard)
                cardWidthPx = (safeWidthPx * 0.623f).roundToInt().coerceIn(minCard, capCard)
                stageHeightPx = dp(190f)
                maxRotationDeg = 18f
                targetOuterMarginPx = pageInsetPx.coerceAtLeast(dp(16f))
                showExtraSummary = false
            }
            else -> {
                val maxCard = (safeWidthPx - dp(112f)).coerceAtLeast(dp(240f)).coerceAtMost(safeWidthPx)
                val minCard = dp(460f).coerceAtMost(maxCard)
                val capCard = dp(640f).coerceAtMost(maxCard)
                cardWidthPx = (safeWidthPx * 0.65f).roundToInt().coerceIn(minCard, capCard)
                stageHeightPx = if (widthDp < 820f) dp(256f) else dp(280f)
                maxRotationDeg = 16f
                targetOuterMarginPx = pageInsetPx.coerceAtLeast(dp(20f))
                showExtraSummary = true
            }
        }

        val sideInsetPx = ((safeWidthPx - cardWidthPx) / 2).coerceAtLeast(0)
        val projectedHalfPx = perspectiveHalfWidthPx(cardWidthPx, sideScale, maxRotationDeg)
        val desiredOuterFromCenterPx = (safeWidthPx * 0.5f - targetOuterMarginPx).coerceAtLeast(projectedHalfPx)
        val desiredSideCenterPx = (desiredOuterFromCenterPx - projectedHalfPx).coerceAtLeast(0f)
        val overlapFactor = (1f - desiredSideCenterPx / cardWidthPx.toFloat()).coerceIn(0.32f, 0.85f)

        return HomeBannerLayoutSpec(
            cardWidthPx = cardWidthPx,
            sideInsetPx = sideInsetPx,
            stageHeightPx = stageHeightPx,
            sideScale = sideScale,
            maxRotationDeg = maxRotationDeg,
            overlapFactor = overlapFactor,
            showExtraSummary = showExtraSummary,
        )
    }

    const val CAMERA_FOCAL_CARD_MULTIPLIER = 3.0f

    fun perspectiveHalfWidthPx(cardWidthPx: Int, sideScale: Float, rotationDeg: Float): Float {
        val rad = Math.toRadians(rotationDeg.toDouble())
        val orthoHalf = cardWidthPx * sideScale * cos(rad).toFloat() * 0.5f
        val zLiftRatio = (0.5f * sideScale * sin(rad).toFloat()) / CAMERA_FOCAL_CARD_MULTIPLIER
        return orthoHalf / (1f - zLiftRatio).coerceAtLeast(0.5f)
    }

    private fun sizeForRatio(width: Int, ratioWidth: Int, ratioHeight: Int): HomeImageSize {
        val safeWidth = width.coerceAtLeast(1)
        return HomeImageSize(
            width = safeWidth,
            height = (safeWidth * ratioHeight / ratioWidth).coerceAtLeast(1),
        )
    }
}
