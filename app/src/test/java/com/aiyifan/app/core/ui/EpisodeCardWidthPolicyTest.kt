package com.aiyifan.app.core.ui

import android.view.View.MeasureSpec
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 选集轨卡片宽度的夹取规则。
 *
 * 回归点：上限改成「按一屏约 2.5 个卡片」之后，窄窗（分屏 / 小窗）
 * 算出来的值可能比下限还小。若直接交给 coerceIn(min, max)，区间为空会抛
 * IllegalArgumentException，整条轨道直接崩，所以两个边界都要钉住。
 */
class EpisodeCardWidthPolicyTest {

    private companion object {
        const val MIN = 78 * 2   // 78dp @ 2x
        const val PHONE_MAX = 148 * 2
        const val DENSITY = 2f
    }

    private fun softMax(railWidthPx: Int) =
        EpisodeCardWidthPolicy.softMax(railWidthPx, DENSITY, MIN, PHONE_MAX)

    private fun bounded(
        natural: Int,
        max: Int = softMax(1080),
        available: Int = 1080,
        mode: Int = MeasureSpec.AT_MOST,
    ) = EpisodeCardWidthPolicy.boundedWidth(natural, MIN, max, available, mode)

    @Test
    fun `soft max follows the 2_5 cards rule on a phone rail`() {
        // 360dp 屏、详情列内容宽 328dp、轨道视口再减左右 16dp：592px ÷ 2.5 = 236px ≈ 118dp
        assertEquals(236, softMax(592))
        // 412dp 屏：视口 696px ÷ 2.5 = 278px ≈ 139dp
        assertEquals(278, softMax(696))
    }

    @Test
    fun `soft max never falls below the minimum width`() {
        // 分屏后轨道只剩约 180dp：180dp ÷ 2.5 = 72dp，低于 78dp 下限。
        // 旧实现会把 144px 当上限传给 coerceIn(min=156, max=144) 并抛异常。
        assertEquals(MIN, softMax(360))
    }

    @Test
    fun `soft max is defined by phone width, so wide rails keep phone-sized cards`() {
        // 平板 / 桌面：轨道再宽，卡片也只按手机上限算，一屏自然摆更多张。
        assertEquals(PHONE_MAX, softMax(1600))
        assertEquals(PHONE_MAX, softMax(3200))
    }

    @Test
    fun `soft max falls back to the minimum when the rail is not laid out yet`() {
        assertEquals(MIN, softMax(0))
    }

    @Test
    fun `bounded width stays within min and max for a short ordinal`() {
        assertEquals(MIN, bounded(natural = 40))
    }

    @Test
    fun `bounded width keeps the natural width between the bounds`() {
        assertEquals(240, bounded(natural = 240, max = 296))
    }

    @Test
    fun `bounded width never exceeds the parent constraint in AT_MOST`() {
        // 分屏可用宽只有 60dp（120px），连下限都放不下：不能崩，也不能撑出父级。
        assertEquals(120, bounded(natural = 500, available = 120, mode = MeasureSpec.AT_MOST))
    }

    @Test
    fun `bounded width obeys an EXACTLY parent spec`() {
        assertEquals(900, bounded(natural = 40, available = 900, mode = MeasureSpec.EXACTLY))
    }

    @Test
    fun `bounded width ignores parent size when spec is UNSPECIFIED`() {
        // 横向轨就是按 UNSPECIFIED 量出来的：此时不能拿 size=0 去截断。
        assertEquals(MIN, bounded(natural = 40, available = 0, mode = MeasureSpec.UNSPECIFIED))
        assertEquals(296, bounded(natural = 400, max = 296, available = 0, mode = MeasureSpec.UNSPECIFIED))
    }
}
