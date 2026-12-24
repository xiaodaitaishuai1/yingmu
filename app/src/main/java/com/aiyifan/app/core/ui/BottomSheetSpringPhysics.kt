package com.aiyifan.app.core.ui

import android.view.Choreographer
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal data class SpringSpec(
    val stiffness: Float,
    val dampingRatio: Float,
) {
    companion object {
        /** 程序触发进场：临界阻尼，顺滑到位且底部绝不脱离窗口下沿。 */
        val ENTER = SpringSpec(stiffness = 520f, dampingRatio = 1.0f)

        /** 程序或手势触发退场：临界阻尼快速收起。 */
        val EXIT = SpringSpec(stiffness = 640f, dampingRatio = 1.0f)

        /** 手势松手吸附锚点：临界阻尼（ζ=1.0），完整承接手指瞬时速度且严禁越界回弹。 */
        val GESTURE_SNAP = SpringSpec(stiffness = 480f, dampingRatio = 1.0f)

        /** 面板内折叠分组或剧集展开触发的高度抬升：临界阻尼平滑长高。 */
        val CONTENT_EXPAND = SpringSpec(stiffness = 460f, dampingRatio = 1.0f)
    }
}

internal data class SpringStep(
    val value: Float,
    val velocity: Float,
    val settled: Boolean,
)

/**
 * 二阶阻尼谐振子 `x'' + 2 ζ ωn x' + ωn² (x - target) = 0` 的解析步进求解器。
 * 采用闭式解而非欧拉积分，任意帧率或偶发掉帧下均无条件数值稳定。
 */
internal fun stepSpring(
    current: Float,
    target: Float,
    velocity: Float,
    dtSeconds: Float,
    spec: SpringSpec,
    valueThreshold: Float = 0.5f,
    velocityThreshold: Float = 12f,
): SpringStep {
    val dt = dtSeconds.coerceIn(0f, 0.05f)
    if (dt <= 0f) {
        val done = abs(current - target) <= valueThreshold && abs(velocity) <= velocityThreshold
        return if (done) SpringStep(target, 0f, true) else SpringStep(current, velocity, false)
    }
    val displacement = (current - target).toDouble()
    val v0 = velocity.toDouble()
    val omega = sqrt(spec.stiffness.coerceAtLeast(1f).toDouble())
    val zeta = spec.dampingRatio.coerceAtLeast(0.05f).toDouble()
    val t = dt.toDouble()

    val nextDisplacement: Double
    val nextVelocity: Double
    if (zeta < 0.999) {
        val omegaD = omega * sqrt(1.0 - zeta * zeta)
        val decay = exp(-zeta * omega * t)
        val a = displacement
        val b = (v0 + zeta * omega * displacement) / omegaD
        val cosTerm = cos(omegaD * t)
        val sinTerm = sin(omegaD * t)
        nextDisplacement = decay * (a * cosTerm + b * sinTerm)
        nextVelocity = decay * (
            (b * omegaD - a * zeta * omega) * cosTerm -
                (a * omegaD + b * zeta * omega) * sinTerm
            )
    } else {
        val decay = exp(-omega * t)
        val a = displacement
        val b = v0 + omega * displacement
        nextDisplacement = decay * (a + b * t)
        nextVelocity = decay * (b - omega * (a + b * t))
    }

    val nextValue = (target.toDouble() + nextDisplacement).toFloat()
    val nextVel = nextVelocity.toFloat()
    return if (abs(nextValue - target) <= valueThreshold && abs(nextVel) <= velocityThreshold) {
        SpringStep(target, 0f, settled = true)
    } else {
        SpringStep(nextValue, nextVel, settled = false)
    }
}

internal class DampedSpringAnimator(
    private val onUpdate: (value: Float) -> Unit,
) {
    var currentValue: Float = 0f
        private set
    var currentVelocity: Float = 0f
        private set
    var targetValue: Float = 0f
        private set
    var isRunning: Boolean = false
        private set

    private var spec: SpringSpec = SpringSpec.ENTER
    private var lastFrameNanos: Long = 0L
    private var endCallback: (() -> Unit)? = null

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!isRunning) return
            val dt = if (lastFrameNanos == 0L) {
                1f / 60f
            } else {
                ((frameTimeNanos - lastFrameNanos) / 1_000_000_000.0).toFloat()
            }
            lastFrameNanos = frameTimeNanos
            val step = stepSpring(currentValue, targetValue, currentVelocity, dt, spec)
            currentValue = step.value
            currentVelocity = step.velocity
            onUpdate(currentValue)
            if (step.settled) {
                isRunning = false
                val done = endCallback
                endCallback = null
                done?.invoke()
            } else {
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    fun snapTo(value: Float) {
        cancel()
        currentValue = value
        targetValue = value
        currentVelocity = 0f
        onUpdate(value)
    }

    fun animateTo(
        from: Float = currentValue,
        target: Float,
        initialVelocity: Float = currentVelocity,
        springSpec: SpringSpec = SpringSpec.GESTURE_SNAP,
        onEnd: (() -> Unit)? = null,
    ) {
        val wasRunning = isRunning
        currentValue = from
        targetValue = target
        currentVelocity = initialVelocity
        spec = springSpec
        endCallback = onEnd
        if (!panelMotionEnabled()) {
            isRunning = false
            Choreographer.getInstance().removeFrameCallback(frameCallback)
            currentValue = target
            currentVelocity = 0f
            onUpdate(target)
            endCallback = null
            onEnd?.invoke()
            return
        }
        val immediate = stepSpring(currentValue, targetValue, currentVelocity, 0f, spec)
        if (immediate.settled) {
            isRunning = false
            Choreographer.getInstance().removeFrameCallback(frameCallback)
            currentValue = target
            currentVelocity = 0f
            onUpdate(target)
            endCallback = null
            onEnd?.invoke()
            return
        }
        if (!wasRunning) {
            isRunning = true
            lastFrameNanos = 0L
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
    }

    fun cancel() {
        if (isRunning) {
            isRunning = false
            Choreographer.getInstance().removeFrameCallback(frameCallback)
        }
        currentVelocity = 0f
        endCallback = null
    }

    /** 触达硬性顶限等物理边界时立即在目标值处停稳并回调完成。 */
    fun finishAtTarget() {
        if (isRunning) {
            isRunning = false
            Choreographer.getInstance().removeFrameCallback(frameCallback)
        }
        currentValue = targetValue
        currentVelocity = 0f
        val done = endCallback
        endCallback = null
        done?.invoke()
    }
}

internal object BottomSheetSnapPolicy {
    private const val SHORT_SHEET_THRESHOLD_RATIO = 0.55f
    private const val HALF_ANCHOR_RATIO = 0.58f
    private const val MAX_ANCHOR_RATIO = 0.90f
    private const val MIN_ANCHOR_SEPARATION_DP = 88f
    private const val TOP_MARGIN_DP = 12f
    private const val PROJECTION_SECONDS = 0.16f
    private const val FLING_VELOCITY_DP_PER_SEC = 750f
    private const val STRONG_DISMISS_VELOCITY_DP_PER_SEC = 1650f
    private const val DISMISS_HEIGHT_RATIO = 0.56f

    sealed interface SnapTarget {
        data class Anchor(val heightPx: Int) : SnapTarget
        data object Dismiss : SnapTarget
    }

    fun maxExpandedCap(usableHeight: Int, topInset: Int, density: Float): Int {
        if (usableHeight <= 0) return 0
        val ratioCap = (usableHeight * MAX_ANCHOR_RATIO).roundToInt()
        val insetCap = (usableHeight - topInset - (TOP_MARGIN_DP * density).roundToInt())
            .coerceAtLeast(1)
        return minOf(ratioCap, insetCap).coerceAtLeast(1)
    }

    /**
     * 根据内容自然高度与可用窗口高度返回升序停靠锚点列表（单位：可见高度 px）。
     * - 短弹层（≤55% 屏高，或全展开与半屏高度差不足 88dp）：单停靠锚点 `[contentHeight]`
     * - 长弹层（>55% 屏高）：双停靠锚点 `[halfAnchor(~58%), maxAnchor(≤90%)]`
     */
    fun computeAnchors(
        naturalHeight: Int,
        usableHeight: Int,
        topInset: Int,
        density: Float,
    ): List<Int> {
        if (usableHeight <= 0 || naturalHeight <= 0) return listOf(naturalHeight.coerceAtLeast(1))
        val maxCap = maxExpandedCap(usableHeight, topInset, density)
        val clampedMax = naturalHeight.coerceAtMost(maxCap)
        val shortLimit = (usableHeight * SHORT_SHEET_THRESHOLD_RATIO).roundToInt()
        if (naturalHeight <= shortLimit) {
            return listOf(clampedMax)
        }
        val halfAnchor = (usableHeight * HALF_ANCHOR_RATIO).roundToInt().coerceAtMost(clampedMax)
        val minSeparation = (MIN_ANCHOR_SEPARATION_DP * density).roundToInt()
        return if (clampedMax - halfAnchor >= minSeparation) {
            listOf(halfAnchor, clampedMax)
        } else {
            listOf(clampedMax)
        }
    }

    /**
     * 松手时结合当前可见高度与手指下划速度（`downwardVelocityPxPerSec > 0` 表示向下滑）投射目标锚点或收起关闭。
     */
    fun resolveReleaseTarget(
        currentVisibleHeight: Float,
        downwardVelocityPxPerSec: Float,
        anchors: List<Int>,
        density: Float,
    ): SnapTarget {
        if (anchors.isEmpty()) return SnapTarget.Dismiss
        val sorted = anchors.sorted()
        val minAnchor = sorted.first()
        val maxAnchor = sorted.last()
        val flingThreshold = FLING_VELOCITY_DP_PER_SEC * density
        val strongDismissThreshold = STRONG_DISMISS_VELOCITY_DP_PER_SEC * density
        val projectedHeight = currentVisibleHeight - downwardVelocityPxPerSec * PROJECTION_SECONDS

        if (sorted.size == 1) {
            return if (
                downwardVelocityPxPerSec >= flingThreshold ||
                projectedHeight < minAnchor * DISMISS_HEIGHT_RATIO
            ) {
                SnapTarget.Dismiss
            } else {
                SnapTarget.Anchor(minAnchor)
            }
        }

        val nearOrBelowHalf = currentVisibleHeight <= minAnchor + 12f * density
        if (nearOrBelowHalf) {
            if (
                downwardVelocityPxPerSec >= flingThreshold ||
                projectedHeight < minAnchor * DISMISS_HEIGHT_RATIO
            ) {
                return SnapTarget.Dismiss
            }
            if (downwardVelocityPxPerSec <= -flingThreshold) {
                return SnapTarget.Anchor(maxAnchor)
            }
        } else {
            if (
                downwardVelocityPxPerSec >= strongDismissThreshold &&
                projectedHeight < minAnchor * 0.45f
            ) {
                return SnapTarget.Dismiss
            }
            if (downwardVelocityPxPerSec >= flingThreshold) {
                return SnapTarget.Anchor(minAnchor)
            }
            if (downwardVelocityPxPerSec <= -flingThreshold) {
                return SnapTarget.Anchor(maxAnchor)
            }
        }

        if (projectedHeight < minAnchor * DISMISS_HEIGHT_RATIO) {
            return SnapTarget.Dismiss
        }
        val best = sorted.minBy { anchor -> abs(projectedHeight - anchor) }
        return SnapTarget.Anchor(best)
    }
}
