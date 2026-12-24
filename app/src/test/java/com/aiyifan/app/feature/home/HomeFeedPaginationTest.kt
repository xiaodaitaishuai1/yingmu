package com.aiyifan.app.feature.home

import com.aiyifan.app.core.data.HomeVideoPage
import com.aiyifan.app.core.model.VideoSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class HomeFeedPaginationTest {
    @Test
    fun `all first page slides survive paging without consuming cards and reset with the channel`() {
        val pager = HomeFeedPagination()
        val slides = (1..10).map { video("slide-$it") }
        val cards = listOf(slides.first(), video("card"))
        pager.reset(HomeVideoPage(cards, true, slides))
        val more = pager.append(pager.beginNextPage()!!, HomeVideoPage(listOf(video("more")), false, listOf(video("wrong"))))
        assertEquals(HomeFeedSections(slides, cards + video("more")), HomeFeedSections.from(more, pager.banners))

        val refreshed = pager.reset(HomeVideoPage(cards, false))
        assertEquals(HomeFeedSections(cards, emptyList()), HomeFeedSections.from(refreshed, pager.banners))
    }

    @Test
    fun `next request starts at page two and appends only unique current category videos`() {
        val pager = HomeFeedPagination()
        val initial = pager.reset(HomeVideoPage(listOf("a", "b", "c", "d", "e", "f", "g").map(::video), hasMore = true))

        assertEquals(listOf("a", "b", "c", "d", "e", "f", "g"), initial.map { it.mediaKey })
        assertEquals(2, pager.beginNextPage())
        assertNull(pager.beginNextPage())

        val merged = pager.append(
            requestedPage = 2,
            response = HomeVideoPage(listOf("g", "h", "i").map(::video), hasMore = true),
        )

        assertEquals(listOf("a", "b", "c", "d", "e", "f", "g", "h", "i"), merged.map { it.mediaKey })
        assertEquals(3, pager.beginNextPage())
    }

    @Test
    fun `empty current category response stops further paging`() {
        val pager = HomeFeedPagination()
        pager.reset(HomeVideoPage(listOf(video("movie-1")), hasMore = true))
        val requestedPage = pager.beginNextPage()!!

        pager.append(requestedPage, HomeVideoPage(emptyList(), hasMore = false))

        assertFalse(pager.hasMore)
        assertNull(pager.beginNextPage())
    }

    @Test
    fun `clearing offline feed drops pending page results and disables pagination`() {
        val pager = HomeFeedPagination()
        pager.reset(HomeVideoPage(listOf(video("online")), hasMore = true))
        val pendingPage = pager.beginNextPage()!!

        pager.clear()

        assertEquals(emptyList<VideoSummary>(), pager.append(pendingPage, HomeVideoPage(listOf(video("stale")), hasMore = true)))
        assertFalse(pager.hasMore)
        assertNull(pager.beginNextPage())
        assertEquals(listOf("reconnected"), pager.reset(HomeVideoPage(listOf(video("reconnected")), hasMore = true)).map { it.mediaKey })
        assertEquals(2, pager.beginNextPage())
    }

    private fun video(key: String) = VideoSummary(key, title = key, coverUrl = "", videoType = 0)
}
