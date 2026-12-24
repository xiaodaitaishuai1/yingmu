package com.aiyifan.app.feature.download

import android.graphics.PointF
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.platform.view.inspector.WindowInspectorCompat

internal fun clickDialogChoice(text: String, beforeClick: () -> Unit = {}) {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val deadline = SystemClock.elapsedRealtime() + 5_000
    var choice: TextView? = null
    while (choice == null && SystemClock.elapsedRealtime() < deadline) {
        instrumentation.runOnMainSync {
            val matches = ArrayList<View>()
            WindowInspectorCompat.getGlobalWindowViews().filter { it.hasWindowFocus() }.forEach { window ->
                val panel = window.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
                if (panel != null && panel.translationY == 0f) {
                    panel.findViewsWithText(matches, text, View.FIND_VIEWS_WITH_TEXT)
                }
            }
            choice = matches.filterIsInstance<TextView>().firstOrNull {
                it.text.toString() == text && it.isShown && it.width > 0
            }
        }
        if (choice == null) SystemClock.sleep(50)
    }
    val label = choice ?: throw AssertionError("Missing dialog choice: $text")
    beforeClick()
    lateinit var point: PointF
    instrumentation.runOnMainSync {
        val origin = IntArray(2)
        label.getLocationOnScreen(origin)
        point = PointF(origin[0] + label.width / 2f, origin[1] + label.height / 2f)
    }
    val down = SystemClock.uptimeMillis()
    for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, point.x, point.y, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        try { instrumentation.sendPointerSync(event) } finally { event.recycle() }
    }
    val closeDeadline = SystemClock.elapsedRealtime() + 5_000
    var closed = false
    while (!closed && SystemClock.elapsedRealtime() < closeDeadline) {
        instrumentation.runOnMainSync { closed = !label.isAttachedToWindow }
        if (!closed) SystemClock.sleep(50)
    }
    check(closed) { "Dialog stayed open after tapping: $text" }
}
