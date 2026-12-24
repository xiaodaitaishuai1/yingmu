package com.aiyifan.app.core.data

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Test

class SourcePriorityStoreTest {

    @Test
    fun `preserves original order when no history exists`() {
        val store = SourcePriorityStore(InMemorySharedPreferences(), "priority:") { 1_000L }

        assertEquals(listOf("a", "b", "c"), store.sort(listOf("a", "b", "c")) { it })
    }

    @Test
    fun `promotes frequently and explicitly succeeded sources to the front`() {
        var now = 1_000L
        val prefs = InMemorySharedPreferences()
        val store = SourcePriorityStore(prefs, "priority:") { now }

        store.recordSuccess("b", explicit = false)
        now += 1_000L
        store.recordSuccess("c", explicit = true)

        assertEquals(listOf("c", "b", "a"), store.sort(listOf("a", "b", "c")) { it })

        // 新实例从同一 SharedPreferences 读取应保持相同优先级
        val reloaded = SourcePriorityStore(prefs, "priority:") { now }
        assertEquals(listOf("c", "b", "a"), reloaded.sort(listOf("a", "b", "c")) { it })
    }

    @Test
    fun `demotes failed source during cooldown and restores after cooldown expires`() {
        var now = 10_000L
        val store = SourcePriorityStore(InMemorySharedPreferences(), "priority:") { now }

        store.recordSuccess("a", explicit = true)
        store.recordSuccess("b", explicit = false)
        assertEquals(listOf("a", "b", "c"), store.sort(listOf("a", "b", "c")) { it })

        // a 失败进入 5 分钟冷却，降权到所有健康源之后
        now += 1_000L
        store.recordFailure("a")
        assertEquals(listOf("b", "c", "a"), store.sort(listOf("a", "b", "c")) { it })

        // 超过 5 分钟冷却后恢复正常参与排序（仍保留先前高分）
        now += SourcePriorityStore.BASE_COOLDOWN_MS + 1_000L
        assertEquals(listOf("a", "b", "c"), store.sort(listOf("a", "b", "c")) { it })
    }

    @Test
    fun `decays stale scores over time so recently used sources take over`() {
        var now = 1_000L
        val store = SourcePriorityStore(InMemorySharedPreferences(), "priority:") { now }

        store.recordSuccess("a", explicit = true)
        // 经过 3 个半衰期（21 天），a 的权重衰减到 2.0 / 8 = 0.25
        now += 3 * SourcePriorityStore.HALF_LIFE_MS
        store.recordSuccess("b", explicit = false)

        assertEquals(listOf("b", "a", "c"), store.sort(listOf("a", "b", "c")) { it })
    }

    @Test
    fun `recordFailure does not double-decay historical score across half-lives`() {
        var now = 1_000L
        val store = SourcePriorityStore(InMemorySharedPreferences(), "priority:") { now }

        // t0: a 连续两次主动选中成功，初始分 4.0
        store.recordSuccess("a", explicit = true)
        store.recordSuccess("a", explicit = true)

        // 经过半个半衰期：b 主动成功一次（初始分 2.0）
        now += SourcePriorityStore.HALF_LIFE_MS / 2
        store.recordSuccess("b", explicit = true)

        // 到 1 个完整半衰期时 a 偶发失败一次：a 真实衰减分应为 4.0 * 0.5 = 2.0，b 为 2.0 * 0.5^0.5 ≈ 1.414
        now += SourcePriorityStore.HALF_LIFE_MS / 2
        store.recordFailure("a")

        // 冷却结束后排序，a 不应被二次衰减到 1.0，仍应排在 b 前面
        now += SourcePriorityStore.BASE_COOLDOWN_MS + 1_000L
        assertEquals(listOf("a", "b"), store.sort(listOf("b", "a")) { it })
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = linkedMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = key in data
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = linkedMapOf<String, Any?>()
            private val removals = mutableSetOf<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) pending[key] = values }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) removals.add(key) }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) data.clear()
                removals.forEach(data::remove)
                data.putAll(pending)
            }
        }
    }
}
