package com.aiyifan.app.feature.video

import android.content.SharedPreferences
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.descendants
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import com.aiyifan.app.R
import com.aiyifan.app.core.ui.AppBottomSheetDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import com.aiyifan.app.core.data.anime.AnimeBrowseChannel
import com.aiyifan.app.core.data.anime.AnimeBrowseDetail
import com.aiyifan.app.core.data.anime.AnimeBrowseEpisode
import com.aiyifan.app.core.data.anime.AnimeBrowseHit
import com.aiyifan.app.core.data.anime.AnimeBrowseMemory
import com.aiyifan.app.core.data.anime.AnimeBrowseMemoryStore
import com.aiyifan.app.core.data.anime.AnimeHttpException
import com.aiyifan.app.core.data.anime.AnimeLineKey
import com.aiyifan.app.core.data.anime.AnimePlaybackLine
import com.aiyifan.app.core.data.anime.AnimePlaybackSite
import com.aiyifan.app.core.data.anime.AnimePlaybackSources
import com.aiyifan.app.core.data.anime.AnimeStream
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import java.io.File
import kotlinx.coroutines.CompletableDeferred

internal class AlignmentAnimeFixture(
    private val clip: File,
    preferences: SharedPreferences,
) : AnimePlaybackSources {
    val starMain = AnimePlaybackLine(
        key = AnimeLineKey("star", "高清主线"),
        entryId = "star-ep-1",
        exactMatch = false,
        matchedTitle = "海星·久留美 特别篇",
    )
    private val starBackup = AnimePlaybackLine(
        key = AnimeLineKey("star", "备用二线"),
        entryId = "star-backup-1",
        exactMatch = false,
        matchedTitle = "海星·久留美 特别篇",
    )
    private val browseStore = AnimeBrowseMemoryStore(preferences)
    private val subjectLineCache = mutableMapOf<Pair<String, String>, List<AnimePlaybackLine>>()
    private val playedLines = mutableMapOf<Pair<String, String>, AnimePlaybackLine>()
    private var preferredLine: AnimeLineKey? = null

    val starGate = CompletableDeferred<Unit>()
    val restrictedGate = CompletableDeferred<Unit>()
    val streamGate = CompletableDeferred<Unit>()

    @Volatile
    var networkSiteQueries = 0
        private set

    @Volatile
    var lastStreamEntryId: String? = null
        private set

    @Volatile
    var failAllStreams = false

    @Volatile
    var thirdEpisodeAvailable = false

    @Volatile
    var manyUnavailableSites = false

    @Volatile
    var extraManualEpisodesCount = 0

    private val manualHit = AnimeBrowseHit(
        siteId = "backup",
        entryId = "manual-subject-1",
        title = "久留美 TV 完整版",
        year = "2026",
    )
    private val manualDetail = AnimeBrowseDetail(
        hit = manualHit,
        channels = listOf(
            AnimeBrowseChannel(
                name = "蓝光专线",
                episodes = listOf(
                    AnimeBrowseEpisode("manual-ep-1", "第01话", "1", "蓝光专线"),
                    AnimeBrowseEpisode("manual-ep-2", "第02话", "2", "蓝光专线"),
                ),
            ),
        ),
    )

    override suspend fun sites(): List<AnimePlaybackSite> = buildList {
        add(
            AnimePlaybackSite(
                id = "star",
                name = "海星动漫",
                tier = 0,
                channelTiers = mapOf("高清主线" to 0L, "备用二线" to 1L),
            ),
        )
        add(AnimePlaybackSite("backup", "备用源", tier = 1))
        add(AnimePlaybackSite("restricted", "访问受限的站点", tier = 2))
        add(AnimePlaybackSite("empty", "暂无资源的站点", tier = 2))
        if (manyUnavailableSites) {
            for (idx in 1..4) {
                add(AnimePlaybackSite("extra-empty-$idx", "镜像源 $idx", tier = 2))
            }
        }
    }

    override suspend fun lines(detail: VideoDetail, episode: Episode, siteId: String): List<AnimePlaybackLine> {
        val cacheKey = "${detail.mediaKey}:${episode.episodeKey}" to siteId
        synchronized(subjectLineCache) { subjectLineCache[cacheKey] }?.let { return it }
        networkSiteQueries++
        val resolved = when (siteId) {
            "star" -> {
                starGate.await()
                if (episode.uniqueId == 3 && thirdEpisodeAvailable) {
                    listOf(starMain.copy(entryId = "star-ep-3"))
                } else if (episode.uniqueId <= 2) {
                    listOf(
                        starMain.copy(entryId = "star-ep-${episode.uniqueId}"),
                        starBackup.copy(entryId = "star-backup-${episode.uniqueId}"),
                    )
                } else {
                    emptyList()
                }
            }
            "backup" -> emptyList()
            "restricted" -> {
                restrictedGate.await()
                throw AnimeHttpException(403)
            }
            else -> emptyList()
        }
        synchronized(subjectLineCache) { subjectLineCache[cacheKey] = resolved }
        return resolved
    }

    override suspend fun stream(line: AnimePlaybackLine): AnimeStream? {
        streamGate.await()
        lastStreamEntryId = line.entryId
        if (failAllStreams) return null
        return AnimeStream(
            url = clip.toURI().toString(),
            headers = mapOf("Referer" to "https://anime.example/watch"),
        )
    }

    override fun rememberedLine(mediaKey: String): AnimeLineKey? = preferredLine

    override fun rememberLine(mediaKey: String, key: AnimeLineKey) {
        preferredLine = key
    }

    override fun playedLine(mediaKey: String, episodeKey: String): AnimePlaybackLine? =
        synchronized(playedLines) { playedLines[mediaKey to episodeKey] }

    override fun savePlayedLine(mediaKey: String, episodeKey: String, line: AnimePlaybackLine) {
        synchronized(playedLines) { playedLines[mediaKey to episodeKey] = line }
    }

    override fun forgetPlayedLine(mediaKey: String, episodeKey: String, line: AnimePlaybackLine) {
        synchronized(playedLines) {
            if (playedLines[mediaKey to episodeKey]?.key == line.key) {
                playedLines.remove(mediaKey to episodeKey)
            }
        }
    }

    override fun invalidateSiteCache(mediaKey: String, siteId: String?) {
        synchronized(subjectLineCache) {
            subjectLineCache.keys.removeAll { (key, site) ->
                key.startsWith("$mediaKey:") && (siteId == null || site == siteId)
            }
        }
    }

    var failCoverage = false

    override suspend fun episodeLines(
        detail: VideoDetail,
        siteId: String,
        channel: String?,
    ): Map<String, AnimePlaybackLine> {
        if (failCoverage) throw java.io.IOException("coverage unavailable")
        return super.episodeLines(detail, siteId, channel)
    }

    override suspend fun searchSite(siteId: String, keyword: String, forceRefresh: Boolean): List<AnimeBrowseHit> =
        if (siteId == "backup" || siteId == "star") listOf(manualHit.copy(siteId = siteId)) else emptyList()

    override suspend fun browseSiteTitle(
        siteId: String,
        entryId: String,
        hint: AnimeBrowseHit?,
    ): AnimeBrowseDetail {
        val base = manualDetail.channels.first()
        val extra = (1..extraManualEpisodesCount).map { idx ->
            val num = idx + 2
            AnimeBrowseEpisode("manual-ep-$num", "第${num.toString().padStart(2, '0')}话", num.toString(), base.name)
        }
        return manualDetail.copy(
            hit = manualHit.copy(siteId = siteId),
            channels = listOf(base.copy(episodes = base.episodes + extra)),
        )
    }

    override fun browseMemory(mediaKey: String): AnimeBrowseMemory? = browseStore.get(mediaKey)
    override fun saveBrowseMemory(mediaKey: String, memory: AnimeBrowseMemory) = browseStore.save(mediaKey, memory)
    override fun clearBrowseMemory(mediaKey: String) = browseStore.remove(mediaKey)
    override fun rememberBrowseSelectionEnabled(): Boolean = browseStore.rememberSelectionEnabled()
    override fun setRememberBrowseSelectionEnabled(enabled: Boolean) = browseStore.setRememberSelectionEnabled(enabled)

    override suspend fun replayBrowseMemory(detail: VideoDetail, episode: Episode): AnimePlaybackLine? {
        val memory = browseStore.get(detail.mediaKey) ?: return null
        val channel = AnimeBrowseMemoryStore.findChannel(
            manualDetail.channels,
            memory.channelIndex,
            memory.channel,
        ) ?: return null
        val idx = AnimeBrowseMemoryStore.resolveTargetEpisodeIndex(detail, memory, episode, channel.episodes.size)
            ?: return null
        return AnimePlaybackLine(
            key = AnimeLineKey(memory.siteId, channel.name),
            entryId = channel.episodes[idx].id,
            exactMatch = false,
            matchedTitle = memory.entryTitle,
        )
    }
}

internal object AlignmentSheetTestAssertions {
    fun verifyDownloadRecovery(dialog: AppBottomSheetDialog, fixture: AlignmentAnimeFixture) {
        val picker = dialog.findViewById<ViewGroup>(R.id.animeSourcePickerContainer)!!
        fun button(text: String) = picker.descendants.filterIsInstance<TextView>().first { it.text == text }
        val before = fixture.networkSiteQueries
        val retry = dialog.context.getString(R.string.anime_source_retry_single)
        button(retry).performClick()
        assertEquals(before + 1, fixture.networkSiteQueries)
        assertTrue(button(retry).isShown)

        fixture.failCoverage = true
        try {
            button("高清主线").performClick()
            assertTrue(picker.isShown)
            dialog.findViewById<View>(R.id.secondaryButton)!!.performClick()
            val label = dialog.findViewById<TextView>(R.id.animeDownloadSourceLabel)!!
            assertTrue(label.text.contains("蓝光专线"))
            assertTrue(dialog.findViewById<View>(R.id.primaryButton)!!.isEnabled)
            val grid = dialog.findViewById<RecyclerView>(R.id.episodes)!!
            assertTrue(!grid.findViewHolderForAdapterPosition(2)!!.itemView.isEnabled)
        } finally {
            fixture.failCoverage = false
        }
    }

    fun verifyContinuousListSwipe(
        scenario: ActivityScenario<VideoPlayerActivity>,
        dialog: AppBottomSheetDialog,
    ) {
        var swipe = ""
        scenario.onActivity {
            val grid = dialog.findViewById<RecyclerView>(R.id.episodes)!!
            val bounds = android.graphics.Rect()
            assertTrue(grid.getGlobalVisibleRect(bounds))
            assertTrue(!grid.canScrollVertically(-1))
            val host = dialog.springContainerForTest()!!
            val anchors = host.currentAnchors()
            val start = bounds.bottom - 20
            val end = start - (anchors.last() - anchors.first()) - grid.height / 2
            swipe = "input swipe ${bounds.centerX()} $start ${bounds.centerX()} $end 650"
        }
        val automation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation
        android.os.ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(swipe)).use { it.readBytes() }
        scenario.onActivity {
            val grid = dialog.findViewById<RecyclerView>(R.id.episodes)!!
            val host = dialog.springContainerForTest()!!
            assertEquals(host.currentAnchors().last(), host.activeAnchorHeight())
            assertTrue("同一次上滑应继续滚动剧集列表", grid.canScrollVertically(-1))
            grid.stopScroll()
        }
    }

    fun dispatchHeaderVerticalSwipe(
        scenario: androidx.test.core.app.ActivityScenario<VideoPlayerActivity>,
        dialog: com.google.android.material.bottomsheet.BottomSheetDialog,
        totalDyPx: Float,
        stepCount: Int,
        stepMs: Long,
    ) {
        scenario.onActivity {
            val header = dialog.findViewById<android.view.View>(com.aiyifan.app.R.id.sheetHeader)!!
            val decor = dialog.window!!.decorView
            val headerLoc = IntArray(2)
            val decorLoc = IntArray(2)
            header.getLocationOnScreen(headerLoc)
            decor.getLocationOnScreen(decorLoc)
            val x = (headerLoc[0] - decorLoc[0]) + header.width * 0.4f
            val startY = (headerLoc[1] - decorLoc[1]) + header.height * 0.5f
            val downTime = android.os.SystemClock.uptimeMillis()

            fun send(action: Int, eventTime: Long, y: Float) {
                val ev = android.view.MotionEvent.obtain(downTime, eventTime, action, x, y, 0)
                decor.dispatchTouchEvent(ev)
                ev.recycle()
            }

            send(android.view.MotionEvent.ACTION_DOWN, downTime, startY)
            for (step in 1..stepCount) {
                val t = downTime + step * stepMs
                val y = startY + totalDyPx * (step.toFloat() / stepCount)
                send(android.view.MotionEvent.ACTION_MOVE, t, y)
            }
            send(android.view.MotionEvent.ACTION_UP, downTime + (stepCount + 1) * stepMs, startY + totalDyPx)
        }
    }

    fun assertRowChildrenVerticallyCentered(row: android.view.View) {
        val density = row.resources.displayMetrics.density
        val tolerancePx = 2.5f * density
        val rowLoc = IntArray(2)
        row.getLocationOnScreen(rowLoc)
        val rowCenterY = rowLoc[1] + row.height / 2f
        val ids = listOf(
            com.aiyifan.app.R.id.stateBox,
            com.aiyifan.app.R.id.episodeNumber,
            com.aiyifan.app.R.id.episodeTitle,
            com.aiyifan.app.R.id.downloadedTag,
        )
        ids.forEach { id ->
            val child = row.findViewById<android.view.View>(id) ?: return@forEach
            if (!child.isShown || child.height == 0) return@forEach
            val childLoc = IntArray(2)
            child.getLocationOnScreen(childLoc)
            val childCenterY = childLoc[1] + child.height / 2f
            org.junit.Assert.assertTrue(
                "Expected child $id center ($childCenterY) within $tolerancePx of row center ($rowCenterY)",
                kotlin.math.abs(childCenterY - rowCenterY) <= tolerancePx,
            )
        }
    }

    fun assertCellTitleVerticallyCentered(cell: android.view.View) {
        val density = cell.resources.displayMetrics.density
        val tolerancePx = 2.5f * density
        val cellLoc = IntArray(2)
        cell.getLocationOnScreen(cellLoc)
        val cellCenterY = cellLoc[1] + cell.height / 2f
        val title = cell.findViewById<android.view.View>(com.aiyifan.app.R.id.episodeTitle)!!
        val titleLoc = IntArray(2)
        title.getLocationOnScreen(titleLoc)
        val titleCenterY = titleLoc[1] + title.height / 2f
        org.junit.Assert.assertTrue(
            "Expected cell title center ($titleCenterY) within $tolerancePx of cell center ($cellCenterY)",
            kotlin.math.abs(titleCenterY - cellCenterY) <= tolerancePx,
        )
    }

    fun verifySourceSheetAutoExpandOnUnfold(
        scenario: androidx.test.core.app.ActivityScenario<VideoPlayerActivity>,
        fixture: AlignmentAnimeFixture,
        sourceSheetOf: (VideoPlayerActivity) -> android.app.Dialog?,
        awaitCondition: (() -> Boolean) -> Unit,
        onMainValueOf: ((VideoPlayerActivity) -> Boolean) -> Boolean,
        saveShot: (String) -> Unit,
    ) {
        fixture.manyUnavailableSites = true
        fixture.extraManualEpisodesCount = 34
        try {
            fixture.failAllStreams = false
            scenario.onActivity { activity ->
                activity.findViewById<androidx.recyclerview.widget.RecyclerView>(com.aiyifan.app.R.id.episodeRecycler)
                    .findViewHolderForAdapterPosition(0)!!.itemView.performClick()
            }
            awaitCondition {
                onMainValueOf { !com.aiyifan.app.core.data.AppGraph.videoPlaybackController.isLoading }
            }
            scenario.onActivity { activity ->
                org.junit.Assert.assertTrue(
                    activity.findViewById<android.view.View>(com.aiyifan.app.R.id.animeSourceSummary).performClick(),
                )
            }
            var heightBeforeFailedExpand = 0
            awaitCondition {
                onMainValueOf { activity ->
                    val sheet = sourceSheetOf(activity) as? com.aiyifan.app.core.ui.AppBottomSheetDialog
                        ?: return@onMainValueOf false
                    val host = sheet.springContainerForTest() ?: return@onMainValueOf false
                    val header = sheet.findViewById<android.view.View>(com.aiyifan.app.R.id.sourceFailedHeader)
                    val rows = sheet.findViewById<android.view.View>(com.aiyifan.app.R.id.sourceFailedRows)
                    header?.isShown == true && rows?.isShown == false && host.isSettledAtAnchorForTest()
                }
            }
            scenario.onActivity { activity ->
                val sheet = sourceSheetOf(activity) as com.aiyifan.app.core.ui.AppBottomSheetDialog
                heightBeforeFailedExpand = sheet.springContainerForTest()!!.height
                sheet.findViewById<android.view.View>(com.aiyifan.app.R.id.sourceFailedHeader)!!.performClick()
            }
            awaitCondition {
                onMainValueOf { activity ->
                    val sheet = sourceSheetOf(activity) as? com.aiyifan.app.core.ui.AppBottomSheetDialog
                        ?: return@onMainValueOf false
                    val host = sheet.springContainerForTest() ?: return@onMainValueOf false
                    val rows = sheet.findViewById<android.view.View>(com.aiyifan.app.R.id.sourceFailedRows)
                        ?: return@onMainValueOf false
                    rows.isShown &&
                        host.activeAnchorHeight() == host.currentAnchors().last() &&
                        host.height > heightBeforeFailedExpand &&
                        host.isSettledAtAnchorForTest() &&
                        rows.getGlobalVisibleRect(android.graphics.Rect())
                }
            }
            saveShot("12-source-failed-auto-expanded")

            scenario.onActivity { activity ->
                sourceSheetOf(activity)!!.findViewById<android.view.View>(com.aiyifan.app.R.id.sourceModeManual)
                    .performClick()
            }
            var heightBeforeManualUnfold = 0
            awaitCondition {
                onMainValueOf { activity ->
                    val sheet = sourceSheetOf(activity) as? com.aiyifan.app.core.ui.AppBottomSheetDialog
                        ?: return@onMainValueOf false
                    val host = sheet.springContainerForTest() ?: return@onMainValueOf false
                    val hits = sheet.findViewById<android.view.ViewGroup>(com.aiyifan.app.R.id.manualHitsList)
                    hits != null && hits.childCount >= 1 && host.isSettledAtAnchorForTest()
                }
            }
            scenario.onActivity { activity ->
                val sheet = sourceSheetOf(activity) as com.aiyifan.app.core.ui.AppBottomSheetDialog
                heightBeforeManualUnfold = sheet.springContainerForTest()!!.height
                sheet.findViewById<android.view.ViewGroup>(com.aiyifan.app.R.id.manualHitsList)!!
                    .getChildAt(0).performClick()
            }
            awaitCondition {
                onMainValueOf { activity ->
                    val sheet = sourceSheetOf(activity) as? com.aiyifan.app.core.ui.AppBottomSheetDialog
                        ?: return@onMainValueOf false
                    val host = sheet.springContainerForTest() ?: return@onMainValueOf false
                    val flow = sheet.findViewById<android.view.ViewGroup>(com.aiyifan.app.R.id.manualEpisodeFlow)
                        ?: return@onMainValueOf false
                    flow.isShown &&
                        flow.childCount == 36 &&
                        host.activeAnchorHeight() == host.currentAnchors().last() &&
                        host.height > heightBeforeManualUnfold &&
                        host.isSettledAtAnchorForTest() &&
                        flow.getGlobalVisibleRect(android.graphics.Rect())
                }
            }
            saveShot("13-source-manual-episodes-auto-expanded")
        } finally {
            fixture.manyUnavailableSites = false
            fixture.extraManualEpisodesCount = 0
            scenario.onActivity { activity ->
                (sourceSheetOf(activity) as? com.aiyifan.app.core.ui.AppBottomSheetDialog)?.dismissImmediately()
            }
        }
    }
}
