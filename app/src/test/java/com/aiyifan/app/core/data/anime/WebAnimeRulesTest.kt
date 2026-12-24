package com.aiyifan.app.core.data.anime

import org.json.JSONObject
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WebAnimeRulesTest {
    private val base = "https://example.com/search?q=demo"

    @Test
    fun `HTML anchor and indexed search keep the title with its own URL`() {
        val html = """<div class="row"><a href="/a" title="First"><b>First movie</b></a></div>
            <div class="row"><a href="/b" title="Second"><b>Second movie</b></a></div>"""
        val anchor = JSONObject("""{"subjectFormatId":"a","selectorSubjectFormatA":{"selectLists":".row a","preferShorterName":true}}""")
        assertEquals(listOf("First", "Second"), WebAnimeRules.hits(html, base, anchor).map { it.name })
        val indexed = JSONObject("""{"subjectFormatId":"indexed","selectorSubjectFormatIndexed":{"selectNames":".row b","selectLinks":".row a"}}""")
        assertEquals(listOf("https://example.com/a", "https://example.com/b"), WebAnimeRules.hits(html, base, indexed).map { it.url })
    }

    @Test
    fun `JSON path does not pair an entry with a missing title to the next entry`() {
        val rule = JSONObject("""{"subjectFormatId":"json-path-indexed","selectorSubjectFormatJsonPathIndexed":{"selectLinks":"$.rows[*]['id']","selectNames":"$.rows[*]['title','name']","linkTemplate":"/watch/{value}"}}""")
        val payload = """{"rows":[{"id":"one"},{"id":"two","name":"Second"}]}"""
        assertEquals(listOf(WebAnimeHit("https://example.com/watch/two", "Second")), WebAnimeRules.hits(payload, base, rule))
    }

    @Test
    fun `grouped and ungrouped selectors produce numbered playable entries`() {
        val html = Jsoup.parse("""<nav><b>HD</b><b>SD</b></nav><div><a href="/hd/2">第2集</a></div><div><a href="/sd/2">第2集</a></div>""")
        val grouped = JSONObject("""{"channelFormatId":"index-grouped","selectorChannelFormatFlattened":{"selectChannelNames":"nav b","matchChannelName":"(?<ch>HD)","selectEpisodeLists":"div","selectEpisodesFromList":"a"}}""")
        assertEquals(listOf(WebAnimeEpisode("https://example.com/hd/2", "第2集", "2", "HD")), WebAnimeRules.episodes(html, base, grouped))
        val single = JSONObject("""{"channelFormatId":"no-channel","selectorChannelFormatNoChannel":{"selectEpisodes":"div a"}}""")
        assertEquals(listOf("2", "2"), WebAnimeRules.episodes(html, base, single).map { it.number })
    }

    @Test
    fun `stream matching unwraps configured players and excludes unrelated requests`() {
        val rule = JSONObject().put("matchVideoUrl", """^https://cdn\.example\.com/.*\.m3u8\?token=.+$""")
            .put("enableNestedUrl", true).put("matchNestedUrl", "^https://player.example.com/")
        val matcher = WebAnimeMediaMatcher(rule)
        assertEquals("https://cdn.example.com/video.m3u8?token=a",
            matcher.media("https://player.example.com/?url=https%3A%2F%2Fcdn.example.com%2Fvideo.m3u8%3Ftoken%3Da"))
        assertNull(matcher.media("https://player.example.com/script.js"))
    }
}
