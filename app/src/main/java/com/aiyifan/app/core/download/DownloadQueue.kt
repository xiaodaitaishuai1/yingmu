@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.aiyifan.app.core.download

import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal const val STOP_REASON_QUEUE = 4

/** Media3 resets startTimeMs on retry. Only admit tasks that have a slot in the original queue. */
internal class DownloadQueue(
    private val manager: DownloadManager,
    private val policy: DownloadNetworkPolicy,
) : DownloadManager.Listener {
    private val orderLock = Mutex()
    private var lastOrder: Long? = null
    private val orders = mutableMapOf<String, Long>()
    // Media3 applies commands asynchronously. Reserve slots and respect pauses until acknowledged.
    private val pendingReasons = mutableMapOf<String, Int>()

    fun waitingReason(id: String): Int =
        if (policy.stopReason(id) == STOP_REASON_WIFI) STOP_REASON_WIFI else STOP_REASON_QUEUE

    suspend fun nextOrder(): Long = orderLock.withLock {
        val previous = lastOrder ?: withContext(Dispatchers.IO) {
            manager.downloadIndex.getDownloads().use { cursor ->
                var latest = 0L
                while (cursor.moveToNext()) {
                    val download = cursor.download
                    latest = maxOf(latest, download.originalOrder())
                }
                latest
            }
        }
        maxOf(System.currentTimeMillis(), previous + 1).also { lastOrder = it }
    }

    private fun Download.originalOrder() =
        DownloadMetadata.decode(request.data)?.queueOrder ?: startTimeMs

    override fun onInitialized(downloadManager: DownloadManager) = reconcile()

    override fun onDownloadChanged(downloadManager: DownloadManager, download: Download, finalException: Exception?) {
        val id = download.request.id
        if (download.isTerminalState || download.state == Download.STATE_REMOVING) {
            orders.remove(id)
            pendingReasons.remove(id)
        } else if (pendingReasons[id] == download.stopReason) {
            pendingReasons.remove(id)
        }
        reconcile()
    }

    override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) {
        orders.remove(download.request.id)
        pendingReasons.remove(download.request.id)
        reconcile()
    }

    fun setReason(task: Download, reason: Int) {
        val id = task.request.id
        if ((pendingReasons[id] ?: task.stopReason) == reason) return
        pendingReasons[id] = reason
        manager.setStopReason(id, reason)
    }

    fun setParallelDownloads(limit: Int) {
        // Demote excess tasks before Media3 can choose them by its reset-on-retry start time.
        if (limit < manager.maxParallelDownloads) reconcile(limit)
        manager.maxParallelDownloads = limit
        reconcile()
    }

    fun reconcile(limit: Int = manager.maxParallelDownloads) {
        val trusted = policy.isTrustedNetwork()
        val eligible = manager.currentDownloads.filter { task ->
            if (task.state == Download.STATE_REMOVING || task.state == Download.STATE_RESTARTING) return@filter false
            val id = task.request.id
            val reason = pendingReasons[id] ?: task.stopReason
            if (reason != Download.STOP_REASON_NONE && reason != STOP_REASON_QUEUE && reason != STOP_REASON_WIFI) {
                return@filter false
            }
            if (trusted || policy.authorized(id)) return@filter true
            setReason(task, STOP_REASON_WIFI)
            false
        }
        val sorted = eligible.sortedWith(
            compareByDescending<Download> { it.state == Download.STATE_DOWNLOADING }
                .thenBy { orders.getOrPut(it.request.id) { it.originalOrder() } }
                .thenBy { it.request.id },
        )
        sorted.drop(limit).forEach { setReason(it, STOP_REASON_QUEUE) }
        sorted.take(limit).forEach { setReason(it, Download.STOP_REASON_NONE) }
    }
}
