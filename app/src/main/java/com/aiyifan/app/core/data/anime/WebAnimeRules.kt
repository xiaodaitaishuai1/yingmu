package com.aiyifan.app.core.data.anime

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.net.URI
import java.net.URLEncoder

internal data class WebAnimeHit(val url: String, val name: String, val cover: String? = null)
internal data class WebAnimeEpisode(val url: String, val name: String, val number: String?, val channel: String?)

internal object WebAnimeRules {
    private val subjectFields = mapOf(
        "a" to "selectorSubjectFormatA",
        "indexed" to "selectorSubjectFormatIndexed",
        "json-path-indexed" to "selectorSubjectFormatJsonPathIndexed",
    )
    private val channelFields = mapOf(
        "index-grouped" to "selectorChannelFormatFlattened",
        "no-channel" to "selectorChannelFormatNoChannel",
    )
    private val specialCharacters = Regex("[^\\p{L}\\p{N}\\s]")
    private val episodePrefix = Regex("^(?:第\\s*)?(?<ep>\\d+(?:\\.\\d+)?)(?:\\s*[集话話])?(?:\\s|$)")
    private val pathToken = Regex("""\.([\w-]+)|\[(\*)]|\[('[^']+'(?:\s*,\s*'[^']+')*)]""")

    fun validate(config: JSONObject) {
        require(searchUrl(config, "test") != null)
        val subjectType = config.getString("subjectFormatId")
        val subject = config.getJSONObject(subjectFields.getValue(subjectType))
        when (subjectType) {
            "a" -> require(subject.text("selectLists") != null)
            else -> require(subject.text("selectNames") != null && subject.text("selectLinks") != null)
        }
        val channel = config.getJSONObject(channelFields.getValue(config.getString("channelFormatId")))
        channel.text("matchChannelName")?.let(::Regex)
        channel.text("matchEpisodeSortFromName")?.let(::Regex)
        val video = config.getJSONObject("matchVideo")
        Regex(video.getString("matchVideoUrl"))
        video.text("matchNestedUrl")?.let(::Regex)
    }

    fun searchUrl(config: JSONObject, keyword: String): String? {
        val template = config.text("searchUrl") ?: return null
        val cleaned = if (config.optBoolean("searchRemoveSpecial")) {
            keyword.replace(specialCharacters, " ").trim()
        } else keyword
        val query = if (config.optBoolean("searchUseOnlyFirstWord")) {
            cleaned.split(Regex("\\s+"), limit = 2).first()
        } else cleaned
        if (query.isBlank()) return null
        return webUrl(template.replace("{keyword}", URLEncoder.encode(query, "UTF-8")), null)
    }

    fun hits(response: String, url: String, config: JSONObject): List<WebAnimeHit> {
        val base = config.text("rawBaseUrl") ?: url
        val format = config.getString("subjectFormatId")
        val rule = config.getJSONObject(subjectFields.getValue(format))
        val shorten = rule.optBoolean("preferShorterName")
        val hits = when (format) {
            "a" -> Jsoup.parse(response, base).matching(rule.text("selectLists")).mapNotNull { row ->
                val link = row.linkElement()
                val name = preferredName(shorten, link.attr("title"), link.text(), row.text())
                hit(link.attr("href"), name, base, row.poster(base))
            }
            "indexed" -> {
                val doc = Jsoup.parse(response, base)
                val names = doc.matching(rule.text("selectNames"))
                val links = doc.matching(rule.text("selectLinks"))
                if (names.size != links.size) return emptyList()
                names.zip(links).mapNotNull { (label, element) ->
                    val link = element.linkElement()
                    val row = element.parent()
                    val name = preferredName(shorten, label.attr("title"), label.text(), link.attr("title"))
                    hit(link.attr("href"), name, base, element.poster(base) ?: row?.poster(base))
                }
            }
            else -> {
                val json = JSONTokener(response).nextValue()
                val links = jsonPath(json, rule.getString("selectLinks"))
                val names = jsonPath(json, rule.getString("selectNames"))
                links.zip(names).mapNotNull { (value, name) ->
                    if (value.isBlank()) return@mapNotNull null
                    val href = rule.text("linkTemplate")?.replace("{value}", value) ?: value
                    hit(href, name, base)
                }
            }
        }
        return hits.distinctBy(WebAnimeHit::url)
    }

    fun episodes(doc: Element, base: String, config: JSONObject): List<WebAnimeEpisode> {
        val format = config.getString("channelFormatId")
        val rule = config.getJSONObject(channelFields.getValue(format))
        if (format == "no-channel") return episodeList(doc, base, rule, null, "selectEpisodes", "selectEpisodeLinks")
        val names = doc.matching(rule.text("selectChannelNames"))
        val lists = doc.matching(rule.text("selectEpisodeLists"))
        val filter = rule.text("matchChannelName")?.let(::Regex)
        return lists.flatMapIndexed { index, list ->
            val name = names.getOrNull(index)?.text()
            val match = name?.let { filter?.find(it) }
            if (name != null && filter != null && match == null) return@flatMapIndexed emptyList()
            val channel = filter?.capture(match, "ch") ?: name
            episodeList(list, base, rule, channel, "selectEpisodesFromList", "selectEpisodeLinksFromList")
        }.distinctBy(WebAnimeEpisode::url)
    }

    fun Element.poster(base: String) = (selectFirst("img") ?: parent()?.selectFirst("img"))?.let { image ->
        sequenceOf("data-original", "data-src", "src").firstNotNullOfOrNull { webUrl(image.attr(it), base) }
    }

    private fun episodeList(
        root: Element, base: String, rule: JSONObject, channel: String?, selector: String, linkSelector: String,
    ): List<WebAnimeEpisode> {
        val numberPattern = rule.text("matchEpisodeSortFromName")?.let(::Regex)
        val rows = root.matching(rule.text(selector))
        val links = rule.text(linkSelector)?.let { root.matching(it) }
        return rows.mapIndexedNotNull { index, row ->
            val link = (links?.getOrNull(index) ?: row).linkElement()
            val href = webUrl(link.attr("href"), base) ?: return@mapIndexedNotNull null
            val name = row.text().ifBlank { row.attr("title").ifBlank { "第 ${index + 1} 集" } }
            val number = numberPattern?.capture(numberPattern.find(name), "ep")?.trim()?.takeIf(String::isNotEmpty)
                ?: episodePrefix.find(name)?.groups?.get(1)?.value
            WebAnimeEpisode(href, name, number, channel)
        }.distinctBy(WebAnimeEpisode::url)
    }

    private fun Element.matching(selector: String?): List<Element> = selector?.let { select(it) }.orEmpty()
    private fun Element.linkElement(): Element = if (hasAttr("href")) this else selectFirst("a[href]") ?: this

    private fun preferredName(shorten: Boolean, vararg values: String): String? {
        val names = values.map(String::trim).filter(String::isNotEmpty)
        return if (shorten) names.minByOrNull(String::length) else names.firstOrNull()
    }

    private fun hit(href: String, name: String?, base: String, cover: String? = null): WebAnimeHit? =
        webUrl(href, base)?.let { url -> name?.trim()?.takeIf(String::isNotEmpty)?.let { WebAnimeHit(url, it, cover) } }

    private fun jsonPath(value: Any, path: String): List<String> {
        require(path.startsWith('$'))
        var end = 1
        var nodes = listOf(value)
        for (part in pathToken.findAll(path, startIndex = 1)) {
            require(part.range.first == end)
            end = part.range.last + 1
            nodes = if (part.groups[2] != null) {
                nodes.flatMap { node -> if (node is JSONArray) List(node.length()) { node.opt(it) }.filterNotNull() else emptyList() }
            } else {
                val fields = part.groups[1]?.value?.let(::listOf)
                    ?: part.groupValues[3].split(',').map { it.trim().trim('\'') }
                nodes.map { node -> fields.firstNotNullOfOrNull { (node as? JSONObject)?.opt(it)?.takeUnless { v -> v == JSONObject.NULL } } ?: JSONObject.NULL }
            }
        }
        require(end == path.length)
        return nodes.map { if (it == JSONObject.NULL) "" else it.toString() }
    }
}

internal fun Regex.capture(match: MatchResult?, name: String): String? {
    if (match == null) return null
    var group = 0
    var characterClass = false
    var index = 0
    while (index < pattern.length) {
        when (pattern[index]) {
            '\\' -> index++
            '[' -> characterClass = true
            ']' -> characterClass = false
            '(' -> if (!characterClass) {
                if (pattern.startsWith("(?<$name>", index)) return match.groups[group + 1]?.value
                if (!pattern.startsWith("(?", index) ||
                    pattern.startsWith("(?<", index) && pattern.getOrNull(index + 3)?.isLetter() == true
                ) group++
            }
        }
        index++
    }
    return null
}

internal fun webUrl(value: String, base: String?): String? {
    if (value.isBlank() || value.startsWith('#')) return null
    val url = runCatching {
        val target = URI(value.trim().replace(" ", "%20"))
        if (base != null) URI(base).resolve(target) else target
    }.getOrNull() ?: return null
    val host = url.host ?: return null
    if (url.userInfo != null) return null
    val scheme = url.scheme?.lowercase()
    if (scheme == "https" || scheme == "http" && host.equals(CLEARTEXT_ANIME_HOST, ignoreCase = true)) return url.toString()
    return null
}
