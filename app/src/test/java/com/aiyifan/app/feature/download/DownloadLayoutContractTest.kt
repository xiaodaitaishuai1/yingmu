package com.aiyifan.app.feature.download

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

class DownloadLayoutContractTest {

    @Test
    fun `download rows use compact poster and action dimensions`() {
        val active = root(layout("item_download"))
        assertEquals("64dp", view(active, "posterContainer").getAttribute("android:layout_width"))
        assertEquals("84dp", view(active, "posterContainer").getAttribute("android:layout_height"))

        val completed = root(layout("item_download_film"))
        assertEquals("72dp", view(completed, "poster").getAttribute("android:layout_width"))
        assertEquals("94dp", view(completed, "poster").getAttribute("android:layout_height"))
        assertEquals("48dp", view(completed, "playButton").getAttribute("android:layout_height"))

        val library = root(layout("fragment_download_library"))
        assertEquals("68dp", view(library, "queueEntry").getAttribute("android:minHeight"))
        val badgeFlow = view(library, "queueBadgeFlow")
        assertEquals("chain", badgeFlow.getAttribute("app:flow_wrapMode"))
        assertEquals("packed", badgeFlow.getAttribute("app:flow_horizontalStyle"))
        assertEquals("0", badgeFlow.getAttribute("app:flow_horizontalBias"))
        assertEquals("queueTitleText,queueStatusBadge,queueFailedBadge", badgeFlow.getAttribute("app:constraint_referenced_ids"))
        assertEquals("true", view(library, "queueTitleText").getAttribute("app:layout_constrainedWidth"))
        assertEquals("true", view(library, "queueStatusBadge").getAttribute("app:layout_constrainedWidth"))
        assertEquals("true", view(library, "queueFailedBadge").getAttribute("app:layout_constrainedWidth"))
        assertEquals("true", view(library, "queueSlotViewport").getAttribute("android:clipChildren"))
        assertEquals("@layout/view_download_queue_slot", view(library, "queueSlotPrimary").getAttribute("layout"))
        assertEquals("@layout/view_download_queue_slot", view(library, "queueSlotSecondary").getAttribute("layout"))

        val slot = root(layout("view_download_queue_slot"))
        assertEquals("1", view(slot, "slotTitle").getAttribute("android:maxLines"))
        assertEquals("tnum", view(slot, "slotStatus").getAttribute("android:fontFeatureSettings"))
        assertEquals("@style/Widget.Aiyifan.LinearProgress.Thin", view(slot, "slotProgress").getAttribute("style"))
    }

    private fun layout(name: String): File = sequenceOf(
        File("src/main/res/layout/$name.xml"),
        File("app/src/main/res/layout/$name.xml"),
    ).first(File::isFile)

    private fun root(file: File): Element = DocumentBuilderFactory.newInstance()
        .newDocumentBuilder().parse(file).documentElement

    private fun view(root: Element, id: String): Element =
        (0 until root.getElementsByTagName("*").length).asSequence()
            .map(root.getElementsByTagName("*")::item)
            .map { it as Element }
            .first { it.getAttribute("android:id").substringAfter("@+id/", "") == id }
}
