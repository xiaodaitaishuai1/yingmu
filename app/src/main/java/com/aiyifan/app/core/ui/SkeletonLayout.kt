package com.aiyifan.app.core.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.util.AttributeSet
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import com.aiyifan.app.R

/**
 * 1:1 网络加载骨架容器：斜向柔和流光（1.4s ease-in-out infinite），
 * 浅色 #E6E4E0 -> #F5F4F2，深色 #1D2028 -> #292E3A；
 * 系统开启减弱动画时自动降级为静态占位。
 */
class SkeletonLayout(context: Context, attrs: AttributeSet) : LinearLayout(context, attrs) {
    private val shimmerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
    }
    private val shaderMatrix = Matrix()
    private var shimmerProgress = 0f
    private var shimmerShader: LinearGradient? = null
    private var shaderWidth = 0

    private val shimmerAnimator = ValueAnimator.ofFloat(-1f, 2f).apply {
        duration = 1400L
        repeatCount = ValueAnimator.INFINITE
        interpolator = AccelerateDecelerateInterpolator()
        addUpdateListener {
            shimmerProgress = it.animatedValue as Float
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && w != shaderWidth) {
            shaderWidth = w
            val base = ContextCompat.getColor(context, R.color.skeleton_base)
            val highlight = ContextCompat.getColor(context, R.color.skeleton_highlight)
            shimmerShader = LinearGradient(
                0f, 0f, w * 0.65f, h * 0.25f,
                intArrayOf(base, highlight, base),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP,
            )
            shimmerPaint.shader = shimmerShader
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (!shimmerAnimator.isRunning || shimmerShader == null || width <= 0 || height <= 0) {
            super.dispatchDraw(canvas)
            return
        }
        val layer = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        super.dispatchDraw(canvas)
        shaderMatrix.setTranslate(width * shimmerProgress, 0f)
        shimmerShader?.setLocalMatrix(shaderMatrix)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), shimmerPaint)
        canvas.restoreToCount(layer)
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible && isMotionEnabled(context)) {
            if (!shimmerAnimator.isStarted) shimmerAnimator.start()
        } else {
            stopShimmer()
        }
    }

    override fun onDetachedFromWindow() {
        stopShimmer()
        super.onDetachedFromWindow()
    }

    private fun stopShimmer() {
        shimmerAnimator.cancel()
    }
}
