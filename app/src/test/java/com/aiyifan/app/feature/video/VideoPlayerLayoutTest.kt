package com.aiyifan.app.feature.video

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element

class VideoPlayerLayoutTest {

    @Test
    fun `portrait top bar contains navigation without duplicating the detail title`() {
        val container = viewWithId(videoPlayerLayout(), "playerContainer")!!
        val toolbar = viewWithId(container, "playerTopBar")!!
        assertNotNull(viewWithId(toolbar, "backButton"))
        assertNotNull(viewWithId(toolbar, "floatingWindowButton"))
        assertEquals("@drawable/ic_more_vert", viewWithId(toolbar, "portraitPlayerMenuButton")!!.getAttribute("android:src"))
        assertEquals(null, viewWithId(toolbar, "videoTitle"))
        assertEquals(null, viewWithId(toolbar, "player_episode_total"))
    }

    @Test
    fun `favorite and share buttons use a readable label color`() {
        val document = videoPlayerLayout()

        assertEquals("@color/text_primary", viewWithId(document, "favoriteButton")!!.getAttribute("android:textColor"))
        assertEquals("@color/text_primary", viewWithId(document, "shareButton")!!.getAttribute("android:textColor"))
    }

    @Test
    fun `toolbars use edge fades while the full screen title remains legible`() {
        val document = videoPlayerLayout()
        val topBar = viewWithId(document, "playerTopBar")!!
        val fullscreenBar = viewWithId(document, "fullScreenTitleBar")!!
        val controls = parseLayout("view_video_controls.xml")
        assertEquals("@drawable/bg_player_top_fade", topBar.getAttribute("android:background"))
        assertEquals("@drawable/bg_player_top_fade", fullscreenBar.getAttribute("android:background"))
        assertEquals(null, viewWithId(controls, "exo_controls_background"))
        val title = viewWithId(fullscreenBar, "fullScreenVideoTitle")!!
        assertEquals("1", title.getAttribute("android:maxLines"))
        assertEquals("end", title.getAttribute("android:ellipsize"))
        val menu = viewWithId(fullscreenBar, "fullScreenMenuButton")!!
        assertEquals(null, viewWithId(controls, "exo_settings"))
        assertEquals("@android:color/white", viewWithId(controls, "exo_duration")!!.getAttribute("android:textColor"))
        assertEquals("@drawable/ic_more_vert", menu.getAttribute("android:src"))
    }

    @Test
    fun `player has no quality selection button`() {
        assertEquals(null, viewWithId(videoPlayerLayout(), "fullScreenQualityButton"))
    }

    @Test
    fun `skip settings use the gear menu instead of detail content`() {
        assertEquals(null, viewWithId(videoPlayerLayout(), "autoSkipIntroOutroSwitch"))
        assertEquals(null, viewWithId(videoPlayerLayout(), "seriesSkipSettingsButton"))
        val toggle = viewWithId(parseLayout("sheet_options.xml"), "optionSwitch")!!
        assertEquals("gone", toggle.getAttribute("android:visibility"))
        assertEquals("@dimen/dp_48", toggle.getAttribute("android:minHeight"))
    }

    @Test
    fun `full screen top bar places floating window button between listen and menu`() {
        val fullscreenBar = viewWithId(videoPlayerLayout(), "fullScreenTitleBar")!!
        val childIds = (0 until fullscreenBar.childNodes.length)
            .map(fullscreenBar.childNodes::item)
            .filterIsInstance<Element>()
            .mapNotNull { it.idName() }
        val listenIndex = childIds.indexOf("fullScreenListenVideoButton")
        val pipIndex = childIds.indexOf("fullScreenFloatingWindowButton")
        val menuIndex = childIds.indexOf("fullScreenMenuButton")
        assertTrue(listenIndex >= 0)
        assertEquals(listenIndex + 1, pipIndex)
        assertEquals(pipIndex + 1, menuIndex)
        val pipButton = viewWithId(fullscreenBar, "fullScreenFloatingWindowButton")!!
        assertEquals("@drawable/ic_picture_in_picture", pipButton.getAttribute("android:src"))
    }

    @Test
    fun `portrait controls keep play pause time progress and fullscreen centered in one row`() {
        val controls = parseLayout("view_video_controls.xml")
        val timeRow = viewWithId(controls, "exo_time")!!
        assertEquals("horizontal", timeRow.getAttribute("android:orientation"))
        assertEquals("center_vertical", timeRow.getAttribute("android:gravity"))

        val rowChildIds = (0 until timeRow.childNodes.length)
            .map(timeRow.childNodes::item)
            .filterIsInstance<Element>()
            .mapNotNull { it.idName() }
        assertEquals(
            listOf("portraitPlayPauseButton", "exo_position", "exo_progress", "exo_duration", "portraitFullScreenButton"),
            rowChildIds,
        )

        val progress = viewWithId(timeRow, "exo_progress")!!
        assertEquals("androidx.media3.ui.DefaultTimeBar", progress.tagName)
        assertEquals("center", progress.getAttribute("app:bar_gravity"))
        assertEquals("center_vertical", viewWithId(timeRow, "exo_position")!!.getAttribute("android:gravity"))
        assertEquals("center_vertical", viewWithId(timeRow, "exo_duration")!!.getAttribute("android:gravity"))
        assertEquals("gone", viewWithId(controls, "playerToolbarRow")!!.getAttribute("android:visibility"))
    }

    @Test
    fun `full screen player exposes lock controls and unlock overlay`() {
        val document = videoPlayerLayout()
        val playerContainer = viewWithId(document, "playerContainer")!!
        val lockOverlay = viewWithId(playerContainer, "fullScreenLockOverlay")!!

        assertNotNull(viewWithId(playerContainer, "fullScreenLockButton"))
        assertEquals("fullScreenUnlockButton", viewWithId(lockOverlay, "fullScreenUnlockButton")!!.idName())
    }

    @Test
    fun `episode rail is horizontal and sized by its cards`() {
        val recycler = viewWithId(videoPlayerLayout(), "episodeRecycler")!!

        // 纵向列表 / 网格会被 ScrollView 按视口高度测量，最后几集滚不到；
        // 横向轨高度固定为卡片高，本会话之前那个 WrapContentRecyclerView 对横向不适用。
        assertEquals("horizontal", recycler.getAttribute("android:orientation"))
        assertFalse("横向轨不需要按行数估高", recycler.tagName.contains("WrapContentRecyclerView"))

        // 高度现在挂在包住轨道的 FrameLayout 上（负 16dp margin 撑到内容列两沿、两端盖渐隐），
        // RecyclerView 自己填满它。仍然必须是「固定卡片高」，不能随内容测量。
        val railContainer = recycler.parentNode as? Element
            ?: error("episodeRecycler 应当在一个承载高度与渐隐的容器里")
        assertEquals("@dimen/episode_card_height", railContainer.getAttribute("android:layout_height"))
        assertEquals("@dimen/episode_rail_negative_margin", railContainer.getAttribute("android:layout_marginHorizontal"))
        assertEquals("match_parent", recycler.getAttribute("android:layout_height"))
    }

    @Test
    fun `episode cards carry a number and at most two lines of title`() {
        val document = episodePickLayout()

        assertNotNull(viewWithId(document, "pickNumber"))
        val title = viewWithId(document, "pickTitle")!!
        assertEquals("wrap_content", title.getAttribute("android:layout_height"))
        assertEquals("2", title.getAttribute("android:maxLines"))
        assertEquals("end", title.getAttribute("android:ellipsize"))
        assertEquals("@dimen/dp_5", viewWithId(document, "pickNumber")!!.getAttribute("android:drawablePadding"))
    }

    @Test
    fun `detail header uses single summary row with intro sheet trigger and differentiated sections`() {
        val document = videoPlayerLayout()
        val summaryRow = viewWithId(document, "detailSummaryRow")!!
        assertNotNull(viewWithId(summaryRow, "detailScore"))
        assertEquals("@color/accent_text", viewWithId(summaryRow, "detailScore")!!.getAttribute("android:textColor"))
        assertNotNull(viewWithId(summaryRow, "meta"))
        assertNotNull(viewWithId(summaryRow, "detailIntroButton"))
        assertEquals(null, viewWithId(document, "detailFacts"))
        assertEquals(null, viewWithId(document, "detailTags"))
        assertNotNull(viewWithId(document, "movieLanguageSection"))
        assertNotNull(viewWithId(document, "episodeSection"))

        val introSheet = parseLayout("sheet_video_intro.xml")
        assertNotNull(viewWithId(introSheet, "introTagsGroup"))
        assertNotNull(viewWithId(introSheet, "introFactsCard"))
        assertNotNull(viewWithId(introSheet, "introSynopsisText"))

        val numberChip = parseLayout("item_episode_number_chip.xml").documentElement
        assertEquals("episodeChipRoot", numberChip.idName())
        assertEquals("@drawable/bg_episode_card", numberChip.getAttribute("android:background"))
        assertNotNull(viewWithId(numberChip, "episodeChipNumber"))
        assertNotNull(viewWithId(numberChip, "episodeChipStatus"))
    }

    @Test
    fun `detail layout includes offline mode, network-lost banner, other downloads, and related sections`() {
        val document = videoPlayerLayout()
        assertNotNull(viewWithId(document, "detailOfflineBadge"))
        assertNotNull(viewWithId(document, "onlineActionRow"))
        assertNotNull(viewWithId(document, "offlineActionRow"))
        assertEquals(null, viewWithId(document, "offlineListenButton"))
        assertEquals(null, viewWithId(document, "detailListenButton"))
        assertEquals(null, viewWithId(document, "offlineSettingsButton"))
        val collection = viewWithId(document, "offlineCollectionButton")!!
        assertEquals("match_parent", collection.getAttribute("android:layout_width"))
        assertFalse(collection.hasAttribute("android:layout_marginStart"))
        val online = viewWithId(document, "onlineActionRow")!!
        for (id in listOf("favoriteButton", "shareButton", "downloadButton")) {
            val action = viewWithId(online, id)!!
            assertEquals("1", action.getAttribute("android:layout_weight"))
            assertEquals("@dimen/dp_48", action.getAttribute("android:layout_height"))
        }
        assertNotNull(viewWithId(document, "networkLostBanner"))
        assertNotNull(viewWithId(document, "networkRetryButton"))
        assertNotNull(viewWithId(document, "episodeSectionTitle"))
        assertNotNull(viewWithId(document, "offlineOtherVideosSection"))
        assertNotNull(viewWithId(document, "offlineOtherVideosList"))
        assertNotNull(viewWithId(document, "relatedOfflineEmptySection"))
        assertNotNull(viewWithId(document, "relatedSeriesSection"))
        assertNotNull(viewWithId(document, "relatedSeriesTitle"))
        assertNotNull(viewWithId(document, "relatedSeriesCount"))
        val seriesRail = viewWithId(document, "relatedSeriesRecycler")!!
        assertEquals("com.aiyifan.app.core.ui.FadingHorizontalRecyclerView", seriesRail.tagName)
        assertEquals("false", seriesRail.getAttribute("android:clipToPadding"))
        assertEquals("@dimen/episode_rail_padding", seriesRail.getAttribute("android:paddingHorizontal"))
        val seriesRailWrapper = seriesRail.parentNode as Element
        assertEquals("@dimen/episode_rail_negative_margin", seriesRailWrapper.getAttribute("android:layout_marginHorizontal"))
        assertNotNull(viewWithId(document, "relatedVideosSection"))
        assertNotNull(viewWithId(document, "relatedVideosRecycler"))

        val seriesCard = parseLayout("item_related_series_video.xml")
        assertNotNull(viewWithId(seriesCard, "seriesCardPoster"))
        assertNotNull(viewWithId(seriesCard, "seriesCardRelationBadge"))
        assertNotNull(viewWithId(seriesCard, "seriesCardScoreBadge"))
        assertNotNull(viewWithId(seriesCard, "seriesCardTitle"))

        val offlineRow = parseLayout("item_offline_library_row.xml")
        assertNotNull(viewWithId(offlineRow, "offlineLibCover"))
        assertNotNull(viewWithId(offlineRow, "offlineLibTitle"))
        assertNotNull(viewWithId(offlineRow, "offlineLibMeta"))
    }

    @Test
    fun `detail content is hidden by default and separate from loading and failure`() {
        val document = videoPlayerLayout()
        val body = viewWithId(document, "detailBody")!!
        val content = viewWithId(document, "contentScroll")!!
        val skeleton = viewWithId(document, "detailSkeleton")!!
        val failure = viewWithId(document, "detailError")!!
        assertEquals(body, content.parentNode)
        assertEquals(body, skeleton.parentNode)
        assertEquals(body, failure.parentNode)
        assertEquals("gone", content.getAttribute("android:visibility"))
        assertEquals("gone", failure.getAttribute("android:visibility"))
    }

    private fun videoPlayerLayout() = parseLayout("activity_video_player.xml")

    private fun episodePickLayout() = parseLayout("item_episode_pick.xml")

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

    private fun viewWithId(document: org.w3c.dom.Document, id: String): Element? =
        viewWithId(document.documentElement, id)

    private fun Element.idName(): String? =
        getAttribute("android:id").substringAfter("/", missingDelimiterValue = "")
            .ifBlank { null }
}
