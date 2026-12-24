package com.aiyifan.app.core.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import androidx.core.view.isVisible
import com.aiyifan.app.R
import kotlin.math.abs

/**
 * 左滑移除容器（严格对齐预览规范）：
 * - 子视图 0：右侧隐藏操作区（84dp 红色移除按钮）；
 * - 子视图 1：上层主卡片，严格跟手滑动；
 * - 位移不足 42dp 松手回弹，达到或超过 42dp 展开至 84dp；
 * - 触发移除后以 280ms 滑出淡出 + 320ms 平滑收起行高，后续项目自动补位。
 */
class SwipeRevealLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    var swipeEnabled: Boolean = true
        set(value) {
            field = value
            if (!value) close(animated = false)
        }

    var onWillOpen: ((SwipeRevealLayout) -> Unit)? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val density = resources.displayMetrics.density
    private val thresholdPx = 42f * density
    private val revealWidthPx = 84f * density
    private val maxDragPx = 98f * density

    private var downX = 0f
    private var downY = 0f
    private var startTranslationX = 0f
    private var dragging = false
    private var isOpen = false
    private var removing = false
    private var savedBottomMargin: Int? = null
    private var collapseAnimator: ValueAnimator? = null

    private val actionsView: View? get() = if (childCount >= 2) getChildAt(0) else null
    private val contentView: View? get() = if (childCount >= 2) getChildAt(1) else null

    override fun onFinishInflate() {
        super.onFinishInflate()
        // 外层统一按卡片大圆角裁切，与预览 .sp-dl-swipe-wrap { border-radius: var(--r-lg); overflow: hidden } 对齐
        clipToRoundedOutline(resources.getDimension(R.dimen.radius_lg))
        actionsView?.isVisible = false
    }

    fun isSwipedOpen(): Boolean = isOpen

    fun close(animated: Boolean = true) {
        val card = contentView ?: return
        isOpen = false
        card.animate().cancel()
        if (!animated || !isMotionEnabled(context)) {
            card.translationX = 0f
            actionsView?.isVisible = false
            return
        }
        card.animate()
            .translationX(0f)
            .setDuration(SNAP_DURATION_MS)
            .setInterpolator(EASE_OUT)
            .withEndAction {
                if (!isOpen && !dragging && !removing) {
                    actionsView?.isVisible = false
                }
            }
            .start()
    }

    fun open(animated: Boolean = true) {
        val card = contentView ?: return
        onWillOpen?.invoke(this)
        isOpen = true
        actionsView?.isVisible = true
        card.animate().cancel()
        if (!animated || !isMotionEnabled(context)) {
            card.translationX = -revealWidthPx
            return
        }
        card.animate()
            .translationX(-revealWidthPx)
            .setDuration(SNAP_DURATION_MS)
            .setInterpolator(EASE_OUT)
            .start()
    }

    fun resetImmediate() {
        removing = false
        dragging = false
        isOpen = false
        val activeCollapse = collapseAnimator
        collapseAnimator = null
        activeCollapse?.cancel()
        animate().cancel()
        alpha = 1f
        contentView?.apply {
            animate().cancel()
            translationX = 0f
            alpha = 1f
        }
        actionsView?.isVisible = false
        val lp = layoutParams
        if (lp != null) {
            var changed = false
            if (lp.height != LayoutParams.WRAP_CONTENT) {
                lp.height = LayoutParams.WRAP_CONTENT
                changed = true
            }
            if (lp is MarginLayoutParams) {
                val targetMargin = savedBottomMargin
                if (targetMargin != null && lp.bottomMargin != targetMargin) {
                    lp.bottomMargin = targetMargin
                    changed = true
                }
            }
            if (changed) layoutParams = lp
        }
    }

    /**
     * 执行平滑左滑退出与 320ms 高度折叠收起动画，结束后触发真正的移除回调。
     */
    fun animateRemoveAndCollapse(onCollapsed: () -> Unit) {
        if (removing) return
        removing = true
        val card = contentView
        if (!isMotionEnabled(context) || height <= 0) {
            onCollapsed()
            return
        }
        actionsView?.isVisible = true
        card?.animate()?.cancel()
        card?.animate()
            ?.translationX(-width.toFloat() * 1.1f)
            ?.alpha(0f)
            ?.setDuration(SNAP_DURATION_MS)
            ?.setInterpolator(EASE_OUT)
            ?.start()

        val initialHeight = height
        val lp = layoutParams as? MarginLayoutParams
        val initialBottomMargin = lp?.bottomMargin ?: 0
        if (savedBottomMargin == null) savedBottomMargin = initialBottomMargin
        var cancelled = false
        collapseAnimator?.cancel()
        collapseAnimator = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = COLLAPSE_DURATION_MS
            interpolator = EASE_OUT
            addUpdateListener { anim ->
                val frac = anim.animatedValue as Float
                alpha = frac
                val params = layoutParams
                if (params != null) {
                    params.height = (initialHeight * frac).toInt().coerceAtLeast(1)
                    if (params is MarginLayoutParams) {
                        params.bottomMargin = (initialBottomMargin * frac).toInt()
                    }
                    layoutParams = params
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (collapseAnimator === animation) {
                        collapseAnimator = null
                    }
                    if (!cancelled && removing) {
                        onCollapsed()
                    }
                }
            })
            start()
        }
    }

    override fun onDetachedFromWindow() {
        val activeCollapse = collapseAnimator
        collapseAnimator = null
        activeCollapse?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (!swipeEnabled || removing) return super.onInterceptTouchEvent(ev)
        val card = contentView ?: return super.onInterceptTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                startTranslationX = card.translationX
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - downX
                val dy = ev.y - downY
                if (abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.15f) {
                    if (dx < 0f || isOpen) {
                        dragging = true
                        card.animate().cancel()
                        card.scaleX = 1f
                        card.scaleY = 1f
                        onWillOpen?.invoke(this)
                        actionsView?.isVisible = true
                        parent?.requestDisallowInterceptTouchEvent(true)
                        return true
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                // 已展开时点击卡片主体区域，优先收起而不误触原点击
                if (isOpen && !dragging && ev.x < width - revealWidthPx) {
                    close(animated = true)
                    return true
                }
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!swipeEnabled || removing) return super.onTouchEvent(event)
        val card = contentView ?: return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                val raw = startTranslationX + dx
                val clamped = when {
                    raw > 0f -> 0f
                    raw < -revealWidthPx -> {
                        val extra = (-raw - revealWidthPx) * 0.25f
                        -(revealWidthPx + extra).coerceAtMost(maxDragPx)
                    }
                    else -> raw
                }
                actionsView?.isVisible = clamped < -1f
                card.translationX = clamped
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (dragging) {
                    dragging = false
                    val shouldOpen = -card.translationX >= thresholdPx
                    if (shouldOpen) open(animated = true) else close(animated = true)
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    companion object {
        private const val SNAP_DURATION_MS = 280L
        private const val COLLAPSE_DURATION_MS = 320L
        private val EASE_OUT = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    }
}

/**
 * 列表内 [SwipeRevealLayout] 单一展开协调器，供 RecyclerView.Adapter 复用，
 * 避免每个列表重复维护 openSwipe 引用、回收复位和点击收起逻辑。
 */
internal class SwipeRevealCoordinator {
    private var openSwipe: SwipeRevealLayout? = null

    fun bind(
        swipeLayout: SwipeRevealLayout,
        removeButton: View,
        enabled: Boolean,
        onRemove: () -> Unit,
    ) {
        swipeLayout.resetImmediate()
        swipeLayout.swipeEnabled = enabled
        swipeLayout.onWillOpen = { opening ->
            if (openSwipe != null && openSwipe !== opening) {
                openSwipe?.close(animated = true)
            }
            openSwipe = opening
        }
        removeButton.setOnClickListener {
            if (openSwipe === swipeLayout) openSwipe = null
            swipeLayout.animateRemoveAndCollapse(onRemove)
        }
    }

    /** 若当前行处于展开态则先收起并消费点击，返回 true 表示已消费。 */
    fun consumeIfOpen(swipeLayout: SwipeRevealLayout): Boolean {
        if (swipeLayout.isSwipedOpen()) {
            swipeLayout.close(animated = true)
            if (openSwipe === swipeLayout) openSwipe = null
            return true
        }
        closeOpen()
        return false
    }

    fun closeOpen() {
        openSwipe?.close(animated = true)
        openSwipe = null
    }

    fun recycle(swipeLayout: SwipeRevealLayout) {
        if (openSwipe === swipeLayout) openSwipe = null
        swipeLayout.resetImmediate()
    }
}
