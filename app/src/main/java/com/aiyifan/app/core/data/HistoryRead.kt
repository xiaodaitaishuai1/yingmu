package com.aiyifan.app.core.data

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** null 表示读取失败，与成功读取到空列表区分。取消页面时不发布回退结果。 */
internal suspend inline fun <T> readHistoryOrNull(read: () -> T): T? = try {
    read()
} catch (error: CancellationException) {
    throw error
} catch (error: Exception) {
    currentCoroutineContext().ensureActive()
    Log.w("WatchHistory", "History unavailable: ${error.javaClass.simpleName}")
    null
}
