package com.aiyifan.app.feature.home

object HomeBannerCarouselPolicy {

    internal const val AUTO_SCROLL_DELAY_MS = 5_000L

    internal fun cycleProgress(elapsedMs: Long): Float =
        elapsedMs.coerceIn(0L, AUTO_SCROLL_DELAY_MS).toFloat() / AUTO_SCROLL_DELAY_MS

    // 中间一组用于正常展示，两边各一组供首尾连续拖动。停稳后无动画回到中间组。
    fun pagerSize(pageCount: Int): Int = if (pageCount > 1) pageCount * 3 else pageCount

    fun videoIndex(position: Int, pageCount: Int): Int = if (pageCount > 1) position % pageCount else 0

    fun centerPosition(position: Int, pageCount: Int): Int =
        if (pageCount > 1) pageCount + videoIndex(position, pageCount) else 0

    fun nextPage(currentPage: Int, pageCount: Int): Int =
        if (pageCount > 1) centerPosition(currentPage, pageCount) + 1 else 0

    fun canAutoScroll(
        pageCount: Int,
        isVisible: Boolean,
        isTouching: Boolean,
        isIdle: Boolean,
        motionEnabled: Boolean = true,
    ): Boolean = pageCount > 1 && isVisible && !isTouching && isIdle && motionEnabled
}
