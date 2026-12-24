package com.aiyifan.app.core.data.remote

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * 同一 key 的并发请求合并：先到的那个真正执行，其余等待它的结果。
 *
 * 用于「详情页预取」与「用户点集」同时发生的情况——否则会向同一地址
 * 发两次请求，既浪费一个 RTT，也可能让两次结果互相覆盖。
 *
 * 取消语义是这里最容易出错的地方：发起方被取消（例如预取协程随页面关闭而取消）
 * **不等于**等待方也该被取消——等待方可能是用户真正点的那一次。
 * 所以发起方取消时，等待方会自己接手重新执行，而不是收到 CancellationException。
 *
 * 失败不在这里缓存：等待方拿到异常后可以自行重试。
 */
internal class InFlightRequests<K, V> {
    private data class Flight<V>(val deferred: CompletableDeferred<Result<V>>)

    private val flights = HashMap<K, Flight<V>>()

    suspend fun run(key: K, reuseResult: Boolean = true, block: suspend () -> V): V {
        while (true) {
            currentCoroutineContext().ensureActive()
            val flight: Flight<V>?
            val isOwner: Boolean
            synchronized(flights) {
                val existing = flights[key]
                if (existing != null) {
                    flight = existing
                    isOwner = false
                } else {
                    flight = Flight(CompletableDeferred())
                    flights[key] = flight
                    isOwner = true
                }
            }
            if (isOwner) return runOwned(key, flight!!, block)

            val shared = try {
                flight!!.deferred.await()
            } catch (error: kotlinx.coroutines.CancellationException) {
                // 自己真的被取消：穿透，不要吞。
                currentCoroutineContext().ensureActive()
                throw error
            }
            // 强刷等前一个请求结束后独立执行，避免旧结果覆盖新缓存。
            if (!reuseResult) continue
            // 发起方被取消时，等待方接手重跑一次，而不是把这次调用也判死。
            val value = shared.getOrElse { error ->
                if (error is kotlinx.coroutines.CancellationException) continue
                throw error
            }
            return value
        }
    }

    private suspend fun runOwned(key: K, flight: Flight<V>, block: suspend () -> V): V {
        val result = try {
            Result.success(block())
        } catch (error: Throwable) {
            // 无论成功、失败还是被取消，都要让出位置，等待方能重新发起。
            synchronized(flights) { flights.remove(key) }
            flight.deferred.complete(Result.failure(error))
            throw error
        }
        synchronized(flights) { flights.remove(key) }
        flight.deferred.complete(result)
        return result.getOrThrow()
    }
}
