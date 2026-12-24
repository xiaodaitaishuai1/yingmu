package com.aiyifan.app.core.ui

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.View.MeasureSpec
import android.widget.LinearLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.R

/**
 * 选集轨卡片的宽度夹取规则，抽成纯函数，便于在没有设备、也没有 Robolectric 的机器上单测。
 *
 * 上限的意图是「手机一屏约 2.5 个卡片」。两个约束都必须守住：
 * 1. 区间 max ≥ min：窄窗折算出来可能比下限还小，直接 coerceIn 会抛 IllegalArgumentException。
 * 2. 上限只由手机屏宽定义：平板 / 桌面宽屏下一屏能摆更多张是正常的，不应把卡片拉得更宽。
 */
internal object EpisodeCardWidthPolicy {

    /** 手机一屏大约放下 2.5 个卡片。 */
    private const val CARDS_PER_SCREEN = 2.5f

    /**
     * 轨道真实可用宽度下一屏约 2.5 个卡片的宽度上限。
     *
     * 用轨道自己的宽度而不是屏幕宽度：分屏 / 自由窗口下 displayMetrics.widthPixels
     * 仍是整块屏幕（API 30 以下尤其如此），平板详情列还会被 content_max_width 限宽，
     * 按屏幕算出来的上限和实际视口没有关系。
     *
     * 也没有反过来用 widthMeasureSpec：横向 LinearLayoutManager 给子项的是 UNSPECIFIED，
     * size 恒为 0，按它算会永远退回常量上限。
     *
     * @param phoneMaxWidthPx 手机上的宽度上限，由调用方从 `episode_card_max_width` 读取。
     *   不在这里写死：dimen 是设计师改的地方，代码里再来一份常量会出现两个真值来源。
     */
    fun softMax(
        railWidthPx: Int,
        density: Float,
        minWidthPx: Int,
        phoneMaxWidthPx: Int,
    ): Int {
        if (railWidthPx <= 0) return minWidthPx
        return (railWidthPx / CARDS_PER_SCREEN).toInt()
            .coerceIn(minWidthPx, phoneMaxWidthPx.coerceAtLeast(minWidthPx))
    }

    /** 自然宽度先夹进 [minWidthPx, maxWidthPx]，再按父级约束收窄；EXACTLY 时完全服从父级。 */
    fun boundedWidth(
        naturalWidthPx: Int,
        minWidthPx: Int,
        maxWidthPx: Int,
        availableWidthPx: Int,
        mode: Int,
    ): Int {
        val max = maxWidthPx.coerceAtLeast(minWidthPx)
        val bounded = naturalWidthPx.coerceIn(minWidthPx, max)
        return when (mode) {
            MeasureSpec.EXACTLY -> availableWidthPx
            MeasureSpec.AT_MOST -> bounded.coerceAtMost(availableWidthPx)
            else -> bounded
        }
    }
}

/**
 * 宽度随内容自适应、但夹在 [episode_card_min_width, episode_card_max_width] 之间的容器。
 *
 * 为什么不用 `android:maxWidth`：那个属性只对 TextView / ImageView 生效，
 * 写在 LinearLayout 上会被直接忽略。之前卡片随长标题一路撑到 282dp，
 * 同一行里一会儿宽一会儿窄，就是因为它根本没被夹住。
 *
 * 为什么不用 `wrap_content` 硬套：RecyclerView 的横向轨按 wrap_content 测量时，
 * 子项的自然宽度可能就是上限之外的值，只能在这里量完再定。
 *
 * 测量两次：先按未指定规格量出内容的自然宽度，再按夹过的宽度精确重测。
 * 这样短序号收到下限、长标题停在上限，中间的自然宽度原样保留。
 * 夹取规则本身在 [EpisodeCardWidthPolicy] 里。
 */
class BoundedWidthLinearLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {

    private val minWidthPx = context.resources.getDimensionPixelSize(R.dimen.episode_card_min_width)
    /** 手机宽度上限：唯一真值来源是 dimens，代码不再另写一份常量。 */
    private val phoneMaxWidthPx = context.resources.getDimensionPixelSize(R.dimen.episode_card_max_width)

    /**
     * 所在横向轨的引用。
     *
     * 在 attach 时解析一次，之后 onMeasure 里直接复用：父链遍历在测量热路径上，
     * 横向轨一屏能同时量十几张卡，每张都走一遍寻父是纯浪费。
     *
     * 宽度本身仍然每次现读 recycler.width，不缓存：旋转 / 分屏时 Activity 不重建
     * （清单声明了 configChanges），窗口尺寸变了但控件不回构造，缓存宽度会把旧值带过来。
     * detach 时清空，避免 ViewHolder 被回收后仍持有旧 RecyclerView。
     */
    @Volatile
    private var rail: RecyclerView? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        rail = ancestorRecyclerView()
    }

    override fun onDetachedFromWindow() {
        rail = null
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val mode = MeasureSpec.getMode(widthMeasureSpec)
        val available = MeasureSpec.getSize(widthMeasureSpec)
        val maxWidthPx = EpisodeCardWidthPolicy.softMax(
            railWidthPx = railWidth(),
            density = context.resources.displayMetrics.density,
            minWidthPx = minWidthPx,
            phoneMaxWidthPx = phoneMaxWidthPx,
        )
        val unspecified = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        super.onMeasure(unspecified, heightMeasureSpec)
        val width = EpisodeCardWidthPolicy.boundedWidth(
            naturalWidthPx = measuredWidth,
            minWidthPx = minWidthPx,
            maxWidthPx = maxWidthPx,
            availableWidthPx = available,
            mode = mode,
        )
        super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightMeasureSpec)
    }

    /**
     * 所在横向轨的可用宽度（含轨道内边距）。
     *
     * 宽度每次测量现读（见 [rail] 的说明）；拿不到轨道时才退回屏幕宽度。
     * 退回值是整块屏幕而不是内容列宽：多窗口 / 分屏下 displayMetrics 可能仍是全屏，
     * 但这种情况只会发生在轨道尚未 attach 的首次测量，下一帧就会用真实宽度重算。
     */
    private fun railWidth(): Int {
        val recycler = rail ?: ancestorRecyclerView() ?: return width
        return (recycler.width - recycler.paddingLeft - recycler.paddingRight).takeIf { it > 0 }
            ?: context.resources.displayMetrics.widthPixels
    }

    private fun ancestorRecyclerView(): RecyclerView? {
        var node = parent
        while (node is View) {
            if (node is RecyclerView) {
                val manager = node.layoutManager
                if (manager is LinearLayoutManager && manager.orientation == LinearLayoutManager.HORIZONTAL) {
                    return node
                }
            }
            node = node.parent
        }
        return null
    }
}
