package com.aiyifan.app.core.data

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Looper
import androidx.core.content.edit
import androidx.core.database.sqlite.transaction
import com.aiyifan.app.core.data.anime.ANIME_KEY_PREFIX
import com.aiyifan.app.core.data.anime.AnimeSourceKey
import com.aiyifan.app.core.model.WatchHistory

internal class SqliteWatchHistoryStore(context: Context, name: String = "watch_history") : WatchHistoryStore, AutoCloseable {
    private val legacy by lazy { context.getSharedPreferences(name, Context.MODE_PRIVATE) }
    private val helper = object : SQLiteOpenHelper(context, "$name.db", null, 1) {
        // SQLiteOpenHelper commits the schema version and onCreate's entire import together.
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("""
                CREATE TABLE history (
                    mediaKey TEXT NOT NULL, episodeKey TEXT NOT NULL, title TEXT NOT NULL,
                    coverUrl TEXT NOT NULL, videoType INTEGER NOT NULL, progressMs INTEGER NOT NULL,
                    durationMs INTEGER NOT NULL, updatedAt INTEGER NOT NULL, episodeTitle TEXT,
                    PRIMARY KEY (mediaKey, episodeKey)
                )
            """.trimIndent())
            db.execSQL("CREATE INDEX latest_episode ON history(mediaKey, updatedAt DESC)")
            val json = try { legacy.getString("watch_history", null) } catch (_: ClassCastException) { null }
            WatchHistoryCodec.decodeAll(json).groupBy { recordKey(it.mediaKey, it.episodeKey) }
                .values.forEach { duplicates -> write(db, duplicates.maxBy { it.updatedAt }) }
        }

        override fun onOpen(db: SQLiteDatabase) {
            if (legacy.contains("watch_history")) legacy.edit { remove("watch_history") }
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) =
            error("Unsupported watch history upgrade from $oldVersion to $newVersion")
    }

    private val db: SQLiteDatabase
        get() {
            check(Looper.myLooper() != Looper.getMainLooper()) { "Watch history must run off the main thread" }
            return helper.writableDatabase
        }

    internal val database get() = db

    override fun save(history: WatchHistory) {
        if (history.isValid()) write(db, history)
    }

    private fun write(database: SQLiteDatabase, record: WatchHistory) {
        // INSERT ... SELECT also works on Android 7, which predates SQLite UPSERT.
        database.execSQL("""
            INSERT OR REPLACE INTO history ($COLUMNS)
            SELECT ?, ?, ?, ?, ?, ?, ?, ?, ?
            WHERE NOT EXISTS (SELECT 1 FROM history WHERE mediaKey=? AND episodeKey=? AND updatedAt>?)
        """.trimIndent(), arrayOf<Any?>(record.mediaKey, record.episodeKey, record.title, record.coverUrl,
            record.videoType, record.progressMs, record.durationMs, record.updatedAt, record.episodeTitle,
            record.mediaKey, record.episodeKey, record.updatedAt))
    }

    override fun episodeHistories(mediaKey: String): List<WatchHistory> =
        db.rawQuery("SELECT $COLUMNS FROM history WHERE mediaKey=?", arrayOf(mediaKey)).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.record()) }
        }

    override fun episodeHistories(mediaKeys: Set<String>): List<WatchHistory> = buildList {
        for (keys in mediaKeys.chunked(500)) {
            if (keys.isEmpty()) continue
            val placeholders = keys.joinToString { "?" }
            db.rawQuery("SELECT $COLUMNS FROM history WHERE mediaKey IN ($placeholders)", keys.toTypedArray()).use { cursor ->
                while (cursor.moveToNext()) add(cursor.record())
            }
        }
    }

    override fun getEpisodeHistory(mediaKey: String, episodeKey: String): WatchHistory? =
        db.rawQuery("SELECT $COLUMNS FROM history WHERE mediaKey=? AND episodeKey=?", arrayOf(mediaKey, episodeKey))
            .use { if (it.moveToFirst()) it.record() else null }

    override fun latestHistory(mediaKeys: Set<String>): Map<String, WatchHistory> = buildMap {
        // Stay under the bind parameter limit of older Android releases.
        for (keys in mediaKeys.chunked(500)) {
            val placeholders = keys.joinToString { "(?)" }
            val sql = """
                WITH requested(k) AS (VALUES $placeholders)
                SELECT $COLUMNS FROM requested JOIN history ON history.rowid=(
                    SELECT rowid FROM history WHERE mediaKey=k ORDER BY updatedAt DESC, rowid ASC LIMIT 1
                )
            """.trimIndent()
            db.rawQuery(sql, keys.toTypedArray()).use { cursor ->
                while (cursor.moveToNext()) put(cursor.getString(0), cursor.record())
            }
        }
    }

    override fun historyCount(kind: HistoryKind): Int {
        if (kind == HistoryKind.ALL) {
            return db.compileStatement("SELECT COUNT(DISTINCT mediaKey) FROM history").use { it.simpleQueryForLong().toInt() }
        }
        // 禁用追番时仍以同一个解析器识别有效的来源键，只读取去重后的键。
        return db.rawQuery("SELECT DISTINCT mediaKey FROM history", null).use { cursor ->
            var count = 0
            while (cursor.moveToNext()) if (kind.accepts(cursor.getString(0))) count++
            count
        }
    }

    override fun getHistory(): List<WatchHistory> = latestRows(HistoryKind.ALL).use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.record()) }
    }

    override fun recentHistory(limit: Int, kind: HistoryKind, hiddenAt: Map<String, Long>): List<WatchHistory> {
        require(limit >= 0)
        return buildList {
            var offset = 0
            while (size < limit) {
                // 先按影片选最新记录，再过滤隐藏时间。必要时补取，不能让旧集顶替被隐藏的影片。
                val pageSize = if (offset == 0) limit else maxOf(limit, 32)
                val before = offset
                latestRows(kind, "LIMIT ? OFFSET ?", arrayOf(pageSize.toString(), offset.toString())).use { cursor ->
                    while (size < limit && cursor.moveToNext()) {
                        offset++
                        val key = cursor.getString(0)
                        if (kind.accepts(key) && cursor.getLong(7) > (hiddenAt[key] ?: -1L)) add(cursor.record())
                    }
                }
                if (offset - before < pageSize) break
            }
        }
    }

    private fun latestRows(kind: HistoryKind, limit: String = "", args: Array<String>? = null): Cursor {
        val filter = if (kind == HistoryKind.ANIME) {
            "AND (mediaKey GLOB '${ANIME_KEY_PREFIX}*' OR mediaKey GLOB '${AnimeSourceKey.PREFIX}*')"
        } else ""
        return db.rawQuery("""
            SELECT $COLUMNS FROM history h WHERE h.rowid=(
                SELECT rowid FROM history WHERE mediaKey=h.mediaKey ORDER BY updatedAt DESC, rowid ASC LIMIT 1
            ) $filter ORDER BY updatedAt DESC, rowid ASC $limit
        """.trimIndent(), args)
    }

    override fun remove(mediaKeys: Set<String>) {
        db.transaction {
            if (syncEnabled()) mediaKeys.forEach { markHistoryDeletion(it) }
            mediaKeys.forEach { delete("history", "mediaKey=?", arrayOf(it)) }
        }
    }

    override fun clear() {
        db.transaction {
            if (syncEnabled()) {
                execSQL("INSERT OR REPLACE INTO tv_delta(kind,media,ep,stamp,deleted) " +
                    "SELECT DISTINCT 'D',mediaKey,'',?,1 FROM history WHERE videoType<>3", arrayOf(System.currentTimeMillis()))
                delete("tv_delta", "kind='H'", null)
            }
            delete("history", null, null)
        }
    }

    private fun SQLiteDatabase.syncEnabled() =
        rawQuery("SELECT 1 FROM sqlite_master WHERE name='tv_delta'", null).use { it.moveToFirst() }

    private fun SQLiteDatabase.markHistoryDeletion(key: String) {
        execSQL("INSERT OR REPLACE INTO tv_delta(kind,media,ep,stamp,deleted) " +
            "SELECT 'D',mediaKey,'',?,1 FROM history WHERE mediaKey=? AND videoType<>3 LIMIT 1",
            arrayOf<Any>(System.currentTimeMillis(), key))
        delete("tv_delta", "kind='H' AND media=?", arrayOf(key))
    }

    override fun close() = helper.close()

    internal fun row(cursor: Cursor) = cursor.record()

    private fun Cursor.record() = WatchHistory(
        mediaKey = getString(0), episodeKey = getString(1), title = getString(2), coverUrl = getString(3),
        videoType = getInt(4), progressMs = getLong(5), durationMs = getLong(6), updatedAt = getLong(7),
        episodeTitle = getString(8),
    )

    private companion object {
        const val COLUMNS = "mediaKey, episodeKey, title, coverUrl, videoType, progressMs, durationMs, updatedAt, episodeTitle"
    }
}
