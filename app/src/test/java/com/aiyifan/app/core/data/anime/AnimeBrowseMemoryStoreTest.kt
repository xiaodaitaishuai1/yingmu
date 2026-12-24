package com.aiyifan.app.core.data.anime

import android.content.SharedPreferences
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimeBrowseMemoryStoreTest {

    @Test
    fun `persists browse memory and global remember selection flag`() {
        val store = AnimeBrowseMemoryStore(InMemorySharedPreferences())
        assertTrue(store.rememberSelectionEnabled())
        store.setRememberSelectionEnabled(false)
        assertFalse(store.rememberSelectionEnabled())

        val memory = AnimeBrowseMemory(
            siteId = "mikan",
            entryId = "sub-42",
            entryTitle = "迷宫饭 第二季",
            channel = "简中内嵌",
            channelIndex = 1,
            episodeIndex = 0,
            anchorEpisodeKey = "bangumi:ep13",
            anchorOrderIndex = 12,
        )
        store.save("bangumi:376703", memory)
        assertEquals(memory, store.get("bangumi:376703"))

        store.remove("bangumi:376703")
        assertNull(store.get("bangumi:376703"))
    }

    @Test
    fun `resolves subsequent episodes by positional offset k plus t minus p`() {
        val episodes = (1..24).map { idx ->
            Episode(episodeKey = "bgm:$idx", episodeTitle = "第 $idx 话", uniqueId = idx, mediaUrl = null)
        }
        val detail = VideoDetail("bangumi:500", "季番测试", "", 2, episodes = episodes)
        // 用户在播放第 13 集（index 12）时，手动点选了源站「下半季」条目的第 1 项（index 0）：
        val memory = AnimeBrowseMemory(
            siteId = "site-1",
            entryId = "part-2",
            entryTitle = "季番测试 Part 2",
            channel = "HD",
            channelIndex = 0,
            episodeIndex = 0,
            anchorEpisodeKey = "bgm:13",
            anchorOrderIndex = 12,
        )

        // 切到第 15 集（index 14）-> 源站 index = 0 + (14 - 12) = 2
        assertEquals(2, AnimeBrowseMemoryStore.resolveTargetEpisodeIndex(detail, memory, episodes[14], 12))
        // 切回第 12 集（index 11）-> 源站 index = -1（越界返回 null，触发失效回退）
        assertNull(AnimeBrowseMemoryStore.resolveTargetEpisodeIndex(detail, memory, episodes[11], 12))
    }

    @Test
    fun `plans batch download lines and marks out of range episodes unavailable`() {
        val episodes = (1..4).map { idx ->
            Episode(episodeKey = "bgm:$idx", episodeTitle = "第 $idx 话", uniqueId = idx, mediaUrl = null)
        }
        val detail = VideoDetail("bangumi:501", "批量规划测试", "", 2, episodes = episodes)
        val channel = AnimeBrowseChannel(
            name = "蓝光线路",
            episodes = listOf(
                AnimeBrowseEpisode("src-2", "OVA 02", "2", "蓝光线路"),
                AnimeBrowseEpisode("src-3", "OVA 03", "3", "蓝光线路"),
            ),
        )

        // 源站该条目仅覆盖第 2、3 话（锚点：Bangumi 第 2 话 -> 源站 index 0）
        val planned = AnimeBrowseMemoryStore.planBatchLines(
            detail = detail,
            siteId = "site-ova",
            entryTitle = "测试 OVA",
            channel = channel,
            anchorEpisodeKey = "bgm:2",
            anchorOrderIndex = 1,
            anchorChannelEpisodeIndex = 0,
        )

        assertEquals(setOf("bgm:2", "bgm:3"), planned.keys)
        assertEquals("src-2", planned.getValue("bgm:2").entryId)
        assertEquals("src-3", planned.getValue("bgm:3").entryId)
        assertEquals("测试 OVA", planned.getValue("bgm:2").matchedTitle)
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val map = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(map)
        override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (map[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = key in map
        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val edits = LinkedHashMap<String, Any?>()
            private val removals = LinkedHashSet<String>()
            private var clearAll = false

            override fun putString(key: String, value: String?) = apply { edits[key] = value }
            override fun putStringSet(key: String, values: MutableSet<String>?) = apply { edits[key] = values?.toSet() }
            override fun putInt(key: String, value: Int) = apply { edits[key] = value }
            override fun putLong(key: String, value: Long) = apply { edits[key] = value }
            override fun putFloat(key: String, value: Float) = apply { edits[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { edits[key] = value }
            override fun remove(key: String) = apply { removals += key }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                if (clearAll) map.clear()
                removals.forEach(map::remove)
                edits.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
            }
        }
    }
}
