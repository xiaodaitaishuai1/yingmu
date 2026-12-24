package com.aiyifan.app.core.ui

import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aiyifan.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ResponsiveGridDeviceTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun homeFeedKeepsTwoColumnsAcrossPhoneWidths() {
        // 首页列表左右各 10dp padding，条目自身另有 6dp margin（不在 RecyclerView padding 内）
        val harness = Harness(R.dimen.home_video_card_min_width, horizontalPaddingDp = 10)
        listOf(320, 340, 360, 393, 412, 450).forEach { width ->
            harness.measure(width)
            assertEquals("${width}dp 手机应保持 2 列", 2, harness.grid.spanCount)
        }
    }

    @Test
    fun homeFeedWidensOnLargeScreens() {
        val harness = Harness(R.dimen.home_video_card_min_width, horizontalPaddingDp = 10)
        harness.measure(800)
        assertTrue("平板宽度应增加列数，实际 ${harness.grid.spanCount}", harness.grid.spanCount > 2)

        harness.measure(2400)
        assertEquals("超大宽度受 maxSpans 限制", 6, harness.grid.spanCount)
    }

    @Test
    fun navigationTagsKeepTwoColumnsOnCommonPhones() {
        // 导航列表宽度 = 屏宽 - 固定 rail 100dp，自身无 padding
        val harness = Harness(R.dimen.navigation_tag_min_width, horizontalPaddingDp = 0, railWidthDp = 100)
        listOf(360, 393, 412, 432, 450).forEach { width ->
            harness.measure(width)
            assertEquals("${width}dp 手机导航标签应保持 2 列", 2, harness.grid.spanCount)
        }
    }

    @Test
    fun navigationTagsWidenOnTablets() {
        val harness = Harness(R.dimen.navigation_tag_min_width, horizontalPaddingDp = 0, railWidthDp = 100)
        harness.measure(800)
        assertTrue("平板导航标签应多于 2 列，实际 ${harness.grid.spanCount}", harness.grid.spanCount > 2)
    }

    /**
     * 复刻各处生产调用：最小宽度取真实资源值，minSpans/maxSpans 与源码一致。
     * 断言失败即说明调用点参数或尺寸资源被改动且破坏了手机端排版。
     */
    private inner class Harness(
        minWidthRes: Int,
        horizontalPaddingDp: Int,
        railWidthDp: Int = 0,
    ) {
        val grid = GridLayoutManager(context, 2)
        private val container = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }

        init {
            if (railWidthDp > 0) {
                container.addView(View(context), LinearLayout.LayoutParams(dp(railWidthDp), dp(800)))
            }
            val recycler = RecyclerView(context).apply {
                layoutManager = grid
                adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
                        object : RecyclerView.ViewHolder(View(parent.context)) {}

                    override fun getItemCount(): Int = 20
                    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = Unit
                }
                val padding = dp(horizontalPaddingDp)
                setPadding(padding, 0, padding, 0)
                fitGridSpansToWidth(grid, minWidthRes, minSpans = 2, maxSpans = 6)
            }
            container.addView(recycler, LinearLayout.LayoutParams(0, dp(800), 1f))
        }

        /** [screenWidthDp] 为整屏宽度（dp 值，由 [measure] 内部换算为像素）。 */
        fun measure(screenWidthDp: Int) {
            val px = dp(screenWidthDp)
            container.measure(
                View.MeasureSpec.makeMeasureSpec(px, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(dp(800), View.MeasureSpec.AT_MOST),
            )
            container.layout(0, 0, px, container.measuredHeight)
        }

        private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()
    }
}
