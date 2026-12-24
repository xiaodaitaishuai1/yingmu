package com.aiyifan.app.feature.video

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoPlayerLifecycleSafetyTest {

    @Test
    fun `detail and playback requests propagate cancellation`() {
        val source = videoPlayerSource()

        val detailRequest = source.substringAfter("val loadedDetail = try {")
            .substringBefore("val history = try {")
        assertTrue(detailRequest.contains("getVideoDetail(mediaKey)"))
        assertTrue(Regex("catch \\(error: CancellationException\\) \\{\\s*throw error").containsMatchIn(detailRequest))
        val playbackRequest = source.substringAfter("private fun loadEpisodePlayback(")
            .substringBefore("private fun handleEpisodeResult(")
        assertTrue(playbackRequest.contains("playbackController.loadEpisode(detail, episode, resumePositionMs, preferredAnimeSite,"))
        assertTrue(playbackRequest.contains("playbackController.switchAnimeLine(detail, episode, line, resumePositionMs)"))
        assertFalse(playbackRequest.contains("catch"))
    }

    @Test
    fun `picture in picture prepares a player only layout before entering`() {
        val source = videoPlayerSource()

        val entry = source.substringAfter("private fun enterSystemPictureInPicture(): Boolean")
            .substringBefore("private fun showFloatingPresentation()")
        assertTrue(entry.indexOf("preparePictureInPictureLayout()") >= 0)
        assertTrue(entry.indexOf("preparePictureInPictureLayout()") < entry.indexOf("enterPictureInPictureMode("))
        assertTrue(entry.contains("if (!entered) restorePictureInPictureLayout()"))
    }

    private fun videoPlayerSource(): String = sequenceOf(
        File("src/main/java/com/aiyifan/app/feature/video/VideoPlayerActivity.kt"),
        File("app/src/main/java/com/aiyifan/app/feature/video/VideoPlayerActivity.kt"),
    ).first(File::isFile).readText()
}
