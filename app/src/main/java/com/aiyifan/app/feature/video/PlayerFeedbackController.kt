package com.aiyifan.app.feature.video

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.isVisible

/**
 * 播放器统一提示状态机（纯 JVM 可测）：
 * - 瞬时提示（手势调节、设置变更、页面内轻提示）优先展示，结束或超时后自动恢复持续提示。
 * - 持续提示（如「即将播放下一集」）在无瞬时提示且未锁屏时显示。
 * - 全屏锁屏期间屏蔽所有提示，解锁后自动恢复仍生效的持续提示。
 */
internal class PlayerFeedbackState(
    private val defaultAutoHideDelayMs: Long = DEFAULT_AUTO_HIDE_DELAY_MS,
    private val render: (visible: Boolean, text: CharSequence?, announcePolite: Boolean) -> Unit,
    private val scheduleAutoHide: (delayMs: Long, action: () -> Unit) -> Unit,
    private val cancelAutoHide: () -> Unit,
) {
    private var persistentHint: CharSequence? = null
    private var transientActive = false
    private var locked = false

    fun setLocked(isLocked: Boolean) {
        if (locked == isLocked) return
        locked = isLocked
        if (isLocked) {
            cancelAutoHide()
            transientActive = false
            render(false, null, false)
        } else if (!transientActive) {
            renderPersistent()
        }
    }

    fun setPersistentHint(text: CharSequence?) {
        if (persistentHint == text) return
        persistentHint = text
        if (!transientActive && !locked) {
            renderPersistent()
        }
    }

    fun showTransient(
        text: CharSequence,
        autoHideDelayMs: Long? = defaultAutoHideDelayMs,
        announcePolite: Boolean = true,
    ) {
        if (locked) return
        cancelAutoHide()
        transientActive = true
        render(true, text, announcePolite)
        if (autoHideDelayMs != null && autoHideDelayMs > 0L) {
            scheduleAutoHide(autoHideDelayMs) { clearTransient() }
        }
    }

    fun clearTransient() {
        cancelAutoHide()
        if (!transientActive) return
        transientActive = false
        renderPersistent()
    }

    fun reset() {
        cancelAutoHide()
        transientActive = false
        persistentHint = null
        render(false, null, false)
    }

    private fun renderPersistent() {
        val hint = persistentHint
        if (locked || hint.isNullOrEmpty()) {
            render(false, null, false)
        } else {
            render(true, hint, true)
        }
    }

    companion object {
        const val DEFAULT_AUTO_HIDE_DELAY_MS = 1_500L
        const val MESSAGE_AUTO_HIDE_DELAY_MS = 2_200L
    }
}

/**
 * 统一管理播放器内提示视图的显示位置与状态。
 * 竖屏与全屏均固定在顶栏安全区正下方居中位置，保持 translationY = 0f。
 */
internal class PlayerFeedbackController(
    private val feedbackView: TextView,
    private val defaultAutoHideDelayMs: Long = PlayerFeedbackState.DEFAULT_AUTO_HIDE_DELAY_MS,
) {
    private var pendingAutoHide: Runnable? = null

    private val state = PlayerFeedbackState(
        defaultAutoHideDelayMs = defaultAutoHideDelayMs,
        render = { visible, text, announcePolite ->
            val targetLiveRegion = if (announcePolite) {
                View.ACCESSIBILITY_LIVE_REGION_POLITE
            } else {
                View.ACCESSIBILITY_LIVE_REGION_NONE
            }
            if (feedbackView.accessibilityLiveRegion != targetLiveRegion) {
                feedbackView.accessibilityLiveRegion = targetLiveRegion
            }
            if (visible && !text.isNullOrEmpty()) {
                if (feedbackView.text?.toString() != text.toString()) {
                    feedbackView.text = text
                }
                if (feedbackView.translationY != 0f) {
                    feedbackView.translationY = 0f
                }
                if (!feedbackView.isVisible) {
                    feedbackView.isVisible = true
                }
            } else if (feedbackView.isVisible) {
                feedbackView.isVisible = false
            }
        },
        scheduleAutoHide = { delayMs, action ->
            val task = Runnable {
                pendingAutoHide = null
                action()
            }
            pendingAutoHide = task
            feedbackView.postDelayed(task, delayMs)
        },
        cancelAutoHide = {
            pendingAutoHide?.let { feedbackView.removeCallbacks(it) }
            pendingAutoHide = null
        },
    )

    fun updateTopMargin(topMarginPx: Int) {
        val params = feedbackView.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        if (params.topMargin != topMarginPx) {
            params.topMargin = topMarginPx
            feedbackView.layoutParams = params
        }
        if (feedbackView.translationY != 0f) {
            feedbackView.translationY = 0f
        }
    }

    fun setLocked(isLocked: Boolean) = state.setLocked(isLocked)

    fun setPersistentHint(text: CharSequence?) = state.setPersistentHint(text)

    fun showTransient(
        text: CharSequence,
        autoHideDelayMs: Long? = defaultAutoHideDelayMs,
        announcePolite: Boolean = true,
    ) = state.showTransient(text, autoHideDelayMs, announcePolite)

    fun clearTransient() = state.clearTransient()

    fun reset() = state.reset()

    companion object {
        const val DEFAULT_AUTO_HIDE_DELAY_MS = PlayerFeedbackState.DEFAULT_AUTO_HIDE_DELAY_MS
        const val MESSAGE_AUTO_HIDE_DELAY_MS = PlayerFeedbackState.MESSAGE_AUTO_HIDE_DELAY_MS
    }
}
