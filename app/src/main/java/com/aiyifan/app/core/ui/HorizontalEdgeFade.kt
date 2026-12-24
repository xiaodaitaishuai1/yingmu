package com.aiyifan.app.core.ui

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Shader
import android.os.Build
import android.provider.Settings
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.HorizontalScrollView
import androidx.core.graphics.withTranslation
import androidx.recyclerview.widget.LinearSmoothScroller
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.R
import com.google.android.material.tabs.TabLayout

private const val AUTO_CENTER_DURATION_MS = 260L
private val AUTO_CENTER_INTERPOLATOR = PathInterpolator(0.22f, 1f, 0.36f, 1f)

internal fun isMotionEnabled(context: Context): Boolean = if (Build.VERSION.SDK_INT >= 26) {
    ValueAnimator.areAnimatorsEnabled()
} else {
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
}

internal class FadingHorizontalRecyclerView(context: Context, attrs: AttributeSet) : RecyclerView(context, attrs) {
    private val edgeFade = HorizontalEdgeFade(this)

    override fun dispatchDraw(canvas: Canvas) {
        edgeFade.draw(canvas) { super.dispatchDraw(canvas) }
    }

    fun smoothCenterItem(position: Int) {
        if (position == NO_POSITION) return
        if (!isMotionEnabled(context)) {
            val lm = layoutManager ?: return
            lm.scrollToPosition(position)
            return
        }
        layoutManager?.startSmoothScroll(object : LinearSmoothScroller(context) {
            override fun calculateDxToMakeVisible(view: View, snapPreference: Int): Int =
                (width - view.left - view.right) / 2
        }.apply { targetPosition = position })
    }
}

internal class FadingHorizontalScrollView(context: Context, attrs: AttributeSet? = null) : HorizontalScrollView(context, attrs) {
    private val edgeFade = HorizontalEdgeFade(this)
    private var centerAnimator: ObjectAnimator? = null

    override fun dispatchDraw(canvas: Canvas) {
        edgeFade.draw(canvas) { super.dispatchDraw(canvas) }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            centerAnimator?.cancel()
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onDetachedFromWindow() {
        centerAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    fun smoothCenterChild(child: View) {
        post {
            if (!isAttachedToWindow || width <= 0 || childCount == 0) return@post
            if (!child.isAttachedToWindow || !child.isDescendantOf(this)) return@post
            val content = getChildAt(0) ?: return@post
            val maxScroll = (content.width - width).coerceAtLeast(0)
            if (maxScroll <= 0) return@post
            val bounds = Rect(0, 0, child.width, child.height)
            offsetDescendantRectToMyCoords(child, bounds)
            val targetX = (bounds.centerX() - width / 2).coerceIn(0, maxScroll)
            centerAnimator?.cancel()
            if (!isMotionEnabled(context)) {
                scrollTo(targetX, scrollY)
                return@post
            }
            centerAnimator = ObjectAnimator.ofInt(this, "scrollX", scrollX, targetX).apply {
                duration = AUTO_CENTER_DURATION_MS
                interpolator = AUTO_CENTER_INTERPOLATOR
                start()
            }
        }
    }
}

internal class FadingTabLayout(context: Context, attrs: AttributeSet) : TabLayout(context, attrs) {
    private val edgeFade = HorizontalEdgeFade(this)
    private var centerAnimator: ObjectAnimator? = null

    override fun dispatchDraw(canvas: Canvas) {
        edgeFade.draw(canvas) { super.dispatchDraw(canvas) }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            centerAnimator?.cancel()
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onDetachedFromWindow() {
        centerAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    fun smoothCenterTab(position: Int) {
        post {
            if (!isAttachedToWindow || width <= 0 || childCount == 0) return@post
            val tabView = getTabAt(position)?.view ?: return@post
            if (!tabView.isAttachedToWindow || !tabView.isDescendantOf(this)) return@post
            val strip = getChildAt(0) ?: return@post
            val maxScroll = (strip.width - width).coerceAtLeast(0)
            if (maxScroll <= 0) return@post
            val bounds = Rect(0, 0, tabView.width, tabView.height)
            offsetDescendantRectToMyCoords(tabView, bounds)
            val targetX = (bounds.centerX() - width / 2).coerceIn(0, maxScroll)
            centerAnimator?.cancel()
            if (!isMotionEnabled(context)) {
                scrollTo(targetX, scrollY)
                return@post
            }
            centerAnimator = ObjectAnimator.ofInt(this, "scrollX", scrollX, targetX).apply {
                duration = AUTO_CENTER_DURATION_MS
                interpolator = AUTO_CENTER_INTERPOLATOR
                start()
            }
        }
    }
}

private fun View.isDescendantOf(ancestor: View): Boolean {
    var current = parent
    while (current != null) {
        if (current === ancestor) return true
        current = current.parent
    }
    return false
}

private class HorizontalEdgeFade(private val viewport: View) {
    private val leftWidth = viewport.resources.getDimension(R.dimen.horizontal_fade_left)
    private val rightWidth = viewport.resources.getDimension(R.dimen.horizontal_fade_right)
    private val leftMask = Paint().apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        shader = LinearGradient(0f, 0f, leftWidth, 0f, Color.BLACK, Color.TRANSPARENT, Shader.TileMode.CLAMP)
    }
    private val rightMask = Paint(leftMask).apply {
        shader = LinearGradient(-rightWidth, 0f, 0f, 0f, Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP)
    }

    inline fun draw(canvas: Canvas, drawContent: () -> Unit) {
        val fadeLeft = viewport.canScrollHorizontally(-1)
        val fadeRight = viewport.canScrollHorizontally(1)
        if (!fadeLeft && !fadeRight) {
            drawContent()
            return
        }

        val left = viewport.scrollX.toFloat()
        val right = left + viewport.width
        val top = viewport.scrollY.toFloat()
        val bottom = top + viewport.height
        val layer = canvas.saveLayer(left, top, right, bottom, null)
        drawContent()
        if (fadeLeft) {
            canvas.withTranslation(left, 0f) {
                canvas.drawRect(0f, top, leftWidth, bottom, leftMask)
            }
        }
        if (fadeRight) {
            canvas.withTranslation(right, 0f) {
                canvas.drawRect(-rightWidth, top, 0f, bottom, rightMask)
            }
        }
        canvas.restoreToCount(layer)
    }
}
