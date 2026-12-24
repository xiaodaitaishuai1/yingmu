package com.aiyifan.app.feature.video

/**
 * 播放缓冲参数。
 *
 * 默认值与 Media3 1.4.1 保持一致。这不是「没做优化」，而是实测结论：
 * 把起播门槛从 2.5s 降到 1.0s 甚至 0，首帧没有任何改善——
 * 首帧等的是解码器初始化与首段解码，不是「已缓冲够不够久」。
 * 详见 [播放缓冲参数与首帧耗时验证](../../../../docs/validation/playback-buffer-decision.md)。
 *
 * 保留这个类型是为了两件事：
 * 1. 把缓冲参数从构建播放器的代码里拆出来，便于单测锁定取值范围；
 * 2. 将来若要做「按网络分级」（例如弱网才降低门槛），有注入点。
 * 改默认值前请先看上面那份验证记录，并在真机上复测。
 */
internal data class PlaybackBufferPolicy(
    val minBufferMs: Int = 50_000,
    val maxBufferMs: Int = 50_000,
    val bufferForPlaybackMs: Int = 2_500,
    val bufferForPlaybackAfterRebufferMs: Int = 5_000,
    val prioritizeTimeOverSizeThresholds: Boolean = false,
) {
    init {
        require(minBufferMs >= 0 && maxBufferMs > 0) { "缓冲区间必须为正" }
        require(minBufferMs <= maxBufferMs) { "最小缓冲不得超过最大缓冲" }
        require(bufferForPlaybackMs in 0..minBufferMs) { "起播门槛不得超过最小缓冲" }
        require(bufferForPlaybackAfterRebufferMs in 0..minBufferMs) { "重缓冲门槛不得超过最小缓冲" }
    }

    companion object {
        /** Media3 1.4.1 的默认值。默认策略即采用它。 */
        val Media3Default = PlaybackBufferPolicy()
    }
}
