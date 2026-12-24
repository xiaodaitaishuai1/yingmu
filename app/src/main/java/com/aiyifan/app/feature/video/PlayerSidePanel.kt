package com.aiyifan.app.feature.video

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentDialog
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnPreDraw
import androidx.core.view.updatePadding
import com.aiyifan.app.R
import com.aiyifan.app.core.ui.PanelMotion
import kotlin.math.roundToInt

internal class PlayerSidePanel(
    context: Context,
    private val playerWidth: Int,
    private val wide: Boolean = false,
) : ComponentDialog(context, R.style.ThemeOverlay_Aiyifan_PlayerSidePanel) {
    /** 供全屏右侧抽屉内部视图使用，保留夜间影院配色而不破坏 Dialog 自身的 Activity Window Token。 */
    val contentContext: Context = darkCinemaContext(context)
    private lateinit var panel: FrameLayout
    private lateinit var motion: PanelMotion
    private var closing = false
    private var onClosed: (() -> Unit)? = null
    fun addOnClosed(callback: () -> Unit) {
        val previous = onClosed
        onClosed = {
            previous?.invoke()
            callback()
        }
    }

    var onAfterExit: (() -> Unit)? = null

    init {
        setOnDismissListener { finishDismiss() }
        onBackPressedDispatcher.addCallback(object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = dismiss()
        })
    }

    override fun setContentView(view: View) {
        val scrim = View(contentContext).apply {
            setBackgroundColor(Color.BLACK)
            alpha = 0f
            contentDescription = contentContext.getString(R.string.player_panel_close)
            setOnClickListener { dismiss() }
        }
        panel = FrameLayout(contentContext).apply {
            setBackgroundResource(R.drawable.bg_player_side_panel)
            isClickable = true
            addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        val root = FrameLayout(contentContext).apply {
            addView(scrim, FrameLayout.LayoutParams(-1, -1))
            // The drawer travels toward the physical right edge, including in RTL.
            val rightEdge = if (resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL) Gravity.START else Gravity.END
            addView(panel, FrameLayout.LayoutParams(panelWidth, -1, rightEdge))
        }
        ViewCompat.setOnApplyWindowInsetsListener(panel) { target, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            target.updatePadding(top = safe.top, right = safe.right, bottom = safe.bottom)
            insets
        }
        motion = PanelMotion(panel, scrim, sideways = true, scrimOpacity = 0.32f)
        super.setContentView(root)
    }

    val panelWidth: Int
        get() {
            val density = context.resources.displayMetrics.density
            val min = if (wide) 272 else 168
            val max = if (wide) 392 else 320
            return (playerWidth * if (wide) 0.40f else 0.33f).roundToInt()
                .coerceIn((min * density).roundToInt(), (max * density).roundToInt())
                .coerceAtMost(playerWidth)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.apply {
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            WindowCompat.setDecorFitsSystemWindows(this, false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                attributes = attributes.apply {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        panel.doOnPreDraw { if (isShowing && !closing) motion.enter() }
    }

    override fun show() {
        window?.let {
            WindowCompat.getInsetsController(it, it.decorView).hide(WindowInsetsCompat.Type.systemBars())
        }
        super.show()
    }

    override fun dismiss() {
        if (!isShowing || closing) return
        closing = true
        motion.exit(::dismissImmediately)
    }

    fun dismissAfter(action: () -> Unit) {
        if (!isShowing || closing) return
        onAfterExit = action
        dismiss()
    }

    fun dismissImmediately() {
        if (::motion.isInitialized) motion.cancel()
        if (isShowing) super.dismiss()
        finishDismiss()
    }

    private fun finishDismiss() {
        val closed = onClosed
        onClosed = null
        val afterExit = onAfterExit
        onAfterExit = null
        afterExit?.invoke()
        closed?.invoke()
    }

    private companion object {
        /**
         * 全屏右侧抽屉固定走深色影院毛玻璃态（对齐预览 .sp-fs-drawer），
         * 通过夜间配置上下文让内部复用的 sheet 布局自动解析深色语义色。
         */
        fun darkCinemaContext(base: Context): Context {
            val config = Configuration(base.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
            }
            return android.view.ContextThemeWrapper(
                base.createConfigurationContext(config),
                R.style.ThemeOverlay_Aiyifan_PlayerSidePanel,
            )
        }
    }
}
