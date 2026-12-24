package com.aiyifan.app.core.sync

import android.content.Context
import androidx.core.database.sqlite.transaction
import com.aiyifan.app.core.data.FavoriteStore
import com.aiyifan.app.core.data.ShortDramaDiscovery
import com.aiyifan.app.core.data.SqliteWatchHistoryStore
import com.aiyifan.app.core.data.WatchHistoryCodec
import com.aiyifan.app.core.data.anime.isAnimeKey
import com.aiyifan.app.core.model.FavoriteVideo
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Serialized on the existing history worker. seq is a local delivery cursor, never a wall clock.
 * Each peer acknowledges only committed batches. Replaying a lost reply is idempotent.
 */
internal class WatchSync(
    private val context: Context,
    private val history: SqliteWatchHistoryStore,
    private val favorites: FavoriteStore,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val db get() = history.database
    private var initialized = false

    private fun initialize() {
        if (initialized) return
        db.transaction {
            execSQL("CREATE TABLE IF NOT EXISTS tv_meta(k TEXT PRIMARY KEY,v TEXT NOT NULL)")
            if (meta("id").isEmpty()) {
                execSQL("""CREATE TABLE tv_delta(
                    seq INTEGER PRIMARY KEY AUTOINCREMENT,kind TEXT NOT NULL,media TEXT NOT NULL,
                    ep TEXT NOT NULL,stamp INTEGER NOT NULL,deleted INTEGER NOT NULL,
                    UNIQUE(kind,media,ep))""")
                execSQL("""INSERT INTO tv_delta(kind,media,ep,stamp,deleted)
                    SELECT 'H',mediaKey,episodeKey,updatedAt,0 FROM history WHERE videoType<>3 ORDER BY updatedAt DESC""")
                execSQL("""CREATE TRIGGER tv_progress AFTER INSERT ON history WHEN NEW.videoType<>3 BEGIN
                    INSERT OR REPLACE INTO tv_delta(kind,media,ep,stamp,deleted)
                    VALUES('H',NEW.mediaKey,NEW.episodeKey,NEW.updatedAt,0);
                END""")
                setMeta("id", UUID.randomUUID().toString())
            }
        }
        initialized = true
    }

    private fun meta(key: String) = db.rawQuery("SELECT v FROM tv_meta WHERE k=?", arrayOf(key))
        .use { if (it.moveToFirst()) it.getString(0) else "" }

    private fun setMeta(key: String, value: Any) {
        db.execSQL("INSERT OR REPLACE INTO tv_meta VALUES(?,?)", arrayOf(key, value.toString()))
    }

    private fun eligible(key: String) = key.isNotBlank() && key.length <= 1024 && !key.isAnimeKey() &&
        !ShortDramaDiscovery.contains(context, key)

    private fun record(kind: String, key: String, stamp: Long, deleted: Boolean) {
        db.execSQL("INSERT OR REPLACE INTO tv_delta(kind,media,ep,stamp,deleted) VALUES(?,?,'',?,?)",
            arrayOf<Any>(kind, key, stamp, if (deleted) 1 else 0))
    }

    private fun reconcileFavorites(local: Map<String, FavoriteVideo>, removals: Map<String, Long>) {
        val existing = db.rawQuery("SELECT media,stamp FROM tv_delta WHERE kind='F' AND deleted=0", null).use {
            buildMap { while (it.moveToNext()) put(it.getString(0), it.getLong(1)) }
        }
        for ((key, item) in local) {
            if (item.videoType != 3 && existing[key] != item.createdAt) record("F", key, item.createdAt, false)
        }
        for (key in existing.keys + removals.keys) if (key !in local) {
            val time = removals[key] ?: now()
            if (stamp("F", key) < time || key in existing) record("F", key, time, true)
        }
    }

    fun exchange(input: String?, tv: Boolean, session: String, onChange: () -> Unit = {}): String {
        initialize()
        require(session.isNotEmpty())
        val removals = favorites.pendingRemovals()
        val local = favorites.favorites().associateBy { it.mediaKey }.toMutableMap()
        val updates = mutableMapOf<String, FavoriteVideo?>()
        var changed = false
        val output = db.transaction {
            // A fresh QR pairing merges the current libraries. Never forward deletions from a prior household.
            val fresh = meta("session") != session
            if (fresh) {
                delete("tv_delta", "deleted=1 OR kind='F'", null)
                execSQL("DELETE FROM tv_meta WHERE k IN ('sent','received','peer')")
                setMeta("session", session)
                setMeta("id", UUID.randomUUID().toString())
            }
            reconcileFavorites(local, if (fresh) emptyMap() else removals)
            var more = false
            val self = meta("id")
            if (input != null) {
                val batch = JSONObject(input)
                more = batch.optBoolean("more")
                require(batch.getInt("version") == 1)
                val source = UUID.fromString(batch.getString("id")).toString()
                val samePeer = source == meta("peer")
                val ack = if (batch.getString("for") == self) batch.getLong("ack") else 0L
                val end = batch.getLong("end")
                require(ack >= 0 && end >= 0)
                val rows = batch.getJSONArray("rows")
                require(rows.length() <= PAGE)
                for (i in 0 until rows.length()) {
                    if (applyRow(rows.getJSONObject(i), updates, tv)) changed = true
                }
                if (!tv && !more) {
                    more = rawQuery("SELECT 1 FROM tv_delta WHERE seq>? LIMIT 1", arrayOf(ack.toString()))
                        .use { it.moveToFirst() }
                }
                setMeta("peer", source)
                setMeta("sent", ack)
                setMeta("received", if (samePeer) maxOf(meta("received").toLongOrNull() ?: 0, end) else end)
                if (updates.isNotEmpty()) {
                    favorites.applySyncedFavorites(local, updates)
                    for ((key, item) in updates) if (item == null) local.remove(key) else local[key] = item
                }
            }
            if (!tv && input != null) {
                if (more) "more" else ""
            } else outgoing(local)
        }
        favorites.acknowledgeRemovals(removals)
        if (changed) onChange()
        return output
    }

    private fun outgoing(local: Map<String, FavoriteVideo>): String {
        val rows = JSONArray()
        var end = meta("sent").toLongOrNull() ?: 0L
        var size = 0
        var more = false
        db.rawQuery("""SELECT h.*,d.seq,d.kind,d.media,d.stamp,d.deleted FROM tv_delta d
            LEFT JOIN history h ON d.kind='H' AND d.media=h.mediaKey AND d.ep=h.episodeKey
            WHERE d.seq>? ORDER BY d.seq LIMIT ${PAGE + 1}""",
            arrayOf(end.toString())).use { cursor ->
            val seq = cursor.getColumnIndexOrThrow("seq")
            val media = cursor.getColumnIndexOrThrow("media")
            val kindColumn = cursor.getColumnIndexOrThrow("kind")
            val deleted = cursor.getColumnIndexOrThrow("deleted")
            val stampColumn = cursor.getColumnIndexOrThrow("stamp")
            while (cursor.moveToNext()) {
                if (cursor.position == PAGE) {
                    more = true
                    break
                }
                val key = cursor.getString(media)
                val kind = cursor.getString(kindColumn)
                val removed = cursor.getInt(deleted) != 0
                if (eligible(key) && (kind != "H" || !cursor.isNull(0) && cursor.getInt(4) != 3)) {
                    val row = JSONObject().put("kind", kind).put("key", key)
                        .put("stamp", cursor.getLong(stampColumn)).put("deleted", removed)
                    if (kind == "H") {
                        row.put("progress", WatchHistoryCodec.encodeRecord(history.row(cursor)))
                    } else if (kind == "F" && !removed) {
                        val item = local.getValue(key)
                        row.put("title", item.title).put("cover", item.coverUrl).put("type", item.videoType)
                    }
                    val bytes = row.toString().toByteArray().size
                    if (size + bytes > 3 * 1024 * 1024 && rows.length() > 0) {
                        more = true
                        break
                    }
                    size += bytes
                    rows.put(row)
                }
                end = cursor.getLong(seq)
            }
        }
        return JSONObject().put("version", 1).put("id", meta("id")).put("for", meta("peer"))
            .put("ack", meta("received").toLongOrNull() ?: 0L).put("end", end).put("more", more).put("rows", rows).toString()
    }

    private fun stamp(kind: String, key: String, ep: String = ""): Long =
        db.rawQuery("SELECT stamp FROM tv_delta WHERE kind=? AND media=? AND ep=?", arrayOf(kind, key, ep))
            .use { if (it.moveToFirst()) it.getLong(0) else -1L }

    private fun applyRow(row: JSONObject, updates: MutableMap<String, FavoriteVideo?>, tv: Boolean): Boolean {
        val key = row.getString("key")
        if (!eligible(key)) return false
        val t = row.getLong("stamp")
        require(t >= 0)
        when (row.getString("kind")) {
            "D" -> {
                if (stamp("D", key) >= t) return false
                record("D", key, t, true)
                db.delete("history", "mediaKey=? AND videoType<>3 AND updatedAt<=?", arrayOf(key, t.toString()))
                db.delete("tv_delta", "kind='H' AND media=? AND stamp<=?", arrayOf(key, t.toString()))
            }
            "H" -> {
                val progress = requireNotNull(WatchHistoryCodec.decodeRecord(row.getJSONObject("progress")))
                if (progress.videoType == 3) return false
                require(progress.mediaKey == key && progress.updatedAt == t)
                val current = stamp("H", key, progress.episodeKey)
                if (stamp("D", key) >= t || current > t) return false
                // On an exact clock tie the phone wins. Never emit an echo of an identical row.
                if (current == t && (!tv || history.getEpisodeHistory(key, progress.episodeKey) == progress)) return false
                history.save(progress)
            }
            "F" -> {
                val removed = row.getBoolean("deleted")
                if (!removed && row.getInt("type") == 3) return false
                val current = stamp("F", key)
                if (current > t || current == t && (!removed || db.rawQuery(
                        "SELECT 1 FROM tv_delta WHERE kind='F' AND media=? AND deleted=1", arrayOf(key),
                    ).use { it.moveToFirst() })) return false
                record("F", key, t, removed)
                updates[key] = if (removed) null else FavoriteVideo(
                    key, row.getString("title"), row.getString("cover"), row.getInt("type"), t,
                )
            }
            else -> error("Unknown sync record")
        }
        return true
    }

    private companion object { const val PAGE = 512 }
}
