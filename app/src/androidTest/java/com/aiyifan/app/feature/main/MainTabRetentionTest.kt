package com.aiyifan.app.feature.main

import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aiyifan.app.BuildConfig
import com.aiyifan.app.R
import com.aiyifan.app.feature.anime.AnimeExploreFragment
import com.aiyifan.app.feature.home.HomeFragment
import com.aiyifan.app.feature.shortdrama.ShortDramaFragment
import com.google.android.material.tabs.TabLayout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainTabRetentionTest {
    @org.junit.Before fun enableOnlineSession() { com.aiyifan.app.core.startup.StartupSession.mode = com.aiyifan.app.core.startup.AppMode.ONLINE }
    @org.junit.After fun clearOnlineSession() { com.aiyifan.app.core.startup.StartupSession.mode = null }
    @Test fun switchingTabsKeepsViewsAndAdaptersAndRestoresHiddenState() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var home: HomeFragment
            lateinit var drama: ShortDramaFragment
            lateinit var homeList: RecyclerView
            lateinit var dramaList: RecyclerView
            scenario.onActivity { activity ->
                val manager = activity.supportFragmentManager
                val tabs = activity.findViewById<TabLayout>(R.id.bottomTabs)
                home = manager.findFragmentByTag(HomeFragment::class.java.name) as HomeFragment
                homeList = home.requireView().findViewById(R.id.videoRecycler)
                val homeAdapter = homeList.adapter
                tabs.getTabAt(1)!!.select()
                drama = manager.findFragmentByTag(ShortDramaFragment::class.java.name) as ShortDramaFragment
                dramaList = drama.requireView().findViewById(R.id.dramaRecycler)
                val dramaAdapter = dramaList.adapter
                repeat(3) {
                    tabs.getTabAt(0)!!.select()
                    assertSame(homeList, home.requireView().findViewById(R.id.videoRecycler))
                    assertSame(homeAdapter, homeList.adapter)
                    assertTrue(drama.isHidden)
                    assertEquals(Lifecycle.State.STARTED, drama.lifecycle.currentState)
                    assertTrue(drama.images.isPaused)
                    assertFalse(home.images.isPaused)
                    tabs.getTabAt(1)!!.select()
                    assertSame(dramaList, drama.requireView().findViewById(R.id.dramaRecycler))
                    assertSame(dramaAdapter, dramaList.adapter)
                    assertTrue(home.isHidden)
                    assertTrue(home.images.isPaused)
                    assertFalse(drama.images.isPaused)
                }
                assertEquals(2, manager.fragments.size)
            }
            scenario.recreate()
            scenario.onActivity { activity ->
                val manager = activity.supportFragmentManager
                assertEquals(1, activity.findViewById<TabLayout>(R.id.bottomTabs).selectedTabPosition)
                assertTrue(manager.findFragmentByTag(HomeFragment::class.java.name)!!.isHidden)
                assertFalse(manager.findFragmentByTag(ShortDramaFragment::class.java.name)!!.isHidden)
            }
        }
    }

    @Test fun hiddenTabsKeepImageRequestsPausedAfterReturningToForeground() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var home: HomeFragment
            lateinit var drama: ShortDramaFragment
            var anime: AnimeExploreFragment? = null
            scenario.onActivity { activity ->
                val manager = activity.supportFragmentManager
                home = manager.findFragmentByTag(HomeFragment::class.java.name) as HomeFragment
                activity.selectDestination(MainActivity.Destination.SHORT_DRAMA)
                drama = manager.findFragmentByTag(ShortDramaFragment::class.java.name) as ShortDramaFragment
                if (BuildConfig.ANIME_ENABLED) {
                    activity.selectDestination(MainActivity.Destination.ANIME)
                    anime = manager.findFragmentByTag(AnimeExploreFragment::class.java.name) as AnimeExploreFragment
                }
                activity.selectDestination(MainActivity.Destination.MINE)
            }

            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            scenario.onActivity { activity ->
                assertEquals(MainActivity.Destination.MINE, activity.activeDestination)
                assertTrue("Hidden Home resumed image requests", home.images.isPaused)
                assertTrue("Hidden Short Drama resumed image requests", drama.images.isPaused)
                anime?.let { assertTrue("Hidden Anime resumed image requests", it.images.isPaused) }

                activity.selectDestination(MainActivity.Destination.HOME)
                assertFalse(home.images.isPaused)
                activity.selectDestination(MainActivity.Destination.SHORT_DRAMA)
                assertFalse(drama.images.isPaused)
                anime?.let {
                    activity.selectDestination(MainActivity.Destination.ANIME)
                    assertFalse(it.images.isPaused)
                }
            }
        }
    }
}
