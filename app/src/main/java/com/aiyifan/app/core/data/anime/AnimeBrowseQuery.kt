package com.aiyifan.app.core.data.anime

import com.aiyifan.app.core.data.HomeVideoPage
import com.aiyifan.app.core.model.VideoSummary
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal val ANIME_GENRE_CATEGORIES = listOf(
    "奇幻", "冒险", "日常", "恋爱", "校园", "喜剧", "热血",
    "科幻", "悬疑", "治愈", "动作", "异世界", "运动", "机战",
)

internal enum class AnimeBrowseSort(val key: String, val animekoSortBy: String) {
    DATE("date", "airDateDesc"),
    RANK("rank", "rankAsc"),
    SCORE("score", "ratingDesc"),
    HEAT("heat", "collectionDesc"),
}

internal data class AnimeBrowseQuery(
    val year: Int? = null,
    val season: Int? = null,
    val minimumScore: Int? = null,
    val sort: AnimeBrowseSort = AnimeBrowseSort.DATE,
    val genre: String? = null,
) {
    val searchRequired get() = season != null || minimumScore != null || genre != null
    val activeFilterCount get() = listOfNotNull(year, season, minimumScore, genre).size
}

internal suspend fun browseAnimeko(
    query: AnimeBrowseQuery,
    page: Int,
    today: String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()),
    request: suspend (String) -> JSONObject,
): HomeVideoPage {
    val offset = (page - 1) * PAGE_SIZE
    val params = mutableListOf(
        "q=" to "",
        "limit=" to PAGE_SIZE.toString(),
        "offset=" to offset.toString(),
        "sortBy=" to query.sort.animekoSortBy,
    )
    val hasExplicitFilter = query.year != null || query.minimumScore != null || !query.genre.isNullOrBlank()
    query.genre?.trim()?.takeIf(String::isNotEmpty)?.let { genre ->
        params += "tags=" to encodeQuery(genre)
    }
    val airDateFilter = buildAirDateFilter(query.year, query.season)
    if (airDateFilter != null) {
        params += "airDates=" to encodeQuery(airDateFilter)
    } else if (query.sort == AnimeBrowseSort.DATE) {
        // 按时间排序且未限定年份时，过滤掉未来未上映的预告条目
        params += "airDates=" to encodeQuery("<=$today")
    }
    query.minimumScore?.let { minScore ->
        params += "ratings=" to encodeQuery(">=$minScore")
    }
    // Animeko 搜索接口在 q 为空且无筛选条件时会返回空列表；
    // 按排名/评分/热度排序时加 ranks=>=1 既保证有数据，也过滤掉极少数人打满分的噪点条目。
    val needsRankGuard = query.sort == AnimeBrowseSort.RANK ||
        query.sort == AnimeBrowseSort.SCORE ||
        (!hasExplicitFilter && query.sort == AnimeBrowseSort.HEAT)
    if (needsRankGuard) {
        params += "ranks=" to encodeQuery(">=1")
    }

    val queryString = params.joinToString("&") { (k, v) -> "$k$v" }
    val response = request("/v2/subjects/search?$queryString")
    val rows = response.getJSONArray("items")
    val videos = rows.objects().mapNotNull { item ->
        if (item.optBoolean("nsfw", false)) return@mapNotNull null
        val id = item.optInt("id").takeIf { it > 0 } ?: return@mapNotNull null
        val title = item.text("nameCn") ?: item.text("name") ?: return@mapNotNull null
        val date = item.text("airDate") ?: item.text("date")
        val genres = extractAnimeGenres(item.optJSONArray("metaTags"), item.optJSONArray("tags"), limit = 2)
        val episodeCount = item.optInt("mainEpisodeCount").takeIf { it > 0 }
        VideoSummary(
            mediaKey = "$ANIME_KEY_PREFIX$id",
            title = title,
            coverUrl = item.text("imageLarge")?.takeIf { it.startsWith("https://") }.orEmpty(),
            videoType = 2,
            releaseDate = date,
            year = year(date),
            mediaType = "番剧",
            contentType = genres.firstOrNull() ?: query.genre,
            score = item.text("score"),
            updateStatus = episodeCount?.let { "共 ${it} 集" },
        )
    }.distinctBy(VideoSummary::mediaKey)

    val consumed = offset + rows.length()
    val hasMore = rows.length() > 0 && (
        if (response.has("total")) consumed < response.optInt("total", consumed)
        else rows.length() >= PAGE_SIZE
        )
    return HomeVideoPage(videos, hasMore)
}

internal suspend fun browseBangumi(
    query: AnimeBrowseQuery,
    page: Int,
    request: suspend (String, JSONObject?) -> JSONObject,
): HomeVideoPage {
    val offset = (page - 1) * PAGE_SIZE
    val pagination = "limit=$PAGE_SIZE&offset=$offset"
    val response = if (!query.searchRequired && query.sort in listOf(AnimeBrowseSort.DATE, AnimeBrowseSort.RANK)) {
        val year = query.year?.let { "&year=$it" }.orEmpty()
        request("/subjects?type=2&sort=${query.sort.key}&$pagination$year", null)
    } else {
        val filter = JSONObject().put("type", JSONArray().put(2)).put("nsfw", false)
        query.year?.let { year ->
            val (start, end) = airDateRange(year, query.season)
            filter.put("air_date", JSONArray().put(">=$start").put("<$end"))
        }
        query.minimumScore?.let { filter.put("rating", JSONArray().put(">=$it")) }
        query.genre?.let { filter.put("meta_tags", JSONArray().put(it)) }
        val payload = JSONObject().put("keyword", "").put("filter", filter)
            .put("sort", if (query.sort == AnimeBrowseSort.DATE) AnimeBrowseSort.RANK.key else query.sort.key)
        request("/search/subjects?$pagination", payload)
    }
    val data = response.getJSONArray("data")
    val videos = data.objects().mapNotNull { item ->
        val id = item.optInt("id").takeIf { it > 0 } ?: return@mapNotNull null
        val title = item.text("name_cn") ?: item.text("name") ?: return@mapNotNull null
        val date = item.text("date")
        val images = item.optJSONObject("images")
        val genres = extractAnimeGenres(item.optJSONArray("meta_tags"), item.optJSONArray("tags"), limit = 2)
        VideoSummary(
            mediaKey = "$ANIME_KEY_PREFIX$id",
            title = title,
            coverUrl = (images?.text("large") ?: images?.text("common")).orEmpty(),
            videoType = 2,
            releaseDate = date,
            year = year(date),
            mediaType = item.text("platform") ?: "番剧",
            contentType = genres.firstOrNull() ?: query.genre,
            score = item.optJSONObject("rating")?.text("score"),
        )
    }.distinctBy(VideoSummary::mediaKey)
    val consumed = offset + data.length()
    return HomeVideoPage(videos, data.length() > 0 && consumed < response.optInt("total", consumed))
}

private fun buildAirDateFilter(year: Int?, season: Int?): String? {
    val targetYear = year ?: return null
    val (start, end) = airDateRange(targetYear, season)
    return ">=$start,<$end"
}

private fun airDateRange(year: Int, season: Int?): Pair<String, String> {
    val startMonth = season?.let { (it - 1) * 3 + 1 } ?: 1
    val endMonth = if (season == null) 13 else startMonth + 3
    val endYear = if (endMonth > 12) year + 1 else year
    val start = "$year-${startMonth.toString().padStart(2, '0')}-01"
    val end = "$endYear-${(if (endMonth > 12) 1 else endMonth).toString().padStart(2, '0')}-01"
    return start to end
}

private fun encodeQuery(value: String): String = URLEncoder.encode(value, "UTF-8")

private const val PAGE_SIZE = 24
