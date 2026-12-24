package com.aiyifan.app.core.data

import com.aiyifan.app.core.model.Category
import com.aiyifan.app.core.model.VideoSummary
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HomeFeedSnapshotStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val categories = listOf(
        Category(id = "1", name = "电影", type = 1, styleType = 0),
        Category(id = "2", name = "电视剧", type = 1, styleType = 0),
    )

    private val page = HomeVideoPage(
        videos = listOf(
            VideoSummary(
                mediaKey = "mc-1",
                title = "示例",
                coverUrl = "https://example.com/1.jpg",
                videoType = 1,
                score = "8.0",
                playCount = 12,
                year = "2026",
            ),
        ),
        hasMore = true,
    )

    private fun store() = HomeFeedSnapshotStore(File(tmp.root, "home_feed_snapshot.json"))

    @Test
    fun `landscape slides round trip separately and pre-banner snapshots still restore cards`() {
        val store = store()
        val withSlides = page.copy(banners = listOf(page.videos.single().copy(coverUrl = "https://example.com/wide.jpg")))
        store.write(categories, "1", withSlides, 10L)
        assertEquals(withSlides, store.read()?.page)

        val file = File(tmp.root, "home_feed_snapshot.json")
        file.writeText(org.json.JSONObject(file.readText()).apply { remove("banners") }.toString())
        assertEquals(page, store.read()?.page)
    }

    @Test
    fun `round trips categories and first page`() {
        val store = store()
        store.write(categories, "1", page, savedAt = 1_000L)

        val snapshot = store.read()
        assertEquals(categories, snapshot?.categories)
        assertEquals(page.videos, snapshot?.page?.videos)
        assertEquals(true, snapshot?.page?.hasMore)
        assertEquals("这份快照属于哪个分类必须一起存，否则恢复时标签与内容会错配", "1", snapshot?.categoryId)
    }

    @Test
    fun `a snapshot without category id is rejected instead of showing mismatched content`() {
        // 旧版本快照没有 categoryId：内容归属未知，必须当作不可用，
        // 否则会把上次浏览的分类内容显示在默认分类标签下。
        val file = File(tmp.root, "home_feed_snapshot.json")
        file.writeText(
            """{"version":1,"savedAt":1,"hasMore":false,
               "categories":[{"id":"1","name":"电影","type":1,"styleType":0}],
               "videos":[{"mediaKey":"m","title":"t","coverUrl":"","videoType":1}]}""",
        )
        assertNull(HomeFeedSnapshotStore(file).read())
    }

    @Test
    fun `empty results are never written`() {
        val store = store()
        store.write(categories, "1", HomeVideoPage(emptyList(), hasMore = false), savedAt = 1L)
        assertNull(store.read())

        store.write(emptyList(), "1", page, savedAt = 1L)
        assertNull(store.read())
    }

    @Test
    fun `corrupt or missing snapshot degrades to null instead of throwing`() {
        val file = File(tmp.root, "home_feed_snapshot.json")
        file.writeText("not json")
        assertNull(HomeFeedSnapshotStore(file).read())
        assertNull(store().read())
    }

    @Test
    fun `clear removes the snapshot`() {
        val store = store()
        store.write(categories, "1", page, savedAt = 1L)
        assertTrue(store.read() != null)
        store.clear()
        assertNull(store.read())
    }
}
