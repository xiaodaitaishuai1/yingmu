package com.aiyifan.app.core.data.anime

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

internal class XifanSource(
    private val transport: AnimeTransport,
    private val apiKey: suspend () -> String?,
    private val requestIntervalMs: Long = 1_000,
) {
    private data class MatchedTitle(val lines: List<JSONObject>, val matchedAt: Long, val revision: Long)

    private val requestLock = Mutex()
    private val matchLock = Mutex()
    private val matchRevision = AtomicLong()
    private val matchedTitles = object : LinkedHashMap<AnimeSubjectNames, MatchedTitle>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<AnimeSubjectNames, MatchedTitle>?) =
            size > MAX_MATCHED_TITLES
    }
    private var lastRequest: Long? = null

    fun invalidateMatches() {
        matchRevision.incrementAndGet()
    }

    suspend fun titles(query: String): List<ProviderHit> =
        search(query, exhaustive = false).orEmpty().mapNotNull { row ->
            val title = row.toSourceTitle() ?: return@mapNotNull null
            ProviderHit(title.id.toString(), title.title ?: title.original ?: return@mapNotNull null,
                row.text("cover_url"), title.year, title.original)
        }

    suspend fun title(id: Int): ProviderTitle {
        val payload = detail(id)
        val row = payload.getJSONObject("anime")
        val title = row.toSourceTitle()?.takeIf { it.id == id } ?: throw AnimeSourceUnavailable()
        val episodes = payload.getJSONArray("sources").objects().flatMap { line ->
            val name = line.text("name") ?: return@flatMap emptyList()
            line.getJSONArray("episodes").objects().mapNotNull { item ->
                val number = item.text("episode_number") ?: return@mapNotNull null
                val episodeId = item.optInt("id").takeIf { it > 0 } ?: return@mapNotNull null
                if (item.text("kind") !in setOf("main", "movie")) return@mapNotNull null
                ProviderEpisode(episodeId.toString(), item.text("title") ?: "第 $number 集", number, name)
            }
        }
        return ProviderTitle(
            ProviderHit(id.toString(), title.title ?: title.original ?: throw AnimeSourceUnavailable(),
                row.text("cover_url"), title.year, title.original),
            row.text("description"),
            episodes,
        )
    }

    suspend fun stream(episode: ProviderEpisode): AnimeStream? {
        val channel = episode.channel ?: return null
        return stream(episode.id.toInt(), channel)?.let { AnimeStream(it) }
    }

    suspend fun play(subject: AnimeSubjectNames, number: String): String? {
        var lineError: Exception? = null
        for (episode in matchEpisodes(subject, number)) {
            try {
                stream(episode)?.let { return it.url }
            } catch (error: AnimeHttpException) {
                if (error.status !in 500..599 && error.status != 404 && error.status != 410) throw error
                lineError = error
            } catch (error: JSONException) {
                lineError = error
            }
        }
        lineError?.let { throw it }
        return null
    }

    suspend fun matchEpisodes(subject: AnimeSubjectNames, number: String): List<ProviderEpisode> {
        if (subject.year == null || subject.queries.isEmpty()) return emptyList()
        val lines = matchLock.withLock {
            val revision = matchRevision.get()
            val cached = matchedTitles[subject]
            if (cached != null && cached.revision == revision &&
                elapsedMs(cached.matchedAt, System.nanoTime()) < MATCH_TTL_MS
            ) {
                cached.lines
            } else {
                matchLines(subject)?.also { matchedTitles[subject] = MatchedTitle(it, System.nanoTime(), revision) }
            }
        }.orEmpty()
        return lines.mapNotNull { line ->
            val name = line.text("name") ?: return@mapNotNull null
            val episodes = line.getJSONArray("episodes").objects().mapNotNull { item ->
                val id = item.optInt("id").takeIf { it > 0 } ?: return@mapNotNull null
                SourceEpisode(id, item.text("episode_number"), item.text("kind"))
            }
            val match = matchSourceEpisode(number, episodes) ?: return@mapNotNull null
            ProviderEpisode(match.id.toString(), "", match.number, name)
        }
    }

    private suspend fun matchLines(subject: AnimeSubjectNames): List<JSONObject>? {
        val matches = linkedMapOf<Int, Pair<SourceTitle, JSONObject>>()
        val seen = mutableSetOf<Int>()
        for (query in subject.queries) {
            val rows = search(query) ?: return null
            for (row in rows) {
                val hit = row.toSourceTitle() ?: continue
                if (!hit.hasMatchingName(subject) || !seen.add(hit.id)) continue
                if (hit.year != null && hit.year != subject.year) continue
                val detail = detail(hit.id)
                val item = detail.getJSONObject("anime").toSourceTitle() ?: continue
                if (item.id == hit.id && item.year == subject.year && item.hasMatchingName(subject)) {
                    matches[item.id] = item to detail
                    if (matches.size > 1) return null
                }
            }
        }
        val selected = matchSourceTitle(subject, matches.values.map { it.first }) ?: return null
        return matches.getValue(selected.id).second.getJSONArray("sources").objects()
    }

    private suspend fun search(query: String, exhaustive: Boolean = true): List<JSONObject>? {
        val results = mutableListOf<JSONObject>()
        var page = 1
        do {
            val body = JSONObject()
                .put("search_term", query).put("page_number", page++).put("items_per_page", PAGE_SIZE)
                .put("sort_by", "bangumi_score").put("sort_order", "desc").put("filter_only_published", true)
            val rows = JSONArray(post("/rest/v1/rpc/search_animes", body))
            results += rows.objects()
            if (!exhaustive || rows.length() < PAGE_SIZE) return results
        } while (page <= MAX_SEARCH_PAGES)
        // An incomplete result cannot rule out duplicate matches.
        return null
    }

    private suspend fun detail(id: Int): JSONObject =
        JSONObject(post("/rest/v1/rpc/get_anime_detail", JSONObject().put("p_id", id)))

    private suspend fun stream(id: Int, line: String): String? {
        val body = JSONObject().put("action", "fallback").put("episode_id", id)
        return JSONObject(post("/functions/v1/issue-web-playback", body))
            .getJSONArray("candidates").objects().firstNotNullOfOrNull { candidate ->
                candidate.text("url")?.takeIf { candidate.text("source_name") == line && isPlayableUrl(it) }
            }
    }

    private suspend fun post(path: String, body: JSONObject): String = requestLock.withLock {
        val key = apiKey() ?: throw AnimeConfigMissing()
        val current = mapOf("apikey" to key, "Authorization" to "Bearer $key", "Origin" to "https://next.xifanacg.com")
        val last = lastRequest
        if (last != null) delay((requestIntervalMs - elapsedMs(last, System.nanoTime())).coerceAtLeast(0L))
        lastRequest = System.nanoTime()
        transport.request("$API$path", body, current)
    }

    private fun JSONObject.toSourceTitle(): SourceTitle? =
        optInt("id").takeIf { it > 0 }?.let { id ->
            SourceTitle(id, text("title"), text("title_original"), year(text("release_date") ?: text("release_year")))
        }

    private fun elapsedMs(start: Long, end: Long) = TimeUnit.NANOSECONDS.toMillis(end - start)

    private fun isPlayableUrl(value: String): Boolean {
        val uri = try { URI(value) } catch (_: java.net.URISyntaxException) { return false }
        val path = uri.path.orEmpty()
        return uri.scheme == "https" && uri.host != null && uri.userInfo == null &&
            (path.endsWith(".m3u8", ignoreCase = true) || path.endsWith(".mp4", ignoreCase = true))
    }

    private companion object {
        const val API = "https://api.xifanacg.com"
        const val PAGE_SIZE = 50
        const val MAX_SEARCH_PAGES = 4
        const val MAX_MATCHED_TITLES = 16
        const val MATCH_TTL_MS = 5 * 60_000L
    }
}
