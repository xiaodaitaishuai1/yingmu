package com.aiyifan.app.core.download

/**
 * 刷新去抖：把短时间内多次请求合并成一次实际扫描。
 *
 * 背景（实测）：批量下载 26 集时，每入队一集都会触发
 * `DownloadManager.Listener.onDownloadChanged` → `refresh()`，
 * 而每次 refresh 都要全量扫描 DownloadIndex（O(N)）并重建整张任务列表。
 * 26 集就是 26 次并发全量扫描，100 集是 100 次——累计 O(N²)。
 *
 * 约束：**不能延后可见性**。下载状态必须始终可见、不跳动。
 * 所以这里不是定时去抖，而是「合并同一次事件循环内的请求」：
 * 已经有刷新在跑时，只记一个"待补一次"，等它结束立刻补跑，
 * 不会把状态推迟到下一个定时窗口。
 */
internal class RefreshCoalescer {
    private var running = false
    private var pending = false

    /** 返回 true 表示调用方应当真的执行一次刷新。 */
    @Synchronized
    fun begin(): Boolean {
        if (running) {
            pending = true
            return false
        }
        running = true
        return true
    }

    /** 返回 true 表示期间有请求被合并，调用方应立刻再跑一次。 */
    @Synchronized
    fun finish(): Boolean {
        running = false
        if (pending) {
            pending = false
            running = true
            return true
        }
        return false
    }
}
