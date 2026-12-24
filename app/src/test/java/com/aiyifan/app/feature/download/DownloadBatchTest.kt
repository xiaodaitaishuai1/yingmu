package com.aiyifan.app.feature.download

import com.aiyifan.app.core.model.Episode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DownloadBatchTest {
    @Test fun `orders selected episodes numerically independent of source and tap order`() {
        val episodes = (20 downTo 1).map { Episode("$it", "第${it}集", 500 - it, null) }
        val keys = (1..20).map(Int::toString)
        assertEquals(keys, DownloadBatch.orderedKeys(episodes, keys.reversed().toSet()))
        assertEquals(listOf("2", "3", "10"), DownloadBatch.orderedKeys(episodes, setOf("10", "2", "3")))
        assertTrue(DownloadBatch.orderedKeys(episodes, emptySet()).isEmpty())
    }

    @Test fun `source numbers override titles and equal ordinals retain catalog order`() {
        val episodes = listOf("第13集", "特别篇", "12.5 · 追忆", "EP03", "01", "12", "第12.25话", "第20集")
            .mapIndexed { index, title -> Episode("$index", title, index, null) }.toMutableList()
        episodes[7] = episodes[7].copy(sourceEpisodeNumber = "3")
        assertEquals(listOf("4", "1", "3", "7", "5", "6", "2", "0"),
            DownloadBatch.orderedKeys(episodes, episodes.map { it.episodeKey }.toSet()))
    }

    @Test
    fun `batch retains accepted items and reports individual preparation failures`() = runBlocking {
        val accepted = mutableListOf<String>()
        val reports = mutableListOf<DownloadPreparation>()
        DownloadBatch.prepare(listOf("one", "bad", "existing", "last"), { it == "existing" }, {
            if (it == "bad") throw IllegalStateException("unavailable")
            accepted += it
        }, reports::add)
        assertEquals(listOf("one", "last"), accepted)
        assertEquals(listOf(PreparationStatus.ADDED, PreparationStatus.FAILED, PreparationStatus.EXISTING, PreparationStatus.ADDED), reports.map { it.status })
    }

    @Test
    fun `cancelling preparation leaves accepted tasks and does not prepare later episodes`() = runBlocking {
        val accepted = mutableListOf<String>()
        val reports = mutableListOf<DownloadPreparation>()
        try {
            DownloadBatch.prepare(listOf("one", "cancel", "later"), { false }, {
                if (it == "cancel") throw CancellationException()
                accepted += it
            }, reports::add)
            fail("Expected cancellation")
        } catch (_: CancellationException) { }
        assertEquals(listOf("one"), accepted)
        assertEquals(1, reports.size)
    }

    @Test
    fun `empty selection does not prepare or report any task`() = runBlocking {
        DownloadBatch.prepare(emptyList(), { error("No existing lookup") }, { error("No enqueue") }, { error("No report") })
    }
}
