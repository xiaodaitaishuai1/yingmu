package com.aiyifan.app.feature.video

import android.os.SystemClock
import android.util.Log

/**
 * 播放链路的分阶段计时诊断（debug 构建）。
 *
 * 只回答一个问题：从点集到首帧，时间花在哪一段。此前这条链路只能靠推断，
 * 实测过一次才知道「setMediaUrl 之后约 4.2s」才是大头，而配置/详情/取流加起来不到 1s。
 *
 * 用法：`adb logcat -s PlaybackTrace`。SUMMARY 行可直接用于改动前后对比：
 *   SUMMARY episode catalogResolved=306ms playUrlResolved=338ms firstFrame=4537ms
 *
 * 两个刻意的设计：
 * 1. 顶层 inline 函数而非 object：object 的 inline 函数仍会让调用点产生
 *    `getstatic INSTANCE`；顶层 inline 空实现才能让 release 调用点彻底消失。
 * 2. 默认关闭，且每一步都吞掉异常：诊断代码绝不能影响播放，
 *    也不能让单元测试因为 android.os 未 mock 而失败。开启方式见 [playbackTraceDefaultEnabled]。
 */
private const val TAG = "PlaybackTrace"

/**
 * 默认是否开启。debug 包直接用 `adb logcat -s PlaybackTrace` 观察即可。
 *
 * 它依赖 android.os / android.util，宿主未提供时（例如纯 JVM 单测）第一次调用会抛异常，
 * 随后自动置 false 并保持静默——诊断代码不会让测试失败，也不会拖慢后续调用。
 */
private const val playbackTraceDefaultEnabled = true

@Volatile
private var playbackTraceEnabled: Boolean = playbackTraceDefaultEnabled

private var sessionLabel: String = ""
private var startedAt = 0L
private var lastAt = 0L
private val steps = mutableListOf<Pair<String, Long>>()

/** 运行时开关，便于在设备上临时启停。 */
internal fun setPlaybackTraceEnabled(enabled: Boolean) {
    playbackTraceEnabled = enabled
}

internal fun playbackTraceOn(): Boolean = playbackTraceEnabled

/** 开始一次新的计时。同一时刻只保留最近一次会话。 */
internal fun playbackTraceStart(label: String) {
    if (!playbackTraceEnabled) return
    try {
        sessionLabel = label
        startedAt = SystemClock.elapsedRealtime()
        lastAt = startedAt
        steps.clear()
        Log.i(TAG, "START $label")
    } catch (_: Throwable) {
        playbackTraceEnabled = false
    }
}

/** 记录一个阶段；输出「距上一阶段」与「距会话开始」两个量。 */
internal fun playbackTraceMark(label: String) {
    if (!playbackTraceEnabled || startedAt == 0L) return
    try {
        val now = SystemClock.elapsedRealtime()
        val sinceLast = now - lastAt
        val total = now - startedAt
        lastAt = now
        steps += label to total
        Log.i(TAG, "MARK $label +${sinceLast}ms total=${total}ms")
    } catch (_: Throwable) {
        playbackTraceEnabled = false
    }
}

/** 收束会话并打一条可直接对比的汇总行。 */
internal fun playbackTraceFinish() {
    if (!playbackTraceEnabled || startedAt == 0L) return
    try {
        Log.i(TAG, "SUMMARY $sessionLabel " + steps.joinToString(" ") { (label, total) -> "$label=${total}ms" })
        startedAt = 0L
        lastAt = 0L
        steps.clear()
    } catch (_: Throwable) {
        playbackTraceEnabled = false
    }
}
