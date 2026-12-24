package com.aiyifan.app.core.data

import com.aiyifan.app.core.model.VideoSummary

data class HomeVideoPage(
    val videos: List<VideoSummary>,
    val hasMore: Boolean,
    val banners: List<VideoSummary> = emptyList(),
)

internal fun VideoSummary.withReleaseDate(dates: Map<String, String>): VideoSummary =
    dates[mediaKey]?.takeIf { releaseDate.isNullOrBlank() }?.let { copy(releaseDate = it) } ?: this
