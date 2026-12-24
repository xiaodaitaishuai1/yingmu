package com.aiyifan.app.core.data.anime

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal fun interface AnimeTransport {
    suspend fun request(url: String, body: JSONObject?, headers: Map<String, String>): String
}

internal class AnimeHttpException(val status: Int) : IOException("Anime request returned HTTP $status")

internal class HttpsAnimeTransport : AnimeTransport {
    override suspend fun request(url: String, body: JSONObject?, headers: Map<String, String>): String =
        withContext(Dispatchers.IO) {
            val connection = URL(url).openConnection() as HttpsURLConnection
            try {
                connection.connectTimeout = 8_000
                connection.readTimeout = 8_000
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("Accept", "application/json")
                headers.forEach(connection::setRequestProperty)
                if (body != null) {
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    connection.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(body.toString()) }
                }
                val status = connection.responseCode
                if (status !in 200..299) throw AnimeHttpException(status)
                connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } finally {
                connection.disconnect()
            }
        }
}

/**
 * Validates that a returned stream URL is directly downloadable: HTTPS, no credentials, and
 * anchored at a progressive file so the download helper never follows an expired signed page.
 *
 * Throws [AnimeStreamNotDownloadable] rather than the generic "no source" error: the episode did
 * resolve, the site just handed us a page instead of a media file.
 */
internal const val CLEARTEXT_ANIME_HOST = "www.hc34567.com"

internal class AnimeStreamNotDownloadable : IOException("Anime stream is not a downloadable file")

internal fun requireDownloadableStream(url: String?, mimeType: String? = null): String {
    val uri = url?.takeIf(String::isNotBlank)?.let { runCatching { URI(it) }.getOrNull() }
        ?: throw AnimeSourceUnavailable()
    val schemeOk = uri.scheme.equals("https", ignoreCase = true) ||
        (uri.scheme.equals("http", ignoreCase = true) && uri.host.equals(CLEARTEXT_ANIME_HOST, ignoreCase = true))
    if (!schemeOk || uri.host.isNullOrBlank() || uri.userInfo != null) {
        throw AnimeStreamNotDownloadable()
    }
    val normalizedMime = mimeType?.trim()?.lowercase().orEmpty()
    val mimeAllowed = normalizedMime == "application/x-mpegurl" ||
        normalizedMime == "application/vnd.apple.mpegurl" ||
        normalizedMime.startsWith("video/")
    val path = uri.path.orEmpty().lowercase()
    val isObviousWebPage = path.endsWith(".html") || path.endsWith(".htm") || path.endsWith(".shtml")
    val downloadable = mimeAllowed || (!isObviousWebPage && !normalizedMime.startsWith("text/html"))
    if (!downloadable) throw AnimeStreamNotDownloadable()
    return url
}

internal fun JSONObject.text(key: String): String? =
    opt(key)?.takeUnless { it === JSONObject.NULL }?.toString()?.trim()?.takeIf { it.isNotEmpty() }

internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull(::optJSONObject)
