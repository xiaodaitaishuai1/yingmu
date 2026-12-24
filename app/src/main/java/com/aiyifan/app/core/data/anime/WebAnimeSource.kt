package com.aiyifan.app.core.data.anime

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

internal data class ProviderHit(
    val id: String, val name: String, val cover: String?, val year: String?, val original: String? = null,
)

internal data class ProviderEpisode(val id: String, val name: String, val number: String?, val channel: String?)
internal data class ProviderTitle(val hit: ProviderHit, val description: String?, val episodes: List<ProviderEpisode>)
internal data class AnimeStream(val url: String, val headers: Map<String, String> = emptyMap(), val mimeType: String? = null)

internal class WebAnimeSource(private val extractor: WebAnimeStreamExtractor) {
    private val gates = ConcurrentHashMap<String, RequestGate>()

    suspend fun search(source: AnimeSourceConfig, keyword: String): List<ProviderHit> {
        val url = WebAnimeRules.searchUrl(source.search, keyword) ?: return emptyList()
        val response = read(source, url)
        return WebAnimeRules.hits(response.body(), response.url().toString(), source.search)
            .map { ProviderHit(it.url, it.name, it.cover, null) }
    }

    suspend fun title(source: AnimeSourceConfig, id: String, hint: ProviderHit? = null): ProviderTitle {
        val url = webUrl(id, null) ?: throw AnimeSourceUnavailable()
        val response = read(source, url)
        val base = response.url().toString()
        val doc = response.parse()
        fun meta(property: String) = doc.selectFirst("meta[property=$property]")?.attr("content")?.takeIf(String::isNotBlank)
        val name = meta("og:title") ?: doc.selectFirst("h1")?.text()?.takeIf(String::isNotBlank)
            ?: hint?.name ?: doc.title().takeIf(String::isNotBlank) ?: throw AnimeSourceUnavailable()
        val cover = meta("og:image")?.let { webUrl(it, base) } ?: hint?.cover
        val releaseYear = meta("video:release_date")?.let(::year)
            ?: doc.select("a[href*=year], a[href*=yearch], [itemprop=datePublished]")
                .firstNotNullOfOrNull { node -> year(node.attr("content").ifBlank { node.text() }.trim()) }
        val episodes = WebAnimeRules.episodes(doc, base, source.search).map {
            ProviderEpisode(it.url, it.name, it.number, it.channel)
        }
        return ProviderTitle(
            ProviderHit(id, name, cover, releaseYear ?: hint?.year, hint?.name),
            meta("og:description") ?: doc.selectFirst("meta[name=description]")?.attr("content"),
            episodes,
        )
    }

    suspend fun stream(source: AnimeSourceConfig, episode: ProviderEpisode): AnimeStream? {
        val url = webUrl(episode.id, null) ?: throw AnimeSourceUnavailable()
        return extractor.resolve(url, source.search)
    }

    private suspend fun read(source: AnimeSourceConfig, url: String) = withContext(Dispatchers.IO) {
        val gate = gates.getOrPut(source.id) { RequestGate() }
        gate.lock.withLock {
            val interval = source.search.optLong("requestInterval").coerceIn(0, 15_000)
            gate.lastRequest?.let {
                val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - it)
                delay((interval - elapsed).coerceAtLeast(0))
            }
            gate.lastRequest = System.nanoTime()
            val match = source.search.getJSONObject("matchVideo")
            val connection = Jsoup.connect(url).ignoreContentType(true).timeout(12_000)
                .maxBodySize(4 * 1024 * 1024)
            source.search.text("userAgent")?.let(connection::userAgent)
            if (URI(url).host == URI(source.search.getString("searchUrl").replace("{keyword}", "")).host) {
                match.text("cookies")?.let { connection.header("Cookie", it) }
            }
            connection.execute().also {
                if (webUrl(it.url().toString(), null) == null) throw AnimeSourceUnavailable()
            }
        }
    }

    private class RequestGate(val lock: Mutex = Mutex(), var lastRequest: Long? = null)
}
