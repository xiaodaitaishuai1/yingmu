package com.aiyifan.app.feature.video

import java.util.Locale

internal object SeriesSkipLabels {
    fun duration(seconds: Long): String =
        String.format(Locale.US, "%02d:%02d", seconds / 60L, seconds % 60L)

    data class Track(val introMs: Long, val mainMs: Long, val outroMs: Long)

    fun track(
        durationMs: Long,
        defaultIntro: Long?,
        defaultOutro: Long?,
        times: SeriesSkipTimes,
    ): Track? {
        if (durationMs <= 0L) return null
        val episode = AutoSkipPolicy.episodeTimes(durationMs, defaultIntro, defaultOutro, times)
        val start = episode.introMs
        val end = episode.outroStartMs ?: durationMs
        return Track(start, end - start, durationMs - end)
    }
}
