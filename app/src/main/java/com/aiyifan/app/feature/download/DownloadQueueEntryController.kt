package com.aiyifan.app.feature.download

import android.content.Context
import android.view.View
import android.view.animation.PathInterpolator
import androidx.core.view.isVisible
import com.aiyifan.app.R
import com.aiyifan.app.core.ui.isMotionEnabled
import com.aiyifan.app.databinding.FragmentDownloadLibraryBinding
import com.aiyifan.app.databinding.ViewDownloadQueueSlotBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 控制下载首页顶部「下载任务」入口卡的双缓冲整槽上下翻滚轮播与宏观队列状态展示。
 * - 实时字节进度更新仅在当前活跃槽位就地刷新，不重置轮播计时器；
 * - 当前展示任务完成出队或到达 3.2s 轮播周期时，沿 Y 轴整槽向上翻滚至下一活跃任务；
 * - 页面隐藏、进入编辑态、单任务或系统开启减弱动画时停止周期轮播并静止展示首项。
 */
internal class DownloadQueueEntryController(
    private val binding: FragmentDownloadLibraryBinding,
    private val scope: CoroutineScope,
    private val isHostInteractive: () -> Boolean,
) {
    private var activeSlot: ViewDownloadQueueSlotBinding = binding.queueSlotPrimary
    private var standbySlot: ViewDownloadQueueSlotBinding = binding.queueSlotSecondary
    private var latestCandidates: List<QueueEntryCandidate> = emptyList()
    private var displayedTaskId: String? = null
    private var lastAccessibilityDescription: String? = null
    private var cycleJob: Job? = null
    private var slotTransitionRunning = false
    private var transitionGeneration = 0

    init {
        activeSlot.root.visibility = View.VISIBLE
        standbySlot.root.visibility = View.INVISIBLE
    }

    fun submit(candidates: List<QueueEntryCandidate>, editing: Boolean) {
        latestCandidates = candidates
        val visible = !editing && candidates.isNotEmpty()
        binding.queueEntry.isVisible = visible
        if (!visible) {
            resetState()
            return
        }
        val context = binding.root.context
        val interactiveAndAnimated = isHostInteractive() && isMotionEnabled(context)
        val effectivePreviousId = if (interactiveAndAnimated) displayedTaskId else null
        val model = resolveQueueEntryModel(
            candidates = candidates,
            previousTaskId = effectivePreviousId,
            advance = false,
        ) ?: run {
            binding.queueEntry.isVisible = false
            resetState()
            return
        }
        val taskSwitched = effectivePreviousId != null && effectivePreviousId != model.displayedTaskId
        displayedTaskId = model.displayedTaskId
        applyModel(model)
        syncAutoCycle(model.canAutoCycle, restartTimer = taskSwitched)
    }

    fun onHostVisibilityChanged() {
        if (!binding.queueEntry.isVisible || latestCandidates.isEmpty()) {
            stopAutoCycle()
            return
        }
        val context = binding.root.context
        if (!isHostInteractive() || !isMotionEnabled(context)) {
            stopAutoCycle()
            cancelSlotAnimations()
            val resetModel = resolveQueueEntryModel(
                candidates = latestCandidates,
                previousTaskId = null,
                advance = false,
            ) ?: return
            displayedTaskId = resetModel.displayedTaskId
            applyModel(resetModel)
            return
        }
        val canCycle = resolveQueueEntryModel(
            candidates = latestCandidates,
            previousTaskId = displayedTaskId,
            advance = false,
        )?.canAutoCycle == true
        syncAutoCycle(canCycle, restartTimer = false)
    }

    fun release() {
        stopAutoCycle()
        cancelSlotAnimations()
    }

    private fun stepToNextActiveTask() {
        if (!binding.queueEntry.isVisible || !isHostInteractive()) {
            stopAutoCycle()
            return
        }
        val context = binding.root.context
        if (!isMotionEnabled(context)) {
            onHostVisibilityChanged()
            return
        }
        val model = resolveQueueEntryModel(
            candidates = latestCandidates,
            previousTaskId = displayedTaskId,
            advance = true,
        ) ?: return
        displayedTaskId = model.displayedTaskId
        applyModel(model)
        if (!model.canAutoCycle) stopAutoCycle()
    }

    private fun applyModel(model: QueueEntryModel) {
        val context = binding.root.context
        val primaryBadgeText = renderPrimaryBadge(context, model.primaryBadge)
        val failedBadgeText = renderSecondaryFailedBadge(context, model.secondaryFailedCount)
        val metaText = renderMeta(context, model.meta)

        if (model.shouldAnimateSlot && isMotionEnabled(context) && binding.queueEntry.isLaidOut) {
            animateToStandbySlot(context, model)
        } else {
            bindSlot(context, activeSlot, model)
            if (!slotTransitionRunning) {
                activeSlot.root.visibility = View.VISIBLE
                activeSlot.root.translationY = 0f
                activeSlot.root.alpha = 1f
                standbySlot.root.visibility = View.INVISIBLE
                standbySlot.root.translationY = 0f
                standbySlot.root.alpha = 1f
            }
        }

        updateAccessibilityDescription(
            context = context,
            model = model,
            primaryBadgeText = primaryBadgeText,
            failedBadgeText = failedBadgeText,
            metaText = metaText,
        )
    }

    private fun updateAccessibilityDescription(
        context: Context,
        model: QueueEntryModel,
        primaryBadgeText: String,
        failedBadgeText: String?,
        metaText: String?,
    ) {
        val description = composeQueueEntryAccessibilityDescription(
            model = model,
            queueTitle = context.getString(R.string.download_queue_title),
            primaryBadgeText = primaryBadgeText,
            failedBadgeText = failedBadgeText,
            metaText = metaText,
            totalCountText = { count -> context.getString(R.string.download_queue_total_count, count) },
            slotTitleText = activeSlot.slotTitle.text?.toString(),
            preparingLabel = context.getString(R.string.download_queue_slot_preparing),
            failedLabel = context.getString(R.string.download_queue_badge_failed_full),
        )
        if (description != lastAccessibilityDescription) {
            lastAccessibilityDescription = description
            binding.queueEntry.contentDescription = description
        }
    }

    private fun animateToStandbySlot(context: Context, model: QueueEntryModel) {
        val outgoing = activeSlot
        val incoming = standbySlot
        outgoing.root.animate().cancel()
        incoming.root.animate().cancel()

        bindSlot(context, incoming, model)
        val density = context.resources.displayMetrics.density
        val travelPx = binding.queueSlotViewport.height
            .takeIf { it > 0 }
            ?.toFloat()
            ?: (DEFAULT_SLOT_TRAVEL_DP * density)

        val generation = ++transitionGeneration
        slotTransitionRunning = true
        activeSlot = incoming
        standbySlot = outgoing

        incoming.root.visibility = View.VISIBLE
        incoming.root.translationY = travelPx
        incoming.root.alpha = 0f
        incoming.root.animate()
            .translationY(0f)
            .alpha(1f)
            .setDuration(SLOT_ROLL_DURATION_MS)
            .setInterpolator(SLOT_ROLL_EASE)
            .withEndAction {
                if (generation == transitionGeneration) {
                    slotTransitionRunning = false
                }
            }
            .start()

        outgoing.root.translationY = 0f
        outgoing.root.alpha = 1f
        outgoing.root.animate()
            .translationY(-travelPx)
            .alpha(0f)
            .setDuration(SLOT_ROLL_DURATION_MS)
            .setInterpolator(SLOT_ROLL_EASE)
            .withEndAction {
                if (generation == transitionGeneration && outgoing === standbySlot) {
                    outgoing.root.visibility = View.INVISIBLE
                    outgoing.root.translationY = 0f
                    outgoing.root.alpha = 1f
                }
            }
            .start()
    }

    private fun bindSlot(
        context: Context,
        slot: ViewDownloadQueueSlotBinding,
        model: QueueEntryModel,
    ) {
        slot.slotTitle.text = model.slotTitle ?: context.getString(model.fallbackTitleRes)
        when (val status = model.slotStatus) {
            QueueSlotStatus.Preparing -> {
                slot.slotStatus.isVisible = true
                slot.slotStatus.text = context.getString(R.string.download_queue_slot_preparing)
                slot.slotStatus.setTextColor(context.getColor(R.color.accent_text))
            }
            is QueueSlotStatus.ActivePercent -> {
                slot.slotStatus.isVisible = status.percent != null
                slot.slotStatus.text = status.percent
                    ?.let { context.getString(R.string.download_row_percent, it) }
                    .orEmpty()
                slot.slotStatus.setTextColor(context.getColor(R.color.accent_text))
            }
            is QueueSlotStatus.Failed -> {
                slot.slotStatus.isVisible = status.readable
                slot.slotStatus.text = when {
                    !status.readable -> ""
                    status.percent != null && status.percent > 0 ->
                        context.getString(R.string.download_queue_slot_failed_percent, status.percent)
                    else -> context.getString(R.string.download_queue_badge_failed_full)
                }
                slot.slotStatus.setTextColor(context.getColor(R.color.destructive_text))
            }
            is QueueSlotStatus.IdlePercent -> {
                slot.slotStatus.isVisible = status.percent != null
                slot.slotStatus.text = status.percent
                    ?.let { context.getString(R.string.download_row_percent, it) }
                    .orEmpty()
                slot.slotStatus.setTextColor(context.getColor(R.color.text_secondary))
            }
        }
        val indicatorColor = when (model.progressTone) {
            QueueProgressTone.ACTIVE -> R.color.accent
            QueueProgressTone.FAILED -> R.color.destructive_text
            QueueProgressTone.IDLE -> R.color.text_secondary
        }
        // 进度条轨道保持常驻占位以锁定 AppBarLayout 内的卡片高度，未知进度时以 0 填充空轨且不展示虚假 0% 文字。
        slot.slotProgress.setIndicatorColor(context.getColor(indicatorColor))
        slot.slotProgress.alpha = if (model.progressTone == QueueProgressTone.IDLE) IDLE_PROGRESS_ALPHA else 1f
        slot.slotProgress.setProgressCompat((model.progress ?: 0).coerceIn(0, 100), false)
    }

    private fun renderPrimaryBadge(context: Context, badge: QueuePrimaryBadge): String {
        val text: String
        val bgRes: Int
        val colorRes: Int
        when (badge) {
            is QueuePrimaryBadge.Active -> {
                text = context.getString(R.string.download_queue_active_badge, badge.count)
                bgRes = R.drawable.bg_mine_icon
                colorRes = R.color.accent_text
            }
            is QueuePrimaryBadge.Failed -> {
                text = context.getString(R.string.download_queue_failed_count_badge, badge.count)
                bgRes = R.drawable.bg_queue_badge_failed
                colorRes = R.color.destructive_text
            }
            QueuePrimaryBadge.Paused -> {
                text = context.getString(R.string.download_queue_paused_badge)
                bgRes = R.drawable.bg_download_size_tag
                colorRes = R.color.text_secondary
            }
            is QueuePrimaryBadge.StateLabel -> {
                text = context.getString(badge.labelRes)
                bgRes = R.drawable.bg_download_size_tag
                colorRes = R.color.text_secondary
            }
        }
        binding.queueStatusBadge.text = text
        binding.queueStatusBadge.setBackgroundResource(bgRes)
        binding.queueStatusBadge.setTextColor(context.getColor(colorRes))
        return text
    }

    private fun renderSecondaryFailedBadge(context: Context, failedCount: Int?): String? {
        if (failedCount == null || failedCount <= 0) {
            binding.queueFailedBadge.isVisible = false
            return null
        }
        val text = context.getString(R.string.download_queue_failed_count_badge, failedCount)
        binding.queueFailedBadge.text = text
        binding.queueFailedBadge.isVisible = true
        return text
    }

    private fun renderMeta(context: Context, meta: QueueMeta): String? {
        val text = when (meta) {
            QueueMeta.Hidden -> null
            is QueueMeta.TotalOnly -> context.getString(R.string.download_queue_total_count, meta.totalCount)
            is QueueMeta.PageOnly -> context.getString(R.string.download_queue_page_only, meta.page, meta.activeCount)
            is QueueMeta.PageAndTotal -> context.getString(
                R.string.download_queue_page_with_total,
                meta.page,
                meta.activeCount,
                meta.totalCount,
            )
        }
        binding.queueMeta.isVisible = text != null
        binding.queueMeta.text = text.orEmpty()
        return text
    }

    private fun syncAutoCycle(canAutoCycle: Boolean, restartTimer: Boolean) {
        val context = binding.root.context
        val shouldRun = canAutoCycle && binding.queueEntry.isVisible && isHostInteractive() && isMotionEnabled(context)
        if (!shouldRun) {
            stopAutoCycle()
            return
        }
        if (restartTimer || cycleJob?.isActive != true) {
            stopAutoCycle()
            cycleJob = scope.launch {
                while (isActive) {
                    delay(CYCLE_INTERVAL_MS)
                    stepToNextActiveTask()
                }
            }
        }
    }

    private fun stopAutoCycle() {
        cycleJob?.cancel()
        cycleJob = null
    }

    private fun cancelSlotAnimations() {
        transitionGeneration++
        slotTransitionRunning = false
        activeSlot.root.animate().cancel()
        standbySlot.root.animate().cancel()
    }

    private fun resetState() {
        stopAutoCycle()
        cancelSlotAnimations()
        displayedTaskId = null
        lastAccessibilityDescription = null
        activeSlot.root.visibility = View.VISIBLE
        activeSlot.root.translationY = 0f
        activeSlot.root.alpha = 1f
        standbySlot.root.visibility = View.INVISIBLE
        standbySlot.root.translationY = 0f
        standbySlot.root.alpha = 1f
    }

    companion object {
        internal const val CYCLE_INTERVAL_MS = 3_200L
        internal const val SLOT_ROLL_DURATION_MS = 280L
        private const val DEFAULT_SLOT_TRAVEL_DP = 28f
        private const val IDLE_PROGRESS_ALPHA = 0.55f
        private val SLOT_ROLL_EASE = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    }
}
