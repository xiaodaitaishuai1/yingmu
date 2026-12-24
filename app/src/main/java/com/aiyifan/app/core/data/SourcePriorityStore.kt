package com.aiyifan.app.core.data

import android.content.SharedPreferences
import androidx.core.content.edit
import org.json.JSONObject
import kotlin.math.pow

/**
 * 通用本地源优先级缓存（常用频次 + 最近成功 + 失败短暂冷却）：
 * - 成功时按时间半衰期衰减旧分后累加（用户主动选择权重高于自动命中），常用且近期稳定的源自动置顶；
 * - 失败时进入短暂冷却降权（5~30 分钟指数退避），避免坏源反复霸占首位，冷却到期后自动恢复；
 * - 无记录或同分时严格保持原始配置顺序，零额外副作用。
 */
internal class SourcePriorityStore(
    private val preferences: SharedPreferences,
    private val keyPrefix: String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private data class Entry(
        val score: Double = 0.0,
        val lastSuccessAt: Long = 0L,
        val consecutiveFailures: Int = 0,
        val lastFailureAt: Long = 0L,
    )

    fun recordSuccess(sourceId: String, explicit: Boolean = false) {
        if (sourceId.isBlank()) return
        val now = clock()
        synchronized(preferences) {
            val current = readEntry(sourceId)
            val decayed = decayedScore(current, now)
            val delta = if (explicit) EXPLICIT_SUCCESS_WEIGHT else AUTO_SUCCESS_WEIGHT
            val updated = Entry(
                score = (decayed + delta).coerceAtMost(MAX_SCORE),
                lastSuccessAt = now,
                consecutiveFailures = 0,
                lastFailureAt = 0L,
            )
            writeEntry(sourceId, updated)
        }
    }

    fun recordFailure(sourceId: String) {
        if (sourceId.isBlank()) return
        val now = clock()
        synchronized(preferences) {
            val current = readEntry(sourceId)
            val updated = current.copy(
                consecutiveFailures = (current.consecutiveFailures + 1).coerceAtMost(MAX_CONSECUTIVE_FAILURES),
                lastFailureAt = now,
            )
            writeEntry(sourceId, updated)
        }
    }

    fun <T> sort(items: List<T>, idSelector: (T) -> String): List<T> {
        if (items.size <= 1) return items
        val now = clock()
        val snapshots = synchronized(preferences) {
            items.associate { item ->
                val id = idSelector(item)
                id to readEntry(id)
            }
        }
        return items.withIndex()
            .sortedWith { left, right ->
                val leftEntry = snapshots.getValue(idSelector(left.value))
                val rightEntry = snapshots.getValue(idSelector(right.value))
                val leftCooling = isCoolingDown(leftEntry, now)
                val rightCooling = isCoolingDown(rightEntry, now)
                if (leftCooling != rightCooling) {
                    return@sortedWith if (leftCooling) 1 else -1
                }
                if (leftCooling) {
                    val failCmp = leftEntry.consecutiveFailures.compareTo(rightEntry.consecutiveFailures)
                    if (failCmp != 0) return@sortedWith failCmp
                    val timeCmp = leftEntry.lastFailureAt.compareTo(rightEntry.lastFailureAt)
                    if (timeCmp != 0) return@sortedWith timeCmp
                    return@sortedWith left.index.compareTo(right.index)
                }
                val scoreCmp = decayedScore(rightEntry, now).compareTo(decayedScore(leftEntry, now))
                if (scoreCmp != 0) return@sortedWith scoreCmp
                val recentCmp = rightEntry.lastSuccessAt.compareTo(leftEntry.lastSuccessAt)
                if (recentCmp != 0) return@sortedWith recentCmp
                left.index.compareTo(right.index)
            }
            .map { it.value }
    }

    private fun decayedScore(entry: Entry, now: Long): Double {
        if (entry.score <= 0.0 || entry.lastSuccessAt <= 0L) return 0.0
        val elapsed = (now - entry.lastSuccessAt).coerceAtLeast(0L)
        if (elapsed == 0L) return entry.score
        val factor = 0.5.pow(elapsed.toDouble() / HALF_LIFE_MS)
        val result = entry.score * factor
        return if (result < SCORE_EPSILON) 0.0 else result
    }

    private fun isCoolingDown(entry: Entry, now: Long): Boolean {
        if (entry.consecutiveFailures <= 0 || entry.lastFailureAt <= 0L) return false
        val multiplier = 1L shl (entry.consecutiveFailures - 1).coerceAtMost(3)
        val cooldown = (BASE_COOLDOWN_MS * multiplier).coerceAtMost(MAX_COOLDOWN_MS)
        return now - entry.lastFailureAt in 0 until cooldown
    }

    private fun readEntry(sourceId: String): Entry {
        val raw = preferences.getString(keyPrefix + sourceId, null) ?: return Entry()
        return runCatching {
            val json = JSONObject(raw)
            Entry(
                score = json.optDouble("score", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
                lastSuccessAt = json.optLong("lastSuccessAt", 0L).coerceAtLeast(0L),
                consecutiveFailures = json.optInt("consecutiveFailures", 0).coerceAtLeast(0),
                lastFailureAt = json.optLong("lastFailureAt", 0L).coerceAtLeast(0L),
            )
        }.getOrDefault(Entry())
    }

    private fun writeEntry(sourceId: String, entry: Entry) {
        val json = JSONObject()
            .put("score", entry.score)
            .put("lastSuccessAt", entry.lastSuccessAt)
            .put("consecutiveFailures", entry.consecutiveFailures)
            .put("lastFailureAt", entry.lastFailureAt)
        preferences.edit { putString(keyPrefix + sourceId, json.toString()) }
    }

    companion object {
        internal const val AUTO_SUCCESS_WEIGHT = 1.0
        internal const val EXPLICIT_SUCCESS_WEIGHT = 2.0
        internal const val MAX_SCORE = 30.0
        internal const val HALF_LIFE_MS = 7L * 24 * 60 * 60 * 1000
        internal const val BASE_COOLDOWN_MS = 5L * 60 * 1000
        internal const val MAX_COOLDOWN_MS = 30L * 60 * 1000
        private const val MAX_CONSECUTIVE_FAILURES = 6
        private const val SCORE_EPSILON = 1e-4
    }
}
