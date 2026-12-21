package com.aiyifan.app.feature.video

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element

class ListenVideoLayoutTest {

    @Test
    fun `listening page exposes title current episode and playback controls`() {
        val document = parseLayout("activity_listen_video.xml")
        val topBar = viewWithId(document, "topBar")!!
        assertNotNull(viewWithId(topBar, "backButton"))
        assertNotNull(viewWithId(topBar, "pageTitle"))

        val content = viewWithId(document, "contentScroll")!!
        assertEquals("androidx.core.widget.NestedScrollView", content.tagName)
        assertNotNull(viewWithId(content, "cover"))
        assertNotNull(viewWithId(content, "mediaTitle"))

        val episodeSelector = viewWithId(content, "episodeSelector")!!
        assertEquals("@dimen/dp_48", episodeSelector.getAttribute("android:layout_height"))
        assertEquals("@drawable/bg_listen_video_episode", episodeSelector.getAttribute("android:background"))
        assertNotNull(viewWithId(episodeSelector, "episodeNumberText"))
        assertNotNull(viewWithId(episodeSelector, "episodeSelectorIcon"))

        val controls = viewWithId(document, "controls")!!
        assertNotNull(viewWithId(controls, "previousEpisode"))
        assertNotNull(viewWithId(controls, "playPause"))
        assertNotNull(viewWithId(controls, "nextEpisode"))
        assertEquals("@dimen/dp_64", viewWithId(controls, "playPause")!!.getAttribute("android:layout_width"))
    }

    @Test
    fun `listening cover keeps a bounded portrait size`() {
        val dimens = parseLayout("../values/listen_video.xml")
        val nodes = dimens.getElementsByTagName("dimen")
        val maxWidth = (0 until nodes.length)
            .map(nodes::item)
            .filterIsInstance<Element>()
            .first { it.getAttribute("name") == "listen_video_cover_max_width" }
            .textContent
        assertEquals("280dp", maxWidth)
    }

    private fun parseLayout(name: String): Document = DocumentBuilderFactory.newInstance()
        .newDocumentBuilder()
        .parse(resolveLayoutFile(name))

    private fun resolveLayoutFile(name: String): File = sequenceOf(
        File("src/main/res/layout/$name"),
        File("app/src/main/res/layout/$name"),
    ).first(File::isFile)

    private fun viewWithId(root: Element, id: String): Element? =
        (0 until root.getElementsByTagName("*").length).asSequence()
            .map(root.getElementsByTagName("*")::item)
            .map { it as Element }
            .firstOrNull { it.idName() == id }

    private fun viewWithId(document: Document, id: String): Element? =
        viewWithId(document.documentElement, id)

    private fun Element.idName(): String? =
        getAttribute("android:id").substringAfter("/", missingDelimiterValue = "")
            .ifBlank { null }
}
