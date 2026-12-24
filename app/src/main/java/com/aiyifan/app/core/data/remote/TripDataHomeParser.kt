package com.aiyifan.app.core.data.remote

import com.aiyifan.app.core.model.VideoSummary
import org.json.JSONArray
import org.json.JSONObject

data class TripDataHomeSection(
    val name: String,
    val videos: List<VideoSummary>,
)

object TripDataHomeParser {
    private fun sections(payload: String): JSONArray =
        JSONObject(payload).optJSONObject("data")?.optJSONArray("list") ?: JSONArray()

    fun parse(payload: String): List<TripDataHomeSection> = parse(sections(payload))

    fun parseSection(payload: String, name: String): List<VideoSummary> = parseSection(sections(payload), name)

    internal fun parse(sections: JSONArray): List<TripDataHomeSection> {
        return buildList {
            for (index in 0 until sections.length()) {
                val section = sections.optJSONObject(index) ?: continue
                val name = section.optionalRemoteText("name").orEmpty()
                val videos = parseVideos(section.optJSONArray("list"))
                if (name.isNotBlank() && videos.isNotEmpty()) {
                    add(TripDataHomeSection(name = name, videos = videos))
                }
            }
        }
    }

    private fun JSONArray.sectionNamed(name: String): JSONObject? =
        (0 until length()).firstNotNullOfOrNull { index ->
            optJSONObject(index)?.takeIf { it.optionalRemoteText("name") == name }
        }

    internal fun parseSection(sections: JSONArray, name: String): List<VideoSummary> =
        parseVideos(sections.sectionNamed(name)?.optJSONArray("list")).distinctBy(VideoSummary::mediaKey)

    internal fun parseBanners(sections: JSONArray, videos: List<VideoSummary>): List<VideoSummary> {
        val slides = sections.sectionNamed("幻灯片")?.optJSONArray("bannerList") ?: return emptyList()
        val byKey = videos.associateBy(VideoSummary::mediaKey)
        return buildList {
            for (index in 0 until slides.length()) {
                val slide = slides.optJSONObject(index) ?: continue
                val cover = slide.optionalRemoteText("showURL") ?: continue
                val key = slide.androidMediaKey() ?: continue
                val video = byKey[key]
                val title = slide.optionalRemoteText("title") ?: video?.title.orEmpty()
                add(
                    video?.copy(title = title, coverUrl = cover)
                        ?: VideoSummary(mediaKey = key, title = title, coverUrl = cover, videoType = 0),
                )
            }
        }.distinctBy(VideoSummary::mediaKey)
    }

    private fun JSONObject.androidMediaKey(): String? {
        val params = optJSONArray("appParam") ?: return null
        for (index in 0 until params.length()) {
            val entry = params.optJSONObject(index) ?: continue
            if (!entry.optString("device").equals("android", ignoreCase = true)) continue
            entry.optJSONObject("param")?.optionalRemoteText("playVideoMediaKey")?.let { return it }
        }
        return null
    }

    internal fun parseVideos(items: JSONArray?): List<VideoSummary> =
        buildList {
            if (items == null) return@buildList
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                val mediaKey = item.optionalRemoteText("mediaKey").orEmpty()
                if (mediaKey.isBlank()) continue
                val videoType = item.optInt("videoType", item.optInt("type", 0))
                if (videoType == 3) continue
                val publishTime = item.optionalRemoteText("publishTime").orEmpty()
                add(
                    VideoSummary(
                        mediaKey = mediaKey,
                        episodeKey = item.optionalRemoteText("episodeKey"),
                        title = item.optionalRemoteText("title").orEmpty(),
                        coverUrl = item.optionalRemoteText("coverImgUrl").orEmpty(),
                        videoType = videoType,
                        contentType = item.optionalRemoteText("contentType"),
                        mediaType = item.optionalRemoteText("mediaType"),
                        score = item.optionalRemoteText("score"),
                        playCount = item.optInt("playCount"),
                        updateStatus = item.optionalRemoteText("updateStatus"),
                        duration = item.optionalRemoteText("duration"),
                        year = publishTime.takeIf { it.length >= 4 }?.substring(0, 4),
                        releaseDate = publishTime.takeIf(String::isNotBlank),
                        area = item.optionalRemoteText("regional"),
                        actor = item.optionalRemoteText("actor"),
                        director = item.optionalRemoteText("director"),
                    ),
                )
            }
        }

    private fun JSONObject.optionalRemoteText(key: String): String? =
        RemoteTextNormalizer.optional(optString(key))
}
