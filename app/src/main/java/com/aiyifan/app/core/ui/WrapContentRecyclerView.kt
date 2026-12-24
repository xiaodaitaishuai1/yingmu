package com.aiyifan.app.core.ui

import android.content.Context
import android.util.AttributeSet
import androidx.recyclerview.widget.RecyclerView

/**
 * 放在 ScrollView 里的 RecyclerView：高度取全部条目实测之和。
 *
 * `wrap_content` 不足以表达「完整高度」——ScrollView 在测量时给子视图的是
 * 未指定（UNSPECIFIED）高度，RecyclerView 会退化成只测量一个视口，父级于是
 * 只能滚到视口高度，后面的条目被裁掉。把高度先按未指定规格测一遍拿到真实
 * 内容高度，再按精确规格重新测量并设置，滚动范围才和内容一致。
 *
 * 高度由测量结果决定，因此不再需要调用方按条目数 × 行高硬编码；
 * 剧集标题换行、字体放大、列数变化都会自动反映到滚动范围里。
 */
class WrapContentRecyclerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : RecyclerView(context, attrs, defStyleAttr) {

    init {
        // 高度随内容变化，回收与动画都会导致布局反复失效，这里禁用即可。
        setHasFixedSize(false)
        isNestedScrollingEnabled = false
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val unspecified = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        super.onMeasure(widthSpec, unspecified)
        val contentHeight = measuredHeight
        super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(contentHeight, MeasureSpec.EXACTLY))
    }
}
