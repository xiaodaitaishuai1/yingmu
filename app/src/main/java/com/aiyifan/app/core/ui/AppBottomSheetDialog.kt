package com.aiyifan.app.core.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.activity.OnBackPressedCallback
import androidx.annotation.RequiresApi
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnPreDraw
import androidx.core.view.updatePadding
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.aiyifan.app.R
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.R as MaterialR
import kotlin.math.roundToInt

internal class AppBottomSheetDialog(private val hostContext: Context) :
    BottomSheetDialog(hostContext, R.style.ThemeOverlay_Aiyifan_BottomSheet) {

    private var sheetHost: SpringSheetFrameLayout? = null
    private var pendingExitVelocity = 0f
    private var sheetCancelable = true
    private var windowAttached = false
    private var closing = false
    private var windowBackCallback: Any? = null
    private val backPressedCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            if (sheetCancelable && isShowing && !closing) {
                cancel()
            }
        }
    }
    private val destroyObserver = object : DefaultLifecycleObserver {
        override fun onDestroy(owner: LifecycleOwner) {
            dismissImmediately()
        }
    }

    init {
        behavior.apply {
            maxWidth = (640 * context.resources.displayMetrics.density).roundToInt()
            skipCollapsed = true
            isDraggable = false
            isHideable = false
            setShouldRemoveExpandedCorners(false)
        }
        dismissWithAnimation = false
        onBackPressedDispatcher.addCallback(backPressedCallback)
    }

    override fun setCancelable(cancelable: Boolean) {
        super.setCancelable(cancelable)
        sheetCancelable = cancelable
        sheetHost?.setDismissible(cancelable)
        behavior.isHideable = false
        syncWindowBackCallback()
    }

    override fun setContentView(layoutResId: Int) {
        setAppSheetContent(layoutInflater.inflate(layoutResId, null, false))
    }

    override fun setContentView(view: View) {
        if (view is SpringSheetFrameLayout) super.setContentView(view) else setAppSheetContent(view)
    }

    override fun setContentView(view: View, params: ViewGroup.LayoutParams?) {
        if (view is SpringSheetFrameLayout) super.setContentView(view, params) else setAppSheetContent(view)
    }

    fun setAppSheetContent(content: View) {
        val host = SpringSheetFrameLayout(
            context = context,
            scrimOpacity = SCRIM_OPACITY,
            onRequestDismiss = ::dismissFromGesture,
        ).apply {
            setDismissible(sheetCancelable)
        }
        (content.parent as? ViewGroup)?.removeView(content)
        host.addView(
            content,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        sheetHost = host
        super.setContentView(host)

        val left = content.paddingLeft
        val right = content.paddingRight
        val bottom = content.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(host) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            host.setTopSystemInset(bars.top)
            content.updatePadding(
                left = left + bars.left,
                right = right + bars.right,
                bottom = bottom + maxOf(bars.bottom, ime.bottom),
            )
            insets
        }
        ViewCompat.requestApplyInsets(host)
    }

    internal fun springContainerForTest(): SpringSheetFrameLayout? = sheetHost

    @Suppress("DEPRECATION")
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        windowAttached = true
        syncWindowBackCallback()
        val dialogWindow = window ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) dialogWindow.isNavigationBarContrastEnforced = false
        val lightSurface = ColorUtils.calculateLuminance(context.getColor(R.color.surface)) > 0.5
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O && lightSurface) {
            // Android 7 uses white navigation buttons even over a light surface.
            dialogWindow.navigationBarColor = 0x70000000
        }
        WindowCompat.getInsetsController(dialogWindow, dialogWindow.decorView).isAppearanceLightNavigationBars = lightSurface
    }

    override fun onDetachedFromWindow() {
        windowAttached = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            unregisterApi33BackCallback()
        }
        super.onDetachedFromWindow()
    }

    private fun syncWindowBackCallback() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        unregisterApi33BackCallback()
        if (windowAttached) {
            registerApi33BackCallback()
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun registerApi33BackCallback() {
        val dispatcher = window?.onBackInvokedDispatcher ?: return
        val callback = OnBackInvokedCallback {
            onBackPressedDispatcher.onBackPressed()
        }
        dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
        windowBackCallback = callback
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun unregisterApi33BackCallback() {
        val callback = windowBackCallback as? OnBackInvokedCallback ?: return
        windowBackCallback = null
        window?.onBackInvokedDispatcher?.unregisterOnBackInvokedCallback(callback)
    }

    override fun onStart() {
        super.onStart()
        closing = false
        hostLifecycle()?.addObserver(destroyObserver)
        behavior.isDraggable = false
        behavior.isHideable = false
        behavior.state = BottomSheetBehavior.STATE_EXPANDED
        syncWindowBackCallback()
        window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        val surface = findViewById<View>(MaterialR.id.design_bottom_sheet) ?: return
        val scrim = findViewById<View>(MaterialR.id.touch_outside) ?: return
        scrim.setBackgroundColor(Color.BLACK)
        surface.translationY = 0f
        scrim.alpha = 0f

        val host = sheetHost ?: return
        host.attachChrome(surface, scrim)
        surface.doOnPreDraw { if (isShowing && !closing) host.enter() }
    }

    override fun onStop() {
        hostLifecycle()?.removeObserver(destroyObserver)
        sheetHost?.cancelMotion()
        super.onStop()
    }

    override fun dismiss() = dismissAfter {}

    override fun cancel() {
        if (!closing && isShowing) super.cancel()
    }

    private fun dismissFromGesture(downwardVelocity: Float) {
        if (!sheetCancelable || !isShowing || closing) return
        pendingExitVelocity = downwardVelocity
        cancel()
    }

    fun dismissAfter(after: () -> Unit) {
        if (!isShowing || closing) return
        closing = true
        val velocity = pendingExitVelocity
        pendingExitVelocity = 0f
        val finish = {
            dismissImmediately()
            after()
        }
        val host = sheetHost
        if (host != null) {
            host.exit(initialDownwardVelocity = velocity, onEnd = finish)
        } else {
            finish()
        }
    }

    fun dismissImmediately() {
        closing = true
        pendingExitVelocity = 0f
        sheetHost?.cancelMotion()
        if (!isShowing) return
        val host = hostActivity()
        if (host != null && host.isDestroyed) return
        val decor = window?.decorView
        if (decor != null && !decor.isAttachedToWindow) return
        super.dismiss()
    }

    private fun hostActivity(): Activity? {
        var current: Context? = hostContext
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return current as? Activity
    }

    private fun hostLifecycle(): Lifecycle? = (hostActivity() as? LifecycleOwner)?.lifecycle

    private companion object {
        const val SCRIM_OPACITY = 0.32f
    }
}
