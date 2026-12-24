package com.aiyifan.app.feature.search

import com.aiyifan.app.core.model.VideoDetail
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class SearchResultDetailsLoader(
    private val fetchDetail: suspend (String) -> VideoDetail,
) {
    private val attemptedKeys = mutableSetOf<String>()

    suspend fun loadVisible(visibleKeys: () -> List<String>, onLoaded: (VideoDetail) -> Unit) {
        while (true) {
            val key = visibleKeys().firstOrNull { it !in attemptedKeys } ?: return
            val detail = try {
                fetchDetail(key)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
            currentCoroutineContext().ensureActive()
            attemptedKeys.add(key)
            if (detail != null) onLoaded(detail)
        }
    }
}
