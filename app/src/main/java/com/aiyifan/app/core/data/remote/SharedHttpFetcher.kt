package com.aiyifan.app.core.data.remote

/**
 * 全进程共享的 HTTP 传输层。
 *
 * 存在的理由只有一个：OkHttp 的连接池挂在 client 实例上，
 * 「每个仓库各建一个 fetcher」会让连接复用完全失效——冷启动对同一主机
 * 会重建一次 TCP+TLS（实测 UrlConnection 2 条连接 vs 共享单实例 1 条）。
 *
 * 因此默认参数一律指向这里，而不是各自 new。AppGraph 也通过它取实例，
 * 保证「显式注入」与「用默认值」拿到的是同一个东西。
 *
 * 不做 HTTP 磁盘缓存：上游所有端点都返回 no-cache，且片源地址带时效。
 */
internal object SharedHttpFetcher {
    @Volatile
    private var instance: OkHttpHttpFetcher? = null

    fun get(): OkHttpHttpFetcher = instance ?: synchronized(this) {
        instance ?: OkHttpHttpFetcher.shared().also { instance = it }
    }
}
