package com.aiyifan.app.core.data.anime

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayInputStream
import java.net.URI
import java.net.URLDecoder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class WebAnimeStreamExtractor(private val context: Context) {
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun resolve(page: String, config: JSONObject): AnimeStream? = withContext(Dispatchers.Main.immediate) {
        val rule = config.getJSONObject("matchVideo")
        val matcher = WebAnimeMediaMatcher(rule)
        val headers = rule.optJSONObject("addHeadersToVideo")
        val handler = Handler(Looper.getMainLooper())
        val webView = WebView(context)
        try {
            val userAgent = headers?.text("userAgent") ?: config.text("userAgent")
            webView.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                mediaPlaybackRequiresUserGesture = false
                userAgent?.let { userAgentString = it }
            }
            val cookies = CookieManager.getInstance()
            if (URI(page).host == URI(config.getString("searchUrl").replace("{keyword}", "")).host) {
                rule.text("cookies")?.split(';')?.map(String::trim)?.filter(String::isNotBlank)
                    ?.forEach { cookies.setCookie(page, it) }
            }
            withTimeoutOrNull(18_000) {
                suspendCancellableCoroutine { continuation ->
                    fun offer(candidate: String, requestHeaders: Map<String, String> = emptyMap(), mediaElement: Boolean = false) {
                        val url = matcher.media(candidate, mediaElement || requestHeaders.header("Sec-Fetch-Dest") == "video") ?: return
                        val sameHost = runCatching { URI(url).host == URI(candidate).host }.getOrDefault(false)
                        val mimeType = when {
                            URI(url).path.orEmpty().contains(".m3u8", ignoreCase = true) -> "application/x-mpegURL"
                            URI(url).path.orEmpty().contains(".mpd", ignoreCase = true) -> "application/dash+xml"
                            else -> null
                        }
                        handler.post {
                            if (!continuation.isActive) return@post
                            val referer = headers?.text("referer") ?: requestHeaders.header("Referer") ?: page
                            val agent = userAgent ?: requestHeaders.header("User-Agent")
                            val cookie = cookies.getCookie(url) ?: if (sameHost) requestHeaders.header("Cookie") else null
                            val result = buildMap {
                                put("Referer", referer)
                                agent?.let { put("User-Agent", it) }
                                cookie?.let { put("Cookie", it) }
                                requestHeaders.header("Origin")?.let { put("Origin", it) }
                            }
                            continuation.resume(AnimeStream(url, result, mimeType))
                        }
                    }
                    webView.webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                            webUrl(request.url.toString(), null) == null

                        override fun onReceivedHttpError(
                            view: WebView,
                            request: WebResourceRequest,
                            errorResponse: WebResourceResponse,
                        ) {
                            if (request.isForMainFrame && errorResponse.statusCode == 429 && continuation.isActive) {
                                continuation.resumeWithException(AnimeHttpException(429))
                            }
                        }

                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                            val url = request.url.toString()
                            if (webUrl(url, null) == null) {
                                return WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))
                            }
                            offer(url, request.requestHeaders)
                            return null
                        }

                        override fun onPageFinished(view: WebView, url: String) {
                            val scripts = rule.optBoolean("scanInlineScriptUrls")
                            val dom = rule.optBoolean("scanDomMediaUrls", true)
                            if (!scripts && !dom) return
                            val script = """JSON.stringify([
                                ...($dom ? Array.from(document.querySelectorAll('video, source, iframe'))
                                    .flatMap(e => [e.currentSrc, e.src].filter(Boolean).map(u => [u, e.tagName !== 'IFRAME'])) : []),
                                ...($scripts ? Array.from(document.scripts).filter(e => !e.src)
                                    .flatMap(e => (e.textContent.match(/https?:[^"'\s<>]+/g) || []).map(u => [u, false])) : [])
                            ])"""
                            view.evaluateJavascript(script) { value ->
                                runCatching {
                                    val decoded = JSONTokener(value).nextValue() as String
                                    val urls = JSONArray(decoded)
                                    for (index in 0 until urls.length()) {
                                        val candidate = urls.getJSONArray(index)
                                        offer(candidate.getString(0), mediaElement = candidate.getBoolean(1))
                                    }
                                }
                            }
                        }
                    }
                    offer(page)
                    webView.loadUrl(page)
                }
            }
        } finally {
            webView.stopLoading()
            webView.webViewClient = WebViewClient()
            webView.destroy()
        }
    }

    private fun Map<String, String>.header(name: String) = entries.firstOrNull { it.key.equals(name, true) }?.value
}

internal class WebAnimeMediaMatcher(rule: JSONObject) {
    private val media = Regex(rule.getString("matchVideoUrl"))
    private val nested = rule.text("matchNestedUrl")?.takeIf { rule.optBoolean("enableNestedUrl") }?.let(::Regex)

    fun media(candidate: String, mediaElement: Boolean = false): String? {
        val url = webUrl(candidate, null) ?: return null
        val matched = media.find(url)
        val captured = media.capture(matched, "v")
        if (!captured.isNullOrBlank() && !url.startsWith(captured)) {
            webUrl(captured, null)?.let { return it }
        }
        if (nested?.containsMatchIn(url) == true) {
            val query = URI(url).rawQuery.orEmpty()
            for (parameter in query.split('&')) {
                val value = parameter.substringAfter('=', "")
                val decoded = runCatching { URLDecoder.decode(value, "UTF-8") }.getOrNull() ?: continue
                val target = webUrl(decoded, null) ?: continue
                if (media.containsMatchIn(target)) return target
            }
        }
        if (matched == null) return null
        val path = URI(url).path.orEmpty()
        if (nonMediaExtension.containsMatchIn(path)) return null
        if (captured != null || mediaElement || videoExtension.containsMatchIn(path)) return url
        if (matched.range.first <= url.indexOf("://") && matched.value.length > URI(url).authority.length) return url
        return null
    }

    private companion object {
        val nonMediaExtension = Regex("\\.(?:jpe?g|png|gif|webp|avif|svg|css|js|html?|ts|m4s|vtt)$", RegexOption.IGNORE_CASE)
        val videoExtension = Regex("\\.(?:m3u8|mpd|mp4|mkv|webm|mov|flv|avi|m4v)$", RegexOption.IGNORE_CASE)
    }
}
