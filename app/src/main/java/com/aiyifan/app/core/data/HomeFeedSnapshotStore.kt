package com.aiyifan.app.core.data

import android.util.AtomicFile
import com.aiyifan.app.core.model.Category
import com.aiyifan.app.core.model.VideoSummary
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * 首页第一页的落盘快照，用于冷启动时先展示上次内容、再静默换新。
 *
 * 只存首页分类与第一页卡片：这两项是首屏可见内容，且都是无鉴权的公开目录。
 * 片源、详情、剧集一律不入此快照，避免把会过期的数据带到下次启动。
 * 空结果与失败从不写入（与分页缓存同一约束），否则一次抖动会锁死空首页。
 */
internal class HomeFeedSnapshotStore(private val file: File) {
    private data class Snapshot(
        val categories: List<Category>,
        val categoryId: String,
        val page: HomeVideoPage,
        val savedAt: Long,
    )

    fun read(): HomeFeedSnapshot? {
        val raw = runCatching { AtomicFile(file).readFully().toString(Charsets.UTF_8) }.getOrNull()
        if (raw.isNullOrBlank()) return null
        val snapshot = runCatching { decode(raw) }.getOrNull() ?: return null
        return HomeFeedSnapshot(snapshot.categories, snapshot.categoryId, snapshot.page)
    }

    fun write(categories: List<Category>, categoryId: String, page: HomeVideoPage, savedAt: Long) {
        if (categories.isEmpty() || (page.videos.isEmpty() && page.banners.isEmpty())) return
        val bytes = encode(categories, categoryId, page, savedAt).toByteArray(Charsets.UTF_8)
        val target = AtomicFile(file)
        val output = target.startWrite()
        try {
            output.write(bytes)
            target.finishWrite(output)
        } catch (error: Exception) {
            target.failWrite(output)
            throw error
        }
    }

    fun clear() {
        AtomicFile(file).delete()
    }

    private fun encode(categories: List<Category>, categoryId: String, page: HomeVideoPage, savedAt: Long): String =
        JSONObject()
            .put(VERSION_KEY, VERSION)
            .put("savedAt", savedAt)
            .put("categoryId", categoryId)
            .put("hasMore", page.hasMore)
            .put("categories", JSONArray().apply {
                categories.forEach { category ->
                    put(
                        JSONObject()
                            .put("id", category.id)
                            .put("name", category.name)
                            .put("type", category.type)
                            .put("styleType", category.styleType)
                            .put("url", category.url),
                    )
                }
            })
            .put("videos", encodeVideos(page.videos))
            .put("banners", encodeVideos(page.banners))
            .toString()

    private fun encodeVideos(videos: List<VideoSummary>): JSONArray = JSONArray().apply {
        videos.forEach { video ->
            put(
                JSONObject()
                    .put("mediaKey", video.mediaKey)
                    .put("episodeKey", video.episodeKey)
                    .put("title", video.title)
                    .put("coverUrl", video.coverUrl)
                    .put("videoType", video.videoType)
                    .put("contentType", video.contentType)
                    .put("mediaType", video.mediaType)
                    .put("score", video.score)
                    .put("playCount", video.playCount)
                    .put("updateStatus", video.updateStatus)
                    .put("duration", video.duration)
                    .put("year", video.year)
                    .put("releaseDate", video.releaseDate)
                    .put("area", video.area)
                    .put("actor", video.actor)
                    .put("director", video.director),
            )
        }
    }

    private fun decode(raw: String): Snapshot {
        val root = JSONObject(raw)
        require(root.getInt(VERSION_KEY) == VERSION)
        val categories = root.getJSONArray("categories").let { items ->
            buildList {
                for (index in 0 until items.length()) {
                    val item = items.optJSONObject(index) ?: continue
                    val id = item.optional("id") ?: continue
                    val name = item.optional("name") ?: continue
                    add(Category(id, name, item.optInt("type"), item.optInt("styleType"), item.optional("url")))
                }
            }
        }
        val videos = decodeVideos(root.getJSONArray("videos"))
        val banners = root.optJSONArray("banners")?.let(::decodeVideos).orEmpty()
        // 旧版本快照没有 categoryId：此时无法判断内容属于哪个分类，按缺失处理。
        val categoryId = root.optional("categoryId") ?: throw IllegalArgumentException("snapshot without categoryId")
        return Snapshot(categories, categoryId, HomeVideoPage(videos, root.optBoolean("hasMore"), banners), root.optLong("savedAt"))
    }

    private fun decodeVideos(items: JSONArray): List<VideoSummary> = buildList {
        for (index in 0 until items.length()) {
            val item = items.optJSONObject(index) ?: continue
            val mediaKey = item.optional("mediaKey") ?: continue
            add(
                VideoSummary(
                    mediaKey = mediaKey,
                    episodeKey = item.optional("episodeKey"),
                    title = item.optional("title").orEmpty(),
                    coverUrl = item.optional("coverUrl").orEmpty(),
                    videoType = item.optInt("videoType"),
                    contentType = item.optional("contentType"),
                    mediaType = item.optional("mediaType"),
                    score = item.optional("score"),
                    playCount = item.optInt("playCount"),
                    updateStatus = item.optional("updateStatus"),
                    duration = item.optional("duration"),
                    year = item.optional("year"),
                    releaseDate = item.optional("releaseDate"),
                    area = item.optional("area"),
                    actor = item.optional("actor"),
                    director = item.optional("director"),
                ),
            )
        }
    }

    private fun JSONObject.optional(key: String): String? =
        opt(key)?.takeUnless { it === JSONObject.NULL }?.toString()?.trim()?.takeIf(String::isNotEmpty)

    private companion object {
        const val VERSION = 1
        const val VERSION_KEY = "version"
    }
}
