package com.aiyifan.app.core.data.remote

import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 连接复用只有在「全 App 是同一个实例」时才成立。
 *
 * 这条契约的失效方式很隐蔽：仓库各建一个 fetcher，功能全部正常，
 * 只是每次冷启动对同一主机重建一次 TCP+TLS。实测过差距是 2 条连接 vs 1 条。
 * 所以用测试把「默认值指向共享实例」这件事钉死。
 */
class SharedHttpFetcherTest {

    @Test
    fun `shared fetcher is a single instance`() {
        val first = SharedHttpFetcher.get()
        val second = SharedHttpFetcher.get()
        assertSame("两次取用必须是同一个 client，否则连接池会分裂", first, second)
    }

    @Test
    fun `repository defaults reuse the shared fetcher instead of creating their own`() {
        val shared = SharedHttpFetcher.get()
        // 不传 fetcher 时，仓库内部拿到的必须是同一个实例。
        // 这里通过反射读私有字段，因为默认参数本身不可见；
        // 断言的是「默认值没有各建一个」这个行为，不是实现细节。
        val repository = RemoteCatalogRepository()
        assertSame(shared, repository.fetcherForTest())
        assertSame(shared, repository.configResolverFetcherForTest())
    }

    @Test
    fun `navigation repository defaults reuse the shared fetcher`() {
        val shared = SharedHttpFetcher.get()
        val navigation = ChannelNavigationRepository()
        assertSame(shared, navigation.fetcherForTest())
    }

    @Test
    fun `no production code constructs a UrlConnection fetcher any more`() {
        // 该类已删除；这里防止有人重新引入一条不复用连接的传输路径。
        val removed = runCatching {
            Class.forName("com.aiyifan.app.core.data.remote.UrlConnectionHttpFetcher")
        }
        assertTrue("UrlConnectionHttpFetcher 应已删除", removed.isFailure)
    }

    private fun RemoteCatalogRepository.fetcherForTest(): Any? = privateField("fetcher")
    private fun RemoteCatalogRepository.configResolverFetcherForTest(): Any? =
        (privateField("configResolver") as? RemoteConfigResolver)?.privateField("fetcher")
    private fun ChannelNavigationRepository.fetcherForTest(): Any? = privateField("fetcher")

    private fun Any.privateField(name: String): Any? =
        javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this)

    private fun RemoteConfigResolver.privateField(name: String): Any? =
        javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this)
}
