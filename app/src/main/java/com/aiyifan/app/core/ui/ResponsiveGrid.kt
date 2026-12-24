package com.aiyifan.app.core.ui

import androidx.annotation.DimenRes
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * 按可用宽度换算网格列数，保证条目宽度不低于 [minItemWidthPx]。
 *
 * 结果被限制在 [minSpans]、[maxSpans] 之间：下限用于锁住手机端既有排版，
 * 上限避免平板上出现过度细碎的列。
 */
internal fun gridSpansFor(
    availableWidthPx: Int,
    minItemWidthPx: Int,
    minSpans: Int = 1,
    maxSpans: Int = Int.MAX_VALUE,
): Int {
    val lowerBound = minSpans.coerceAtLeast(1)
    val upperBound = maxSpans.coerceAtLeast(lowerBound)
    if (availableWidthPx <= 0 || minItemWidthPx <= 0) return lowerBound
    return (availableWidthPx / minItemWidthPx).coerceIn(lowerBound, upperBound)
}

/**
 * 让 [grid] 的列数随 RecyclerView 宽度变化，使同一套布局在手机与平板上都能铺满。
 *
 * 宽度只扣除 RecyclerView 自身的 padding，不含条目自身的 layout_margin 与分隔线；
 * 需要在这部分空间上守恒时，由调用方通过 [minSpans] 兜底。
 */
internal fun RecyclerView.fitGridSpansToWidth(
    grid: GridLayoutManager,
    @DimenRes minItemWidthRes: Int,
    minSpans: Int = 1,
    maxSpans: Int = Int.MAX_VALUE,
) {
    val minItemWidthPx = resources.getDimensionPixelSize(minItemWidthRes)
    addOnLayoutChangeListener { view, left, _, right, _, _, _, _, _ ->
        val contentWidth = right - left - view.paddingLeft - view.paddingRight
        val spans = gridSpansFor(contentWidth, minItemWidthPx, minSpans, maxSpans)
        if (grid.spanCount != spans) grid.spanCount = spans
    }
}
