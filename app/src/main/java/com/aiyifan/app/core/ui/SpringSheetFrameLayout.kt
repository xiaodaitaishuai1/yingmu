package com.aiyifan.app.core.ui

import android.content.Context
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.core.view.NestedScrollingParent3
import androidx.core.view.NestedScrollingParentHelper
import androidx.core.view.ViewCompat
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 承载底部弹窗业务内容的阻尼弹簧抽屉容器：
 * 1. 按内容自然高度自动生成停靠锚点（短弹层单锚点、长弹层 ~58% 半屏 + ~90% 全展开双锚点），
 *    最高停靠锚点为硬性顶限，严禁继续向上拖拽越界拉伸。
 * 2. 全程采用屏幕绝对坐标 `rawY` 驱动抽屉跟手位移，彻底消除父容器高度或 `translationY` 变化引起的局部坐标抵消抖动；
 *    在最高锚点处将上滑手势完整交给内部滚动容器，滚回顶部继续下拉时无缝切回抽屉跟手。
 * 3. 面板内折叠分组或剧集列表展开时，支持自动弹簧升高至适配锚点并将新展开内容滚入视口。
 */
internal class SpringSheetFrameLayout @JvmOverloads constructor(
    context: Context,
    private val scrimOpacity: Float = 0.56f,
    private val onRequestDismiss: (downwardVelocity: Float) -> Unit = {},
) : FrameLayout(context), NestedScrollingParent3 {

    private val parentHelper = NestedScrollingParentHelper(this)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val maxFlingVelocity = ViewConfiguration.get(context).scaledMaximumFlingVelocity.toFloat()
    private val density = resources.displayMetrics.density
    private val hitLocation = IntArray(2)

    private var surfaceView: View? = null
    private var scrimView: View? = null
    private var topSystemInset: Int = 0

    private var anchors: List<Int> = emptyList()
    private var activeTargetAnchor: Int = 0
    private var currentVisibleHeight: Float = -1f
    private var lastAppliedLayoutHeight: Int = -1

    private var hasEntered = false
    private var isDismissible = true
    private var isClosing = false
    private var isDirectDragging = false
    private var isNestedPullDragging = false
    private var nestedSessionSettled = false
    private var pendingExpandForContent = false
    private var pendingRevealTarget: View? = null

    private var touchScrollChild: View? = null
    private var downX = 0f
    private var downY = 0f
    private var lastTouchRawY = 0f
    private var downLayoutScreenTop = 0f
    private var velocityTracker: VelocityTracker? = null

    private val spring: DampedSpringAnimator = DampedSpringAnimator { value ->
        val maxAnchor = anchors.lastOrNull()?.toFloat()
        if (!isClosing && maxAnchor != null && value >= maxAnchor && activeTargetAnchor <= maxAnchor.roundToInt()) {
            currentVisibleHeight = maxAnchor
            applyVisualState(requestLayoutIfNeeded = true)
            if (abs(activeTargetAnchor - maxAnchor) <= 1f) finishSpringAtCeiling()
        } else {
            currentVisibleHeight = value.coerceAtLeast(0f)
            applyVisualState(requestLayoutIfNeeded = true)
        }
    }

    private fun finishSpringAtCeiling() {
        spring.finishAtTarget()
    }

    fun attachChrome(surface: View, scrim: View) {
        surfaceView = surface
        scrimView = scrim
    }

    fun setTopSystemInset(insetPx: Int) {
        if (topSystemInset == insetPx) return
        topSystemInset = insetPx
        requestLayout()
    }

    fun setDismissible(dismissible: Boolean) {
        isDismissible = dismissible
    }

    fun expandForContentChange(revealTarget: View?) {
        if (isClosing) return
        pendingExpandForContent = true
        pendingRevealTarget = revealTarget
        getChildAt(0)?.requestLayout()
        requestLayout()
    }

    fun enter() {
        isClosing = false
        val target = activeTargetAnchor.takeIf { it > 0 } ?: anchors.firstOrNull() ?: measuredHeight
        if (target <= 0) {
            hasEntered = true
            scrimView?.alpha = scrimOpacity
            return
        }
        hasEntered = true
        activeTargetAnchor = target
        if (!panelMotionEnabled()) {
            spring.snapTo(target.toFloat())
            return
        }
        currentVisibleHeight = 0f
        applyVisualState(requestLayoutIfNeeded = false)
        spring.animateTo(
            from = 0f,
            target = target.toFloat(),
            initialVelocity = 0f,
            springSpec = SpringSpec.ENTER,
        )
    }

    fun exit(initialDownwardVelocity: Float = 0f, onEnd: () -> Unit) {
        isClosing = true
        isDirectDragging = false
        isNestedPullDragging = false
        pendingExpandForContent = false
        pendingRevealTarget = null
        recycleVelocityTracker()
        val start = if (currentVisibleHeight >= 0f) currentVisibleHeight else activeTargetAnchor.toFloat()
        if (!panelMotionEnabled() || !isLaidOut || start <= 0f) {
            spring.cancel()
            scrimView?.alpha = 0f
            onEnd()
            return
        }
        spring.animateTo(
            from = start,
            target = 0f,
            initialVelocity = -initialDownwardVelocity.coerceAtLeast(0f),
            springSpec = SpringSpec.EXIT,
            onEnd = onEnd,
        )
    }

    fun cancelMotion() {
        spring.cancel()
        recycleVelocityTracker()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val child = getChildAt(0)
        if (child == null) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        val usableHeight = MeasureSpec.getSize(heightMeasureSpec).takeIf { it > 0 }
            ?: resources.displayMetrics.heightPixels
        val childWidthSpec = getChildMeasureSpec(widthMeasureSpec, paddingLeft + paddingRight, child.layoutParams.width)
        val maxCap = BottomSheetSnapPolicy.maxExpandedCap(usableHeight, topSystemInset, density)
        val naturalHeightSpec = getChildMeasureSpec(
            MeasureSpec.makeMeasureSpec(maxCap, MeasureSpec.AT_MOST),
            paddingTop + paddingBottom,
            child.layoutParams.height,
        )
        child.measure(childWidthSpec, naturalHeightSpec)
        val naturalHeight = child.measuredHeight.coerceAtLeast(1)
        val newAnchors = BottomSheetSnapPolicy.computeAnchors(naturalHeight, usableHeight, topSystemInset, density)

        val previousAnchors = anchors
        anchors = newAnchors
        val minAnchor = newAnchors.first()
        val maxAnchor = newAnchors.last()

        if (currentVisibleHeight < 0f) {
            pendingExpandForContent = false
            pendingRevealTarget = null
            activeTargetAnchor = minAnchor
            currentVisibleHeight = minAnchor.toFloat()
        } else if (pendingExpandForContent && !isClosing) {
            val reveal = pendingRevealTarget
            pendingExpandForContent = false
            pendingRevealTarget = null
            val previousSheetHeight = currentVisibleHeight.roundToInt().coerceIn(minAnchor, maxAnchor)
            animateOrSnapToAnchor(maxAnchor, SpringSpec.CONTENT_EXPAND)
            if (reveal != null) {
                scheduleRevealInSheetScrollParent(this, reveal, maxAnchor, previousSheetHeight, density) { isClosing }
            }
        } else if (previousAnchors != newAnchors && !isDirectDragging && !isNestedPullDragging && !isClosing) {
            val nextTarget = if (previousAnchors.size == 1 && newAnchors.size > 1 && activeTargetAnchor <= previousAnchors.first()) {
                newAnchors.first()
            } else {
                newAnchors.minBy { abs(it - activeTargetAnchor) }
            }
            animateOrSnapToAnchor(nextTarget, SpringSpec.CONTENT_EXPAND)
        } else if (!isDirectDragging && !isNestedPullDragging && !isClosing && currentVisibleHeight > maxAnchor) {
            currentVisibleHeight = maxAnchor.toFloat()
        }

        val desiredSheetHeight = if (currentVisibleHeight >= minAnchor) {
            currentVisibleHeight.roundToInt().coerceIn(minAnchor, maxAnchor)
        } else {
            minAnchor
        }
        if (child.measuredHeight != desiredSheetHeight) {
            child.measure(childWidthSpec, MeasureSpec.makeMeasureSpec(desiredSheetHeight, MeasureSpec.EXACTLY))
        }
        lastAppliedLayoutHeight = desiredSheetHeight
        val resolvedWidth = resolveSize(child.measuredWidth + paddingLeft + paddingRight, widthMeasureSpec)
        setMeasuredDimension(resolvedWidth, desiredSheetHeight)
    }

    private fun animateOrSnapToAnchor(nextTarget: Int, spec: SpringSpec) {
        activeTargetAnchor = nextTarget
        if (!hasEntered || !panelMotionEnabled()) {
            currentVisibleHeight = nextTarget.toFloat()
        } else if (
            abs(currentVisibleHeight - nextTarget) > 1f &&
            (!spring.isRunning || spring.targetValue.roundToInt() != nextTarget)
        ) {
            post {
                if (!isClosing && !isDirectDragging && !isNestedPullDragging) {
                    spring.animateTo(
                        from = currentVisibleHeight,
                        target = nextTarget.toFloat(),
                        initialVelocity = spring.currentVelocity,
                        springSpec = spec,
                    )
                }
            }
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        applyVisualState(requestLayoutIfNeeded = false)
    }

    private fun applyVisualState(requestLayoutIfNeeded: Boolean) {
        val minAnchor = anchors.firstOrNull() ?: return
        val maxAnchor = anchors.lastOrNull() ?: return
        if (minAnchor <= 0) return
        val clampedVisible = currentVisibleHeight.coerceIn(0f, maxAnchor.toFloat())
        val desiredLayoutHeight = if (clampedVisible >= minAnchor) {
            clampedVisible.roundToInt().coerceIn(minAnchor, maxAnchor)
        } else {
            minAnchor
        }
        val translation = if (clampedVisible < minAnchor) (minAnchor - clampedVisible).coerceAtLeast(0f) else 0f
        surfaceView?.translationY = translation
        scrimView?.alpha = scrimOpacity * (clampedVisible / minAnchor.toFloat()).coerceIn(0f, 1f)
        if (requestLayoutIfNeeded && desiredLayoutHeight != lastAppliedLayoutHeight && !isInLayout) {
            requestLayout()
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (isClosing) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                recycleVelocityTracker()
                velocityTracker = VelocityTracker.obtain().also { it.addRawMovement(ev) }
                isDirectDragging = false
                isNestedPullDragging = false
                nestedSessionSettled = false
                downX = ev.rawX
                downY = ev.rawY
                lastTouchRawY = ev.rawY
                downLayoutScreenTop = (ev.rawY - ev.y) - (surfaceView?.translationY ?: 0f)
                touchScrollChild = findVerticalScrollingChildUnder(this, ev.rawX, ev.rawY, hitLocation)
                if (spring.isRunning) spring.cancel()
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                velocityTracker?.addRawMovement(ev)
            }
        }
        // 仅补偿异步 requestLayout 改变容器高度导致的顶边位移；
        // surfaceView.translationY 的同步位移已由 NestedScrollingChildHelper.offsetInWindow 抵消，不可重复叠加。
        val currentLayoutScreenTop = (ev.rawY - ev.y) - (surfaceView?.translationY ?: 0f)
        val offset = if (isNestedPullDragging) currentLayoutScreenTop - downLayoutScreenTop else 0f
        ev.offsetLocation(0f, offset)
        val handled = try {
            super.dispatchTouchEvent(ev)
        } finally {
            ev.offsetLocation(0f, -offset)
        }
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
            touchScrollChild = null
            if (!isClosing && !nestedSessionSettled &&
                (isNestedPullDragging || (!isDirectDragging && !spring.isRunning && !settlesAtRestingAnchor()))
            ) {
                isNestedPullDragging = false
                settleOnRelease()
            } else if (!isDirectDragging && !isNestedPullDragging) {
                recycleVelocityTracker()
            }
        }
        return handled
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (isClosing || anchors.isEmpty()) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> isDirectDragging = false
            MotionEvent.ACTION_MOVE -> {
                val totalDy = ev.rawY - downY
                val totalDx = ev.rawX - downX
                if (abs(totalDy) > touchSlop && abs(totalDy) > abs(totalDx) * 1.15f) {
                    val maxAnchor = anchors.last().toFloat()
                    val scrollChild = touchScrollChild?.takeIf { it.isAttachedToWindow && it.isShown }
                    // 拦截会取消子列表的整段手势，嵌套列表通过预滚动交接剩余位移。
                    if (scrollChild != null && nestedScrollAxes and ViewCompat.SCROLL_AXIS_VERTICAL != 0) {
                        return false
                    }
                    val shouldIntercept = if (totalDy < 0f) {
                        currentVisibleHeight < maxAnchor - 0.5f ||
                            scrollChild == null ||
                            (!scrollChild.canScrollVertically(1) && !scrollChild.canScrollVertically(-1))
                    } else {
                        scrollChild == null || !scrollChild.canScrollVertically(-1)
                    }
                    if (shouldIntercept) {
                        isDirectDragging = true
                        isNestedPullDragging = false
                        lastTouchRawY = ev.rawY
                        parent?.requestDisallowInterceptTouchEvent(true)
                        return true
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> isDirectDragging = false
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isClosing) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchRawY = event.rawY
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = event.rawY - lastTouchRawY
                lastTouchRawY = event.rawY
                if (!isDirectDragging && abs(event.rawY - downY) > touchSlop) {
                    isDirectDragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (isDirectDragging) setVisibleHeightDuringDrag(currentVisibleHeight - dy)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val wasDragging = isDirectDragging
                isDirectDragging = false
                if (wasDragging || !settlesAtRestingAnchor()) {
                    nestedSessionSettled = true
                    settleOnRelease()
                } else {
                    if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
                    recycleVelocityTracker()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onStartNestedScroll(child: View, target: View, axes: Int, type: Int): Boolean =
        !isClosing && (axes and ViewCompat.SCROLL_AXIS_VERTICAL) != 0 && type == ViewCompat.TYPE_TOUCH

    override fun onNestedScrollAccepted(child: View, target: View, axes: Int, type: Int) {
        parentHelper.onNestedScrollAccepted(child, target, axes, type)
        if (type == ViewCompat.TYPE_TOUCH) spring.cancel()
    }

    override fun onNestedPreScroll(target: View, dx: Int, dy: Int, consumed: IntArray, type: Int) {
        if (type != ViewCompat.TYPE_TOUCH || isClosing || anchors.isEmpty()) return
        val remaining = anchors.last() - currentVisibleHeight.roundToInt()
        if (dy > 0 && remaining > 0) {
            val expandBy = minOf(dy, remaining)
            isNestedPullDragging = true
            setVisibleHeightDuringDrag(currentVisibleHeight + expandBy)
            consumed[1] += expandBy
        }
    }

    override fun onNestedScroll(
        target: View, dxConsumed: Int, dyConsumed: Int, dxUnconsumed: Int, dyUnconsumed: Int, type: Int, consumed: IntArray,
    ) {
        if (type != ViewCompat.TYPE_TOUCH || isClosing) return
        if (dyUnconsumed < 0) {
            isNestedPullDragging = true
            val previous = currentVisibleHeight
            setVisibleHeightDuringDrag(previous + dyUnconsumed)
            consumed[1] += (currentVisibleHeight - previous).roundToInt()
        }
    }

    override fun onNestedScroll(
        target: View, dxConsumed: Int, dyConsumed: Int, dxUnconsumed: Int, dyUnconsumed: Int, type: Int,
    ) = onNestedScroll(target, dxConsumed, dyConsumed, dxUnconsumed, dyUnconsumed, type, IntArray(2))

    override fun onNestedPreFling(target: View, velocityX: Float, velocityY: Float): Boolean {
        if (isClosing || anchors.isEmpty()) return false
        val maxAnchor = anchors.last().toFloat()
        return currentVisibleHeight < maxAnchor - 1f
    }

    override fun onNestedFling(target: View, velocityX: Float, velocityY: Float, consumed: Boolean): Boolean = false

    override fun onStopNestedScroll(target: View, type: Int) {
        parentHelper.onStopNestedScroll(target, type)
        if (type == ViewCompat.TYPE_TOUCH) {
            val wasPulling = isNestedPullDragging
            isNestedPullDragging = false
            if (!isClosing && !isDirectDragging && (wasPulling || !settlesAtRestingAnchor())) {
                nestedSessionSettled = true
                settleOnRelease()
            }
        }
    }

    override fun getNestedScrollAxes(): Int = parentHelper.nestedScrollAxes

    private fun setVisibleHeightDuringDrag(candidateHeight: Float) {
        val minBound = if (isDismissible) 0f else (anchors.firstOrNull() ?: return).toFloat()
        val maxAnchor = (anchors.lastOrNull() ?: return).toFloat()
        currentVisibleHeight = candidateHeight.coerceIn(minBound, maxAnchor)
        applyVisualState(requestLayoutIfNeeded = true)
    }

    private fun settlesAtRestingAnchor(): Boolean =
        anchors.any { abs(currentVisibleHeight - it) <= 1f }

    private fun settleOnRelease() {
        val vyDown = computeDownwardVelocity()
        recycleVelocityTracker()
        val rawDecision = BottomSheetSnapPolicy.resolveReleaseTarget(
            currentVisibleHeight = currentVisibleHeight,
            downwardVelocityPxPerSec = vyDown,
            anchors = anchors,
            density = density,
        )
        val decision = if (!isDismissible && rawDecision is BottomSheetSnapPolicy.SnapTarget.Dismiss) {
            anchors.firstOrNull()?.let(BottomSheetSnapPolicy.SnapTarget::Anchor) ?: return
        } else {
            rawDecision
        }
        when (decision) {
            is BottomSheetSnapPolicy.SnapTarget.Dismiss -> onRequestDismiss(vyDown)
            is BottomSheetSnapPolicy.SnapTarget.Anchor -> {
                activeTargetAnchor = decision.heightPx
                spring.animateTo(
                    from = currentVisibleHeight,
                    target = decision.heightPx.toFloat(),
                    initialVelocity = -vyDown,
                    springSpec = SpringSpec.GESTURE_SNAP,
                )
            }
        }
    }

    internal fun currentAnchors(): List<Int> = anchors
    internal fun activeAnchorHeight(): Int = activeTargetAnchor
    internal fun isSettledAtAnchorForTest(): Boolean =
        hasEntered && !spring.isRunning &&
            abs(surfaceView?.translationY ?: 0f) <= 1f &&
            abs(height - activeTargetAnchor) <= 4

    private fun computeDownwardVelocity(): Float {
        val tracker = velocityTracker ?: return 0f
        tracker.computeCurrentVelocity(1000, maxFlingVelocity)
        return tracker.yVelocity
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    override fun onDetachedFromWindow() {
        cancelMotion()
        super.onDetachedFromWindow()
    }
}
