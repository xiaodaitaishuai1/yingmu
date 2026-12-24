package com.aiyifan.app.feature.video

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoPlayerBackBehaviorTest {

    @Test
    fun `full screen back exits full screen`() {
        assertEquals(
            VideoPlayerBackAction.EXIT_FULL_SCREEN,
            VideoPlayerBackBehavior.action(isFullScreen = true, canMinimizeInApp = true, hasPreviousVideo = true),
        )
    }

    @Test
    fun `portrait back pops previous related video before minimizing or closing`() {
        assertEquals(
            VideoPlayerBackAction.POP_PREVIOUS_VIDEO,
            VideoPlayerBackBehavior.action(isFullScreen = false, canMinimizeInApp = true, hasPreviousVideo = true),
        )
        assertEquals(
            VideoPlayerBackAction.POP_PREVIOUS_VIDEO,
            VideoPlayerBackBehavior.action(isFullScreen = false, canMinimizeInApp = false, hasPreviousVideo = true),
        )
    }

    @Test
    fun `navigation history deduplicates cycles and caps depth`() {
        val history = PlayerNavigationHistory(maxDepth = 4)
        history.pushBeforeNavigating("v1", "v2")
        history.pushBeforeNavigating("v2", "v3")
        // 环路 v1 -> v2 -> v3 -> v2：等价于 animeko popBackStack(v2, inclusive=true) + navigate(v2)，栈折叠回 [v1]
        history.pushBeforeNavigating("v3", "v2")
        assertEquals(listOf("v1"), history.snapshot())

        // 继续浏览超出 maxDepth=4 时自动淘汰最早条目
        val bounded = PlayerNavigationHistory(maxDepth = 3)
        bounded.pushBeforeNavigating("a", "b")
        bounded.pushBeforeNavigating("b", "c")
        bounded.pushBeforeNavigating("c", "d")
        bounded.pushBeforeNavigating("d", "e")
        assertEquals(listOf("b", "c", "d"), bounded.snapshot())
        assertEquals("d", bounded.popPrevious())
        assertEquals("c", bounded.popPrevious())
        assertEquals("b", bounded.popPrevious())
        assertEquals(null, bounded.popPrevious())

        // current 已在栈中时的异常重入折叠保护 + 状态恢复去重截断
        val restored = PlayerNavigationHistory(maxDepth = 3)
        restored.restoreFromEntries(listOf(" v1 ", "", "v2", "v1", "v3", "v4"))
        assertEquals(listOf("v2", "v3", "v4"), restored.snapshot())
        restored.pushBeforeNavigating("v3", "v5")
        assertEquals(listOf("v2", "v3"), restored.snapshot())
    }

    @Test
    fun `playing video back minimizes to in app player when needed`() {
        assertEquals(
            VideoPlayerBackAction.MINIMIZE_TO_IN_APP_PLAYER,
            VideoPlayerBackBehavior.action(isFullScreen = false, canMinimizeInApp = true),
        )
    }

    @Test
    fun `back navigates up when player cannot minimize`() {
        assertEquals(
            VideoPlayerBackAction.NAVIGATE_UP,
            VideoPlayerBackBehavior.action(isFullScreen = false, canMinimizeInApp = false),
        )
    }
}
