package com.aiyifan.app.core.data.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.IOException
import java.util.logging.Logger

private const val DEFAULT_REGION = "cn"

data class HttpResponse(
    val code: Int,
    val body: String,
)

interface HttpFetcher {
    suspend fun get(url: String): HttpResponse

    suspend fun postForm(url: String, params: Map<String, String>): HttpResponse =
        throw UnsupportedOperationException("Form POST is not supported")

    suspend fun postJson(url: String, body: String): HttpResponse =
        throw UnsupportedOperationException("JSON POST is not supported")
}

class RemoteConfigResolver(
    private val fetcher: HttpFetcher,
    private val clock: () -> Long = System::currentTimeMillis,
    /** 成功解析的地址在进程内复用，避免每个 API 调用前都重复取配置。 */
    private val successTtlMs: Long = 5 * 60_000L,
    /** 失败只短暂记住，避免一次抖动在长时间内锁死换源能力。 */
    private val failureTtlMs: Long = 30_000L,
) {
    private data class Cached(val baseUrl: String?, val savedAt: Long)
    private val lock = Mutex()
    @Volatile private var cached: Cached? = null

    suspend fun resolveBaseUrl(): String {
        cached?.let { entry ->
            if (clock() - entry.savedAt in 0 until (if (entry.baseUrl != null) successTtlMs else failureTtlMs)) {
                return entry.baseUrl ?: DEFAULT_BASE_URL
            }
        }
        return lock.withLock {
            cached?.let { entry ->
                if (clock() - entry.savedAt in 0 until (if (entry.baseUrl != null) successTtlMs else failureTtlMs)) {
                    return@withLock entry.baseUrl ?: DEFAULT_BASE_URL
                }
            }
            // V1 serves the mainland China catalog by default. The public config currently
            // has no region-specific cn file, so the default config is the cn source.
            val resolved = fetchConfigApi(configUrlFor(DEFAULT_REGION))
            currentCoroutineContext().ensureActive()
            cached = Cached(resolved, clock())
            resolved ?: DEFAULT_BASE_URL
        }
    }


    private fun configUrlFor(region: String): String =
        if (region.equals(DEFAULT_REGION, ignoreCase = true)) DEFAULT_CONFIG_URL
        else "https://dataexbbff.github.io/rawApp${region.uppercase()}.json"

    private suspend fun fetchConfigApi(url: String): String? {
        val response = try {
            fetcher.get(url)
        } catch (error: CancellationException) {
            throw error
        } catch (error: IOException) {
            Logger.getLogger(RemoteConfigResolver::class.java.name)
                .warning("Config request failed: ${error.javaClass.simpleName}")
            return null
        }
        if (response.code !in 200..299) return null
        return runCatching {
            JSONObject(response.body).optString("api").trim()
        }.getOrNull().takeUnless { it.isNullOrBlank() }?.let(::ensureTrailingSlash)
    }

    private fun ensureTrailingSlash(url: String): String =
        if (url.endsWith("/")) url else "$url/"

    companion object {
        private const val DEFAULT_CONFIG_URL = "https://dataexbbff.github.io/rawApp.json"
        private const val DEFAULT_BASE_URL = "https://api.tripdata.app/"
    }
}
