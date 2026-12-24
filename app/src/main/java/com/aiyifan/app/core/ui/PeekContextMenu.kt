package com.aiyifan.app.core.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.annotation.DrawableRes
import androidx.core.view.drawToBitmap
import com.aiyifan.app.R

internal data class PeekMenuAction(
    val label: String,
    @param:DrawableRes val iconRes: Int,
    val danger: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * 全局列表长按浮起预览（Peek & Pop 上下文菜单）：
 * - 背景压暗（50% 深色）并在 Android 12+ 对底层内容施加 12dp 实时高斯虚化；
 * - 选中卡片原位浮起并以 280ms 弹性曲线放大至 1.03；
 * - 菜单按卡片上下可用空间自适应弹出（320ms 弹性曲线），水平边界自动钳制在屏内。
 */
internal fun showPeekContextMenu(
    anchorCard: View,
    actions: List<PeekMenuAction>,
) {
    if (actions.isEmpty() || !anchorCard.isAttachedToWindow || anchorCard.width <= 0 || anchorCard.height <= 0) return
    val activity = anchorCard.context.findActivity() ?: return
    val decor = activity.window.decorView as? ViewGroup ?: return
    val contentRoot = activity.findViewById<View>(android.R.id.content)

    // 同一窗口仅允许展示一个浮起预览，忽略多指同时长按的二次触发，避免前一张锚点卡片遗留在 INVISIBLE 状态
    if (peekCapturing || decor.findViewWithTag<View>(PEEK_OVERLAY_TAG) != null) return
    if (anchorCard.getTag(R.id.tag_stagger_animating) == true) {
        anchorCard.cancelStaggeredEntrance()
    } else {
        anchorCard.animate().cancel()
        anchorCard.scaleX = 1f
        anchorCard.scaleY = 1f
    }
    anchorCard.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)

    captureAnchorSnapshot(activity, decor, anchorCard) { snapshot ->
        if (snapshot == null || activity.isFinishing || activity.isDestroyed ||
            !anchorCard.isAttachedToWindow || decor.findViewWithTag<View>(PEEK_OVERLAY_TAG) != null
        ) {
            snapshot?.recycle()
            return@captureAnchorSnapshot
        }
        presentPeekOverlay(activity, decor, contentRoot, anchorCard, snapshot, actions)
    }
}

private fun captureAnchorSnapshot(
    activity: Activity,
    decor: ViewGroup,
    anchorCard: View,
    onReady: (Bitmap?) -> Unit,
) {
    val cardW = anchorCard.width
    val cardH = anchorCard.height
    if (cardW <= 0 || cardH <= 0) {
        onReady(null)
        return
    }
    // 优先使用 PixelCopy 从硬件帧缓冲截取，保留子视图 clipToOutline（如圆角封面）的真实硬件裁切效果
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val visibleRect = Rect()
        val fullyVisible = anchorCard.getGlobalVisibleRect(visibleRect) &&
            visibleRect.width() == cardW && visibleRect.height() == cardH
        val winLoc = IntArray(2)
        anchorCard.getLocationInWindow(winLoc)
        val srcRect = Rect(winLoc[0], winLoc[1], winLoc[0] + cardW, winLoc[1] + cardH)
        if (fullyVisible && srcRect.left >= 0 && srcRect.top >= 0 &&
            srcRect.right <= decor.width && srcRect.bottom <= decor.height
        ) {
            val bitmap = Bitmap.createBitmap(cardW, cardH, Bitmap.Config.ARGB_8888)
            peekCapturing = true
            val started = runCatching {
                PixelCopy.request(
                    activity.window,
                    srcRect,
                    bitmap,
                    { copyResult ->
                        peekCapturing = false
                        if (copyResult == PixelCopy.SUCCESS) {
                            onReady(bitmap)
                        } else {
                            bitmap.recycle()
                            onReady(runCatching { anchorCard.drawToBitmap() }.getOrNull())
                        }
                    },
                    Handler(Looper.getMainLooper()),
                )
            }.isSuccess
            if (started) return
            peekCapturing = false
            bitmap.recycle()
        }
    }
    onReady(runCatching { anchorCard.drawToBitmap() }.getOrNull())
}

private fun presentPeekOverlay(
    activity: Activity,
    decor: ViewGroup,
    contentRoot: View?,
    anchorCard: View,
    snapshot: Bitmap,
    actions: List<PeekMenuAction>,
) {
    val density = anchorCard.resources.displayMetrics.density
    val motion = isMotionEnabled(anchorCard.context)

    val decorLoc = IntArray(2)
    val cardLoc = IntArray(2)
    decor.getLocationOnScreen(decorLoc)
    anchorCard.getLocationOnScreen(cardLoc)
    val relLeft = (cardLoc[0] - decorLoc[0]).toFloat()
    val relTop = (cardLoc[1] - decorLoc[1]).toFloat()
    val cardW = anchorCard.width
    val cardH = anchorCard.height
    val screenW = decor.width
    val screenH = decor.height

    var dismissed = false
    var dismissAction: (() -> Unit)? = null
    val backCallback = (activity as? ComponentActivity)?.let { componentActivity ->
        object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                dismissAction?.invoke()
            }
        }.also { callback ->
            componentActivity.onBackPressedDispatcher.addCallback(componentActivity, callback)
        }
    }

    val overlay = object : FrameLayout(activity) {
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                dismissAction?.invoke()
                return true
            }
            return super.dispatchKeyEvent(event)
        }
    }.apply {
        tag = PEEK_OVERLAY_TAG
        isFocusable = true
        isFocusableInTouchMode = true
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
    }

    val backdrop = View(activity).apply {
        setBackgroundColor(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Color.parseColor("#80080A0E") else Color.parseColor("#9E080A0E"))
        alpha = if (motion) 0f else 1f
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
        )
    }
    overlay.addView(backdrop)

    val floatCard = ImageView(activity).apply {
        setImageBitmap(snapshot)
        scaleType = ImageView.ScaleType.FIT_XY
        elevation = 20f * density
        layoutParams = FrameLayout.LayoutParams(cardW, cardH).apply {
            leftMargin = relLeft.toInt()
            topMargin = relTop.toInt()
        }
        clipToRoundedOutline(resources.getDimension(R.dimen.radius_lg))
    }
    overlay.addView(floatCard)

    val menuWidthPx = (184f * density).toInt()
    val safeMarginPx = (12f * density).toInt()
    val spaceBelow = screenH - (relTop + cardH)
    val openAbove = spaceBelow < 156f * density
    val clampedLeft = (relLeft + cardW - menuWidthPx).toInt()
        .coerceIn(safeMarginPx, (screenW - menuWidthPx - safeMarginPx).coerceAtLeast(safeMarginPx))

    val menu = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        val pad = (6f * density).toInt()
        setPadding(pad, pad, pad, pad)
        elevation = 24f * density
        background = GradientDrawable().apply {
            setColor(activity.getColor(R.color.surface))
            setStroke((1f * density).toInt().coerceAtLeast(1), activity.getColor(R.color.outline))
            cornerRadius = 16f * density
        }
        layoutParams = FrameLayout.LayoutParams(menuWidthPx, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = clampedLeft
            if (openAbove) {
                gravity = Gravity.BOTTOM
                bottomMargin = (screenH - relTop + 12f * density).toInt().coerceAtLeast(safeMarginPx)
            } else {
                topMargin = (relTop + cardH + 12f * density).toInt()
            }
        }
    }

    actions.forEachIndexed { index, action ->
        if (index > 0) {
            menu.addView(View(activity).apply {
                setBackgroundColor(activity.getColor(R.color.outline))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    (1f * density).toInt().coerceAtLeast(1),
                ).apply {
                    val m = (6f * density).toInt()
                    setMargins(m, (4f * density).toInt(), m, (4f * density).toInt())
                }
            })
        }
        val itemColor = activity.getColor(if (action.danger) R.color.destructive_text else R.color.text_primary)
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val hPad = (12f * density).toInt()
            val vPad = (11f * density).toInt()
            setPadding(hPad, vPad, hPad, vPad)
            isClickable = true
            isFocusable = true
            val outValue = android.util.TypedValue()
            activity.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)
            setBackgroundResource(outValue.resourceId)
            addView(TextView(activity).apply {
                text = action.label
                textSize = 13.5f
                setTextColor(itemColor)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(ImageView(activity).apply {
                setImageResource(action.iconRes)
                setColorFilter(itemColor)
                val ico = (16f * density).toInt()
                layoutParams = LinearLayout.LayoutParams(ico, ico).apply {
                    marginStart = (12f * density).toInt()
                }
            })
            attachPressFeedback(PressFeedbackTier.LINK)
            setOnClickListener {
                dismissAction?.invoke()
                action.onClick()
            }
        }
        menu.addView(row)
    }
    overlay.addView(menu)

    fun clearBlur() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            contentRoot?.setRenderEffect(null)
        }
    }

    fun dismiss() {
        if (dismissed) return
        dismissed = true
        backCallback?.remove()
        clearBlur()
        if (!motion) {
            anchorCard.visibility = View.VISIBLE
            decor.removeView(overlay)
            return
        }
        backdrop.animate().alpha(0f).setDuration(180L).start()
        floatCard.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(180L)
            .setInterpolator(EASE_OUT)
            .start()
        menu.animate()
            .alpha(0f)
            .scaleX(0.84f)
            .scaleY(0.84f)
            .setDuration(160L)
            .withEndAction {
                anchorCard.visibility = View.VISIBLE
                decor.removeView(overlay)
            }
            .start()
    }

    dismissAction = ::dismiss
    overlay.setTag(R.id.tag_peek_dismiss, dismissAction)
    backdrop.setOnClickListener { dismiss() }

    anchorCard.visibility = View.INVISIBLE
    overlay.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) {
            // 兜底：无论浮层因何种路径被移除，始终恢复锚点卡片可见性与底层模糊
            backCallback?.remove()
            anchorCard.visibility = View.VISIBLE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                contentRoot?.setRenderEffect(null)
            }
        }
    })
    decor.addView(overlay)
    overlay.requestFocus()

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val blurPx = 12f * density
        contentRoot?.setRenderEffect(RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP))
    }

    if (motion) {
        backdrop.animate().alpha(1f).setDuration(220L).start()
        floatCard.animate()
            .scaleX(1.03f)
            .scaleY(1.03f)
            .setDuration(280L)
            .setInterpolator(CARD_SPRING)
            .start()
        menu.alpha = 0f
        menu.scaleX = 0.76f
        menu.scaleY = 0.76f
        menu.translationY = (if (openAbove) 8f else -8f) * density
        menu.post {
            menu.pivotX = menu.width.toFloat()
            menu.pivotY = if (openAbove) menu.height.toFloat() else 0f
            menu.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .translationY(0f)
                .setDuration(320L)
                .setInterpolator(MENU_SPRING)
                .start()
        }
    } else {
        floatCard.scaleX = 1.03f
        floatCard.scaleY = 1.03f
    }
}

private fun Context.findActivity(): Activity? {
    var current = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        val base = current.baseContext
        if (base === current) break
        current = base
    }
    return null
}

private var peekCapturing = false
private const val PEEK_OVERLAY_TAG = "peek_context_menu_overlay"
private val CARD_SPRING = PathInterpolator(0.34f, 1.32f, 0.64f, 1f)
private val MENU_SPRING = PathInterpolator(0.34f, 1.42f, 0.64f, 1f)
private val EASE_OUT = PathInterpolator(0.22f, 1f, 0.36f, 1f)
