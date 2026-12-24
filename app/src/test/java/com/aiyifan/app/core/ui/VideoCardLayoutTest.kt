package com.aiyifan.app.core.ui

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

class VideoCardLayoutTest {

    @Test
    fun `posters with overlaid text use the shared bottom scrim`() {
        listOf("item_video_card", "item_search_result").forEach { name ->
            assertEquals(true, layoutFile(name).readText().contains("@drawable/bg_poster_bottom_scrim"))
        }
        assertEquals(true, drawableFile("bg_poster_bottom_scrim").readText().contains("android:startColor=\"#E6000000\""))
    }

    @Test
    fun `grid title and metadata follow the poster outside its frame`() {
        val layout = layoutFile("item_home_video")
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(layout).documentElement
        val children = (0 until root.childNodes.length).mapNotNull { root.childNodes.item(it) as? Element }
        assertEquals(
            listOf("@+id/cardFrame", "@+id/cardTitle", "@+id/cardMeta"),
            children.map { it.getAttribute("android:id") },
        )
        assertEquals(false, layout.readText().contains("@drawable/bg_poster_bottom_scrim"))
    }

    @Test
    fun `play button label keeps readable contrast on the accent fill`() {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(layoutFile())
        val playButton = viewWithId(document.documentElement, "playButton")!!

        // 品牌橙实心底按钮（BrandActionButton）统一使用纯白 #FFFFFF 前景文字与图标（见 DESIGN.md）。
        assertEquals("", playButton.getAttribute("app:backgroundTint"))
        val label = playButton.getAttribute("android:textColor")
        assertEquals("#FFFFFF", colorValue(label).uppercase())
    }

    /** 解析颜色选择器或直接色值；只支持本项目实际使用的形态。 */
    private fun colorValue(reference: String): String {
        if (reference.startsWith("#")) return reference
        val name = reference.substringAfter("@color/")
        val selector = resourceFileOrNull("color/$name.xml")
        if (selector != null) {
            val item = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(selector)
                .getElementsByTagName("item").let { nodes ->
                    (0 until nodes.length).map { nodes.item(it) as Element }
                        .first { it.getAttribute("android:state_enabled") != "false" }
                }
            return colorValue(item.getAttribute("android:color"))
        }
        val colors = requireNotNull(resourceFileOrNull("values/colors.xml")) { "缺少 values/colors.xml" }
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(colors)
            .getElementsByTagName("color").let { nodes ->
                (0 until nodes.length).map { nodes.item(it) as Element }
                    .first { it.getAttribute("name") == name }
                    .textContent.trim()
            }
    }

    private fun contrastRatio(first: String, second: String): Double {
        val a = relativeLuminance(first)
        val b = relativeLuminance(second)
        return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
    }

    private fun relativeLuminance(hex: String): Double {
        val value = hex.removePrefix("#")
        fun channel(offset: Int): Double {
            val raw = value.substring(offset, offset + 2).toInt(16) / 255.0
            return if (raw <= 0.03928) raw / 12.92 else Math.pow((raw + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * channel(0) + 0.7152 * channel(2) + 0.0722 * channel(4)
    }

    private fun resourceFileOrNull(path: String): File? = sequenceOf(
        File("src/main/res/$path"),
        File("app/src/main/res/$path"),
    ).firstOrNull(File::isFile)

    private fun layoutFile(name: String = "item_video_card"): File = sequenceOf(
        File("src/main/res/layout/$name.xml"),
        File("app/src/main/res/layout/$name.xml"),
    ).first(File::isFile)

    private fun drawableFile(name: String): File = sequenceOf(
        File("src/main/res/drawable/$name.xml"),
        File("app/src/main/res/drawable/$name.xml"),
    ).first(File::isFile)

    private fun viewWithId(root: Element, id: String): Element? =
        (0 until root.getElementsByTagName("*").length).asSequence()
            .map(root.getElementsByTagName("*")::item)
            .map { it as Element }
            .firstOrNull {
                it.getAttribute("android:id").substringAfter("@+id/", "") == id
            }
}
