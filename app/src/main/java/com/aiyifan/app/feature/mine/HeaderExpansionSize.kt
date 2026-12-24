package com.aiyifan.app.feature.mine

internal object HeaderExpansionSize {

    /**
     * 收起态头部高度。
     *
     * 固定 280dp 在横屏平板上会占掉大半屏高。这里按窗口高度上限收敛：
     * 竖屏手机（高 800dp）仍取设计值 280dp，横屏手机与矮窗口会自动收窄。
     */
    fun collapsedHeightPx(designHeightPx: Int, windowHeightPx: Int): Int {
        if (windowHeightPx <= 0) return designHeightPx
        val capped = (windowHeightPx.toLong() * COLLAPSED_WINDOW_NUMERATOR / COLLAPSED_WINDOW_DENOMINATOR).toInt()
        return minOf(designHeightPx, capped).coerceAtLeast(designHeightPx / 2)
    }

    /** Total header height includes the status bar exactly once. */
    fun heightPx(windowHeight: Int, collapsedHeight: Int): Int =
        maxOf(collapsedHeight, (windowHeight.toLong() * 4 / 5).toInt())

    // 分子分母分开定义：`2L / 5` 会被当作整数除法直接得 0
    // 取 2/5 是因为横屏时头部一旦超过窗口高度的四成，下方内容区就不够一屏可见
    private const val COLLAPSED_WINDOW_NUMERATOR = 2L
    private const val COLLAPSED_WINDOW_DENOMINATOR = 5L
}
