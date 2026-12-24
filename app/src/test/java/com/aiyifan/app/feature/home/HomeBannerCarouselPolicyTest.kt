package com.aiyifan.app.feature.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeBannerCarouselPolicyTest {

    @Test
    fun `progress follows elapsed time through the first frame at or after five seconds`() {
        with(HomeBannerCarouselPolicy) {
            assertEquals(0f, cycleProgress(0))
            assertEquals(0.5f, cycleProgress(2500))
            assertTrue(cycleProgress(4999) < 1f)
            assertEquals(1f, cycleProgress(5000))
            assertEquals(1f, cycleProgress(5016))
        }
    }

    @Test
    fun `next page wraps to first page after the final page`() {
        with(HomeBannerCarouselPolicy) {
            val last = centerPosition(4, 5)
            val next = nextPage(last, 5)
            assertEquals(last + 1, next)
            assertEquals(0, videoIndex(next, 5))
            assertEquals(5, centerPosition(next, 5))
        }
    }

    @Test
    fun `next page advances while another page exists`() {
        assertEquals(8, HomeBannerCarouselPolicy.nextPage(currentPage = 7, pageCount = 5))
    }

    @Test
    fun `manual swipes can cross both ends repeatedly with one dot per video`() {
        with(HomeBannerCarouselPolicy) {
            for (count in 2..5) {
                val first = centerPosition(0, count)
                val last = centerPosition(count - 1, count)
                assertTrue(first > 0 && last + 1 < pagerSize(count))
                assertEquals(last, centerPosition(first - 1, count))
                assertEquals(first, centerPosition(last + 1, count))
                assertEquals(count - 1, videoIndex(first - 1, count))
            }
            assertEquals(0, pagerSize(0))
            assertEquals(1, pagerSize(1))
        }
    }

    @Test
    fun `automatic scrolling only runs for multiple visible pages`() {
        with(HomeBannerCarouselPolicy) {
            assertFalse(canAutoScroll(0, isVisible = true, isTouching = false, isIdle = true))
            assertFalse(canAutoScroll(1, isVisible = true, isTouching = false, isIdle = true))
            assertFalse(canAutoScroll(2, isVisible = false, isTouching = false, isIdle = true))
            assertTrue(canAutoScroll(2, isVisible = true, isTouching = false, isIdle = true))
        }
    }

    @Test
    fun `a stationary finger or a settling pager blocks automatic scrolling`() {
        assertFalse(HomeBannerCarouselPolicy.canAutoScroll(5, isVisible = true, isTouching = true, isIdle = true))
        assertFalse(HomeBannerCarouselPolicy.canAutoScroll(5, isVisible = true, isTouching = false, isIdle = false))
        assertFalse(
            HomeBannerCarouselPolicy.canAutoScroll(
                5,
                isVisible = true,
                isTouching = false,
                isIdle = true,
                motionEnabled = false,
            ),
        )
    }
}
