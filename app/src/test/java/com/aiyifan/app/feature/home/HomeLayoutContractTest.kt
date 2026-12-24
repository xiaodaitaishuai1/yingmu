package com.aiyifan.app.feature.home

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class HomeLayoutContractTest {

    @Test
    fun `home banner reserves a 3d perspective carousel frame with pager controls`() {
        val bannerFile = layout("item_home_banner")
        val root = root(bannerFile)

        assertEquals("@+id/bannerFrame", root.getAttribute("android:id"))
        assertEquals("@dimen/home_banner_negative_margin", root.getAttribute("android:layout_marginHorizontal"))
        assertEquals("@+id/bannerStageContainer", view(root, "bannerStageContainer").getAttribute("android:id"))
        assertEquals("@+id/bannerPager", view(root, "bannerPager").getAttribute("android:id"))
        assertEquals("@+id/homeBannerSkeleton", view(root, "homeBannerSkeleton").getAttribute("android:id"))
        assertEquals("@+id/bannerSkeletonStage", view(root, "bannerSkeletonStage").getAttribute("android:id"))
        assertEquals("@+id/bannerSkeletonLeftWing", view(root, "bannerSkeletonLeftWing").getAttribute("android:id"))
        assertEquals("@+id/bannerSkeletonRightWing", view(root, "bannerSkeletonRightWing").getAttribute("android:id"))
        assertEquals("@+id/bannerSkeletonCenterCard", view(root, "bannerSkeletonCenterCard").getAttribute("android:id"))
        assertEquals("@+id/bannerSkeletonIndicator", view(root, "bannerSkeletonIndicator").getAttribute("android:id"))
        assertEquals(
            "@+id/bannerPageIndicator",
            view(root, "bannerPageIndicator").getAttribute("android:id"),
        )
        assertEquals("LinearLayout", view(root, "bannerPageIndicator").tagName)
        assertFalse(bannerFile.readText().contains("bannerCaptionTitle"))
        assertFalse(bannerFile.readText().contains("home_banner_play_size"))
        assertTrue(bannerFile.readText().contains("android:layout_width=\"@dimen/dp_22\""))
    }

    @Test
    fun `home banner carousel page contains a poster and title`() {
        val pageFile = layout("item_home_banner_page")
        val root = root(pageFile)

        assertEquals("@+id/bannerCardRoot", root.getAttribute("android:id"))
        assertEquals("@+id/bannerPagePoster", view(root, "bannerPagePoster").getAttribute("android:id"))
        assertEquals("@+id/bannerPageTopRow", view(root, "bannerPageTopRow").getAttribute("android:id"))
        assertEquals("@color/text_on_accent", view(root, "bannerPageBadge").getAttribute("android:textColor"))
        assertEquals("@drawable/bg_banner_score_pill", view(root, "bannerPageScore").getAttribute("android:background"))
        assertEquals("@+id/bannerPageHud", view(root, "bannerPageHud").getAttribute("android:id"))
        assertEquals("@+id/bannerPageTitle", view(root, "bannerPageTitle").getAttribute("android:id"))
        assertEquals("@+id/bannerPageSubtitle", view(root, "bannerPageSubtitle").getAttribute("android:id"))
        assertEquals("@+id/bannerPageDesc", view(root, "bannerPageDesc").getAttribute("android:id"))
        assertFalse(pageFile.readText().contains("bannerPagePlay"))
        assertFalse(pageFile.readText().contains("home_banner_play_size"))
        assertTrue(pageFile.readText().contains("@drawable/bg_home_banner_scrim"))
        assertTrue(pageFile.readText().contains("@drawable/bg_home_banner_card_stroke"))
        assertTrue(drawable("bg_home_banner_scrim").readText().contains("android:startColor=\"#E6000000\""))
    }

    @Test
    fun `home adapter owns a cancellable pager carousel`() {
        val adapter = source("feature/home/HomeBannerAdapter.kt").readText()

        assertTrue(adapter.contains("ViewPager2"))
        assertTrue(adapter.contains("bindBannerPoster(binding.bannerPagePoster, video.coverUrl, images)"))
        assertTrue(adapter.contains("HomeBannerCarouselPolicy.nextPage"))
        assertTrue(adapter.contains("removeCallbacks"))
        assertTrue(adapter.contains("bannerPageIndicator"))
        assertTrue(adapter.contains("renderIndicatorDots"))
        assertTrue(adapter.contains("const val INDICATOR_SELECTED_WIDTH_DP = 22"))
        assertTrue(adapter.contains("SystemClock.uptimeMillis() - cycleStartedAt"))
        assertTrue(adapter.contains("HomeBannerCarouselPolicy.cycleProgress(elapsed)"))
        assertTrue(adapter.contains("!visible && videos.isNotEmpty()"))
        assertTrue(adapter.contains("if (videos.isNotEmpty()) renderIndicatorDots"))
        assertTrue(adapter.contains("resetBannerIndicatorProgress"))
        assertTrue(adapter.contains("HomePosterSizePolicy.pxFromDp(INDICATOR_SELECTED_WIDTH_DP, density)"))
        assertTrue(adapter.contains("bindBannerPoster"))
        assertTrue(adapter.contains("private var isAttached = false"))
        assertTrue(adapter.contains("fun setAttached"))
        assertTrue(adapter.contains("isAttached && isFragmentVisible"))
        assertTrue(adapter.contains("onViewDetachedFromWindow"))
        assertTrue(adapter.contains("onViewAttachedToWindow"))
        val detachedHandler = adapter
            .substringAfter("override fun onViewDetachedFromWindow")
            .substringBefore("override fun onViewAttachedToWindow")
        assertTrue(detachedHandler.contains("currentBannerHolder === holder"))
        assertTrue(detachedHandler.contains("currentBannerHolder = null"))
        val attachedHandler = adapter
            .substringAfter("override fun onViewAttachedToWindow")
            .substringBefore("override fun getItemCount")
        assertTrue(attachedHandler.contains("currentBannerHolder = holder"))
        assertTrue(attachedHandler.contains("holder.setAttached(true, isBannerVisible)"))
        assertTrue(
            attachedHandler.indexOf("currentBannerHolder = holder") <
                attachedHandler.indexOf("holder.setAttached(true, isBannerVisible)"),
        )
        assertTrue(detachedHandler.contains("holder.setAttached(false, isBannerVisible)"))
    }

    @Test
    fun `home card reserves a two by three portrait frame and limits title lines`() {
        val root = root(layout("item_home_video"))
        val adapter = source("feature/home/HomeVideoAdapter.kt").readText()
        val title = view(root, "cardTitle")
        val metadata = view(root, "cardMeta")

        assertEquals("2", view(root, "cardFrame").getAttribute("app:ratioWidth"))
        assertEquals("3", view(root, "cardFrame").getAttribute("app:ratioHeight"))
        assertEquals("@dimen/dp_5", root.getAttribute("android:layout_marginHorizontal"))
        assertTrue(adapter.contains("bindCardPoster(binding.cardPoster, video.coverUrl"))
        assertEquals(root, title.parentNode)
        assertEquals(root, metadata.parentNode)
        assertEquals("match_parent", title.getAttribute("android:layout_width"))
        assertEquals("2", title.getAttribute("android:maxLines"))
        assertEquals("@color/text_primary", title.getAttribute("android:textColor"))
        assertEquals("@dimen/sp_13", title.getAttribute("android:textSize"))
        assertEquals("@color/text_secondary", metadata.getAttribute("android:textColor"))
        assertEquals("@dimen/sp_11", metadata.getAttribute("android:textSize"))
    }

    @Test
    fun `home fragment configures a three column grid and leaves hot list untouched`() {
        val home = source("feature/home/HomeFragment.kt").readText()

        assertTrue(home.contains("GridLayoutManager(requireContext(), 3)"))
        assertTrue(home.contains("HomeVideoAdapter"))
        assertTrue(home.contains("ConcatAdapter(bannerAdapter, continueAdapter, statusAdapter, adapter)"))
        assertTrue(home.contains("HomeFeedSections.from"))
        assertFalse(home.contains("LinearLayoutManager(requireContext())"))
        assertTrue(source("feature/hot/HotFragment.kt").readText().contains("LinearLayoutManager(requireContext())"))
    }

    @Test
    fun `continue watching uses compact sixteen by nine poster cards`() {
        val section = root(layout("item_continue_watching"))
        val card = root(layout("item_continue_card"))
        val adapter = source("feature/home/ContinueWatchingAdapter.kt").readText()

        assertEquals("@dimen/dp_48", view(section, "allButton")
            .getAttribute("android:minHeight"))
        assertTrue(adapter.contains("RecyclerView.HORIZONTAL"))
        val posterFrame = view(card, "posterFrame")
        assertEquals("AspectRatioFrameLayout", posterFrame.tagName.substringAfterLast('.'))
        assertEquals("16", posterFrame.getAttribute("app:ratioWidth"))
        assertEquals("9", posterFrame.getAttribute("app:ratioHeight"))
        assertEquals("@dimen/continue_card_width", card.getAttribute("android:layout_width"))
        assertEquals("ImageView", view(card, "poster").tagName)
        assertFalse(layout("item_continue_card").readText().contains("clearButton"))
        assertFalse(adapter.contains("PopupMenu"))
        assertFalse(adapter.contains("clearButton"))
        assertTrue(adapter.contains("showPeekContextMenu"))
        assertTrue(adapter.contains("R.string.history_peek_continue"))
        assertTrue(adapter.contains("R.string.history_peek_delete"))
        assertTrue(layout("item_continue_card").readText().contains("@drawable/bg_continue_scrim"))
    }

    @Test
    fun `home skeleton locks vertical scroll and anime continue watching shares peek context menu`() {
        val home = source("feature/home/HomeFragment.kt").readText()
        val homeSupport = source("feature/home/HomeFragmentSupport.kt").readText()
        val animeAdapters = source("feature/anime/AnimeExploreAdapters.kt").readText()
        val pressFeedback = source("core/ui/PressFeedback.kt").readText()
        val stagger = source("core/ui/StaggeredEntrance.kt").readText()

        assertTrue(home.contains("currentFeedStatus != HomeStatus.LOADING && super.canScrollVertically()"))
        assertTrue(home.contains("repository.removeHistory(setOf(record.mediaKey))"))
        assertTrue(homeSupport.contains("homeAppBar.setCollapsingEnabled(!isFullNotice && !showSkeleton)"))
        assertTrue(homeSupport.contains("videoRecycler.scrollToPosition(0)"))
        assertTrue(animeAdapters.contains("showPeekContextMenu"))
        assertTrue(animeAdapters.contains("R.string.history_peek_delete"))
        assertTrue(pressFeedback.contains("R.id.tag_stagger_animating"))
        assertTrue(pressFeedback.contains("translationY(0f)"))
        assertTrue(stagger.contains("fun View.cancelStaggeredEntrance()"))
    }

    @Test
    fun `home loading footer is theme-aware and spans a grid row`() {
        val footer = sequenceOf(
            File("src/main/res/layout/item_home_loading.xml"),
            File("app/src/main/res/layout/item_home_loading.xml"),
        ).firstOrNull(File::isFile)
        val adapter = source("feature/home/HomeVideoAdapter.kt").readText()
        val fragment = source("feature/home/HomeFragment.kt").readText()

        assertTrue(footer != null)
        assertTrue(adapter.contains("HomeFeedItem.Loading"))
        assertTrue(adapter.contains("R.drawable.bg_poster"))
        assertTrue(adapter.contains("DiskCacheStrategy.ALL"))
        assertTrue(fragment.contains("adapter.setLoadMoreLoading(false)"))
    }

    @Test
    fun `home does not contain VPN quick connect UI`() {
        val home = layout("fragment_home").readText()

        assertFalse(home.contains("vpnQuickConnectButton"))
        assertFalse(home.contains("home_vpn"))
    }

    private fun layout(name: String): File = sequenceOf(
        File("src/main/res/layout/$name.xml"),
        File("app/src/main/res/layout/$name.xml"),
    ).first(File::isFile)

    private fun drawable(name: String): File = sequenceOf(
        File("src/main/res/drawable/$name.xml"),
        File("app/src/main/res/drawable/$name.xml"),
    ).first(File::isFile)

    private fun root(file: File): Element = DocumentBuilderFactory.newInstance()
        .newDocumentBuilder()
        .parse(file)
        .documentElement

    private fun source(path: String): File = sequenceOf(
        File("src/main/java/com/aiyifan/app/$path"),
        File("app/src/main/java/com/aiyifan/app/$path"),
    ).first(File::isFile)

    private fun view(root: Element, id: String): Element =
        (sequenceOf(root) + (0 until root.getElementsByTagName("*").length).asSequence()
            .map(root.getElementsByTagName("*")::item)
            .map { it as Element })
            .first { it.getAttribute("android:id").substringAfter("@+id/") == id }
}
