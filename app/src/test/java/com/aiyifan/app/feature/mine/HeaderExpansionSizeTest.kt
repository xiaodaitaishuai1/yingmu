package com.aiyifan.app.feature.mine

import org.junit.Assert.assertEquals
import org.junit.Test

class HeaderExpansionSizeTest {
    @Test fun `expanded height is four fifths including inset`() {
        assertEquals(1920, HeaderExpansionSize.heightPx(2400, 863))
    }
    @Test fun `short window never shrinks below collapsed height`() {
        assertEquals(840, HeaderExpansionSize.heightPx(1000, 840))
    }
    @Test fun `window changes recalculate fixed fraction`() {
        assertEquals(1600, HeaderExpansionSize.heightPx(2000, 700))
        assertEquals(2400, HeaderExpansionSize.heightPx(3000, 700))
    }

    @Test fun `phone portrait keeps the design header height`() {
        // 竖屏手机窗口高 800dp，40% 上限为 320dp，设计值 280dp 生效
        assertEquals(280, HeaderExpansionSize.collapsedHeightPx(280, 800))
    }

    @Test fun `landscape tablet shrinks the header to a fraction of the window`() {
        // 横屏平板窗口高 800dp，40% 上限为 320dp，但设计值 280dp 已低于上限
        assertEquals(280, HeaderExpansionSize.collapsedHeightPx(280, 800))
        // 矮窗口下上限才会真正生效
        assertEquals(160, HeaderExpansionSize.collapsedHeightPx(280, 400))
    }

    @Test fun `collapsed height never drops below half the design value`() {
        assertEquals(140, HeaderExpansionSize.collapsedHeightPx(280, 100))
    }

    @Test fun `invalid window height falls back to the design value`() {
        assertEquals(280, HeaderExpansionSize.collapsedHeightPx(280, 0))
        assertEquals(280, HeaderExpansionSize.collapsedHeightPx(280, -1))
    }
}
