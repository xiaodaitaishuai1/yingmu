package com.aiyifan.app.core.ui

import android.animation.ValueAnimator
import android.os.Build
import android.view.View
import android.view.animation.PathInterpolator

internal fun panelMotionEnabled() =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ValueAnimator.areAnimatorsEnabled()

internal val panelEasing = PathInterpolator(0.23f, 1f, 0.32f, 1f)

internal class PanelMotion(
    private val surface: View,
    private val scrim: View,
    private val sideways: Boolean,
    private val scrimOpacity: Float,
) {
    private var spanPx: Float = 1f

    private val spring = DampedSpringAnimator { offset ->
        if (sideways) surface.translationX = offset else surface.translationY = offset
        val progress = if (spanPx > 0f) (1f - offset / spanPx).coerceIn(0f, 1f) else 1f
        scrim.alpha = scrimOpacity * progress
    }

    fun enter() {
        val distance = (if (sideways) surface.width else surface.height).toFloat()
        if (!panelMotionEnabled() || distance <= 0f) {
            spring.cancel()
            if (sideways) surface.translationX = 0f else surface.translationY = 0f
            scrim.alpha = scrimOpacity
            return
        }
        spanPx = distance
        if (sideways) surface.translationX = distance else surface.translationY = distance
        scrim.alpha = 0f
        spring.animateTo(
            from = distance,
            target = 0f,
            initialVelocity = 0f,
            springSpec = SpringSpec.ENTER,
        )
    }

    fun exit(onEnd: () -> Unit) {
        val distance = (if (sideways) surface.width else surface.height).toFloat()
        if (!panelMotionEnabled() || !surface.isLaidOut || distance <= 0f) {
            spring.cancel()
            onEnd()
            return
        }
        spanPx = distance
        val currentOffset = if (sideways) surface.translationX else surface.translationY
        spring.animateTo(
            from = currentOffset,
            target = distance,
            initialVelocity = spring.currentVelocity,
            springSpec = SpringSpec.EXIT,
            onEnd = onEnd,
        )
    }

    fun cancel() {
        spring.cancel()
        surface.animate().cancel()
        scrim.animate().cancel()
    }
}
