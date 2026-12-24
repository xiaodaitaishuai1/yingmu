package com.aiyifan.app.core.ui

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class ThemePolishContractTest {

    @Test
    fun `day and night palettes define semantic foreground colors`() {
        listOf("values", "values-night").forEach { directory ->
            assertTrue(colorNames(directory).containsAll(setOf("text_primary", "text_secondary", "text_on_accent")))
        }
    }

    @Test
    fun `primary and outline buttons share the twenty four dp action radius`() {
        // DESIGN.md「Shapes」：有背景的操作按钮统一 24dp 圆角，两个按钮使用同一轮廓。
        assertEquals("@dimen/action_button_radius", styleItem("ShapeAppearanceOverlay.Aiyifan.ActionButton", "cornerSize"))
        for (name in listOf("Widget.Aiyifan.ActionButton", "Widget.Aiyifan.OutlinedActionButton")) {
            assertEquals("@style/ShapeAppearanceOverlay.Aiyifan.ActionButton", styleItem(name, "shapeAppearanceOverlay"))
        }
        assertEquals("24dp", dimenValue("action_button_radius"))
    }

    @Test
    fun `mine no longer contains guest login affordances`() {
        val mine = layout("fragment_mine").readText()
        assertFalse(mine.contains("profileCard"))
        assertFalse(mine.contains("loginButton"))
    }

    @Test
    fun `simple list overlays a centered illustrated empty state`() {
        val root = root(layout("activity_simple_list"))
        val empty = view(root, "emptyView")
        assertEquals("FrameLayout", (empty.parentNode as Element).tagName)
        assertEquals("center", empty.getAttribute("android:layout_gravity"))
        assertEquals("center", empty.getAttribute("android:gravity"))
        assertEquals("TextView", view(empty, "emptyTitle").tagName)
        assertEquals("TextView", view(empty, "emptyDesc").tagName)
    }

    @Test
    fun `detail actions reserve forty eight dp touch targets`() {
        // 触控目标下限是 48dp（DESIGN.md「Shapes」），卡片播放按钮与详情页三个操作一致。
        assertEquals("@dimen/dp_48", view(root(layout("item_video_card")), "playButton").getAttribute("android:layout_height"))
        val player = root(layout("activity_video_player"))
        for (id in listOf("favoriteButton", "shareButton", "downloadButton")) {
            assertEquals("@dimen/dp_48", view(player, id).getAttribute("android:layout_height"))
        }
    }

    @Test
    fun `bottom destinations use floating capsule dock and downloads toolbar uses the page`() {
        val homeBackground = view(root(layout("activity_main")), "bottomTabs").getAttribute("android:background")
        val downloads = root(layout("activity_downloads"))
        assertEquals("@drawable/bg_floating_dock", homeBackground)
        assertEquals("@color/page_bg", view(downloads, "topBar").getAttribute("android:background"))
    }

    private fun colorNames(directory: String): Set<String> = root(resource("$directory/colors.xml"))
        .getElementsByTagName("color")
        .let { nodes -> (0 until nodes.length).map { nodes.item(it) as Element }.map { it.getAttribute("name") }.toSet() }

    private fun styleItem(style: String, name: String): String =
        elements(root(resource("values/styles.xml")), "style").first { it.getAttribute("name") == style }
            .let { elements(it, "item").first { item -> item.getAttribute("name") == name } }
            .textContent.trim()

    private fun elements(parent: Element, tag: String): Sequence<Element> =
        parent.getElementsByTagName(tag).let { nodes ->
            (0 until nodes.length).asSequence().map { nodes.item(it) as Element }
        }

    private fun dimension(name: String): Element = root(resource("values/dimens.xml"))
        .getElementsByTagName("dimen")
        .let { nodes -> (0 until nodes.length).map { nodes.item(it) as Element }.first { it.getAttribute("name") == name } }

    private fun dimenValue(name: String): String = dimension(name).textContent.trim()

    private fun layout(name: String): File = resource("layout/$name.xml")

    private fun resource(path: String): File = sequenceOf(
        File("src/main/res/$path"),
        File("app/src/main/res/$path"),
    ).first(File::isFile)

    private fun root(file: File): Element = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement

    private fun view(root: Element, id: String): Element =
        (0 until root.getElementsByTagName("*").length).asSequence()
            .map(root.getElementsByTagName("*")::item)
            .map { it as Element }
            .first { it.getAttribute("android:id").substringAfter("@+id/") == id }
}
