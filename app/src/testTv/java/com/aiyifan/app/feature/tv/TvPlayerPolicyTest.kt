package com.aiyifan.app.feature.tv

import android.view.KeyEvent
import com.aiyifan.app.feature.tv.TvPlayerPolicy.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TvPlayerPolicyTest {
    @Test fun `remote navigates panels without seeking or toggling play`() {
        val remote = mapOf(
            KeyEvent.KEYCODE_DPAD_CENTER to Action.TOGGLE,
            KeyEvent.KEYCODE_ENTER to Action.TOGGLE,
            KeyEvent.KEYCODE_DPAD_UP to Action.EPISODES,
            KeyEvent.KEYCODE_DPAD_DOWN to Action.CONTROLS,
            KeyEvent.KEYCODE_DPAD_LEFT to Action.BACKWARD,
            KeyEvent.KEYCODE_DPAD_RIGHT to Action.FORWARD,
        )
        remote.forEach { (code, expected) ->
            assertEquals(expected, TvPlayerPolicy.action(code, false))
            assertNull(TvPlayerPolicy.action(code, true))
        }
    }

    @Test fun `media keys still work while panel is open and volume remains system owned`() {
        for (open in listOf(true, false)) {
            assertEquals(Action.PLAY, TvPlayerPolicy.action(KeyEvent.KEYCODE_MEDIA_PLAY, open))
            assertEquals(Action.PAUSE, TvPlayerPolicy.action(KeyEvent.KEYCODE_MEDIA_PAUSE, open))
            assertEquals(Action.NEXT, TvPlayerPolicy.action(KeyEvent.KEYCODE_MEDIA_NEXT, open))
            assertEquals(Action.PREVIOUS, TvPlayerPolicy.action(KeyEvent.KEYCODE_MEDIA_PREVIOUS, open))
            assertEquals(Action.FORWARD, TvPlayerPolicy.action(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, open))
            assertNull(TvPlayerPolicy.action(KeyEvent.KEYCODE_VOLUME_UP, open))
            assertNull(TvPlayerPolicy.action(KeyEvent.KEYCODE_BACK, open))
        }
    }

    @Test fun `seek jumps ten seconds within duration and never below zero`() {
        assertEquals(35_000L, TvPlayerPolicy.seek(25_000, 60_000, true))
        assertEquals(15_000L, TvPlayerPolicy.seek(25_000, 60_000, false))
        assertEquals(60_000L, TvPlayerPolicy.seek(55_000, 60_000, true))
        assertEquals(0L, TvPlayerPolicy.seek(5_000, 60_000, false))
        assertEquals(0L, TvPlayerPolicy.seek(5_000, -1, true))
    }

    @Test fun `keep screen awake while playing or waiting for playback but not on pause end or error`() {
        assertEquals(true, TvPlayerPolicy.keepAwake(true, true, false, false))
        assertEquals(true, TvPlayerPolicy.keepAwake(false, true, true, false))
        assertEquals(false, TvPlayerPolicy.keepAwake(false, false, true, false))
        assertEquals(false, TvPlayerPolicy.keepAwake(false, false, false, false))
        assertEquals(false, TvPlayerPolicy.keepAwake(false, true, false, false))
        assertEquals(false, TvPlayerPolicy.keepAwake(false, true, true, true))
    }

    @Test fun `clock handles films and unavailable duration`() {
        assertEquals("00:00", TvPlayerPolicy.time(-1))
        assertEquals("59:59", TvPlayerPolicy.time(3_599_999))
        assertEquals("1:00:05", TvPlayerPolicy.time(3_605_000))
    }
}
