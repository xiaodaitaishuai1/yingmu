package com.aiyifan.app.core.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.withTranslation
import androidx.core.widget.NestedScrollView
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.R

/**
 * 垂直滚动内容透明边缘渐隐：顶部 20dp 收口渐隐 + 底部可配置透明消隐（根页悬浮舱 56dp / 二级页 24dp）。
 * 采用 DST_OUT 透明遮罩，绝不使用写死背景色的遮挡块。
 */
internal class FadingVerticalRecyclerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : RecyclerView(context, attrs, defStyleAttr) {
    private val edgeFade = VerticalEdgeFade(
        viewport = this,
        topHeight = resources.getDimension(R.dimen.vertical_fade_top),
        bottomHeight = resources.getDimension(R.dimen.vertical_fade_bottom_subpage),
    )

    fun setTopFadeEnabled(enabled: Boolean) {
        edgeFade.updateTopHeight(if (enabled) resources.getDimension(R.dimen.vertical_fade_top) else 0f)
        invalidate()
    }

    fun setRootDockBottomFade(enabled: Boolean) {
        edgeFade.updateBottomHeight(
            resources.getDimension(
                if (enabled) R.dimen.vertical_fade_bottom_root else R.dimen.vertical_fade_bottom_subpage
            )
        )
        invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        edgeFade.draw(canvas) { super.dispatchDraw(canvas) }
    }
}

internal class FadingNestedScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : NestedScrollView(context, attrs, defStyleAttr) {
    private val edgeFade = VerticalEdgeFade(
        viewport = this,
        topHeight = resources.getDimension(R.dimen.vertical_fade_top),
        bottomHeight = resources.getDimension(R.dimen.vertical_fade_bottom_subpage),
    )

    fun setTopFadeEnabled(enabled: Boolean) {
        edgeFade.updateTopHeight(if (enabled) resources.getDimension(R.dimen.vertical_fade_top) else 0f)
        invalidate()
    }

    fun setRootDockBottomFade(enabled: Boolean) {
        edgeFade.updateBottomHeight(
            resources.getDimension(
                if (enabled) R.dimen.vertical_fade_bottom_root else R.dimen.vertical_fade_bottom_subpage
            )
        )
        invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        edgeFade.draw(canvas) { super.dispatchDraw(canvas) }
    }
}

internal class VerticalEdgeFade(
    private val viewport: View,
    private var topHeight: Float,
    private var bottomHeight: Float,
) {
    private val visibleRect = Rect()
    private val topMask = Paint().apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        shader = LinearGradient(0f, 0f, 0f, topHeight, Color.BLACK, Color.TRANSPARENT, Shader.TileMode.CLAMP)
    }
    private val bottomMask = Paint(topMask).apply {
        shader = LinearGradient(0f, -bottomHeight, 0f, 0f, Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP)
    }

    fun updateTopHeight(height: Float) {
        if (height == topHeight) return
        topHeight = height
        if (height > 0f) {
            topMask.shader = LinearGradient(0f, 0f, 0f, height, Color.BLACK, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        }
    }

    fun updateBottomHeight(height: Float) {
        if (height == bottomHeight) return
        bottomHeight = height
        if (height > 0f) {
            bottomMask.shader = LinearGradient(0f, -bottomHeight, 0f, 0f, Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP)
        }
    }

    fun draw(canvas: Canvas, drawContent: () -> Unit) {
        val left = viewport.scrollX.toFloat()
        val right = left + viewport.width
        val top = viewport.scrollY.toFloat()
        val bottom = top + viewport.height
        // CoordinatorLayout + AppBarLayout 会把滚动子视图整体向下平移 AppBarHeight，
        // 若直接以 viewport.height 为底边，底部渐隐会落在屏幕可见区外。
        // 使用 getLocalVisibleRect 获取真实可见视口上下边，确保渐隐始终贴合可见边缘。
        val hasVisible = viewport.getLocalVisibleRect(visibleRect) && visibleRect.height() > 0
        val visibleTop = if (hasVisible) visibleRect.top.toFloat() else top
        val visibleBottom = if (hasVisible) visibleRect.bottom.toFloat() else bottom

        val fadeTop = topHeight > 0f && (viewport.canScrollVertically(-1) || (hasVisible && visibleTop > top + 1f))
        val fadeBottom = bottomHeight > 0f && (viewport.canScrollVertically(1) || (hasVisible && visibleBottom < bottom - 1f))
        if (!fadeTop && !fadeBottom) {
            drawContent()
            return
        }

        val layer = canvas.saveLayer(left, visibleTop, right, visibleBottom, null)
        drawContent()
        if (fadeTop) {
            canvas.withTranslation(0f, visibleTop) {
                canvas.drawRect(left, 0f, right, topHeight, topMask)
            }
        }
        if (fadeBottom) {
            canvas.withTranslation(0f, visibleBottom) {
                canvas.drawRect(left, -bottomHeight, right, 0f, bottomMask)
            }
        }
        canvas.restoreToCount(layer)
    }
}
