package com.aiyifan.app.feature.download

import androidx.annotation.StringRes

internal data class QueueEntryCandidate(
    val id: String,
    val mediaTitle: String?,
    val episodeTitle: String?,
    val state: LibraryEpisodeState,
    val readable: Boolean,
    val bytesDownloaded: Long,
    val contentLength: Long,
    val segmentPercent: Float,
)

internal sealed interface QueuePrimaryBadge {
    data class Active(val count: Int) : QueuePrimaryBadge
    data class Failed(val count: Int) : QueuePrimaryBadge
    data object Paused : QueuePrimaryBadge
    data class StateLabel(@param:StringRes val labelRes: Int) : QueuePrimaryBadge
}

internal sealed interface QueueMeta {
    data object Hidden : QueueMeta
    data class TotalOnly(val totalCount: Int) : QueueMeta
    data class PageOnly(val page: Int, val activeCount: Int) : QueueMeta
    data class PageAndTotal(val page: Int, val activeCount: Int, val totalCount: Int) : QueueMeta
}

internal sealed interface QueueSlotStatus {
    data object Preparing : QueueSlotStatus
    data class ActivePercent(val percent: Int?) : QueueSlotStatus
    data class Failed(val percent: Int?, val readable: Boolean) : QueueSlotStatus
    data class IdlePercent(val percent: Int?) : QueueSlotStatus
}

internal enum class QueueProgressTone {
    ACTIVE,
    FAILED,
    IDLE,
}

internal data class QueueEntryModel(
    val displayedTaskId: String,
    val primaryBadge: QueuePrimaryBadge,
    val secondaryFailedCount: Int?,
    val meta: QueueMeta,
    val totalQueueCount: Int,
    val slotTitle: String?,
    @param:StringRes val fallbackTitleRes: Int,
    val slotStatus: QueueSlotStatus,
    val progress: Int?,
    val progressTone: QueueProgressTone,
    val canAutoCycle: Boolean,
    val shouldAnimateSlot: Boolean,
)

internal fun resolveQueueEntryModel(
    candidates: List<QueueEntryCandidate>,
    previousTaskId: String?,
    advance: Boolean = false,
): QueueEntryModel? {
    if (candidates.isEmpty()) return null
    val nonRemoving = candidates.filterNot { it.state == LibraryEpisodeState.REMOVING }
    val pool = nonRemoving.ifEmpty { candidates }
    val totalCount = pool.size

    val active = pool.filter {
        it.readable && (it.state == LibraryEpisodeState.DOWNLOADING || it.state == LibraryEpisodeState.PREPARING)
    }
    val failed = pool.filter { !it.readable || it.state == LibraryEpisodeState.FAILED }
    val paused = pool.filter { it.readable && it.state == LibraryEpisodeState.PAUSED }
    val waiting = pool.filter {
        it.readable && it.state in setOf(
            LibraryEpisodeState.WAITING_WIFI,
            LibraryEpisodeState.WAITING_NETWORK,
            LibraryEpisodeState.QUEUED,
        )
    }

    return when {
        active.isNotEmpty() -> buildActiveModel(
            active = active,
            failedCount = failed.size,
            totalCount = totalCount,
            previousTaskId = previousTaskId,
            advance = advance,
        )
        failed.isNotEmpty() -> buildFailedModel(
            failed = failed,
            totalCount = totalCount,
            previousTaskId = previousTaskId,
        )
        paused.isNotEmpty() -> buildPausedModel(
            paused = paused,
            totalCount = totalCount,
            previousTaskId = previousTaskId,
        )
        else -> buildWaitingOrFallbackModel(
            lead = waiting.firstOrNull() ?: pool.first(),
            totalCount = totalCount,
            previousTaskId = previousTaskId,
        )
    }
}

private fun buildActiveModel(
    active: List<QueueEntryCandidate>,
    failedCount: Int,
    totalCount: Int,
    previousTaskId: String?,
    advance: Boolean,
): QueueEntryModel {
    val prevIndex = previousTaskId?.let { id -> active.indexOfFirst { it.id == id } } ?: -1
    val selectedIndex = when {
        prevIndex < 0 -> 0
        advance && active.size > 1 -> (prevIndex + 1) % active.size
        else -> prevIndex
    }
    val selected = active[selectedIndex]
    val isPreparing = selected.state == LibraryEpisodeState.PREPARING
    val percent = if (isPreparing) null else selected.measuredPercent()?.coerceIn(0, 100)
    val secondaryFailed = failedCount.takeIf { it > 0 }
    val meta = when {
        active.size > 1 && totalCount > active.size && secondaryFailed == null ->
            QueueMeta.PageAndTotal(page = selectedIndex + 1, activeCount = active.size, totalCount = totalCount)
        active.size > 1 ->
            QueueMeta.PageOnly(page = selectedIndex + 1, activeCount = active.size)
        totalCount > 1 ->
            QueueMeta.TotalOnly(totalCount = totalCount)
        else -> QueueMeta.Hidden
    }
    val slotStatus = if (isPreparing) {
        QueueSlotStatus.Preparing
    } else {
        QueueSlotStatus.ActivePercent(percent)
    }
    return QueueEntryModel(
        displayedTaskId = selected.id,
        primaryBadge = QueuePrimaryBadge.Active(active.size),
        secondaryFailedCount = secondaryFailed,
        meta = meta,
        totalQueueCount = totalCount,
        slotTitle = selected.combinedTitle(),
        fallbackTitleRes = selected.state.label(),
        slotStatus = slotStatus,
        progress = percent,
        progressTone = QueueProgressTone.ACTIVE,
        canAutoCycle = active.size > 1,
        shouldAnimateSlot = previousTaskId != null && previousTaskId != selected.id,
    )
}

private fun buildFailedModel(
    failed: List<QueueEntryCandidate>,
    totalCount: Int,
    previousTaskId: String?,
): QueueEntryModel {
    val lead = failed.first()
    val percent = if (lead.readable) lead.measuredPercent()?.coerceIn(0, 100) else null
    return QueueEntryModel(
        displayedTaskId = lead.id,
        primaryBadge = QueuePrimaryBadge.Failed(failed.size),
        secondaryFailedCount = null,
        meta = if (totalCount > 1) QueueMeta.TotalOnly(totalCount) else QueueMeta.Hidden,
        totalQueueCount = totalCount,
        slotTitle = if (lead.readable) lead.combinedTitle() else null,
        fallbackTitleRes = if (lead.readable) LibraryEpisodeState.FAILED.label() else com.aiyifan.app.R.string.download_unreadable,
        slotStatus = QueueSlotStatus.Failed(percent = percent, readable = lead.readable),
        progress = percent,
        progressTone = QueueProgressTone.FAILED,
        canAutoCycle = false,
        shouldAnimateSlot = previousTaskId != null && previousTaskId != lead.id,
    )
}

private fun buildPausedModel(
    paused: List<QueueEntryCandidate>,
    totalCount: Int,
    previousTaskId: String?,
): QueueEntryModel {
    val lead = paused.first()
    val percent = lead.measuredPercent()?.coerceIn(0, 100)
    return QueueEntryModel(
        displayedTaskId = lead.id,
        primaryBadge = QueuePrimaryBadge.Paused,
        secondaryFailedCount = null,
        meta = if (totalCount > 1) QueueMeta.TotalOnly(totalCount) else QueueMeta.Hidden,
        totalQueueCount = totalCount,
        slotTitle = lead.combinedTitle(),
        fallbackTitleRes = LibraryEpisodeState.PAUSED.label(),
        slotStatus = QueueSlotStatus.IdlePercent(percent),
        progress = percent,
        progressTone = QueueProgressTone.IDLE,
        canAutoCycle = false,
        shouldAnimateSlot = previousTaskId != null && previousTaskId != lead.id,
    )
}

private fun buildWaitingOrFallbackModel(
    lead: QueueEntryCandidate,
    totalCount: Int,
    previousTaskId: String?,
): QueueEntryModel {
    val percent = lead.measuredPercent()?.coerceIn(0, 100)
    return QueueEntryModel(
        displayedTaskId = lead.id,
        primaryBadge = QueuePrimaryBadge.StateLabel(lead.state.label()),
        secondaryFailedCount = null,
        meta = if (totalCount > 1) QueueMeta.TotalOnly(totalCount) else QueueMeta.Hidden,
        totalQueueCount = totalCount,
        slotTitle = lead.combinedTitle(),
        fallbackTitleRes = lead.state.label(),
        slotStatus = QueueSlotStatus.IdlePercent(percent),
        progress = percent,
        progressTone = QueueProgressTone.IDLE,
        canAutoCycle = false,
        shouldAnimateSlot = previousTaskId != null && previousTaskId != lead.id,
    )
}

private fun QueueEntryCandidate.combinedTitle(): String? =
    listOfNotNull(mediaTitle?.trim(), episodeTitle?.trim())
        .filter { it.isNotEmpty() }
        .joinToString(" · ")
        .ifEmpty { null }

private fun QueueEntryCandidate.measuredPercent(): Int? =
    downloadPercent(bytesDownloaded, contentLength, segmentPercent)

internal fun composeQueueEntryAccessibilityDescription(
    model: QueueEntryModel,
    queueTitle: String,
    primaryBadgeText: String,
    failedBadgeText: String?,
    metaText: String?,
    totalCountText: (Int) -> String,
    slotTitleText: String?,
    preparingLabel: String,
    failedLabel: String,
): String {
    val separateTotalText = when (val meta = model.meta) {
        is QueueMeta.PageOnly -> if (model.totalQueueCount > meta.activeCount) {
            totalCountText(model.totalQueueCount)
        } else {
            null
        }
        QueueMeta.Hidden -> if (model.totalQueueCount > 1) {
            totalCountText(model.totalQueueCount)
        } else {
            null
        }
        is QueueMeta.TotalOnly, is QueueMeta.PageAndTotal -> null
    }
    val discreteSlotState = when (val status = model.slotStatus) {
        QueueSlotStatus.Preparing -> preparingLabel
        is QueueSlotStatus.Failed -> if (status.readable) failedLabel else null
        is QueueSlotStatus.ActivePercent, is QueueSlotStatus.IdlePercent -> null
    }
    return listOfNotNull(
        queueTitle,
        primaryBadgeText,
        failedBadgeText,
        metaText,
        separateTotalText,
        slotTitleText?.trim()?.takeIf { it.isNotEmpty() },
        discreteSlotState,
    ).distinct().joinToString("，")
}
