package com.aiyifan.app.core.media

import java.net.URI
import kotlin.math.abs

internal data class HlsAdRange(val startUs: Long, val endUs: Long)

internal data class HlsAdTimeline(val originalDurationUs: Long, val ads: List<HlsAdRange>) {
    val originalDurationMs: Long get() = originalDurationUs / 1000
    private val cleanDurationMs: Long get() = (originalDurationUs - ads.sumOf { it.endUs - it.startUs }) / 1000

    fun resume(positionMs: Long, savedDurationMs: Long): Long {
        if (savedDurationMs <= 0 ||
            abs(savedDurationMs - originalDurationMs) > 1000 ||
            abs(savedDurationMs - originalDurationMs) >= abs(savedDurationMs - cleanDurationMs)
        ) return positionMs
        val positionUs = positionMs.coerceIn(0, originalDurationMs) * 1000
        val removedUs = ads.sumOf { (positionUs - it.startUs).coerceIn(0, it.endUs - it.startUs) }
        // Round up inside the ad so a fractional-millisecond join lands on the next segment.
        val roundUpUs = if (ads.any { positionUs in it.startUs until it.endUs }) 999L else 0L
        return (positionUs - removedUs + roundUpUs) / 1000
    }
}

internal object HlsAdFilter {
    // Keep earlier versions available for downloads that omit physical segments.
    const val VERSION = 1
    private const val DISCONTINUITY = "#EXT-X-DISCONTINUITY"
    private const val AD_MARKER = "# ppvod-ad-injected v1"
    private const val END = "#EXT-X-ENDLIST"
    private val durationPattern = Regex("""#EXTINF:(\d{1,4}(?:\.\d{1,6})?),.*""")
    private val globalTag = Regex("""#EXT-X-(?:VERSION|TARGETDURATION|MEDIA-SEQUENCE):\d+|#EXT-X-PLAYLIST-TYPE:VOD""")
    private val knownAd = listOf(
        "d057f5022e44233d5f8649896dbe99b9.ts" to 6_633_333L,
        "1661e54c8fbe25943e6f5af3c2e41b58.ts" to 3_333_333L,
        "011bf9b14e7178dc43135fbad46daea8.ts" to 4_800_000L,
        "472abf75d651cd7135745fb6159da17c.ts" to 1_700_000L,
    )

    internal data class Result(val playlist: String, val timeline: HlsAdTimeline)

    private data class Segment(
        val uri: URI,
        val startUs: Long,
        val durationUs: Long,
        val openingLine: Int?,
        val markerLine: Int?,
    ) {
        val directory: URI get() = uri.resolve(".")
        val filename: String get() = uri.path.substringAfterLast('/')
    }

    fun filter(uri: URI, playlist: String, version: Int = VERSION): Result? {
        if (version != 1) return null
        val lines = playlist.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
        if (lines.firstOrNull() != "#EXTM3U" || lines.lastOrNull() != END) return null
        val segments = readSegments(uri, lines) ?: return null
        val boundaries = segments.indices.filter { segments[it].openingLine != null }
        val candidates = boundaries.zipWithNext().filter { (start, end) ->
            start > 0 && isAd(segments, start, end)
        }
        if (candidates.isEmpty() || candidates.zipWithNext().any { (left, right) -> left.second >= right.first }) return null

        val removed = BooleanArray(lines.size)
        val ranges = candidates.map { (start, end) ->
            val first = segments[start]
            val next = segments[end]
            // Retain the closing discontinuity to reinitialize timestamps at the join.
            for (line in requireNotNull(first.openingLine) until requireNotNull(next.openingLine)) removed[line] = true
            first.markerLine?.let { removed[it] = true }
            HlsAdRange(first.startUs, next.startUs)
        }
        val last = segments.last()
        return Result(
            lines.filterIndexed { index, _ -> !removed[index] }.joinToString("\n", postfix = "\n"),
            HlsAdTimeline(last.startUs + last.durationUs, ranges),
        )
    }

    private fun isAd(segments: List<Segment>, start: Int, end: Int): Boolean {
        val first = segments[start]
        val block = segments.subList(start, end)
        if (block.map { it.filename to it.durationUs } == knownAd) return true
        if (first.markerLine != first.openingLine?.minus(1) || first.markerLine == null) return false
        val contentDirectory = segments[start - 1].directory
        return contentDirectory == segments[end].directory && first.directory != contentDirectory &&
            block.all { it.directory == first.directory }
    }

    private fun readSegments(uri: URI, lines: List<String>): List<Segment>? {
        val segments = mutableListOf<Segment>()
        var offsetUs = 0L
        var index = 1
        var opening: Int? = null
        var marker: Int? = null
        while (index < lines.lastIndex) {
            val line = lines[index]
            when {
                line == AD_MARKER && opening == null && marker == null -> marker = index
                line == DISCONTINUITY && opening == null -> opening = index
                globalTag.matches(line) && segments.isEmpty() && opening == null && marker == null -> Unit
                line.startsWith("#EXTINF:") -> {
                    val duration = durationPattern.matchEntire(line)?.groupValues?.get(1)?.toBigDecimal()
                        ?.movePointRight(6)?.toLong() ?: return null
                    if (duration <= 0 || index + 1 >= lines.lastIndex) return null
                    val address = runCatching { uri.resolve(lines[index + 1]) }.getOrNull() ?: return null
                    if (address.scheme !in listOf("https", "http") || address.host == null ||
                        address.rawUserInfo != null || !address.path.orEmpty().endsWith(".ts", ignoreCase = true) ||
                        lines[index + 1].startsWith('#') || marker != null && opening != index - 1
                    ) return null
                    segments += Segment(address, offsetUs, duration, opening, marker)
                    offsetUs += duration
                    opening = null
                    marker = null
                    index++
                }
                else -> return null
            }
            index++
        }
        return segments.takeIf { opening == null && marker == null }
    }
}
