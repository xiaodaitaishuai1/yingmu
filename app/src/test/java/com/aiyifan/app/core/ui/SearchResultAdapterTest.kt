package com.aiyifan.app.core.ui

import android.app.Application
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.model.VideoSummary
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class SearchResultAdapterTest {
    @Test
    fun `resubmitting same results rebinds only rows with cleared details`() {
        val adapter = SearchResultAdapter(anime = true, onClick = {}, onPlayClick = {})
        val first = VideoSummary("first", title = "First", coverUrl = "", videoType = 1)
        val second = VideoSummary("second", title = "Second", coverUrl = "", videoType = 1)
        val results = listOf(first, second)
        adapter.submitList(results)
        adapter.updateDetails(VideoDetail("second", "Second", "", 1))

        val changed = mutableListOf<Int>()
        adapter.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
            override fun onItemRangeChanged(positionStart: Int, itemCount: Int, payload: Any?) {
                changed.addAll(positionStart until positionStart + itemCount)
            }
        })
        adapter.submitList(results)

        assertEquals(listOf(1), changed)
        assertEquals(listOf("first", "second"), adapter.detailKeysInRange(0, 1))
    }
}
