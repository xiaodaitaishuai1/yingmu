package com.aiyifan.app.feature.download

import android.content.Context
import android.graphics.Bitmap
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aiyifan.app.R
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class DownloadSelectionSheetTest {
    @org.junit.Before fun enableOnlineSession() { com.aiyifan.app.core.startup.StartupSession.mode = com.aiyifan.app.core.startup.AppMode.ONLINE }
    @org.junit.After fun clearOnlineSession() { com.aiyifan.app.core.startup.StartupSession.mode = null }
    @Test
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun addingOnMobileShowsWifiMessageAndKeepsTasksAfterSheetCloses() = kotlinx.coroutines.runBlocking {
        val repository = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { com.aiyifan.app.core.data.AppGraph.downloadRepository }
        val previous = repository.mobileDataAllowed
        val episodes = (1..2).map { Episode("waiting-$it", "%02d".format(it), it, null) }
        val detail = VideoDetail("waiting-sheet-fixture", "等待 Wi-Fi 验证", "", 1, episodes = episodes)
        var sheet: BottomSheetDialog? = null
        try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { repository.setMobileDataAllowed(false) }
            org.junit.Assume.assumeTrue(repository.needsMobileConsent(setOf("waiting-sheet-fixture")))
            ActivityScenario.launch(DownloadsActivity::class.java).use { scenario ->
                scenario.onActivity { sheet = DownloadSelectionDialog.show(it, detail) }
                kotlinx.coroutines.withTimeout(10_000) {
                    while (true) {
                        var ready = false
                        scenario.onActivity { ready = sheet!!.findViewById<MaterialButton>(R.id.selectAllButton)!!.isEnabled }
                        if (ready) break
                        kotlinx.coroutines.delay(50)
                    }
                }
                scenario.onActivity {
                    sheet!!.findViewById<MaterialButton>(R.id.selectAllButton)!!.performClick()
                    sheet!!.findViewById<MaterialButton>(R.id.primaryButton)!!.performClick()
                }
                kotlinx.coroutines.withTimeout(10_000) {
                    while (true) {
                        var ready = false
                        scenario.onActivity {
                            ready = sheet!!.findViewById<android.widget.TextView>(R.id.statusTitle)!!.text.toString()
                                .contains("等待 Wi-Fi")
                        }
                        if (ready) break
                        kotlinx.coroutines.delay(50)
                    }
                }
                saveScreenshot("download-sheet-waiting-wifi.png")
                scenario.onActivity { sheet!!.findViewById<MaterialButton>(R.id.primaryButton)!!.performClick() }
                kotlinx.coroutines.withTimeout(3_000) {
                    while (true) {
                        var showing = true
                        scenario.onActivity { showing = sheet!!.isShowing }
                        if (!showing) break
                        kotlinx.coroutines.delay(25)
                    }
                }
                assertFalse(sheet!!.isShowing)
                assertFalse(repository.mobileDataAllowed)
                assertEquals(2, repository.tasks.value.count { it.metadata?.detail?.mediaKey == detail.mediaKey })
                assertTrue(repository.tasks.value.filter { it.metadata?.detail?.mediaKey == detail.mediaKey }
                    .all { it.download.stopReason == com.aiyifan.app.core.download.STOP_REASON_WIFI && it.bytesDownloaded == 0L })
            }
        } finally {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                sheet?.dismiss()
                episodes.forEach { repository.remove(com.aiyifan.app.core.download.downloadId(detail.mediaKey, it.episodeKey)) }
                repository.setMobileDataAllowed(previous)
            }
        }
    }

    @Test
    fun bottomSheetKeepsActionVisibleAndSelectionMatchesGrid() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val detail = VideoDetail("sheet-fixture", "谷雨", "", 1,
            episodes = (1..40).map { Episode("sheet-$it", "%02d".format(it), it, mediaUrl = null) })
        var sheet: BottomSheetDialog? = null
        ActivityScenario.launch(DownloadsActivity::class.java).use { scenario ->
            try {
                scenario.onActivity { sheet = DownloadSelectionDialog.show(it, detail) }
                val deadline = System.currentTimeMillis() + 10_000
                var ready = false
                while (!ready && System.currentTimeMillis() < deadline) {
                    instrumentation.waitForIdleSync()
                    scenario.onActivity {
                        ready = sheet!!.findViewById<MaterialButton>(R.id.selectAllButton)!!.isEnabled &&
                            sheet!!.findViewById<RecyclerView>(R.id.episodes)!!.childCount > 0
                    }
                    if (!ready) Thread.sleep(50)
                }
                assertTrue("Download index and grid must be ready", ready)
                scenario.onActivity {
                    val picker = sheet!!
                    val grid = picker.findViewById<RecyclerView>(R.id.episodes)!!
                    val primary = picker.findViewById<MaterialButton>(R.id.primaryButton)!!
                    assertFalse(primary.isEnabled)
                    val first = grid.findViewHolderForAdapterPosition(0)!!.itemView
                    val second = grid.findViewHolderForAdapterPosition(1)!!.itemView
                    first.performClick()
                    second.performClick()
                    assertEquals(it.getString(R.string.download_start_count, 2), primary.text.toString())
                    assertTrue(primary.isEnabled)
                    val sheetTop = IntArray(2)
                    picker.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)!!.getLocationOnScreen(sheetTop)
                    assertTrue("Sheet must leave the top of the page visible", sheetTop[1] > 0)
                }
                Thread.sleep(350) // Wait for the sheet entrance animation before the visual check.
                saveScreenshot("download-sheet-selected.png")
                scenario.onActivity {
                    val picker = sheet!!
                    val all = picker.findViewById<MaterialButton>(R.id.selectAllButton)!!
                    val primary = picker.findViewById<MaterialButton>(R.id.primaryButton)!!
                    all.performClick()
                    assertEquals(it.getString(R.string.download_start_count, 40), primary.text.toString())
                    all.performClick()
                    assertFalse(primary.isEnabled)
                    picker.findViewById<RecyclerView>(R.id.episodes)!!.scrollToPosition(39)
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity {
                    val primary = sheet!!.findViewById<MaterialButton>(R.id.primaryButton)!!
                    assertTrue(primary.getGlobalVisibleRect(android.graphics.Rect()))
                    sheet!!.findViewById<View>(R.id.closeButton)!!.performClick()
                }
                val closeDeadline = android.os.SystemClock.elapsedRealtime() + 5_000
                var open = true
                while (open && android.os.SystemClock.elapsedRealtime() < closeDeadline) {
                    scenario.onActivity { open = sheet!!.isShowing }
                    if (open) Thread.sleep(50)
                }
                assertFalse("Close should dismiss the sheet after the exit animation", open)
            } finally {
                scenario.onActivity { sheet?.dismiss() }
            }
        }
    }

    @Test
    fun sideSwipeBackGestureDismissesBottomSheetWithoutClosingHostActivity() {
        val detail = VideoDetail(
            "back-swipe-fixture",
            "侧滑返回验证",
            "",
            1,
            episodes = (1..12).map { Episode("back-$it", "%02d".format(it), it, mediaUrl = null) },
        )
        runShell("cmd overlay enable com.android.internal.systemui.navbar.gestural")
        Thread.sleep(400)
        var sheet: BottomSheetDialog? = null
        var canceledCount = 0
        ActivityScenario.launch(DownloadsActivity::class.java).use { scenario ->
            try {
                scenario.onActivity { activity ->
                    sheet = DownloadSelectionDialog.show(activity, detail)?.also { dialog ->
                        dialog.setOnCancelListener { canceledCount++ }
                    }
                }
                val openDeadline = android.os.SystemClock.elapsedRealtime() + 8_000
                var ready = false
                var widthPx = 1080
                var heightPx = 2400
                while (!ready && android.os.SystemClock.elapsedRealtime() < openDeadline) {
                    scenario.onActivity { activity ->
                        val metrics = activity.resources.displayMetrics
                        widthPx = metrics.widthPixels
                        heightPx = metrics.heightPixels
                        val appSheet = sheet as? com.aiyifan.app.core.ui.AppBottomSheetDialog
                        ready = appSheet?.isShowing == true &&
                            appSheet.springContainerForTest()?.isSettledAtAnchorForTest() == true
                    }
                    if (!ready) Thread.sleep(50)
                }
                assertTrue("Bottom sheet must be settled before edge back gesture", ready)

                // 从屏幕左边缘向内执行真实系统侧滑返回手势
                val startX = 2
                val endX = (widthPx * 0.42f).toInt()
                val midY = (heightPx * 0.5f).toInt()
                runShell("input swipe $startX $midY $endX $midY 120")

                val closeDeadline = android.os.SystemClock.elapsedRealtime() + 5_000
                var open = true
                var activityFinishing = false
                while (open && android.os.SystemClock.elapsedRealtime() < closeDeadline) {
                    scenario.onActivity { activity ->
                        open = sheet?.isShowing == true
                        activityFinishing = activity.isFinishing || activity.isDestroyed
                    }
                    if (open) Thread.sleep(50)
                }
                assertFalse("System side-swipe back gesture must dismiss the bottom sheet", open)
                assertEquals("Side-swipe back must trigger dialog cancel semantics", 1, canceledCount)
                assertFalse("Side-swipe back must only close the sheet, not finish the host page", activityFinishing)
            } finally {
                scenario.onActivity {
                    (sheet as? com.aiyifan.app.core.ui.AppBottomSheetDialog)?.dismissImmediately() ?: sheet?.dismiss()
                }
            }
        }
    }

    private fun runShell(command: String) {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command),
        ).use { it.readBytes() }
    }

    private fun saveScreenshot(name: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.getExternalFilesDir(null), "download-validation/$name")
        file.parentFile!!.mkdirs()
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        try { file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        finally { bitmap.recycle() }
    }
}
