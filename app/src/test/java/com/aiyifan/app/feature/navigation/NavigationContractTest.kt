package com.aiyifan.app.feature.navigation

import com.aiyifan.app.core.data.remote.NavigationTag
import com.aiyifan.app.core.model.VideoSummary
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationContractTest {
    @Test
    fun `region and language are independent applied filters`() {
        val genre = NavigationTag("19", "喜剧", 1, 1, "")
        val region = NavigationTag("6", "欧美", 1, 2, "")
        val video = VideoSummary("film", title = "Film", coverUrl = "", videoType = 1,
            area = "欧美", language = "英语", releaseDate = "2026-02-01", score = "8.5")
        val filters = VideoFilters(tags = listOf(genre), year = 2026, minimumScore = 8,
            region = "欧美", language = "英语")

        assertTrue(filters.matches(video))
        assertFalse(filters.matches(video.copy(area = "英国")))
        assertFalse(filters.matches(video.copy(language = "国语")))
        assertFalse(filters.matches(video.copy(language = null)))
        assertFalse(filters.matches(video.copy(score = "7.9")))
        assertFalse(filters.matches(video.copy(releaseDate = "2025-12-31")))
        assertEquals(5, filters.activeFilterCount(VideoFilters()))
        assertEquals(2, VideoFilters(tags = listOf(genre, region)).activeFilterCount(VideoFilters()))
        assertEquals(0, VideoFilters(tags = listOf(genre)).activeFilterCount(VideoFilters(tags = listOf(genre))))
    }

    @Test
    fun `navigation activity loads scoped categories and opens the selected results`() {
        val source = sourceFile("src/main/java/com/aiyifan/app/feature/navigation/NavigationActivity.kt").readText()

        assertTrue(source.contains("repository.loadChannels(requiredChannelId)"))
        assertTrue(source.contains("NavigationResultsActivity.intent(this, channel, channel.tags[index])"))
        assertTrue(source.contains("finish()"))
    }

    @Test
    fun `navigation layout exposes category list and retry state`() {
        val layout = sourceFile("src/main/res/layout/activity_navigation.xml").readText()

        assertTrue(layout.contains("@+id/navigationRecycler"))
        assertTrue(layout.contains("@+id/navigationEmptyState"))
        assertTrue(layout.contains("@layout/view_content_status"))
    }

    @Test
    fun `navigation handles empty categories and is registered as an internal activity`() {
        val source = sourceFile("src/main/java/com/aiyifan/app/feature/navigation/NavigationActivity.kt").readText()
        val manifest = sourceFile("src/mobile/AndroidManifest.xml").readText()

        assertTrue(source.contains("channels.isEmpty()"))
        assertTrue(source.contains("onAction = ::loadCategories"))
        assertTrue(manifest.contains(".feature.navigation.NavigationActivity"))
    }

    private fun sourceFile(path: String): File = sequenceOf(File(path), File("app/$path")).first(File::isFile)
}
