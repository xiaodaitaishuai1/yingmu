package com.aiyifan.app.feature.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 选集弹窗的列数规则。
 *
 * 列数算多一格，每列就被压窄，序号会顶到格子边框——这正是改造前手机上
 * 「第 72 集」贴边的原因，所以这条规则值得单独锁住。
 */
class EpisodePickerLayoutTest {

    private val density = 2f  // 320dpi 的平板 / 640dpi 手机按 dp 换算都是一样的比例

    private fun columns(widthPx: Int, titled: Boolean, maxColumns: Int = if (titled) 4 else 5) =
        EpisodePickerLayout.columnsFor(widthPx, titled, density, maxColumns)

    @Test
    fun `fullscreen uses one titled column and sizes numbered columns by the drawer`() {
        assertEquals(1, EpisodePickerLayout.sideColumns(560, 150, titled = true))
        assertEquals(2, EpisodePickerLayout.sideColumns(300, 150, titled = false))
        assertEquals(3, EpisodePickerLayout.sideColumns(550, 150, titled = false))
        assertEquals(2, EpisodePickerLayout.sideColumns(449, 150, titled = false))
        assertEquals(1, EpisodePickerLayout.sideColumns(299, 150, titled = false))
    }

    @Test
    fun `phone width never squeezes the widest ordinal`() {
        // 手机弹窗内容宽约 350dp = 700px。短剧一格至少要 84dp = 168px。
        val columns = columns(widthPx = 700, titled = false)
        val cell = (700 - 8 * density * (columns - 1)) / columns
        assertTrue("每格 ${cell / density}dp 放不下「第 72 集」", cell >= 84 * density)
    }

    @Test
    fun `tablet width uses more columns but still respects the cell cap`() {
        // 平板弹窗 640dp 限宽，内容宽约 600dp = 1200px，上限 5 列。
        val columns = columns(widthPx = 1200, titled = false, maxColumns = 5)
        assertTrue("平板应当比手机放更多列", columns > 3)
        assertTrue("平板不该超过 5 列", columns <= 5)
        val cell = (1200 - 8 * density * (columns - 1)) / columns
        assertTrue("格子超过上限会显得稀薄", cell <= 148 * density)
    }

    @Test
    fun `titled content never exceeds four columns`() {
        // 极宽的可用宽度也不该把有标题的格子铺成一行十几个
        assertEquals(4, columns(widthPx = 4000, titled = true))
    }

    @Test
    fun `wide phones keep two columns for anime and other titled episodes`() {
        for ((titled, anime) in listOf(true to true, false to true, true to false)) {
            val max = EpisodePickerLayout.maxColumns(smallestWidthDp = 430, titled = titled, anime = anime)
            assertEquals(2, columns(widthPx = 800, titled = titled, maxColumns = max))
        }
        assertEquals(3, EpisodePickerLayout.maxColumns(smallestWidthDp = 430, titled = false, anime = false))
        assertEquals(4, EpisodePickerLayout.maxColumns(smallestWidthDp = 600, titled = true, anime = true))
        assertEquals(5, EpisodePickerLayout.maxColumns(smallestWidthDp = 600, titled = false, anime = false))
    }

    @Test
    fun `untitled content never exceeds eight columns`() {
        // 平板宽轨道：上限 5 列（用户确认），不再共用 8。
        assertEquals(5, columns(widthPx = 8000, titled = false, maxColumns = 5))
    }

    @Test
    fun `phone untitled content never exceeds three columns`() {
        // 手机：最多 3 列。之前无标题共用 8 列，短剧会排成一屏 8 格、序号贴边。
        assertEquals(3, columns(widthPx = 8000, titled = false, maxColumns = 3))
    }

    @Test
    fun `phone untitled content keeps the minimum cell width at three columns`() {
        // 360dp 屏轨道视口约 296dp = 592px：3 列时每格约 192px(96dp)，不低于 84dp 下限。
        val columns = columns(widthPx = 592, titled = false, maxColumns = 3)
        assertEquals(3, columns)
        val cell = (592 - 8 * density * (columns - 1)) / columns
        assertTrue("每格 ${cell / density}dp 放不下「第 72 集」", cell >= 84 * density)
    }

    @Test
    fun `narrow content falls back to the minimum column count`() {
        assertEquals(2, columns(widthPx = 120, titled = true))
        assertEquals(2, columns(widthPx = 120, titled = false))
    }

    @Test
    fun `zero width does not divide by zero`() {
        assertEquals(2, columns(widthPx = 0, titled = false))
    }

    @Test
    fun `grid height shrinks to content when there are few episodes`() {
        // 电影 1 集、短剧 12 集不该按固定半屏预留：之前写死 50% 会留一大片死白。
        val oneRow = EpisodePickerLayout.gridHeight(
            density = 1f, spots = 1, columns = 6, titled = false, availableHeight = 2560,
        )
        val twelve = EpisodePickerLayout.gridHeight(
            density = 1f, spots = 12, columns = 6, titled = false, availableHeight = 2560,
        )
        assertTrue("12 集两行应比 1 集一行高", twelve > oneRow)
        assertTrue("12 集只占两行，不该接近半屏", twelve < 2560 * 0.5f)
    }

    @Test
    fun `grid height caps at half the window for long series`() {
        // 72 集按 6 列是 12 行（12 × 86 + 20 = 1052dp）。窗口只有 800dp 高时，
        // 半屏上限是 400dp，必须封顶，多出来的在网格内部滚动。
        val capped = EpisodePickerLayout.gridHeight(
            density = 1f, spots = 72, columns = 6, titled = false, availableHeight = 800,
        )
        assertEquals(400, capped)
    }

    @Test
    fun `grid height never exceeds half the available height`() {
        // 无论集数多少，都不该把弹窗顶到超过可用高度的一半。
        val capped = EpisodePickerLayout.gridHeight(
            density = 1f, spots = 72, columns = 6, titled = false, availableHeight = 1600,
        )
        assertTrue("超过半屏会挤掉标题与底部按钮", capped <= 800)
    }

    @Test
    fun `grid height for a titled series allocates room for the second line`() {
        val titled = EpisodePickerLayout.gridHeight(
            density = 1f, spots = 12, columns = 4, titled = true, availableHeight = 4000,
        )
        val untitled = EpisodePickerLayout.gridHeight(
            density = 1f, spots = 12, columns = 4, titled = false, availableHeight = 4000,
        )
        assertTrue("有标题的行更高", titled > untitled)
    }

}
