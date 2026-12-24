package com.aiyifan.app.feature.mine

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.aiyifan.app.R
import com.aiyifan.app.core.startup.AppMode
import com.aiyifan.app.core.startup.StartupSession
import com.aiyifan.app.feature.anime.confirmAnimeSourceUpdate
import com.aiyifan.app.feature.main.MainActivity
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class MineBottomSheetTest {
    @Before fun enableOnlineSession() { StartupSession.mode = AppMode.ONLINE }
    @After fun clearOnlineSession() { StartupSession.mode = null }

    @Test fun themeSettingsOpenAtTheBottomOfTheSamePage() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                it.selectDestination(MainActivity.Destination.MINE)
                it.findViewById<View>(R.id.themeSettingsButton).performClick()
            }
            assertBottomSheet(scenario, "theme-sheet.png")
        }
    }

    @Test fun animeUpdateConfirmationUsesTheCenteredDialog() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { it.confirmAnimeSourceUpdate { error("Unexpected source update") } }
            instrumentation.waitForIdleSync()
            SystemClock.sleep(350)
            scenario.onActivity { activity ->
                val dialog = WindowInspector.getGlobalWindowViews().single { it.findViewById<View>(android.R.id.button1) != null }
                val panel = dialog.findViewById<View>(androidx.appcompat.R.id.parentPanel)
                val host = activity.window.decorView
                val top = IntArray(2).also(panel::getLocationOnScreen)[1]
                val hostTop = IntArray(2).also(host::getLocationOnScreen)[1]
                val hostCenter = hostTop + host.height / 2f
                assertTrue(top > hostTop && top + panel.height < hostTop + host.height)
                assertTrue(kotlin.math.abs(top + panel.height / 2f - hostCenter) < host.height * 0.05f)
                assertTrue(dialog.findViewById<View>(android.R.id.button1).height >= activity.resources.getDimensionPixelSize(R.dimen.dp_48))
            }
            saveScreenshot("anime-update-confirmation.png")
            scenario.onActivity {
                val cancel = WindowInspector.getGlobalWindowViews().firstNotNullOf { it.findViewById<View>(android.R.id.button2) }
                assertTrue(cancel.performClick())
            }
        }
    }

    private fun assertBottomSheet(
        scenario: ActivityScenario<MainActivity>,
        screenshot: String,
    ) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.waitForIdleSync()
        val deadline = System.currentTimeMillis() + 5_000
        var visible = false
        var bounds = Rect()
        var windowBottom = 0
        while (!visible && System.currentTimeMillis() < deadline) {
            scenario.onActivity { activity ->
                val sheet = WindowInspector.getGlobalWindowViews()
                    .firstNotNullOfOrNull { it.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet) }
                visible = sheet?.getGlobalVisibleRect(bounds) == true
                val decor = activity.window.decorView
                windowBottom = IntArray(2).also(decor::getLocationOnScreen)[1] + decor.height
            }
            if (!visible) Thread.sleep(50)
        }
        assertTrue("A visible bottom sheet must open", visible)
        assertTrue("Part of the original page must be visible", bounds.top > 0)
        assertEquals("The sheet must meet the bottom of the window", windowBottom, bounds.bottom)
        Thread.sleep(350)
        saveScreenshot(screenshot)
    }

    private fun saveScreenshot(screenshot: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val file = File(instrumentation.targetContext.getExternalFilesDir(null), "sheet-validation/$screenshot")
        file.parentFile!!.mkdirs()
        val bitmap = instrumentation.uiAutomation.takeScreenshot()
        try { file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        finally { bitmap.recycle() }
    }
}
