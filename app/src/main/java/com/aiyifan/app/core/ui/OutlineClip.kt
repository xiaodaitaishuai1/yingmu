package com.aiyifan.app.core.ui

import android.graphics.Outline
import android.view.View
import android.view.ViewOutlineProvider

/**
 * 圆角 ViewGroup 按轮廓裁剪子 View。
 *
 * 布局里写的 `android:clipToOutline` 是 **API 31 才加入的 XML 属性**，本项目 minSdk = 24，
 * 在 API 24–30 上会被静默忽略：容器背景画出了圆角，但里面的图片 / 视频是直角的，
 * 两端的直角会盖掉圆角。lint 对此报 `UnusedAttribute`。
 *
 * 编程方式的 `setClipToOutline()` 从 API 21 就可用，所以统一在代码里设置。
 * 适用前提：该 View 的 background 必须是画得出圆角轮廓的 Drawable
 * （GradientDrawable / shape 资源），否则 Outline 为空，裁剪不产生效果。
 */
internal fun View.clipToRoundedOutline() {
    clipToOutline = true
}

internal fun View.clipToRoundedOutline(radiusPx: Float) {
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
        }
    }
    clipToOutline = true
}
