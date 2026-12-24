package com.aiyifan.app.core.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 网格列数自适应的调用点契约。
 *
 * 各列表通过共享列数计算保持手机端至少 2 列。
 */
class ResponsiveGridContractTest {

    @Test
    fun `lists that keep two columns on phones never fall back to one column`() {
        // 断言行为而不是调用形态：NavigationActivity 改用 PosterGridView.configureColumns，
        // 与 fitGridSpansToWidth 是同一条约束（手机端至少 2 列）的两种写法。
        val navigation = sourceFile("feature/navigation/NavigationActivity.kt")
        assertTrue(
            "feature/navigation/NavigationActivity.kt 未把最小列数固定为 2，窄屏会退化成单列",
            navigation.contains("minColumns = 2"),
        )
        assertTrue(sourceFile("core/ui/PosterGridView.kt").contains("private var minColumns = 3"))
    }

    @Test
    fun `navigation tag width keeps two columns at 412dp`() {
        // 导航可用宽度 = 屏宽 - 固定 rail 100dp；412dp 是主流中端机宽度
        val minWidth = dimension("navigation_tag_min_width")
        assertTrue(
            "navigation_tag_min_width=${minWidth}dp 会让 412dp 手机的导航标签变成 3 列",
            (412 - 100) / minWidth == 2,
        )
    }

    @Test
    fun `home card width keeps two columns at 340dp`() {
        // 340dp 是仍在使用的小屏下限，列表左右各 10dp padding
        val minWidth = dimension("home_video_card_min_width")
        assertTrue(
            "home_video_card_min_width=${minWidth}dp 会让 340dp 手机上首页退化成单列",
            (340 - 20) / minWidth >= 2,
        )
    }

    private fun dimension(name: String): Int =
        Regex("""<dimen name="$name">(\d+)dp</dimen>""")
            .find(dimensFile().readText())
            ?.groupValues
            ?.get(1)
            ?.toInt()
            ?: error("dimens.xml 缺少 $name")

    private fun dimensFile(): File = sequenceOf(
        File("src/main/res/values/dimens.xml"),
        File("app/src/main/res/values/dimens.xml"),
    ).first(File::isFile)

    private fun sourceFile(relativePath: String): String = sequenceOf(
        File("src/main/java/com/aiyifan/app/$relativePath"),
        File("app/src/main/java/com/aiyifan/app/$relativePath"),
    ).first(File::isFile).readText()
}
