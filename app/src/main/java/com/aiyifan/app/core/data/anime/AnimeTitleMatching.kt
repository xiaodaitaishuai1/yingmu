package com.aiyifan.app.core.data.anime

import kotlin.math.abs

private val explicitSeason = Regex(
    "第\\s*([\\d一二三四五六七八九十]+)\\s*[季期]|\\bseason\\s*(\\d+)\\b",
    RegexOption.IGNORE_CASE,
)

private fun seasonNumber(match: MatchResult): String {
    val raw = match.groupValues[1].ifEmpty { match.groupValues[2] }
    raw.toIntOrNull()?.let { return it.toString() }
    val digits = "零一二三四五六七八九"
    val chinese = raw.split('十', limit = 2)
    if (chinese.size == 2) {
        val tens = if (chinese[0].isEmpty()) 1 else digits.indexOf(chinese[0])
        val units = if (chinese[1].isEmpty()) 0 else digits.indexOf(chinese[1])
        if (tens > 0 && units >= 0) return (tens * 10 + units).toString()
    }
    val digit = digits.indexOf(raw)
    return if (raw.length == 1 && digit >= 0) digit.toString() else raw
}

private fun animeSeasonNumbers(title: String): Set<String> =
    explicitSeason.findAll(title.normalizedTitle()).map(::seasonNumber).toSet()

internal fun exactAnimeName(names: AnimeSubjectNames, hit: ProviderHit): Boolean =
    SourceTitle(1, hit.name, hit.original, hit.year).hasMatchingName(names)

internal fun similarAnimeHitName(names: AnimeSubjectNames, hit: ProviderHit): Boolean =
    names.queries.any { name ->
        listOfNotNull(hit.name, hit.original).any { candidate -> similarAnimeNames(name, candidate) }
    }

internal fun sameAnimeSeason(names: AnimeSubjectNames, hit: ProviderHit): Boolean {
    if (names.year != null && hit.year != null) return names.year == hit.year
    val seasons = listOfNotNull(hit.name, hit.original).mapNotNull { explicitSeason.find(it)?.value }
    return names.queries.any { query -> explicitSeason.find(query)?.value in seasons }
}

internal fun fuzzyAnimeTitleMatch(subject: AnimeSubjectNames, candidate: String, year: String?): Boolean {
    val expectedSeasons = subject.queries.flatMap(::animeSeasonNumbers).toSet()
    val seasons = animeSeasonNumbers(candidate)
    if (expectedSeasons != seasons) return false
    val datesAgree = if (subject.year != null && year != null) subject.year == year else seasons.isNotEmpty()
    return datesAgree && subject.queries.any { similarAnimeNames(it, candidate) }
}

private fun similarAnimeNames(subject: String, candidate: String): Boolean {
    fun normalized(title: String): String =
        explicitSeason.replace(title.normalizedTitle()) { "season" + seasonNumber(it) }
            .filter(Char::isLetterOrDigit)
    val expected = normalized(subject)
    val actual = normalized(candidate)
    if (expected.isEmpty() || actual.isEmpty()) return false
    if (actual.contains(expected)) return true
    val length = maxOf(expected.length, actual.length)
    val limit = length / 5
    if (length > 256 || abs(expected.length - actual.length) > limit) return false

    val distance = IntArray(actual.length + 1) { it }
    expected.forEachIndexed { row, expectedChar ->
        var diagonal = distance[0]
        distance[0] = row + 1
        actual.forEachIndexed { column, actualChar ->
            val before = distance[column + 1]
            distance[column + 1] = minOf(
                before + 1,
                distance[column] + 1,
                diagonal + if (expectedChar == actualChar) 0 else 1,
            )
            diagonal = before
        }
    }
    return distance.last() <= limit
}
