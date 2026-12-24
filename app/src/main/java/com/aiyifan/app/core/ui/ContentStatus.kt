package com.aiyifan.app.core.ui

import android.content.Context
import android.content.res.ColorStateList
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.view.View
import android.view.ViewGroup
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import com.aiyifan.app.R
import com.aiyifan.app.databinding.ViewContentStatusBinding
import com.google.android.material.appbar.AppBarLayout

internal enum class ContentStatusKind(@param:DrawableRes val icon: Int) {
    ERROR(R.drawable.ic_content_error),
    OFFLINE(R.drawable.ic_network_off),
    EMPTY(R.drawable.ic_content_empty),
}

internal fun Context.hasValidatedInternet(): Boolean {
    val manager = getSystemService(ConnectivityManager::class.java) ?: return false
    val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
    return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

internal fun ViewContentStatusBinding.renderContentStatus(
    @StringRes message: Int?,
    @StringRes actionLabel: Int = R.string.home_status_retry,
    kind: ContentStatusKind? = null,
    compact: Boolean = false,
    detectOffline: Boolean = true,
    onAction: (() -> Unit)? = null,
) {
    val context = root.context
    val offline = message != null && kind == ContentStatusKind.ERROR && detectOffline && !context.hasValidatedInternet()
    val title = if (offline) R.string.home_status_offline else message
    val appearance = if (offline) ContentStatusKind.OFFLINE else kind
    root.isVisible = message != null || onAction != null
    statusMessage.isVisible = message != null
    title?.let(statusMessage::setText)
    statusIcon.isVisible = title != null && appearance != null && !compact
    if (statusIcon.isVisible && appearance != null) {
        val badgeColor = if (appearance == ContentStatusKind.ERROR) R.color.chip_selected else R.color.chip_bg
        val iconColor = if (appearance == ContentStatusKind.ERROR) R.color.accent_text else R.color.text_secondary
        statusIcon.setImageResource(appearance.icon)
        statusIcon.backgroundTintList = ColorStateList.valueOf(context.getColor(badgeColor))
        statusIcon.imageTintList = ColorStateList.valueOf(context.getColor(iconColor))
    }
    retryButton.isVisible = onAction != null
    retryButton.setText(actionLabel)
    val refresh = actionLabel == R.string.home_status_retry || actionLabel == R.string.navigation_retry ||
        actionLabel == R.string.content_refresh_action
    retryButton.setIconResource(if (refresh) R.drawable.ic_refresh else 0)
    retryButton.updateLayoutParams<ViewGroup.MarginLayoutParams> {
        topMargin = if (message == null) 0 else root.resources.getDimensionPixelSize(
            if (compact) R.dimen.dp_8 else R.dimen.dp_16,
        )
    }
    retryButton.attachPressFeedback(PressFeedbackTier.BUTTON)
    retryButton.setOnClickListener(onAction?.let { action -> View.OnClickListener { action() } })
}

/**
 * 将全页状态容器的上下内边距与 [appBar] 实时高度和底部安全留白同步，
 * 使状态内容在“顶栏下方至底部留白上方”的可见区域内精确居中，
 * 避免放在 appbar_scrolling_view_behavior 容器中导致初始整体下移。
 */
internal fun View.syncStatusViewportPadding(
    appBar: AppBarLayout,
    bottomPaddingPx: Int = 0,
) {
    var systemBottomInset = 0
    fun applyPadding() {
        val top = appBar.height
        val bottom = bottomPaddingPx + systemBottomInset
        if (paddingTop != top || paddingBottom != bottom) {
            updatePadding(top = top, bottom = bottom)
        }
    }
    ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
        systemBottomInset = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
        applyPadding()
        insets
    }
    applyPadding()
    appBar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> applyPadding() }
    if (isAttachedToWindow) {
        ViewCompat.requestApplyInsets(this)
    }
}

/**
 * 在展示全页空态/失败态时锁定 [AppBarLayout] 处于展开且不可滚动状态，
 * 防止用户上下滑动把顶栏滚走；恢复内容态时还原 [defaultScrollFlags]。
 */
internal fun AppBarLayout.setCollapsingEnabled(
    enabled: Boolean,
    defaultScrollFlags: Int = AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL or
        AppBarLayout.LayoutParams.SCROLL_FLAG_ENTER_ALWAYS or
        AppBarLayout.LayoutParams.SCROLL_FLAG_SNAP,
) {
    val targetFlags = if (enabled) defaultScrollFlags else 0
    for (i in 0 until childCount) {
        val child = getChildAt(i)
        val lp = child.layoutParams as? AppBarLayout.LayoutParams ?: continue
        if (lp.scrollFlags != targetFlags) {
            lp.scrollFlags = targetFlags
            child.layoutParams = lp
        }
    }
    if (!enabled) {
        setExpanded(true, false)
    }
}
