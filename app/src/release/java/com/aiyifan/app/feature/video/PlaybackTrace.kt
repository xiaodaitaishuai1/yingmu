package com.aiyifan.app.feature.video

/**
 * release 构建的空实现。
 *
 * 全部是顶层 inline 空函数：调用点会被内联成空语句并消除，
 * 不产生 `getstatic`、不引用任何类。已用 javap 核对 release 产物中
 * `VideoPlaybackController` / `VideoPlayerActivity` 的 PlaybackTrace 引用为 0。
 *
 * 不要在这里加日志、状态或任何非空逻辑——那会让 release 也带上诊断代码。
 */
internal inline fun playbackTraceOn(): Boolean = false

internal inline fun playbackTraceStart(label: String) = Unit

internal inline fun playbackTraceMark(label: String) = Unit

internal inline fun playbackTraceFinish() = Unit
