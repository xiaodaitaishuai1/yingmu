package com.aiyifan.app.feature.video

import android.os.Bundle

/**
 * 播放页单实例就地切换推荐影片时的环路去重回退栈。
 *
 * 参考 Animeko `AniNavigator` 的环路消除思想与主流视频客户端单播放页体验：
 * - 若目标 `mediaKey` 已在栈中出现，先截断该位置及之后的历史，避免 `A -> B -> A` 往返循环把栈填满；
 * - 栈深上限固定为 [maxDepth]（默认 8 层），超出时淘汰栈底最早条目。
 */
internal class PlayerNavigationHistory(
    private val maxDepth: Int = DEFAULT_MAX_DEPTH,
) {
    private val stack = ArrayDeque<String>()

    fun canPop(): Boolean = stack.isNotEmpty()

    fun pushBeforeNavigating(currentMediaKey: String?, targetMediaKey: String): Boolean {
        val current = currentMediaKey?.trim().orEmpty()
        val target = targetMediaKey.trim()
        if (current.isEmpty() || target.isEmpty() || current == target) return false

        val existingTargetIndex = stack.indexOf(target)
        if (existingTargetIndex >= 0) {
            while (stack.size > existingTargetIndex) {
                stack.removeLast()
            }
            return true
        }
        val existingCurrentIndex = stack.indexOf(current)
        if (existingCurrentIndex >= 0) {
            while (stack.size > existingCurrentIndex) {
                stack.removeLast()
            }
        }
        stack.addLast(current)
        while (stack.size > maxDepth) {
            stack.removeFirst()
        }
        return true
    }

    fun popPrevious(): String? = stack.removeLastOrNull()

    fun snapshot(): ArrayList<String> = ArrayList(stack)

    fun restoreFromEntries(entries: List<String>?) {
        stack.clear()
        if (entries.isNullOrEmpty()) return
        entries.asSequence()
            .map(String::trim)
            .filter(String::isNotEmpty)
            .distinct()
            .toList()
            .takeLast(maxDepth)
            .forEach(stack::addLast)
    }

    fun saveToBundle(outState: Bundle) {
        if (stack.isNotEmpty()) {
            outState.putStringArrayList(STATE_KEY_HISTORY, snapshot())
        }
    }

    fun restoreFromBundle(savedInstanceState: Bundle?) {
        restoreFromEntries(savedInstanceState?.getStringArrayList(STATE_KEY_HISTORY))
    }

    companion object {
        const val DEFAULT_MAX_DEPTH = 8
        private const val STATE_KEY_HISTORY = "playerRelatedNavigationHistory"
    }
}
