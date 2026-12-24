package com.aiyifan.app.core.data.anime

import com.aiyifan.app.core.model.VideoSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.util.logging.Logger

/**
 * 番剧条目级「系列关联作品」与「协同相似推荐」数据源：
 * 1. 系列关联优先调用 Animeko `/v2/subjects/{id}/related-subjects`，异常时回退 Bangumi `/v0/subjects/{id}/subjects`（仅保留动画 `type == 2`）；
 * 2. 相似推荐调用 Animeko `/v2/subjects/{id}/recommendations`，强制剔除负数 ID、外部推广链接与广告条目。
 */
internal class AnimeSubjectRelationsClient(
    private val transport: AnimeTransport,
) {
    private val exploreHeaders = mapOf("User-Agent" to "Aiyifan/1.0 (Android; Anime exploration)")
    private val bangumiHeaders = mapOf("User-Agent" to "Aiyifan/1.0 (Android; Bangumi catalog)")

    suspend fun relatedSubjects(subjectId: Int): List<VideoSummary> {
        if (subjectId <= 0) return emptyList()
        val primary = try {
            fetchAnimekoRelated(subjectId)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            logger.warning("Animeko related-subjects failed for $subjectId (${error.javaClass.simpleName}), falling back to Bangumi")
            null
        }
        if (primary != null) return primary

        return try {
            fetchBangumiRelated(subjectId)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            logger.warning("Bangumi related subjects fallback failed for $subjectId: ${error.javaClass.simpleName}")
            emptyList()
        }
    }

    suspend fun subjectRecommendations(subjectId: Int, limit: Int = 18): List<VideoSummary> {
        if (subjectId <= 0 || limit <= 0) return emptyList()
        val raw = transport.request(
            "$ANIMEKO_API_BASE/v2/subjects/$subjectId/recommendations?limit=$limit",
            null,
            exploreHeaders,
        )
        return parseAnimekoRecommendations(raw, excludeSubjectId = subjectId)
    }

    private suspend fun fetchAnimekoRelated(subjectId: Int): List<VideoSummary> {
        val raw = transport.request(
            "$ANIMEKO_API_BASE/v2/subjects/$subjectId/related-subjects",
            null,
            exploreHeaders,
        )
        return parseAnimekoRelated(raw, excludeSubjectId = subjectId)
    }

    private suspend fun fetchBangumiRelated(subjectId: Int): List<VideoSummary> {
        val raw = transport.request(
            "$BANGUMI_API_BASE/v0/subjects/$subjectId/subjects",
            null,
            bangumiHeaders,
        )
        return parseBangumiRelated(raw, excludeSubjectId = subjectId)
    }

    private data class RankedAnimeRelation(
        val priority: Int,
        val summary: VideoSummary,
    )

    companion object {
        private val logger = Logger.getLogger(AnimeSubjectRelationsClient::class.java.name)
        private const val ANIMEKO_API_BASE = "https://api.animeko.org"
        private const val BANGUMI_API_BASE = "https://api.bgm.tv"
        private const val ANIMATION_SUBJECT_TYPE = 2
        private val YEAR_REGEX = Regex("""(19|20)\d{2}""")
        private val SCORE_REGEX = Regex("""(?:★\s*)?(\d{1,2}(?:\.\d+)?)\s*分|★\s*(\d{1,2}(?:\.\d+)?)""")

        internal fun parseAnimekoRelated(payload: String, excludeSubjectId: Int): List<VideoSummary> {
            val array = JSONArray(payload)
            return array.objects()
                .mapNotNull { row ->
                    val id = row.optInt("id").takeIf { it > 0 && it != excludeSubjectId } ?: return@mapNotNull null
                    val title = row.text("nameCn") ?: row.text("name") ?: return@mapNotNull null
                    val (label, priority) = mapAnimekoRelationCode(row.optInt("relation", -1))
                    val cover = upgradeCoverToPortrait(row.text("imageLarge"))
                    RankedAnimeRelation(
                        priority = priority,
                        summary = VideoSummary(
                            mediaKey = "$ANIME_KEY_PREFIX$id",
                            title = title,
                            coverUrl = cover,
                            videoType = ANIMATION_SUBJECT_TYPE,
                            mediaType = "番剧",
                            updateStatus = label,
                        ),
                    )
                }
                .sortedByDescending(RankedAnimeRelation::priority)
                .map(RankedAnimeRelation::summary)
                .distinctBy(VideoSummary::mediaKey)
        }

        internal fun parseBangumiRelated(payload: String, excludeSubjectId: Int): List<VideoSummary> {
            val array = JSONArray(payload)
            return array.objects()
                .mapNotNull { row ->
                    if (row.optInt("type") != ANIMATION_SUBJECT_TYPE) return@mapNotNull null
                    val id = row.optInt("id").takeIf { it > 0 && it != excludeSubjectId } ?: return@mapNotNull null
                    val title = row.text("name_cn") ?: row.text("name") ?: return@mapNotNull null
                    val (label, priority) = mapBangumiRelationText(row.text("relation"))
                    val images = row.optJSONObject("images")
                    val cover = (images?.text("large") ?: images?.text("common") ?: images?.text("medium")).orEmpty()
                    RankedAnimeRelation(
                        priority = priority,
                        summary = VideoSummary(
                            mediaKey = "$ANIME_KEY_PREFIX$id",
                            title = title,
                            coverUrl = cover,
                            videoType = ANIMATION_SUBJECT_TYPE,
                            mediaType = "番剧",
                            updateStatus = label,
                        ),
                    )
                }
                .sortedByDescending(RankedAnimeRelation::priority)
                .map(RankedAnimeRelation::summary)
                .distinctBy(VideoSummary::mediaKey)
        }

        internal fun parseAnimekoRecommendations(payload: String, excludeSubjectId: Int): List<VideoSummary> {
            val array = JSONArray(payload)
            return array.objects()
                .mapNotNull { row ->
                    val id = row.optInt("subjectId").takeIf { it > 0 && it != excludeSubjectId } ?: return@mapNotNull null
                    val uri = row.text("uri")
                    val desc1 = row.text("desc1")
                    val desc2 = row.text("desc2")
                    val rawImage = row.text("imageUrl").orEmpty()
                    if (!uri.isNullOrBlank() || desc2 == "广告" || rawImage.contains("/ad-images/")) {
                        return@mapNotNull null
                    }
                    val title = row.text("subjectNameCn") ?: row.text("subjectName") ?: return@mapNotNull null
                    val releaseYear = desc1?.let { YEAR_REGEX.find(it)?.value }
                    val score = extractScore(desc2) ?: extractScore(desc1)
                    val collectionHint = desc2?.split('·', '・')
                        ?.map(String::trim)
                        ?.firstOrNull { it.contains("收藏") }
                    VideoSummary(
                        mediaKey = "$ANIME_KEY_PREFIX$id",
                        title = title,
                        coverUrl = upgradeCoverToPortrait(rawImage),
                        videoType = ANIMATION_SUBJECT_TYPE,
                        score = score,
                        year = releaseYear,
                        releaseDate = releaseYear,
                        contentType = collectionHint ?: "番剧",
                        mediaType = "番剧",
                    )
                }
                .distinctBy(VideoSummary::mediaKey)
        }

        internal fun upgradeCoverToPortrait(url: String?): String {
            val clean = url?.trim()?.takeIf { it.startsWith("https://") } ?: return ""
            return if (clean.contains("static.myani.org/subjects/") && clean.endsWith("/cover/thumb")) {
                clean.removeSuffix("/cover/thumb") + "/cover/large"
            } else {
                clean
            }
        }

        private fun mapAnimekoRelationCode(code: Int): Pair<String, Int> = when (code) {
            2 -> "前传" to 10
            3 -> "续集" to 9
            1 -> "主线" to 8
            11 -> "衍生" to 7
            6 -> "番外" to 6
            5 -> "总集篇" to 5
            else -> "关联" to 1
        }

        private fun mapBangumiRelationText(relation: String?): Pair<String, Int> = when (relation?.trim()) {
            "前传" -> "前传" to 10
            "续集" -> "续集" to 9
            "主线故事" -> "主线" to 8
            "衍生", "角色出演", "不同世界观", "相同世界观" -> "衍生" to 7
            "番外篇" -> "番外" to 6
            "总集篇", "全集" -> "总集篇" to 5
            else -> (relation?.trim()?.takeIf(String::isNotEmpty) ?: "关联") to 1
        }

        private fun extractScore(text: String?): String? {
            if (text.isNullOrBlank()) return null
            val match = SCORE_REGEX.find(text) ?: return null
            val raw = match.groupValues[1].ifBlank { match.groupValues[2] }
            val value = raw.toDoubleOrNull() ?: return null
            return if (value > 0.0 && value <= 10.0) raw else null
        }
    }
}
