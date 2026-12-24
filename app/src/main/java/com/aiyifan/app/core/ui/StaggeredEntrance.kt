package com.aiyifan.app.core.ui

import android.view.View
import android.view.animation.PathInterpolator
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.R

/**
 * 视频列表交错入场动效：
 * 420ms 微弱弹性向上滑入（cubic-bezier(0.22, 1.18, 0.36, 1)），
 * 起始下移 18dp + 0.975 轻缩放，逐项错开 38ms 并封顶前 10 项；
 * 开启系统减弱动画时静止直出。
 */
internal class StaggeredEntranceAnimator {
    private var maxAnimatedPosition = -1
    private var enabled = true

    fun reset() {
        maxAnimatedPosition = -1
    }

    fun setEnabled(enabled: Boolean) {
        this.enabled = enabled
    }

    fun animateIfNeeded(view: View, position: Int) {
        if (!enabled || position <= maxAnimatedPosition || !isMotionEnabled(view.context)) {
            view.cancelStaggeredEntrance()
            if (position > maxAnimatedPosition) maxAnimatedPosition = position
            return
        }
        maxAnimatedPosition = position
        animateStaggeredEntrance(view, position)
    }

    companion object {
        internal const val DURATION_MS = 420L
        internal const val STAGGER_STEP_MS = 38
        internal const val MAX_STAGGER_INDEX = 9
        internal const val START_SCALE = 0.975f
        internal val ELASTIC_OUT = PathInterpolator(0.22f, 1.18f, 0.36f, 1f)
    }
}

internal fun View.cancelStaggeredEntrance() {
    animate().cancel()
    animate().setStartDelay(0L)
    setTag(R.id.tag_stagger_animating, null)
    alpha = 1f
    translationY = 0f
    scaleX = 1f
    scaleY = 1f
}

internal fun animateStaggeredEntrance(view: View, index: Int) {
    if (!isMotionEnabled(view.context)) {
        view.cancelStaggeredEntrance()
        return
    }
    val offsetPx = 18f * view.resources.displayMetrics.density
    val delay = (index.coerceAtMost(StaggeredEntranceAnimator.MAX_STAGGER_INDEX) * StaggeredEntranceAnimator.STAGGER_STEP_MS).toLong()
    view.animate().cancel()
    view.setTag(R.id.tag_stagger_animating, true)
    view.alpha = 0f
    view.translationY = offsetPx
    view.scaleX = StaggeredEntranceAnimator.START_SCALE
    view.scaleY = StaggeredEntranceAnimator.START_SCALE
    view.animate()
        .alpha(1f)
        .translationY(0f)
        .scaleX(1f)
        .scaleY(1f)
        .setStartDelay(delay)
        .setDuration(StaggeredEntranceAnimator.DURATION_MS)
        .setInterpolator(StaggeredEntranceAnimator.ELASTIC_OUT)
        .withEndAction {
            view.setTag(R.id.tag_stagger_animating, null)
            view.animate().setStartDelay(0L)
            view.translationY = 0f
        }
        .start()
}

/**
 * 切换页面或 Tab 重新回到已有内容的列表时，对当前可见子项重播一轮交错弹性入场动效。
 * 不触发 Adapter 重绑，避免图片闪烁或丢失滚动位置。
 */
internal fun RecyclerView.replayStaggeredEntrance(
    include: (RecyclerView.ViewHolder) -> Boolean = { true },
) {
    if (!isMotionEnabled(context)) return
    post {
        if (!isAttachedToWindow || !isShown || childCount == 0) return@post
        val targets = (0 until childCount)
            .map { getChildAt(it) }
            .filter { it.visibility == View.VISIBLE }
            .mapNotNull { child ->
                val holder = getChildViewHolder(child) ?: return@mapNotNull null
                if (!include(holder)) return@mapNotNull null
                val pos = holder.bindingAdapterPosition.takeIf { it >= 0 }
                    ?: getChildAdapterPosition(child)
                pos to child
            }
            .sortedBy { it.first }
        targets.forEachIndexed { index, (_, child) ->
            animateStaggeredEntrance(child, index)
        }
    }
}
