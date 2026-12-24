package com.aiyifan.app.core.ui

import android.graphics.Rect
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.view.ViewParent
import android.widget.ScrollView
import androidx.core.view.ScrollingView
import androidx.core.widget.NestedScrollView
import kotlin.math.roundToInt

/**
 * 请求承载当前视图的底部弹簧抽屉按最新内容高度自动升高（最高至 ~90% 顶限锚点），
 * 并将展开后的目标区域平滑滚入可视范围，避免展开折叠项后仍需手动上滑查看。
 */
internal fun View.requestSheetExpandForContent(revealTarget: View? = this) {
    var current: ViewParent? = parent
    while (current != null) {
        if (current is SpringSheetFrameLayout) {
            current.expandForContentChange(revealTarget ?: this)
            return
        }
        current = current.parent
    }
    val target = revealTarget ?: this
    target.post {
        if (target.isAttachedToWindow && target.isShown) {
            val maxRevealHeight = (240f * target.resources.displayMetrics.density).roundToInt()
            target.requestRectangleOnScreen(
                Rect(0, 0, target.width, target.height.coerceAtMost(maxRevealHeight)),
                false,
            )
        }
    }
}

internal fun findVerticalScrollingChildUnder(
    view: View,
    rawX: Float,
    rawY: Float,
    scratchLocation: IntArray,
): View? {
    if (!view.isShown || !containsRawPoint(view, rawX, rawY, scratchLocation)) return null
    if (view is ViewGroup) {
        for (i in view.childCount - 1 downTo 0) {
            val found = findVerticalScrollingChildUnder(view.getChildAt(i), rawX, rawY, scratchLocation)
            if (found != null) return found
        }
    }
    return if (view is ScrollingView || view is ScrollView) view else null
}

internal fun scheduleRevealInSheetScrollParent(
    sheetRoot: ViewGroup,
    reveal: View,
    expandedSheetHeight: Int,
    currentSheetHeight: Int,
    density: Float,
    isClosing: () -> Boolean,
) {
    reveal.post {
        if (isClosing() || !reveal.isAttachedToWindow || !reveal.isShown) return@post
        val scrollParent = findEnclosingScrollParent(sheetRoot, reveal) ?: return@post
        val contentRoot = scrollParent.getChildAt(0) as? ViewGroup ?: return@post
        if (reveal !== contentRoot && !isDescendantOf(reveal, contentRoot)) return@post

        val rect = Rect(0, 0, reveal.width, reveal.height)
        if (reveal !== contentRoot) {
            contentRoot.offsetDescendantRectToMyCoords(reveal, rect)
        }
        val currentLayoutH = sheetRoot.height.takeIf { it > 0 } ?: currentSheetHeight
        val chromeHeight = (currentLayoutH - scrollParent.height).coerceAtLeast(0)
        val finalViewportHeight = (
            expandedSheetHeight - chromeHeight - scrollParent.paddingTop - scrollParent.paddingBottom
            ).coerceAtLeast(1)
        val contextMarginPx = (48f * density).roundToInt()
        val anchorTop = (rect.top - contextMarginPx).coerceAtLeast(0)
        val desiredVisibleSpan = minOf(rect.height(), (finalViewportHeight * 0.72f).roundToInt())
        val desiredBottom = rect.top + desiredVisibleSpan
        val currentScrollY = scrollParent.scrollY
        val maxScrollY = (contentRoot.height - finalViewportHeight).coerceAtLeast(0)

        val targetScrollY = when {
            desiredBottom > currentScrollY + finalViewportHeight ->
                (desiredBottom - finalViewportHeight).coerceAtMost(anchorTop).coerceIn(0, maxScrollY)
            anchorTop < currentScrollY ->
                anchorTop.coerceIn(0, maxScrollY)
            else -> currentScrollY
        }
        if (targetScrollY != currentScrollY) {
            when (scrollParent) {
                is NestedScrollView -> scrollParent.smoothScrollTo(0, targetScrollY)
                is ScrollView -> scrollParent.smoothScrollTo(0, targetScrollY)
            }
        }
    }
}

private fun containsRawPoint(
    view: View,
    rawX: Float,
    rawY: Float,
    scratchLocation: IntArray,
): Boolean {
    view.getLocationOnScreen(scratchLocation)
    val x = rawX - scratchLocation[0]
    val y = rawY - scratchLocation[1]
    return x >= 0f && x < view.width && y >= 0f && y < view.height
}

private fun findEnclosingScrollParent(sheetRoot: ViewGroup, view: View): ViewGroup? {
    var current: ViewParent? = view.parent
    while (current != null && current !== sheetRoot) {
        if (current is NestedScrollView || current is ScrollView) return current as ViewGroup
        current = current.parent
    }
    return null
}

private fun isDescendantOf(target: View, ancestor: ViewGroup): Boolean {
    var current: ViewParent? = target.parent
    while (current != null) {
        if (current === ancestor) return true
        current = current.parent
    }
    return false
}

internal fun VelocityTracker.addRawMovement(ev: MotionEvent) {
    val raw = MotionEvent.obtain(ev)
    raw.setLocation(ev.rawX, ev.rawY)
    addMovement(raw)
    raw.recycle()
}
