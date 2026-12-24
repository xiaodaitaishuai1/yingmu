package com.aiyifan.app.feature.download

import com.aiyifan.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadQueueEntryPresentationTest {

    @Test
    fun `empty candidate list resolves to null`() {
        assertNull(resolveQueueEntryModel(emptyList(), previousTaskId = null))
    }

    @Test
    fun `single active task stays static and shows total queue count when queued items exist`() {
        val candidates = listOf(
            candidate("t1", "庆余年", "第 01 集", LibraryEpisodeState.DOWNLOADING, percent = 35f),
            candidate("t2", "庆余年", "第 02 集", LibraryEpisodeState.QUEUED, percent = -1f),
            candidate("t3", "庆余年", "第 03 集", LibraryEpisodeState.QUEUED, percent = -1f),
        )
        val model = resolveQueueEntryModel(candidates, previousTaskId = null)
        assertNotNull(model)
        model!!
        assertEquals("t1", model.displayedTaskId)
        assertEquals(QueuePrimaryBadge.Active(1), model.primaryBadge)
        assertNull(model.secondaryFailedCount)
        assertEquals(QueueMeta.TotalOnly(3), model.meta)
        assertEquals("庆余年 · 第 01 集", model.slotTitle)
        assertEquals(QueueSlotStatus.ActivePercent(35), model.slotStatus)
        assertEquals(35, model.progress)
        assertEquals(QueueProgressTone.ACTIVE, model.progressTone)
        assertFalse(model.canAutoCycle)
        assertFalse(model.shouldAnimateSlot)
    }

    @Test
    fun `multiple concurrent active tasks rotate vertically on advance and stay in place on byte progress`() {
        val initial = listOf(
            candidate("t1", "沙丘2", "正片", LibraryEpisodeState.DOWNLOADING, percent = 24f),
            candidate("t2", "芙莉莲", "第 04 集", LibraryEpisodeState.DOWNLOADING, percent = 72f),
            candidate("t3", "凡人修仙传", "第 108 集", LibraryEpisodeState.PREPARING, percent = -1f),
            candidate("t4", "庆余年", "第 05 集", LibraryEpisodeState.QUEUED, percent = -1f),
        )

        val first = resolveQueueEntryModel(initial, previousTaskId = null, advance = false)!!
        assertEquals("t1", first.displayedTaskId)
        assertEquals(QueuePrimaryBadge.Active(3), first.primaryBadge)
        assertEquals(QueueMeta.PageAndTotal(page = 1, activeCount = 3, totalCount = 4), first.meta)
        assertTrue(first.canAutoCycle)
        assertFalse(first.shouldAnimateSlot)

        // 实时进度更新不触发翻滚切换，且无障碍描述保持完全一致不因百分比跳变而重复播报
        val ticked = initial.map { if (it.id == "t1") it.copy(segmentPercent = 27f) else it }
        val inPlace = resolveQueueEntryModel(ticked, previousTaskId = first.displayedTaskId, advance = false)!!
        assertEquals("t1", inPlace.displayedTaskId)
        assertEquals(27, inPlace.progress)
        assertFalse(inPlace.shouldAnimateSlot)
        assertEquals(describeForTest(first), describeForTest(inPlace))

        // 轮播周期推进至第 2 个活跃任务并触发整槽上下翻滚
        val second = resolveQueueEntryModel(ticked, previousTaskId = inPlace.displayedTaskId, advance = true)!!
        assertEquals("t2", second.displayedTaskId)
        assertEquals("芙莉莲 · 第 04 集", second.slotTitle)
        assertEquals(72, second.progress)
        assertEquals(QueueMeta.PageAndTotal(page = 2, activeCount = 3, totalCount = 4), second.meta)
        assertTrue(second.shouldAnimateSlot)

        // 再次推进至准备中任务，状态显示准备中且 progress 保持为 null（不伪造 0%）
        val third = resolveQueueEntryModel(ticked, previousTaskId = second.displayedTaskId, advance = true)!!
        assertEquals("t3", third.displayedTaskId)
        assertEquals(QueueSlotStatus.Preparing, third.slotStatus)
        assertNull(third.progress)
        assertTrue(third.shouldAnimateSlot)

        val wrapped = resolveQueueEntryModel(ticked, previousTaskId = third.displayedTaskId, advance = true)!!
        assertEquals("t1", wrapped.displayedTaskId)
        assertEquals(QueueMeta.PageAndTotal(page = 1, activeCount = 3, totalCount = 4), wrapped.meta)
        assertTrue(wrapped.shouldAnimateSlot)
    }

    @Test
    fun `unknown progress stays null instead of collapsing to fake zero percent`() {
        val unmeasuredPaused = listOf(
            candidate("p1", "庆余年", "第 09 集", LibraryEpisodeState.PAUSED, percent = -1f),
        )
        val pausedModel = resolveQueueEntryModel(unmeasuredPaused, previousTaskId = null)!!
        assertNull(pausedModel.progress)
        assertEquals(QueueSlotStatus.IdlePercent(null), pausedModel.slotStatus)

        val measuredZeroPaused = listOf(
            candidate("p2", "庆余年", "第 10 集", LibraryEpisodeState.PAUSED, bytes = 0L, length = 100_000L, percent = -1f),
        )
        val zeroModel = resolveQueueEntryModel(measuredZeroPaused, previousTaskId = null)!!
        assertEquals(0, zeroModel.progress)
        assertEquals(QueueSlotStatus.IdlePercent(0), zeroModel.slotStatus)

        val unmeasuredWaiting = listOf(
            candidate("w1", "庆余年", "第 11 集", LibraryEpisodeState.WAITING_WIFI, percent = Float.NaN),
        )
        val waitingModel = resolveQueueEntryModel(unmeasuredWaiting, previousTaskId = null)!!
        assertNull(waitingModel.progress)
        assertEquals(QueueSlotStatus.IdlePercent(null), waitingModel.slotStatus)
    }

    @Test
    fun `completing currently displayed task promotes next active task with slot roll animation`() {
        val remaining = listOf(
            candidate("t2", "芙莉莲", "第 04 集", LibraryEpisodeState.DOWNLOADING, percent = 76f),
            candidate("t3", "芙莉莲", "第 05 集", LibraryEpisodeState.DOWNLOADING, percent = 10f),
        )
        val model = resolveQueueEntryModel(remaining, previousTaskId = "t1", advance = false)!!
        assertEquals("t2", model.displayedTaskId)
        assertTrue(model.shouldAnimateSlot)
        assertEquals(QueueMeta.PageOnly(page = 1, activeCount = 2), model.meta)
    }

    @Test
    fun `active downloads mixed with failed task surface secondary failed badge and keep total count in accessibility`() {
        val mixed = listOf(
            candidate("t1", "庆余年", "第 01 集", LibraryEpisodeState.DOWNLOADING, percent = 50f),
            candidate("t2", "庆余年", "第 02 集", LibraryEpisodeState.DOWNLOADING, percent = 18f),
            candidate("t3", "庆余年", "第 03 集", LibraryEpisodeState.FAILED, percent = 12f),
            candidate("t4", "庆余年", "第 04 集", LibraryEpisodeState.QUEUED, percent = -1f),
        )
        val model = resolveQueueEntryModel(mixed, previousTaskId = "t1", advance = false)!!
        assertEquals(QueuePrimaryBadge.Active(2), model.primaryBadge)
        assertEquals(1, model.secondaryFailedCount)
        assertEquals(QueueMeta.PageOnly(page = 1, activeCount = 2), model.meta)

        // PageOnly 视觉精简为 1/2 时，无障碍描述仍完整包含“共 4 项”
        val a11y = describeForTest(model)
        assertEquals("下载任务，2 项进行中，1 项失败，1/2，共 4 项，庆余年 · 第 01 集", a11y)
    }

    @Test
    fun `failed and unreadable tasks surface failure count and red progress tone when nothing is active`() {
        val failedQueue = listOf(
            candidate("bad1", "芙莉莲", "第 02 集", LibraryEpisodeState.FAILED, percent = 44f),
            candidate("bad2", null, null, LibraryEpisodeState.DOWNLOADED, readable = false, percent = 100f),
            candidate("p1", "芙莉莲", "第 03 集", LibraryEpisodeState.PAUSED, percent = 10f),
        )
        val model = resolveQueueEntryModel(failedQueue, previousTaskId = null)!!
        assertEquals(QueuePrimaryBadge.Failed(2), model.primaryBadge)
        assertNull(model.secondaryFailedCount)
        assertEquals(QueueMeta.TotalOnly(3), model.meta)
        assertEquals(44, model.progress)
        assertEquals(QueueProgressTone.FAILED, model.progressTone)
        assertEquals(QueueSlotStatus.Failed(percent = 44, readable = true), model.slotStatus)
        assertFalse(model.canAutoCycle)

        val unreadableOnly = listOf(
            candidate("corrupt", null, null, LibraryEpisodeState.DOWNLOADED, readable = false, percent = -1f),
        )
        val unreadableModel = resolveQueueEntryModel(unreadableOnly, previousTaskId = null)!!
        assertEquals(R.string.download_unreadable, unreadableModel.fallbackTitleRes)
        assertNull(unreadableModel.progress)
        assertEquals(QueueSlotStatus.Failed(percent = null, readable = false), unreadableModel.slotStatus)
    }

    @Test
    fun `removing tasks are excluded from active pool unless only removing tasks remain`() {
        val withRemoving = listOf(
            candidate("rm", "旧剧", "第 01 集", LibraryEpisodeState.REMOVING, percent = 80f),
            candidate("p1", "新剧", "第 02 集", LibraryEpisodeState.PAUSED, percent = 60f),
        )
        val pausedModel = resolveQueueEntryModel(withRemoving, previousTaskId = null)!!
        assertEquals("p1", pausedModel.displayedTaskId)
        assertEquals(QueuePrimaryBadge.Paused, pausedModel.primaryBadge)
        assertEquals(QueueMeta.Hidden, pausedModel.meta)
        assertEquals(QueueProgressTone.IDLE, pausedModel.progressTone)

        val removingOnly = listOf(
            candidate("rm", "旧剧", "第 01 集", LibraryEpisodeState.REMOVING, percent = 80f),
        )
        val fallback = resolveQueueEntryModel(removingOnly, previousTaskId = null)!!
        assertEquals("rm", fallback.displayedTaskId)
        assertEquals(QueuePrimaryBadge.StateLabel(R.string.download_removing), fallback.primaryBadge)
    }

    private fun describeForTest(model: QueueEntryModel): String {
        val primary = when (val b = model.primaryBadge) {
            is QueuePrimaryBadge.Active -> "${b.count} 项进行中"
            is QueuePrimaryBadge.Failed -> "${b.count} 项失败"
            QueuePrimaryBadge.Paused -> "已暂停"
            is QueuePrimaryBadge.StateLabel -> "等待中"
        }
        val failed = model.secondaryFailedCount?.let { "$it 项失败" }
        val meta = when (val m = model.meta) {
            QueueMeta.Hidden -> null
            is QueueMeta.TotalOnly -> "共 ${m.totalCount} 项"
            is QueueMeta.PageOnly -> "${m.page}/${m.activeCount}"
            is QueueMeta.PageAndTotal -> "${m.page}/${m.activeCount} · 共 ${m.totalCount} 项"
        }
        return composeQueueEntryAccessibilityDescription(
            model = model,
            queueTitle = "下载任务",
            primaryBadgeText = primary,
            failedBadgeText = failed,
            metaText = meta,
            totalCountText = { "共 $it 项" },
            slotTitleText = model.slotTitle,
            preparingLabel = "准备中",
            failedLabel = "下载失败",
        )
    }

    private fun candidate(
        id: String,
        mediaTitle: String?,
        episodeTitle: String?,
        state: LibraryEpisodeState,
        readable: Boolean = true,
        bytes: Long = 0L,
        length: Long = -1L,
        percent: Float,
    ) = QueueEntryCandidate(
        id = id,
        mediaTitle = mediaTitle,
        episodeTitle = episodeTitle,
        state = state,
        readable = readable,
        bytesDownloaded = bytes,
        contentLength = length,
        segmentPercent = percent,
    )
}
