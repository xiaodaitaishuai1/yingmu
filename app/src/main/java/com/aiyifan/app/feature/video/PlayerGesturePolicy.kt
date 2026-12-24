package com.aiyifan.app.feature.video

import kotlin.math.roundToLong

enum class PlayerGestureKind {
    BRIGHTNESS,
    VOLUME,
}

object PlayerGesturePolicy {
    fun brightnessPercent(windowBrightness: Float, systemBrightness: Int): Int =
        (if (windowBrightness >= 0f) (windowBrightness * 100).toInt()
        else systemBrightness.coerceIn(0, 255) * 100 / 255).coerceIn(1, 100)

    const val BOOST_HOLD_MS = 360L

    fun isBoostEdge(x: Float, width: Int): Boolean =
        width > 0 && x in 0f..width.toFloat() && (x < width * 0.28f || x > width * 0.72f)

    fun kindFor(downX: Float, width: Int): PlayerGestureKind =
        if (downX < width / 2f) PlayerGestureKind.BRIGHTNESS else PlayerGestureKind.VOLUME

    fun adjustVertical(start: Int, deltaY: Float, height: Int, min: Int, max: Int): Int =
        (start + (-deltaY / height.coerceAtLeast(1) * (max - min)).toInt()).coerceIn(min, max)

    internal fun seekPosition(startMs: Long, deltaX: Float, width: Int, durationMs: Long): Long {
        val offset = (deltaX / width.coerceAtLeast(1)).coerceIn(-1f, 1f) *
            minOf(durationMs, 60_000L).toDouble()
        return (startMs + offset.roundToLong()).coerceIn(0L, durationMs)
    }
}
