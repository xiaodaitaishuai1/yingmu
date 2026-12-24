package com.aiyifan.app.feature.tv

import android.view.KeyEvent
import java.util.Locale

internal object TvPlayerPolicy {
    enum class Action { TOGGLE, PLAY, PAUSE, BACKWARD, FORWARD, PREVIOUS, NEXT, EPISODES, CONTROLS, DISMISS }

    fun action(key: Int, panelOpen: Boolean): Action? = when (key) {
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> Action.TOGGLE
        KeyEvent.KEYCODE_MEDIA_PLAY -> Action.PLAY
        KeyEvent.KEYCODE_MEDIA_STOP, KeyEvent.KEYCODE_MEDIA_PAUSE -> Action.PAUSE
        KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD -> Action.BACKWARD
        KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD -> Action.FORWARD
        KeyEvent.KEYCODE_MEDIA_PREVIOUS -> Action.PREVIOUS
        KeyEvent.KEYCODE_MEDIA_NEXT -> Action.NEXT
        KeyEvent.KEYCODE_MENU -> Action.CONTROLS
        KeyEvent.KEYCODE_ESCAPE -> Action.DISMISS
        else -> if (panelOpen) null else when (key) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BUTTON_A -> Action.TOGGLE
            KeyEvent.KEYCODE_DPAD_LEFT -> Action.BACKWARD
            KeyEvent.KEYCODE_DPAD_RIGHT -> Action.FORWARD
            KeyEvent.KEYCODE_DPAD_UP -> Action.EPISODES
            KeyEvent.KEYCODE_DPAD_DOWN -> Action.CONTROLS
            else -> null
        }
    }

    fun keepAwake(playing: Boolean, playWhenReady: Boolean, buffering: Boolean, error: Boolean): Boolean =
        !error && playWhenReady && (playing || buffering)

    fun seek(position: Long, duration: Long, forward: Boolean): Long =
        (position + if (forward) 10_000L else -10_000L).coerceIn(0L, duration.coerceAtLeast(0L))

    fun time(ms: Long): String {
        val seconds = ms.coerceAtLeast(0) / 1000
        return if (seconds < 3600) String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
        else String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
    }
}
