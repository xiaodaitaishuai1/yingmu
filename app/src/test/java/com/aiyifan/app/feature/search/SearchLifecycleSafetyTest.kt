package com.aiyifan.app.feature.search

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchLifecycleSafetyTest {

    @Test
    fun `suggestion and search requests propagate cancellation`() {
        val activity = searchSource("SearchActivity.kt")
        assertTrue(activity.contains("searchSuggestions(keyword)"))
        assertTrue(activity.contains("if (error is CancellationException) throw error"))
        val model = searchSource("SearchViewModel.kt")
        assertTrue(model.contains("searchVideos(keyword)"))
        assertTrue(model.contains("catch (error: CancellationException) {"))
        assertTrue(model.contains("ensureActive()"))
    }

    private fun searchSource(name: String): String = sequenceOf(
        File("src/main/java/com/aiyifan/app/feature/search/$name"),
        File("app/src/main/java/com/aiyifan/app/feature/search/$name"),
    ).first(File::isFile).readText()
}
