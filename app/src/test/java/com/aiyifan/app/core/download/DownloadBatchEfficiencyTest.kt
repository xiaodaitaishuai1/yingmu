package com.aiyifan.app.core.download

import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 批量下载的重复开销。两个约束同时成立才算修好：
 * 1. 不再做多余的落盘与索引扫描；
 * 2. 可见性不变——合并后的状态必须在刷新结束时立刻补上，不能延后。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class DownloadBatchEfficiencyTest {
    @get:Rule val temporary = TemporaryFolder()

    private val episodes = (1..26).map { index ->
        Episode(
            episodeKey = "ep-$index",
            episodeTitle = "第${index}集",
            uniqueId = index,
            mediaUrl = null,
            resolution = "1080",
        )
    }
    private val detail = VideoDetail(
        mediaKey = "film",
        title = "示例剧",
        coverUrl = "",
        videoType = 1,
        typeName = "电视剧",
        episodes = episodes,
    )

    @Test
    fun `repeated saveFilm with identical content rewrites the file only once`() {
        val dir = temporary.newFolder()
        val store = DownloadSnapshotStore(dir)
        store.saveFilm(detail)
        val file = File(dir, "film/film").let { candidate ->
            // AtomicFile 的真实文件名由实现决定，这里通过目录内容判断写入次数。
            File(dir, "film").listFiles()?.firstOrNull() ?: candidate
        }
        val before = file.lastModified()

        // 批量入队时每集都会再调一次 saveFilm，内容与首次完全一致。
        repeat(25) { store.saveFilm(detail) }

        assertEquals("内容未变时不应重写快照", before, file.lastModified())
    }

    @Test
    fun `partial snapshots still merge so a batch cannot lose episodes`() {
        val dir = temporary.newFolder()
        val store = DownloadSnapshotStore(dir)
        // 每集单独上报（批量入队的真实形态）：最终必须仍能看到 26 集。
        episodes.forEach { store.saveFilm(detail.copy(episodes = listOf(it))) }

        val restored = DownloadSnapshotStore(dir).film("film")!!
        assertEquals(26, restored.episodes.size)
        assertEquals(episodes.map(Episode::episodeKey), restored.episodes.map(Episode::episodeKey))
    }

    @Test
    fun `changing metadata is still written`() {
        val dir = temporary.newFolder()
        val store = DownloadSnapshotStore(dir)
        store.saveFilm(detail)
        // 上游更新集数后必须落盘，不能被「内容未变」的短路吃掉。
        store.saveFilm(detail.copy(updateMsg = "更新到 26 集"))

        val restored = DownloadSnapshotStore(dir).film("film")!!
        assertEquals("更新到 26 集", restored.updateMsg)
    }

    @Test
    fun `coalescer merges concurrent requests but never drops the last one`() {
        val coalescer = RefreshCoalescer()

        // 第一个请求真正执行。
        assertTrue(coalescer.begin())
        // 期间的 25 个请求被合并。
        repeat(25) { assertTrue("合并期间不应再起一个并发刷新", !coalescer.begin()) }
        // 第一次结束时告知「有被合并的请求」，调用方必须立刻补跑。
        assertTrue("被合并的请求必须补跑，否则状态永远不更新", coalescer.finish())
        // 补跑结束后没有新的请求，允许退出。
        assertTrue(!coalescer.finish())
    }

    @Test
    fun `coalescer runs again after going idle`() {
        val coalescer = RefreshCoalescer()
        assertTrue(coalescer.begin())
        assertTrue(!coalescer.finish())
        assertTrue("空闲后的新请求必须能重新执行", coalescer.begin())
    }
}
