package com.aiyifan.app.core.ui

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout
import androidx.core.content.res.use
import com.aiyifan.app.R
import kotlin.math.roundToInt

class AspectRatioFrameLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {
    private val aspectRatio = context.obtainStyledAttributes(attrs, R.styleable.AspectRatioFrameLayout).use {
        val width = it.getInt(R.styleable.AspectRatioFrameLayout_ratioWidth, 16).coerceAtLeast(1)
        val height = it.getInt(R.styleable.AspectRatioFrameLayout_ratioHeight, 9).coerceAtLeast(1)
        width to height
    }

    init {
        // 布局里写的 android:clipToOutline 是 API 31 才加入的 XML 属性，minSdk 24 上会被忽略。
        // 编程方式的 setClipToOutline() 从 API 21 就有，圆角海报才不会露出直角的子 View。
        clipToOutline = true
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val (ratioWidth, ratioHeight) = aspectRatio
        val height = (width.toFloat() * ratioHeight / ratioWidth).roundToInt()
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
        )
        setMeasuredDimension(width, height)
    }
}
