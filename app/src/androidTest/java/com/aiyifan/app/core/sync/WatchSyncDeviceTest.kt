package com.aiyifan.app.core.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.aiyifan.app.core.data.InMemoryFavoriteStore
import com.aiyifan.app.core.data.SharedPreferencesFavoriteStore
import com.aiyifan.app.core.data.SqliteWatchHistoryStore
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.model.WatchHistory
import java.util.UUID
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WatchSyncDeviceTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val movie = VideoDetail("film", "电影", "", 1)
    private val entry = WatchHistory("film", "one", "电影", "", 1, 1200, 90000, 100)
    private val name = UUID.randomUUID().toString()
    private val prefs = app.getSharedPreferences(name, Context.MODE_PRIVATE)

    private inner class Side(val tv: Boolean) : AutoCloseable {
        val history = SqliteWatchHistoryStore(app, "$name-$tv")
        val stars = if (tv) InMemoryFavoriteStore() else SharedPreferencesFavoriteStore(prefs)
        val sync = WatchSync(app, history, stars)
        fun exchange(input: String? = null, session: String = "first") = sync.exchange(input, tv, session)
        override fun close() {
            history.close()
            app.deleteDatabase("$name-$tv.db")
            if (!tv) app.deleteSharedPreferences(name)
        }
    }

    private fun round(phone: Side, tv: Side, session: String = "first") =
        phone.exchange(tv.exchange(phone.exchange(null, session), session), session)

    @Test fun mergeOfflineReplayAndRebind() {
        Side(false).use { phone -> Side(true).use { tv ->
            phone.history.save(entry)
            phone.history.save(entry.copy(mediaKey = "bangumi:123"))
            phone.history.save(entry.copy(mediaKey = "unsupported", videoType = 3))
            tv.history.save(entry.copy(episodeKey = "two", updatedAt = 200))
            phone.stars.toggle(movie, 100)
            round(phone, tv)
            assertEquals(2, phone.history.episodeHistories("film").size)
            assertEquals(listOf("film"), tv.history.getHistory().map { it.mediaKey })
            assertEquals(phone.stars.favorites(), tv.stars.favorites())

            phone.history.save(entry.copy(progressMs = 3000, updatedAt = 300))
            val newer = entry.copy(progressMs = 2000, updatedAt = 400)
            tv.history.save(newer)
            phone.stars.toggle(movie, 300)
            assertEquals(300L, SharedPreferencesFavoriteStore(prefs).pendingRemovals()["film"])
            tv.stars.toggle(movie, 350)
            tv.stars.toggle(movie, 400)
            val request = phone.exchange()
            tv.exchange(request) // reply lost
            phone.exchange(tv.exchange(request))
            assertEquals(newer, phone.history.getEpisodeHistory("film", "one"))
            assertEquals(400L, phone.stars.favorites().single().createdAt)

            phone.stars.removeAll(setOf("film"))
            tv.history.remove(setOf("film"))
            round(phone, tv)
            tv.exchange(request) // stale payload must never restore either item
            round(phone, tv)
            assertTrue(tv.stars.favorites().isEmpty())
            assertTrue(phone.history.episodeHistories("film").isEmpty())
            assertEquals(2, phone.history.getHistory().size)
            assertTrue(JSONObject(phone.exchange()).getJSONArray("rows").length() == 0)

            tv.history.save(entry)
            tv.stars.toggle(movie, 100)
            round(phone, tv, "other")
            assertEquals(entry, phone.history.getEpisodeHistory("film", "one"))
            assertEquals(1, phone.stars.favorites().size)
            phone.history.clear()
            round(phone, tv, "other")
            assertTrue(tv.history.getHistory().isEmpty())
        } }
    }

    @Test fun pageAndResumeAfterReopen() {
        Side(false).use { phone -> Side(true).use { tv ->
            repeat(620) { phone.history.save(entry.copy(episodeKey = it.toString())) }
            assertEquals("more", round(phone, tv))
            assertEquals(512, tv.history.episodeHistories("film").size)
            val reopened = WatchSync(app, phone.history, phone.stars)
            val rest = reopened.exchange(null, false, "first")
            assertEquals(108, JSONObject(rest).getJSONArray("rows").length())
            reopened.exchange(tv.exchange(rest), false, "first")
            round(phone, tv)
            assertEquals(620, tv.history.episodeHistories("film").size)
            assertEquals(0, JSONObject(phone.exchange()).getJSONArray("rows").length())
        } }
    }
}
