package com.aiyifan.app.feature.video

import android.app.Dialog
import android.graphics.Color
import android.view.View
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

internal fun verifyAnimeFailureActions(
    scenario: ActivityScenario<VideoPlayerActivity>,
    fixture: AlignmentAnimeFixture,
    sourceSheetOf: (VideoPlayerActivity) -> Dialog?,
    awaitCondition: (() -> Boolean) -> Unit,
    onMain: ((VideoPlayerActivity) -> Boolean) -> Boolean,
    saveShot: (String) -> Unit,
) {
    fun awaitFailure(fullScreen: Boolean, message: Int) {
        awaitCondition {
            onMain { activity ->
                val panel = activity.findViewById<View>(R.id.animePlaybackFailurePanel)
                val retry = activity.findViewById<TextView>(R.id.animePlaybackRetry)
                val switch = activity.findViewById<View>(R.id.animeSwitchSourceButton)
                val summary = activity.findViewById<View>(R.id.animeSourceSummary)
                val label = activity.findViewById<TextView>(R.id.animeFailureMessage)
                val window = activity.window.decorView
                panel.isShown && label.text == activity.getString(message) &&
                    retry.isShown && retry.currentTextColor == Color.WHITE &&
                    switch.isShown == fullScreen && summary.isShown == !fullScreen &&
                    (window.width > window.height) == fullScreen && sourceSheetOf(activity) == null
            }
        }
    }

    fixture.failAllStreams = true
    scenario.onActivity { activity ->
        val rail = activity.findViewById<RecyclerView>(R.id.episodeRecycler)
        rail.findViewHolderForAdapterPosition(2)!!.itemView.performClick()
    }
    awaitFailure(false, R.string.anime_failure_no_source)
    saveShot("09-failure-overlay")
    scenario.onActivity { activity ->
        val panel = activity.findViewById<View>(R.id.animePlaybackFailurePanel)
        val retry = activity.findViewById<View>(R.id.animePlaybackRetry)
        fun centerX(view: View): Float {
            val location = IntArray(2)
            view.getLocationOnScreen(location)
            return location[0] + view.width / 2f
        }
        assertEquals(centerX(panel), centerX(retry), 1f)
        activity.findViewById<View>(R.id.fullScreenButton).performClick()
    }
    awaitFailure(true, R.string.anime_failure_no_source)
    saveShot("15-failure-fullscreen")
    scenario.onActivity { it.findViewById<View>(R.id.animeSwitchSourceButton).performClick() }
    awaitCondition { onMain { sourceSheetOf(it) is PlayerSidePanel && sourceSheetOf(it)?.isShowing == true } }
    scenario.onActivity { sourceSheetOf(it)!!.dismiss() }
    awaitCondition { onMain { sourceSheetOf(it) == null } }
    scenario.onActivity { it.findViewById<View>(R.id.fullScreenButton).performClick() }
    awaitFailure(false, R.string.anime_failure_no_source)

    val before = fixture.networkSiteQueries
    fixture.thirdEpisodeAvailable = true
    scenario.onActivity { it.findViewById<View>(R.id.animePlaybackRetry).performClick() }
    awaitFailure(false, R.string.anime_failure_startup)
    assertTrue(fixture.networkSiteQueries > before)
    assertEquals("star-ep-3", fixture.lastStreamEntryId)
    scenario.onActivity {
        val mediaKey = checkNotNull(AppGraph.videoPlaybackController.requestedMediaKey)
        assertNull(fixture.browseMemory(mediaKey))
    }
    fixture.failAllStreams = false
    scenario.onActivity { it.findViewById<View>(R.id.animePlaybackRetry).performClick() }
    awaitCondition {
        onMain {
            val controller = AppGraph.videoPlaybackController
            controller.activeSession?.episode?.uniqueId == 3 && !controller.isLoading
        }
    }
}
