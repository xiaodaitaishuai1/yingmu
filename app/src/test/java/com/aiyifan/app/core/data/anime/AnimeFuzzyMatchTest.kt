package com.aiyifan.app.core.data.anime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimeFuzzyMatchTest {
    @Test
    fun fuzzyTitleRequiresMatchingSeasonAndReleaseYear() {
        val subject = AnimeSubjectNames("天空探险记 第二季", "Sky Adventures Season 2", "2025")
        assertTrue(fuzzyAnimeTitleMatch(subject, "天空探险记 第2季 高清版", "2025"))
        assertFalse(fuzzyAnimeTitleMatch(subject, "天空探险记 第三季 高清版", "2025"))
        assertFalse(fuzzyAnimeTitleMatch(subject, "天空探险记 高清版", "2025"))
        assertFalse(fuzzyAnimeTitleMatch(subject, "Sky Adventures Season 2 HD", "2026"))
        assertFalse(fuzzyAnimeTitleMatch(AnimeSubjectNames("天空探险记", null, "2025"), "天空探险记 高清版", null))
    }
}
