package com.lenomusic.android.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.database.sqlite.transaction
import com.lenomusic.android.playback.PlaybackQueue
import com.lenomusic.engine.model.LoopMode
import com.lenomusic.engine.model.SongTrack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

data class PersonalList(val id: String, val name: String, val tracks: List<SongTrack>)
data class RecentPlay(val track: SongTrack, val time: Long)
data class ResumePoint(val order: PlaybackQueue, val positionMs: Long)

internal val SongTrack.listKey: String
    get() = localPath.ifBlank { if (id.isNotBlank()) uniqueKey else "${source.id}:$name\n$artist\n$album" }

// Signed playback URLs may expire and should never be kept in the personal library.
internal fun SongTrack.savedCopy() = if (directUrl.isEmpty()) this else copy(directUrl = "")

internal fun resumePoint(
    tracks: List<SongTrack>, current: Int, pinned: Int, next: Int, mode: LoopMode,
    position: Long, available: (SongTrack) -> Boolean
): ResumePoint? {
    val keep = tracks.indices.filter { available(tracks[it]) }
    if (keep.isEmpty()) return null
    val index = keep.indexOfFirst { it >= current }.takeIf { it >= 0 } ?: 0
    val same = keep[index] == current
    val queue = PlaybackQueue(keep.map { tracks[it] }, index, mode, if (same) keep.indexOf(pinned) else -1)
    val restoredNext = keep.indexOf(next)
    val restored = if (same && restoredNext >= 0) queue.copy(next = restoredNext) else queue
    val duration = restored.currentTrack!!.durationSec * 1000L
    val resume = if (same && position > 0 && (duration <= 0 || position < duration)) position else 0L
    return ResumePoint(restored, resume)
}

/** Private listening data. All mutations run on the application's serial IO dispatcher. */
class ListeningStore(context: Context, name: String? = "listening.db") : SQLiteOpenHelper(context, name, null, 1) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lists = MutableStateFlow<List<PersonalList>>(emptyList())
    private val recent = MutableStateFlow<List<RecentPlay>>(emptyList())
    val playlists = lists.asStateFlow()
    val history = recent.asStateFlow()
    private var savedTracks: List<SongTrack>? = null

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE lists(id TEXT PRIMARY KEY, name TEXT UNIQUE COLLATE NOCASE)")
        db.execSQL("CREATE TABLE songs(owner TEXT, ordinal INTEGER, song TEXT, PRIMARY KEY(owner,ordinal))")
        db.execSQL("CREATE TABLE recent(identity TEXT PRIMARY KEY, stamp INTEGER, song TEXT)")
        db.execSQL("CREATE TABLE resume(id INTEGER PRIMARY KEY, active INTEGER, pinned INTEGER, following INTEGER, position INTEGER)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    private fun decode(data: String) = runCatching { json.decodeFromString<SongTrack>(data) }.getOrNull()

    private fun songs(owner: String): List<SongTrack> = buildList {
        readableDatabase.rawQuery("SELECT song FROM songs WHERE owner=? ORDER BY ordinal", arrayOf(owner)).use { c ->
            while (c.moveToNext()) decode(c.getString(0))?.let { add(it) }
        }
    }

    private fun SQLiteDatabase.writeSongs(owner: String, tracks: List<SongTrack>) {
        delete("songs", "owner=?", arrayOf(owner))
        compileStatement("INSERT INTO songs VALUES(?,?,?)").use { insert ->
            tracks.forEachIndexed { i, track ->
                insert.bindString(1, owner)
                insert.bindLong(2, i.toLong())
                insert.bindString(3, json.encodeToString(track.savedCopy()))
                insert.executeInsert()
            }
        }
    }

    fun save(order: PlaybackQueue, position: Long) {
        if (order.currentTrack == null) return
        writableDatabase.transaction {
            if (savedTracks !== order.tracks) writeSongs("queue", order.tracks)
            execSQL("INSERT OR REPLACE INTO resume VALUES(1,?,?,?,?)",
                arrayOf<Any>(order.current, order.pinned, order.next, position))
        }
        savedTracks = order.tracks
    }

    fun restore(mode: LoopMode): ResumePoint? {
        val tracks = songs("queue")
        return readableDatabase.rawQuery("SELECT active,pinned,following,position FROM resume WHERE id=1", null).use { c ->
            if (!c.moveToFirst()) return null
            resumePoint(tracks, c.getInt(0), c.getInt(1), c.getInt(2), mode, c.getLong(3)) {
                it.localPath.isEmpty() || File(it.localPath).isFile
            }
        }
    }

    fun load() {
        lists.value = buildList {
            readableDatabase.rawQuery("SELECT id,name FROM lists ORDER BY rowid DESC", null).use { c ->
                while (c.moveToNext()) add(PersonalList(c.getString(0), c.getString(1), songs(c.getString(0))))
            }
        }
        readHistory()
    }

    private fun readHistory() {
        recent.value = buildList {
            readableDatabase.rawQuery("SELECT song,stamp FROM recent ORDER BY rowid DESC LIMIT 300", null).use { c ->
                while (c.moveToNext()) decode(c.getString(0))?.let { add(RecentPlay(it, c.getLong(1))) }
            }
        }
    }

    fun played(track: SongTrack) {
        val time = System.currentTimeMillis()
        val safe = track.savedCopy()
        writableDatabase.transaction {
            execSQL("INSERT OR REPLACE INTO recent VALUES(?,?,?)",
                arrayOf<Any>(track.listKey, time, json.encodeToString(safe)))
            execSQL("DELETE FROM recent WHERE rowid NOT IN (SELECT rowid FROM recent ORDER BY rowid DESC LIMIT 300)")
        }
        recent.value = (listOf(RecentPlay(safe, time)) + recent.value.filterNot { it.track.listKey == track.listKey }).take(300)
    }

    fun forget(track: SongTrack?) {
        if (track == null) writableDatabase.delete("recent", null, null)
        else writableDatabase.delete("recent", "identity=?", arrayOf(track.listKey))
        readHistory()
    }

    fun nameList(id: String?, raw: String, initial: List<SongTrack> = emptyList()): PersonalList {
        val name = raw.trim()
        require(name.length in 1..48) { "歌单名称需要 1 到 48 个字" }
        require(lists.value.none { it.id != id && it.name.equals(name, true) }) { "已有同名歌单" }
        val list = if (id == null) {
            PersonalList(UUID.randomUUID().toString(), name, initial.distinctBy { it.listKey }.map { it.savedCopy() })
        } else lists.value.first { it.id == id }.copy(name = name)
        writableDatabase.transaction {
            if (id == null) {
                execSQL("INSERT INTO lists VALUES(?,?)", arrayOf(list.id, name))
                writeSongs(list.id, list.tracks)
            } else execSQL("UPDATE lists SET name=? WHERE id=?", arrayOf(name, id))
        }
        lists.value = if (id == null) listOf(list) + lists.value else lists.value.map { if (it.id == id) list else it }
        return list
    }

    fun deleteList(id: String) {
        if (lists.value.none { it.id == id }) return
        writableDatabase.transaction {
            delete("lists", "id=?", arrayOf(id))
            delete("songs", "owner=?", arrayOf(id))
        }
        lists.value = lists.value.filterNot { it.id == id }
    }

    fun update(id: String, transform: (List<SongTrack>) -> List<SongTrack>): Boolean {
        val list = lists.value.firstOrNull { it.id == id } ?: return false
        val tracks = transform(list.tracks).distinctBy { it.listKey }.map { it.savedCopy() }
        if (list.tracks == tracks) return false
        writableDatabase.transaction { writeSongs(id, tracks) }
        lists.value = lists.value.map { if (it.id == id) list.copy(tracks = tracks) else it }
        return true
    }
}
