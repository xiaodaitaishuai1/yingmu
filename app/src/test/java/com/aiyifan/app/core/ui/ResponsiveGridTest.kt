package com.aiyifan.app.core.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ResponsiveGridTest {

    @Test
    fun `phone width keeps the two column layout`() {
        assertEquals(2, gridSpansFor(availableWidthPx = 360, minItemWidthPx = 160))
    }

    @Test
    fun `tablet width increases column count`() {
        assertEquals(4, gridSpansFor(availableWidthPx = 720, minItemWidthPx = 160))
    }

    @Test
    fun `min spans hold the layout together on a very narrow width`() {
        assertEquals(2, gridSpansFor(availableWidthPx = 100, minItemWidthPx = 160, minSpans = 2))
    }

    @Test
    fun `max spans stops columns from becoming too fine on a wide screen`() {
        assertEquals(6, gridSpansFor(availableWidthPx = 2400, minItemWidthPx = 160, maxSpans = 6))
    }

    @Test
    fun `non positive width falls back to the lower bound instead of dividing by zero`() {
        assertEquals(1, gridSpansFor(availableWidthPx = 0, minItemWidthPx = 160))
        assertEquals(2, gridSpansFor(availableWidthPx = 600, minItemWidthPx = 0, minSpans = 2))
    }

    @Test
    fun `upper bound never drops below the lower bound`() {
        assertEquals(3, gridSpansFor(availableWidthPx = 900, minItemWidthPx = 10, minSpans = 3, maxSpans = 1))
    }
}
