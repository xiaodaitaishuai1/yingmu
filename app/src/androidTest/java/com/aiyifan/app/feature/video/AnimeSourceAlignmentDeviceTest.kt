package com.aiyifan.app.feature.video

import android.app.Dialog
import android.content.Context
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.data.CatalogRepository
import com.aiyifan.app.core.data.anime.AnimeLineKey
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.model.WatchHistory
import com.aiyifan.app.core.startup.AppMode
import com.aiyifan.app.core.startup.StartupSession
import com.aiyifan.app.core.ui.AppBottomSheetDialog
import com.aiyifan.app.core.ui.ThemeMode
import com.aiyifan.app.core.ui.ThemePreferenceStore
import com.aiyifan.app.feature.download.DownloadSelectionDialog
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.switchmaterial.SwitchMaterial
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AnimeSourceAlignmentDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun verifiesStagesSummaryCacheManualBindingAndBatchDownloadInBothThemes() {
        val themeStore = ThemePreferenceStore(context)
        val originalTheme = themeStore.currentMode()
        val clip = File(context.cacheDir, "anime-alignment-test.mp4")
        instrumentation.context.assets.open("playback-test.mp4").use { input ->
            clip.outputStream().use(input::copyTo)
        }
        val requestedTheme = InstrumentationRegistry.getArguments().getString("animeTestTheme")
        val modes = when (requestedTheme) {
            "light" -> listOf(ThemeMode.LIGHT)
            "dark" -> listOf(ThemeMode.DARK)
            else -> listOf(ThemeMode.LIGHT, ThemeMode.DARK)
        }
        StartupSession.mode = AppMode.ONLINE
        try {
            for (mode in modes) {
                onMain { themeStore.select(mode) }
                verifyThemeJourney(clip, mode)
            }
        } finally {
            onMain { themeStore.select(originalTheme) }
            StartupSession.mode = null
            clip.delete()
        }
    }

    private fun verifyThemeJourney(clip: File, mode: ThemeMode) {
        val mediaKey = "bangumi:9700${if (mode == ThemeMode.LIGHT) "1" else "2"}"
        val ep1 = Episode("$mediaKey:ep1", "01 · 追番首集", 1, null, sourceEpisodeNumber = "1")
        val ep2 = Episode("$mediaKey:ep2", "02 · 位置记忆切集", 2, null, sourceEpisodeNumber = "2")
        val ep3 = Episode("$mediaKey:ep3", "03 · 缺集与失败态", 3, null, sourceEpisodeNumber = "3")
        val detail = VideoDetail(
            mediaKey = mediaKey,
            title = "FX战士久留美",
            coverUrl = "",
            videoType = 2,
            introduce = "对齐 Animeko 的加载提示、换源摘要卡片、缓存回放、手动查找记忆与选源批量下载。",
            episodes = listOf(ep1, ep2, ep3),
        )
        val prefs = context.getSharedPreferences("anime_alignment_qa_${mode.storageValue}", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val fixture = AlignmentAnimeFixture(clip, prefs)

        val originalCatalog = AppGraph.catalogRepository
        val catalogDelegate = AppGraph.javaClass.getDeclaredField("catalogRepository\$delegate")
            .apply { isAccessible = true }.get(AppGraph)
        val catalogValueField = catalogDelegate.javaClass.getDeclaredField("_value")
            .apply { isAccessible = true }
        var detailGate = CompletableDeferred<VideoDetail>()
        val catalogFixture = object : CatalogRepository by originalCatalog {
            override suspend fun getVideoDetail(mediaKey: String): VideoDetail = detailGate.await()
            override suspend fun latestHistory(mediaKeys: Set<String>): Map<String, WatchHistory> = emptyMap()
        }

        try {
            onMain {
                AppGraph.videoPlaybackController.release()
                AppGraph.animePlaybackSourcesOverride = fixture
                catalogValueField.set(catalogDelegate, catalogFixture)
            }

            // 1. 统一入口自动准备 (#67) + 阶段提示 (#68) + 换源摘要卡片与查询进度文案 (#70/#73)
            ActivityScenario.launch<VideoPlayerActivity>(
                VideoPlayerActivity.intent(context, mediaKey, autoPlayAnime = true),
            ).use { scenario ->
                await {
                    onMainValue(scenario) { activity ->
                        activity.findViewById<View>(R.id.animePlaybackProgress).isShown &&
                            activity.findViewById<TextView>(R.id.animePlaybackProgressText).text.toString() ==
                            context.getString(R.string.anime_stage_loading_detail)
                    }
                }
                saveScreenshot(mode, "01-loading-detail")

                detailGate.complete(detail)
                await {
                    onMainValue(scenario) { activity ->
                        val label = activity.findViewById<TextView>(R.id.summaryCheckedLabel).text.toString()
                        activity.findViewById<TextView>(R.id.animePlaybackProgressText).text.toString() ==
                            context.getString(R.string.anime_stage_selecting_source) &&
                            activity.findViewById<View>(R.id.summaryProgressSection).isShown &&
                            label.startsWith("正在查找数据源 · ") &&
                            !label.endsWith("：") &&
                            !label.endsWith(":") &&
                            activity.findViewById<ViewGroup>(R.id.summaryCheckedIcons).childCount >= 1
                    }
                }
                saveScreenshot(mode, "02-matching-querying-card")

                fixture.starGate.complete(Unit)
                fixture.restrictedGate.complete(Unit)
                await {
                    onMainValue(scenario) { activity ->
                        activity.findViewById<TextView>(R.id.animePlaybackProgressText).text.toString() ==
                            context.getString(R.string.anime_stage_resolving_link) &&
                            activity.findViewById<TextView>(R.id.animePlaybackProgressSubtext).text.toString() ==
                            context.getString(R.string.anime_stage_resolving_hint) &&
                            activity.findViewById<TextView>(R.id.anime_playback_source).text.toString() ==
                            "海星动漫 · 高清主线"
                    }
                }
                saveScreenshot(mode, "03-resolving-stream")

                fixture.streamGate.complete(Unit)
                await {
                    onMainValue(scenario) { activity ->
                        val controller = AppGraph.videoPlaybackController
                        controller.activeAnimeLine == fixture.starMain.key &&
                            !controller.isLoading &&
                            !activity.findViewById<View>(R.id.animePlaybackProgress).isShown &&
                            activity.findViewById<TextView>(R.id.summarySubtitle).text.toString() ==
                            "匹配：海星·久留美 特别篇"
                    }
                }
                scenario.onActivity { activity ->
                    val favorite = activity.findViewById<MaterialButton>(R.id.favoriteButton)
                    val share = activity.findViewById<MaterialButton>(R.id.shareButton)
                    val download = activity.findViewById<MaterialButton>(R.id.downloadButton)
                    assertTrue(favorite.strokeWidth > 0)
                    assertTrue(share.strokeWidth > 0)
                    assertEquals(0, download.strokeWidth)
                }
                saveScreenshot(mode, "04-playing-selected-card")
            }

            // 2. 退出返回主页后重新进入同一番剧：直接命中缓存与记忆回放，零重复全网查源 (#69)
            val lookupsAfterFirstEntry = fixture.networkSiteQueries
            assertTrue(lookupsAfterFirstEntry >= 3)
            detailGate = CompletableDeferred<VideoDetail>().apply { complete(detail) }
            onMain { AppGraph.videoPlaybackController.release() }

            ActivityScenario.launch<VideoPlayerActivity>(
                VideoPlayerActivity.intent(context, mediaKey, autoPlayAnime = true),
            ).use { scenario ->
                await {
                    onMainValue(scenario) { activity ->
                        val controller = AppGraph.videoPlaybackController
                        controller.activeAnimeLine == fixture.starMain.key &&
                            !controller.isLoading &&
                            activity.findViewById<TextView>(R.id.anime_playback_source).text.toString() ==
                            "海星动漫 · 高清主线"
                    }
                }
                assertEquals(lookupsAfterFirstEntry, fixture.networkSiteQueries)

                // 3. 重设计数据源面板分区 + 手动查找绑定与位置偏移切集 (#71/#74)
                scenario.onActivity { activity ->
                    assertTrue(activity.findViewById<View>(R.id.animeSourceSummary).performClick())
                }
                await {
                    onMainValue(scenario) { activity ->
                        val sheet = sourceSheetDialog(activity)
                        sheet != null &&
                            sheet.findViewById<View>(R.id.sourceModeGroup).isShown &&
                            sheet.findViewById<View>(R.id.automatic_source).isShown &&
                            sheet.findViewById<View>(R.id.update_sources).isShown &&
                            sheet.findViewById<View>(R.id.sourceRescueManual).isShown &&
                            sheet.findViewById<ViewGroup>(R.id.sourceFailedRows).childCount >= 1
                    }
                }
                SystemClock.sleep(300L)
                saveScreenshot(mode, "05-source-sheet-auto")

                scenario.onActivity { activity ->
                    sourceSheetDialog(activity)!!.findViewById<View>(R.id.sourceModeManual).performClick()
                }
                await {
                    onMainValue(scenario) { activity ->
                        val hits = sourceSheetDialog(activity)?.findViewById<ViewGroup>(R.id.manualHitsList)
                        hits != null && hits.childCount >= 1
                    }
                }
                scenario.onActivity { activity ->
                    val hits = sourceSheetDialog(activity)!!.findViewById<ViewGroup>(R.id.manualHitsList)
                    hits.getChildAt(0).performClick()
                }
                await {
                    onMainValue(scenario) { activity ->
                        val sheet = sourceSheetDialog(activity)
                        val flow = sheet?.findViewById<ViewGroup>(R.id.manualEpisodeFlow)
                        sheet?.findViewById<View>(R.id.manualSubjectSection)?.isShown == true &&
                            flow != null && flow.childCount == 2
                    }
                }
                scenario.onActivity { activity ->
                    val sheet = sourceSheetDialog(activity)!!
                    assertTrue(sheet.findViewById<SwitchMaterial>(R.id.manualRememberSwitch).isChecked)
                }
                saveScreenshot(mode, "06-source-sheet-manual")

                scenario.onActivity { activity ->
                    val flow = sourceSheetDialog(activity)!!.findViewById<ViewGroup>(R.id.manualEpisodeFlow)
                    flow.getChildAt(0).performClick()
                }
                await {
                    onMainValue(scenario) { activity ->
                        val controller = AppGraph.videoPlaybackController
                        controller.activeAnimeLine == AnimeLineKey("star", "蓝光专线") &&
                            !controller.isLoading &&
                            activity.findViewById<TextView>(R.id.summarySubtitle).text.toString() ==
                            "匹配：久留美 TV 完整版"
                    }
                }

                // 切到第 2 集：验证按位置偏移 0 + (1 - 0) = 1 自动回放 manual-ep-2，不重新全网查站
                val lookupsBeforeEp2 = fixture.networkSiteQueries
                scenario.onActivity { activity ->
                    val rail = activity.findViewById<RecyclerView>(R.id.episodeRecycler)
                    rail.findViewHolderForAdapterPosition(1)!!.itemView.performClick()
                }
                await {
                    onMainValue(scenario) {
                        val controller = AppGraph.videoPlaybackController
                        controller.activeSession?.episode?.episodeKey == ep2.episodeKey &&
                            !controller.isLoading
                    }
                }
                assertEquals(lookupsBeforeEp2, fixture.networkSiteQueries)
                assertEquals("manual-ep-2", fixture.lastStreamEntryId)

                // 4. 下载弹窗样式统一、移除快捷筛选栏、垂直居中对齐与面板内切换下载源 (#72/#73)
                var downloadSheet: BottomSheetDialog? = null
                try {
                    scenario.onActivity { activity ->
                        assertTrue(activity.findViewById<View>(R.id.downloadButton).isShown)
                        downloadSheet = DownloadSelectionDialog.show(activity, detail)
                    }
                    await {
                        onMainValue(scenario) {
                            val picker = downloadSheet
                            val grid = picker?.findViewById<RecyclerView>(R.id.episodes)
                            val label = picker?.findViewById<TextView>(R.id.animeDownloadSourceLabel)
                            picker != null &&
                                picker.findViewById<View>(R.id.animeDownloadSourceBar)!!.isShown &&
                                picker.findViewById<View>(R.id.selectAllButton)!!.isEnabled &&
                                label?.text?.toString()?.contains("海星动漫 · 蓝光专线") == true &&
                                grid != null && grid.childCount == 3 &&
                                grid.findViewHolderForAdapterPosition(2)?.itemView?.isEnabled == false
                        }
                    }
                    scenario.onActivity { activity ->
                        val picker = downloadSheet!!
                        assertEquals(1, (picker as AppBottomSheetDialog).springContainerForTest()!!.currentAnchors().size)
                        picker.findViewById<MaterialButton>(R.id.selectAllButton)!!.performClick()
                        val primary = picker.findViewById<MaterialButton>(R.id.primaryButton)!!
                        assertTrue(primary.isEnabled)
                        assertEquals(activity.getString(R.string.download_start_count, 2), primary.text.toString())

                        val grid = picker.findViewById<RecyclerView>(R.id.episodes)!!
                        AlignmentSheetTestAssertions.assertRowChildrenVerticallyCentered(grid.findViewHolderForAdapterPosition(0)!!.itemView)
                        AlignmentSheetTestAssertions.assertRowChildrenVerticallyCentered(grid.findViewHolderForAdapterPosition(2)!!.itemView)
                    }
                    SystemClock.sleep(300L)
                    saveScreenshot(mode, "07-download-sheet-bound")

                    scenario.onActivity {
                        downloadSheet!!.findViewById<View>(R.id.animeDownloadSwitchButton)!!.performClick()
                    }
                    await {
                        onMainValue(scenario) {
                            downloadSheet?.findViewById<View>(R.id.animeSourcePickerScroll)?.isShown == true
                        }
                    }
                    SystemClock.sleep(250L)
                    saveScreenshot(mode, "08-download-sheet-switch-source")
                    scenario.onActivity {
                        AlignmentSheetTestAssertions.verifyDownloadRecovery(downloadSheet as AppBottomSheetDialog, fixture)
                    }
                } finally {
                    scenario.onActivity {
                        (downloadSheet as? AppBottomSheetDialog)?.dismissImmediately() ?: downloadSheet?.dismiss()
                    }
                }

                // 5. 当前集无可用源时，详情页与全屏使用不同的换源入口 (#68/#73/#76)。
                verifyAnimeFailureActions(
                    scenario, fixture, ::sourceSheetDialog, ::await,
                    onMain = { check -> onMainValue(scenario, check) },
                    saveShot = { name -> saveScreenshot(mode, name) },
                )

                // 6. 数字网格下载弹窗 + 阻尼弹性抽屉双锚点、顶限不越界拉伸与折叠项展开自动升高 (#73/#75)
                AlignmentSheetTestAssertions.verifySourceSheetAutoExpandOnUnfold(
                    scenario = scenario,
                    fixture = fixture,
                    sourceSheetOf = ::sourceSheetDialog,
                    awaitCondition = ::await,
                    onMainValueOf = { block -> onMainValue(scenario, block) },
                    saveShot = { name -> saveScreenshot(mode, name) },
                )
                verifyNumberedDownloadGridAndSpringDrawer(scenario, mode)
            }
        } finally {
            onMain {
                AppGraph.videoPlaybackController.release()
                AppGraph.animePlaybackSourcesOverride = null
                catalogValueField.set(catalogDelegate, originalCatalog)
            }
        }
    }

    private fun verifyNumberedDownloadGridAndSpringDrawer(
        scenario: ActivityScenario<VideoPlayerActivity>,
        mode: ThemeMode,
    ) {
        val numberedDetail = VideoDetail(
            mediaKey = "vod:spring-${mode.storageValue}",
            title = "长剧集弹性抽屉与网格对齐验证",
            coverUrl = "",
            videoType = 1,
            episodes = (1..120).map { index ->
                Episode(
                    episodeKey = "vod:spring-${mode.storageValue}:$index",
                    episodeTitle = "第${index.toString().padStart(2, '0')}集",
                    uniqueId = index,
                    mediaUrl = "https://example.invalid/$index.m3u8",
                )
            },
        )
        var gridSheet: BottomSheetDialog? = null
        try {
            scenario.onActivity { activity ->
                gridSheet = DownloadSelectionDialog.show(activity, numberedDetail)
            }
            await {
                onMainValue(scenario) {
                    val sheet = gridSheet as? AppBottomSheetDialog ?: return@onMainValue false
                    val host = sheet.springContainerForTest() ?: return@onMainValue false
                    val grid = sheet.findViewById<RecyclerView>(R.id.episodes) ?: return@onMainValue false
                    val anchors = host.currentAnchors()
                    anchors.size == 2 &&
                        host.activeAnchorHeight() == anchors.first() &&
                        host.isSettledAtAnchorForTest() &&
                        grid.childCount >= 8 &&
                        sheet.findViewById<View>(R.id.selectAllButton)?.isEnabled == true
                }
            }
            scenario.onActivity {
                val sheet = gridSheet as AppBottomSheetDialog
                val grid = sheet.findViewById<RecyclerView>(R.id.episodes)!!
                grid.findViewHolderForAdapterPosition(0)!!.itemView.performClick()
                grid.findViewHolderForAdapterPosition(1)!!.itemView.performClick()
                AlignmentSheetTestAssertions.assertCellTitleVerticallyCentered(
                    grid.findViewHolderForAdapterPosition(0)!!.itemView,
                )
                assertTrue(sheet.findViewById<View>(R.id.primaryButton)!!.getGlobalVisibleRect(Rect()))
            }
            SystemClock.sleep(250L)
            saveScreenshot(mode, "10-download-grid-spring-half")

            val density = context.resources.displayMetrics.density
            // 从顶栏向上快扫（约 -1833 dp/s），验证按速度投射吸附到 ~90% 全展开锚点
            AlignmentSheetTestAssertions.dispatchHeaderVerticalSwipe(scenario, gridSheet!!, -110f * density, 5, 12L)
            await {
                onMainValue(scenario) {
                    val sheet = gridSheet as? AppBottomSheetDialog ?: return@onMainValue false
                    val host = sheet.springContainerForTest() ?: return@onMainValue false
                    val anchors = host.currentAnchors()
                    anchors.size == 2 && host.activeAnchorHeight() == anchors.last() &&
                        host.isSettledAtAnchorForTest() &&
                        sheet.findViewById<View>(R.id.primaryButton)?.getGlobalVisibleRect(Rect()) == true
                }
            }
            // 在最高锚点继续向上拖拽：验证硬性顶限，高度绝不越过最高锚点
            AlignmentSheetTestAssertions.dispatchHeaderVerticalSwipe(scenario, gridSheet!!, -120f * density, 5, 12L)
            scenario.onActivity {
                val host = (gridSheet as AppBottomSheetDialog).springContainerForTest()!!
                assertEquals(host.currentAnchors().last(), host.height)
            }
            saveScreenshot(mode, "11-download-grid-spring-expanded")

            fun collapseToHalf() {
                AlignmentSheetTestAssertions.dispatchHeaderVerticalSwipe(scenario, gridSheet!!, 95f * density, 6, 16L)
                await {
                    onMainValue(scenario) {
                        val host = (gridSheet as AppBottomSheetDialog).springContainerForTest()!!
                        host.currentAnchors().size == 2 &&
                            host.activeAnchorHeight() == host.currentAnchors().first() &&
                            host.isSettledAtAnchorForTest()
                    }
                }
            }
            collapseToHalf()
            AlignmentSheetTestAssertions.verifyContinuousListSwipe(scenario, gridSheet as AppBottomSheetDialog)
            saveScreenshot(mode, "14-list-swipe-expanded")
            collapseToHalf()

            // 从 ~58% 半屏继续向下快扫（约 +2333 dp/s），验证阻尼弹性收起关闭
            AlignmentSheetTestAssertions.dispatchHeaderVerticalSwipe(
                scenario, gridSheet!!, totalDyPx = 140f * density, stepCount = 5, stepMs = 12L,
            )
            await {
                onMainValue(scenario) { gridSheet?.isShowing != true }
            }
        } finally {
            scenario.onActivity {
                (gridSheet as? AppBottomSheetDialog)?.dismissImmediately() ?: gridSheet?.dismiss()
            }
        }
    }

    private fun sourceSheetDialog(activity: VideoPlayerActivity): Dialog? {
        val sheet = VideoPlayerActivity::class.java.getDeclaredField("sourceSheet")
            .apply { isAccessible = true }.get(activity) ?: return null
        return AnimePlaybackSourceSheet::class.java.getDeclaredField("dialog")
            .apply { isAccessible = true }.get(sheet) as? Dialog
    }

    private fun saveScreenshot(mode: ThemeMode, name: String) {
        SystemClock.sleep(300L)
        val dir = "/data/local/tmp/aiyifan-anime-alignment/${mode.storageValue}"
        runShell("mkdir -p $dir")
        runShell("screencap -p $dir/$name.png")
    }

    private fun runShell(command: String) {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand(command),
        ).use { it.readBytes() }
    }

    private fun await(predicate: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 15_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            if (predicate()) return
            SystemClock.sleep(80L)
        }
        error("Timed out waiting for anime alignment UI condition")
    }

    private fun <T> onMain(action: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(action) }
        return checkNotNull(result).getOrThrow()
    }

    private fun <T> onMainValue(scenario: ActivityScenario<VideoPlayerActivity>, block: (VideoPlayerActivity) -> T): T {
        var value: T? = null
        scenario.onActivity { value = block(it) }
        @Suppress("UNCHECKED_CAST")
        return value as T
    }
}
