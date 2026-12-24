package com.aiyifan.app.feature.home

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.LinearLayout
import androidx.viewpager2.widget.ViewPager2
import com.aiyifan.app.R
import kotlin.math.abs

class HomeBannerFrame(context: Context, attrs: AttributeSet) : LinearLayout(context, attrs) {
    private val pager by lazy { findViewById<ViewPager2>(R.id.bannerPager) }
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var decidingDirection = false
    private var outsidePager = false
    var isTouching = false
        private set
    var onTouchChanged: () -> Unit = {}

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                lastX = downX
                outsidePager = downY < paddingTop || downY >= paddingTop + pager.height
                decidingDirection = (pager.adapter?.itemCount ?: 0) > 1
                if (decidingDirection) parent.requestDisallowInterceptTouchEvent(true)
                isTouching = true
                onTouchChanged()
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = abs(event.x - downX)
                val dy = abs(event.y - downY)
                if (decidingDirection && maxOf(dx, dy) > touchSlop) {
                    decidingDirection = false
                    if (dy >= dx) {
                        parent.requestDisallowInterceptTouchEvent(false)
                    } else if (outsidePager && pager.beginFakeDrag()) {
                        // 指示点可能已收到按下事件，横滑时取消其点击。
                        val cancel = MotionEvent.obtain(event)
                        cancel.action = MotionEvent.ACTION_CANCEL
                        super.dispatchTouchEvent(cancel)
                        cancel.recycle()
                    }
                }
                if (pager.isFakeDragging) {
                    pager.fakeDragBy(event.x - lastX)
                    lastX = event.x
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (pager.isFakeDragging) pager.endFakeDrag()
                isTouching = false
                onTouchChanged()
            }
        }
        // 标题和留白没有点击监听，也需要接收完整的手势序列。
        return super.dispatchTouchEvent(event) || isTouching
    }
}
