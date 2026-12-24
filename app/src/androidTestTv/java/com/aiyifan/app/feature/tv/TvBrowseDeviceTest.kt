package com.aiyifan.app.feature.tv

import android.app.Activity
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.KeyEvent
import android.widget.TextView
import androidx.core.view.allViews
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.data.CatalogRepository
import com.aiyifan.app.core.data.FakeCatalogRepository
import com.aiyifan.app.core.data.HomeVideoPage
import com.aiyifan.app.core.model.Category
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.model.VideoSummary
import org.junit.Test
import java.io.File

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class TvBrowseDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun dpadBrowsePlayPauseAndReturn() {
        val source = File(context.cacheDir, "tv-remote-test.mp4")
        val original = AppGraph.catalogRepository
        val delegate = AppGraph.javaClass.getDeclaredField("catalogRepository\$delegate")
            .apply { isAccessible = true }.get(AppGraph)
        val value = delegate.javaClass.getDeclaredField("_value").apply { isAccessible = true }
        try {
            instrumentation.context.assets.open("playback-test.mp4").use { input ->
                source.outputStream().use(input::copyTo)
            }
            value.set(delegate, LocalCatalog(source.toURI().toString()))
            ActivityScenario.launch(TvMainActivity::class.java).use {
                await<TvMainActivity> { currentFocus?.tag == "3-0" }
                capture("home")
                key(KeyEvent.KEYCODE_DPAD_LEFT)
                await<TvMainActivity> { (currentFocus as? TextView)?.text == "首页" }
                key(KeyEvent.KEYCODE_DPAD_RIGHT)
                await<TvMainActivity> { currentFocus?.tag == "3-0" }
                key(KeyEvent.KEYCODE_DPAD_RIGHT)
                await<TvMainActivity> { currentFocus?.tag == "3-1" }
                key(KeyEvent.KEYCODE_DPAD_DOWN)
                await<TvMainActivity> { currentFocus?.tag == "3-1" }
                key(KeyEvent.KEYCODE_DPAD_DOWN)
                await<TvMainActivity> { currentFocus?.tag == "4-1" }
                capture("series")
                key(KeyEvent.KEYCODE_DPAD_CENTER)
                await<TvDetailActivity> { (currentFocus as? TextView)?.text == "立即播放" }
                capture("detail")
                key(KeyEvent.KEYCODE_DPAD_CENTER)
                await<TvPlayerActivity> {
                    playerView()?.player?.let { it.isPlaying && it.currentPosition >= 300L } == true
                }
                key(KeyEvent.KEYCODE_DPAD_CENTER)
                await<TvPlayerActivity> {
                    playerView()?.player?.playWhenReady == false && window.decorView.allViews
                        .filterIsInstance<TextView>().any { it.text.contains("已暂停") }
                }
                capture("paused")
                key(KeyEvent.KEYCODE_BACK)
                await<TvDetailActivity> { currentFocus is TextView }
                key(KeyEvent.KEYCODE_BACK)
                await<TvMainActivity> { currentFocus?.tag == "4-1" }
                capture("restored")
            }
        } finally {
            value.set(delegate, original)
            source.delete()
        }
    }

    private fun Activity.playerView() = window.decorView.allViews.filterIsInstance<PlayerView>().firstOrNull()

    private fun key(code: Int) = instrumentation.sendKeyDownUpSync(code)

    private inline fun <reified T : Activity> await(crossinline check: T.() -> Boolean) {
        val end = SystemClock.uptimeMillis() + 15_000
        var state = ""
        while (SystemClock.uptimeMillis() < end) {
            var ready = false
            instrumentation.runOnMainSync {
                val active = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                state = active.joinToString { "${it.localClassName}: ${it.currentFocus?.tag} ${it.currentFocus}" }
                ready = active.any { it is T && it.hasWindowFocus() && it.check() }
            }
            if (ready) return
            SystemClock.sleep(80)
        }
        error("Timed out waiting for ${T::class.java.simpleName}, last state $state")
    }

    private fun capture(name: String) {
        instrumentation.waitForIdleSync()
        SystemClock.sleep(850)
        val screenshot = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            File(context.filesDir, "tv-browse-$name.png").outputStream().use {
                check(screenshot.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            screenshot.recycle()
        }
    }

    private class LocalCatalog(private val source: String) : CatalogRepository by FakeCatalogRepository() {
        private val titles = listOf("山海之间", "风起长河", "南方来信", "未尽旅途", "山色入梦", "云端漫步", "归途", "星河之外")
        private val covers = listOf("001", "095", "188")
        private val items = listOf("3", "4").flatMap { id ->
            titles.mapIndexed { index, title ->
                VideoSummary(
                    mediaKey = "$id-$index",
                    title = title + if (id == "4") " · 第一季" else "",
                    coverUrl = "file:///android_asset/mine_header/mine_header_${covers[index % covers.size]}.webp",
                    videoType = if (id == "3") 1 else 2,
                    mediaType = if (id == "3") "电影" else "电视剧",
                    score = if (id == "3") "8.8" else "8.5",
                    year = "2026", area = "中国大陆",
                )
            }
        }
        override suspend fun getCategories() = listOf(Category("3", "电影", 1, 0), Category("4", "电视剧", 1, 0))
        override suspend fun getHomeVideoPage(category: Category, page: Int, size: Int) =
            HomeVideoPage(items.filter { it.mediaKey.startsWith(category.id) }, hasMore = false)

        override suspend fun getVideoDetail(mediaKey: String): VideoDetail {
            val video = items.first { it.mediaKey == mediaKey }
            return VideoDetail(
                mediaKey, video.title, video.coverUrl, video.videoType, typeName = video.mediaType,
                region = video.area, score = video.score, publishTime = video.year,
                introduce = "年轻的探险家回到故乡，在群山和河流之间追寻一封远方的来信。",
                episodes = List(if (video.videoType == 2) 6 else 1) {
                    Episode("$mediaKey-$it", "第 ${it + 1} 集", it + 1, source)
                },
            )
        }
    }
}
