package com.aiyifan.app.core.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.data.CatalogRepository
import com.aiyifan.app.core.data.HomeVideoPage
import com.aiyifan.app.core.model.Category
import com.aiyifan.app.core.model.ShortDramaCategory
import com.aiyifan.app.core.startup.AppMode
import com.aiyifan.app.core.startup.StartupSession
import com.aiyifan.app.feature.main.MainActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class HorizontalScrollDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val theme = ThemePreferenceStore(context)

    @Test
    fun horizontalStripsFadeAndCenterOnDevice() {
        val originalTheme = theme.currentMode()
        val originalSession = StartupSession.mode
        val catalog = AppGraph.catalogRepository
        val delegate = AppGraph.javaClass.getDeclaredField("catalogRepository\$delegate").apply { isAccessible = true }.get(AppGraph)
        val value = delegate.javaClass.getDeclaredField("_value").apply { isAccessible = true }
        val fixture = object : CatalogRepository by catalog {
            override suspend fun getCategories() = (1..24).map { Category("qa$it", "分类第 ${it} 项", 1, 1) }
            override suspend fun getHomeVideoPage(category: Category, page: Int, size: Int) = HomeVideoPage(emptyList(), false)
            override suspend fun refreshHomeVideoPage(category: Category, size: Int) = HomeVideoPage(emptyList(), false)
            override suspend fun getShortDramaCategories(refresh: Boolean) =
                (1..24).map { ShortDramaCategory("qa$it", "短剧分类第 ${it} 项", 1, it) }
            override suspend fun getShortDramaPage(page: Int, size: Int) = HomeVideoPage(emptyList(), false)
            override suspend fun getShortDramaPage(category: ShortDramaCategory, page: Int, size: Int) =
                HomeVideoPage(emptyList(), false)
            override suspend fun getHistory() = emptyList<com.aiyifan.app.core.model.WatchHistory>()
        }

        StartupSession.mode = AppMode.ONLINE
        try {
            for (mode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
                main {
                    theme.select(mode)
                    value.set(delegate, fixture)
                    context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                val activity = awaitValue("main activity") {
                    ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                        .filterIsInstance<MainActivity>().firstOrNull()
                }
                try {
                    verifyCategory(activity, R.id.categoryScroll, R.id.categoryContainer, "home-${mode.storageValue}")
                    main {
                        activity.selectDestination(MainActivity.Destination.SHORT_DRAMA)
                        activity.supportFragmentManager.executePendingTransactions()
                    }
                    verifyCategory(activity, R.id.dramaCategoryScroll, R.id.dramaCategoryContainer, "drama-${mode.storageValue}")
                    verifyInflatedStrips(activity, mode.storageValue)
                } finally {
                    main { activity.finish() }
                    SystemClock.sleep(450)
                }
            }
        } finally {
            main {
                value.set(delegate, catalog)
                theme.select(originalTheme)
            }
            StartupSession.mode = originalSession
        }
    }

    private fun verifyCategory(activity: MainActivity, scrollId: Int, rowId: Int, name: String) {
        val scroll = awaitValue(name) {
            activity.findViewById<FadingHorizontalScrollView>(scrollId)?.takeIf {
                it.isShown && it.canScrollHorizontally(1)
            }
        }
        val target = main {
            val row = activity.findViewById<LinearLayout>(rowId)
            val target = row.getChildAt(9)
            scroll.scrollTo(target.left - scroll.width * 3 / 4, 0)
            assertTrue(target.performClick())
            target
        }
        awaitValue("$name selection centered") {
            val bounds = Rect(0, 0, target.width, target.height)
            scroll.offsetDescendantRectToMyCoords(target, bounds)
            val offset = bounds.centerX() - scroll.scrollX
            true.takeIf { abs(offset - scroll.width / 2) <= 3 }
        }
        shot(name)
        main {
            assertTrue(scroll.canScrollHorizontally(-1) && scroll.canScrollHorizontally(1))
            scroll.fullScroll(View.FOCUS_RIGHT)
        }
        awaitValue("$name end") { true.takeIf { !scroll.canScrollHorizontally(1) } }
    }

    private fun verifyInflatedStrips(activity: MainActivity, theme: String) {
        val inflater = LayoutInflater.from(activity)
        lateinit var root: LinearLayout
        lateinit var scroll: FadingHorizontalScrollView
        lateinit var tabs: FadingTabLayout
        lateinit var rail: FadingHorizontalRecyclerView
        main {
            root = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(activity.getColor(R.color.page_bg))
                setPadding(0, 100, 0, 0)
            }
            fun inflate(layout: Int) = inflater.inflate(layout, root, false)

            val playerControls = FrameLayout(activity)
            inflater.inflate(R.layout.view_video_controls, playerControls, true)
            checkNotNull(playerControls.findViewById<FadingHorizontalScrollView>(R.id.playerSecondaryControls))
            checkNotNull(inflate(R.layout.activity_video_player).findViewById<FadingHorizontalRecyclerView>(R.id.episodeRecycler))
            checkNotNull(inflate(R.layout.item_continue_watching).findViewById<FadingHorizontalRecyclerView>(R.id.records))
            val animeHeader = inflate(R.layout.item_anime_explore_header)
            checkNotNull(animeHeader.findViewById<FadingHorizontalRecyclerView>(R.id.animeContinueList))
            rail = animeHeader.findViewById(R.id.animeTrendingList)
            (rail.parent as ViewGroup).removeView(rail)
            rail.layoutManager = LinearLayoutManager(activity, RecyclerView.HORIZONTAL, false)
            rail.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                override fun getItemCount() = 24
                override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
                    object : RecyclerView.ViewHolder(sampleItem(activity)) {}
                override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                    (holder.itemView as TextView).text = "第 ${position + 1} 集"
                }
            }
            val search = inflate(R.layout.activity_search)
            scroll = search.findViewById(R.id.historyScroll)
            (scroll.parent as ViewGroup).removeView(scroll)
            val searchRow = scroll.getChildAt(0) as LinearLayout
            repeat(24) { index ->
                searchRow.addView(sampleItem(activity).apply { text = "第 ${index + 1} 集" })
            }

            val browse = inflate(R.layout.activity_anime_browse)
            tabs = browse.findViewById(R.id.animeScheduleDays)
            tabs.visibility = View.VISIBLE
            (tabs.parent as ViewGroup).removeView(tabs)
            repeat(24) { index -> tabs.addTab(tabs.newTab().setText("日期 ${index + 1}"), false) }

            root.addView(tabs, LinearLayout.LayoutParams(-1, 112))
            root.addView(scroll, LinearLayout.LayoutParams(-1, 104))
            root.addView(rail, LinearLayout.LayoutParams(-1, 104))
            activity.setContentView(root)
        }
        awaitValue("all three viewports have overflow") {
            true.takeIf { listOf(tabs, scroll, rail).all { it.canScrollHorizontally(1) } }
        }
        main {
            scroll.scrollTo(scroll.width / 2, 0)
            tabs.getTabAt(10)!!.select()
            rail.smoothCenterItem(9)
        }
        awaitValue("native tab and recycler center") {
            val tab = (tabs.getChildAt(0) as ViewGroup).getChildAt(10)
            val card = rail.findViewHolderForAdapterPosition(9)?.itemView
            true.takeIf {
                card != null && abs(card.left + card.right - rail.width) <= 5 &&
                    abs(tab.left + tab.right - 2 * tabs.scrollX - tabs.width) <= 5
            }
        }
        main {
            val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bmp))
            val background = activity.getColor(R.color.page_bg)
            for (viewport in listOf(scroll, rail)) {
                val y = viewport.top + 24
                assertTrue("left edge fades toward page", distance(bmp.getPixel(2, y), background) < 45)
                assertTrue("left interior still visible", distance(bmp.getPixel(52, y), background) > 90)
                assertTrue("right edge fades toward page", distance(bmp.getPixel(root.width - 3, y), background) < 45)
                assertTrue("right interior still visible", distance(bmp.getPixel(root.width - 76, y), background) > 90)
            }
            bmp.recycle()
        }
        shot("components-$theme")
        main {
            fun verifyScrollEdges(leftFaded: Boolean, rightFaded: Boolean) {
                val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
                try {
                    root.draw(Canvas(bmp))
                    val background = activity.getColor(R.color.page_bg)
                    val y = scroll.top + 24
                    assertEquals(leftFaded, distance(bmp.getPixel(2, y), background) < 45)
                    assertEquals(rightFaded, distance(bmp.getPixel(root.width - 3, y), background) < 45)
                } finally {
                    bmp.recycle()
                }
            }
            scroll.scrollTo(0, 0)
            verifyScrollEdges(leftFaded = false, rightFaded = true)
            scroll.scrollTo(scroll.getChildAt(0).width, 0)
            verifyScrollEdges(leftFaded = true, rightFaded = false)
            val row = scroll.getChildAt(0) as LinearLayout
            row.removeViews(1, row.childCount - 1)
        }
        awaitValue("one item fits") {
            true.takeIf { scroll.scrollX == 0 && !scroll.canScrollHorizontally(1) }
        }
        main {
            val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            try {
                root.draw(Canvas(bmp))
                assertEquals(Color.rgb(44, 113, 215), bmp.getPixel(2, scroll.top + 24))
            } finally {
                bmp.recycle()
            }
        }
    }

    private fun sampleItem(context: Context) = TextView(context).apply {
        layoutParams = ViewGroup.LayoutParams((104 * resources.displayMetrics.density).toInt(), 100)
        setBackgroundColor(Color.rgb(44, 113, 215))
        setTextColor(Color.WHITE)
        gravity = android.view.Gravity.CENTER
    }

    private fun distance(a: Int, b: Int): Int =
        abs(Color.red(a) - Color.red(b)) + abs(Color.green(a) - Color.green(b)) + abs(Color.blue(a) - Color.blue(b))

    private fun shot(name: String) {
        SystemClock.sleep(450)
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        File(context.filesDir, "horizontal-scroll-$name.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }

    private fun <T : Any> awaitValue(label: String, action: () -> T?): T {
        val deadline = SystemClock.uptimeMillis() + 9_000
        while (SystemClock.uptimeMillis() < deadline) {
            main(action)?.let { return it }
            SystemClock.sleep(70)
        }
        error("Timed out: $label")
    }

    private fun <T> main(action: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(action) }
        return checkNotNull(result).getOrThrow()
    }
}
