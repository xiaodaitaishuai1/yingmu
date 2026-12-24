package com.aiyifan.app.core.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchHighlightTest {
    @Test
    fun `unicode characters that expand on lowercase do not shift or overflow highlight ranges`() {
        val title = "İstanbul 恋歌"
        val ranges = highlightMatchRanges(title, "恋")

        assertEquals(listOf(9..9), ranges)
        for (range in ranges) {
            assertTrue(range.first >= 0 && range.last < title.length)
            assertEquals("恋", title.substring(range.first, range.last + 1))
        }
    }

    @Test
    fun `ascii case insensitive matches highlight all occurrences`() {
        val title = "Eva Re:EVA"
        val ranges = highlightMatchRanges(title, "eva")

        assertEquals(listOf(0..2, 7..9), ranges)
    }
}
