package com.lenomusic.android.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.database.sqlite.transaction
import com.lenomusic.engine.model.DownloadOptions
import com.lenomusic.engine.model.DownloadStatus
import com.lenomusic.engine.model.DownloadTaskItem
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.SourceId
import com.lenomusic.engine.model.TrackLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class DownloadHistoryEntry(
    val uniqueKey: String,
    val title: String,
    val artist: String,
    val album: String,
    val ext: String,
    val sizeBytes: Long,
    val source: SourceId,
    val outputPath: String,
    val status: DownloadStatus,
    val timestampMs: Long,
    val trackJson: String
)

data class PlayStatEntry(
    val uniqueKey: String,
    val title: String,
    val artist: String,
    val album: String,
    val source: SourceId,
    val songId: String,
    val playCount: Int,
    val completedCount: Int,
    val skipCount: Int,
    val lastPlayedMs: Long
)

/**
 * Lightweight WAL-mode SQLite persistence for local tracks, resumable download tasks,
 * download deduplication history, recent search queries, favorites, and local listening taste stats.
 */
class LocalMusicDatabase(context: Context) : SQLiteOpenHelper(context, "lenomusic.db", null, 4) {

    private val json = Json { ignoreUnknownKeys = true }

    private val _tasks = MutableStateFlow<List<DownloadTaskItem>>(emptyList())
    val tasksFlow: StateFlow<List<DownloadTaskItem>> = _tasks.asStateFlow()

    private val _history = MutableStateFlow<List<DownloadHistoryEntry>>(emptyList())
    val historyFlow: StateFlow<List<DownloadHistoryEntry>> = _history.asStateFlow()

    private val _recentSearches = MutableStateFlow<List<String>>(emptyList())
    val recentSearchesFlow: StateFlow<List<String>> = _recentSearches.asStateFlow()

    private val _favorites = MutableStateFlow<Set<String>>(emptySet())
    val favoritesFlow: StateFlow<Set<String>> = _favorites.asStateFlow()

    private val _playStats = MutableStateFlow<List<PlayStatEntry>>(emptyList())
    val playStatsFlow: StateFlow<List<PlayStatEntry>> = _playStats.asStateFlow()

    init {
        refreshAll()
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE download_tasks (
                task_id TEXT PRIMARY KEY,
                unique_key TEXT NOT NULL,
                track_json TEXT NOT NULL,
                options_json TEXT NOT NULL,
                status TEXT NOT NULL,
                downloaded_bytes INTEGER NOT NULL,
                total_bytes INTEGER NOT NULL,
                output_path TEXT NOT NULL,
                lyric_path TEXT NOT NULL,
                cover_path TEXT NOT NULL,
                error_message TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE download_history (
                unique_key TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                artist TEXT NOT NULL,
                album TEXT NOT NULL,
                ext TEXT NOT NULL,
                size_bytes INTEGER NOT NULL,
                source_id TEXT NOT NULL,
                output_path TEXT NOT NULL,
                status TEXT NOT NULL,
                timestamp_ms INTEGER NOT NULL,
                track_json TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE search_history (
                keyword TEXT PRIMARY KEY,
                timestamp_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE favorites (
                unique_key TEXT PRIMARY KEY,
                timestamp_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        createPlayStatsTable(db)
        createLibraryIndex(db)
    }

    private fun createPlayStatsTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS play_stats (
                unique_key TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                artist TEXT NOT NULL,
                album TEXT NOT NULL,
                source_id TEXT NOT NULL,
                song_id TEXT NOT NULL,
                play_count INTEGER NOT NULL DEFAULT 0,
                completed_count INTEGER NOT NULL DEFAULT 0,
                skip_count INTEGER NOT NULL DEFAULT 0,
                last_played_ms INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            createPlayStatsTable(db)
        }
        if (oldVersion < 3) createLibraryIndex(db)
        else if (oldVersion == 3) {
            db.execSQL("ALTER TABLE library_index ADD COLUMN added_at INTEGER NOT NULL DEFAULT 0")
            db.execSQL("UPDATE library_index SET added_at = modified")
        }
    }

    private fun createLibraryIndex(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS library_index (
                path TEXT PRIMARY KEY, modified INTEGER NOT NULL, signature TEXT NOT NULL,
                track_json TEXT NOT NULL, language TEXT NOT NULL, added_at INTEGER NOT NULL
            )"""
        )
    }

    internal fun loadLibraryIndex(): List<IndexedSong> = buildList {
        readableDatabase.rawQuery("SELECT path, modified, signature, track_json, language, added_at FROM library_index", null).use { c ->
            while (c.moveToNext()) {
                val track = decodeTrack(c.getString(3)) ?: continue
                if (track.localPath != c.getString(0)) continue
                val language = TrackLanguage.entries.firstOrNull { it.id == c.getString(4) } ?: continue
                add(IndexedSong(track, language, c.getLong(1), c.getString(2), c.getLong(5)))
            }
        }
    }

    internal fun updateLibraryIndex(changed: List<IndexedSong>, removed: Set<String>) {
        writableDatabase.transaction(exclusive = false) {
            removed.forEach { delete("library_index", "path = ?", arrayOf(it)) }
            for (song in changed) {
                execSQL("INSERT OR REPLACE INTO library_index(path, modified, signature, track_json, language, added_at) VALUES(?,?,?,?,?,?)",
                    arrayOf<Any>(song.track.localPath, song.modified, song.signature, json.encodeToString(song.track), song.language.id, song.addedAt))
            }
        }
    }

    fun refreshAll() {
        _tasks.value = loadTasks()
        _history.value = loadHistory()
        _recentSearches.value = loadRecentSearches()
        _favorites.value = loadFavorites()
        _playStats.value = loadPlayStats()
    }

    @Synchronized
    fun upsertTask(item: DownloadTaskItem) {
        val cv = ContentValues().apply {
            put("task_id", item.taskId)
            put("unique_key", item.track.uniqueKey)
            put("track_json", json.encodeToString(item.track))
            put("options_json", json.encodeToString(item.options))
            put("status", item.status.name)
            put("downloaded_bytes", item.downloadedBytes)
            put("total_bytes", item.totalBytes)
            put("output_path", item.outputPath)
            put("lyric_path", item.lyricPath)
            put("cover_path", item.coverPath)
            put("error_message", item.errorMessage)
            put("created_at", item.createdAtMs)
            put("updated_at", item.updatedAtMs)
        }
        writableDatabase.insertWithOnConflict("download_tasks", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        val current = _tasks.value.toMutableList()
        val idx = current.indexOfFirst { it.taskId == item.taskId }
        if (idx >= 0) current[idx] = item else current.add(0, item)
        _tasks.value = current
    }

    @Synchronized
    fun deleteTask(taskId: String) {
        writableDatabase.delete("download_tasks", "task_id = ?", arrayOf(taskId))
        _tasks.value = _tasks.value.filterNot { it.taskId == taskId }
    }

    @Synchronized
    fun recordHistory(item: DownloadTaskItem) {
        val cv = ContentValues().apply {
            put("unique_key", item.track.uniqueKey)
            put("title", item.track.name)
            put("artist", item.track.artist)
            put("album", item.track.album)
            put("ext", item.track.ext)
            put("size_bytes", maxOf(item.totalBytes, item.track.sizeBytes))
            put("source_id", item.track.source.id)
            put("output_path", item.outputPath)
            put("status", item.status.name)
            put("timestamp_ms", System.currentTimeMillis())
            put("track_json", json.encodeToString(item.track))
        }
        writableDatabase.insertWithOnConflict("download_history", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        _history.value = loadHistory()
    }

    @Synchronized
    fun clearHistory() {
        writableDatabase.delete("download_history", null, null)
        _history.value = emptyList()
    }

    @Synchronized
    fun addSearchKeyword(keyword: String) {
        val k = keyword.trim()
        if (k.isEmpty()) return
        val cv = ContentValues().apply {
            put("keyword", k)
            put("timestamp_ms", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("search_history", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        _recentSearches.value = loadRecentSearches()
    }

    @Synchronized
    fun clearSearchHistory() {
        writableDatabase.delete("search_history", null, null)
        _recentSearches.value = emptyList()
    }

    @Synchronized
    fun toggleFavorite(uniqueKey: String): Boolean {
        val current = _favorites.value
        val nowFav = if (uniqueKey in current) {
            writableDatabase.delete("favorites", "unique_key = ?", arrayOf(uniqueKey))
            false
        } else {
            val cv = ContentValues().apply {
                put("unique_key", uniqueKey)
                put("timestamp_ms", System.currentTimeMillis())
            }
            writableDatabase.insertWithOnConflict("favorites", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            true
        }
        _favorites.value = loadFavorites()
        return nowFav
    }

    fun decodeTrack(trackJson: String): SongTrack? =
        runCatching { json.decodeFromString<SongTrack>(trackJson) }.getOrNull()

    private fun loadTasks(): List<DownloadTaskItem> {
        val out = mutableListOf<DownloadTaskItem>()
        readableDatabase.rawQuery(
            "SELECT * FROM download_tasks ORDER BY created_at DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val track = runCatching { json.decodeFromString<SongTrack>(c.getString(2)) }.getOrNull() ?: continue
                val opts = runCatching { json.decodeFromString<DownloadOptions>(c.getString(3)) }.getOrDefault(DownloadOptions())
                val rawStatus = runCatching { DownloadStatus.valueOf(c.getString(4)) }.getOrDefault(DownloadStatus.PAUSED)
                // Restore previously active tasks as PAUSED on cold start for safe resume
                val safeStatus = DownloadQueue.restoredStatus(rawStatus)
                out += DownloadTaskItem(
                    taskId = c.getString(0),
                    track = track,
                    options = opts,
                    status = safeStatus,
                    downloadedBytes = c.getLong(5),
                    totalBytes = c.getLong(6),
                    outputPath = c.getString(7),
                    lyricPath = c.getString(8),
                    coverPath = c.getString(9),
                    errorMessage = c.getString(10),
                    createdAtMs = c.getLong(11),
                    updatedAtMs = c.getLong(12)
                )
            }
        }
        return out
    }

    internal fun libraryHistory(): List<DownloadHistoryEntry> = loadHistory(fullLibrary = true)

    private fun loadHistory(fullLibrary: Boolean = false): List<DownloadHistoryEntry> {
        val out = mutableListOf<DownloadHistoryEntry>()
        readableDatabase.rawQuery(
            "SELECT * FROM download_history ORDER BY timestamp_ms DESC" +
                if (fullLibrary) "" else " LIMIT 200",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out += DownloadHistoryEntry(
                    uniqueKey = c.getString(0),
                    title = c.getString(1),
                    artist = c.getString(2),
                    album = c.getString(3),
                    ext = c.getString(4),
                    sizeBytes = c.getLong(5),
                    source = SourceId.fromId(c.getString(6)) ?: SourceId.KUWO,
                    outputPath = c.getString(7),
                    status = runCatching { DownloadStatus.valueOf(c.getString(8)) }.getOrDefault(DownloadStatus.COMPLETED),
                    timestampMs = c.getLong(9),
                    trackJson = c.getString(10)
                )
            }
        }
        return out
    }

    private fun loadRecentSearches(): List<String> {
        val out = mutableListOf<String>()
        readableDatabase.rawQuery(
            "SELECT keyword FROM search_history ORDER BY timestamp_ms DESC LIMIT 12",
            null
        ).use { c ->
            while (c.moveToNext()) out += c.getString(0)
        }
        return out
    }

    @Synchronized
    fun recordTrackPlayEvent(
        track: SongTrack,
        incrementPlay: Boolean = false,
        incrementCompleted: Boolean = false,
        incrementSkip: Boolean = false
    ) {
        val key = track.uniqueKey
        var playCnt = 0
        var compCnt = 0
        var skipCnt = 0
        readableDatabase.rawQuery(
            "SELECT play_count, completed_count, skip_count FROM play_stats WHERE unique_key = ?",
            arrayOf(key)
        ).use { c ->
            if (c.moveToFirst()) {
                playCnt = c.getInt(0)
                compCnt = c.getInt(1)
                skipCnt = c.getInt(2)
            }
        }
        val cv = ContentValues().apply {
            put("unique_key", key)
            put("title", track.name)
            put("artist", track.artist)
            put("album", track.album)
            put("source_id", track.source.id)
            put("song_id", track.id)
            put("play_count", playCnt + if (incrementPlay) 1 else 0)
            put("completed_count", compCnt + if (incrementCompleted) 1 else 0)
            put("skip_count", skipCnt + if (incrementSkip) 1 else 0)
            put("last_played_ms", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("play_stats", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        _playStats.value = loadPlayStats()
    }

    private fun loadFavorites(): Set<String> {
        val out = mutableSetOf<String>()
        readableDatabase.rawQuery("SELECT unique_key FROM favorites", null).use { c ->
            while (c.moveToNext()) out += c.getString(0)
        }
        return out
    }

    private fun loadPlayStats(): List<PlayStatEntry> {
        val out = mutableListOf<PlayStatEntry>()
        readableDatabase.rawQuery(
            "SELECT unique_key, title, artist, album, source_id, song_id, play_count, completed_count, skip_count, last_played_ms FROM play_stats ORDER BY last_played_ms DESC LIMIT 300",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out += PlayStatEntry(
                    uniqueKey = c.getString(0),
                    title = c.getString(1),
                    artist = c.getString(2),
                    album = c.getString(3),
                    source = SourceId.fromId(c.getString(4)) ?: SourceId.KUWO,
                    songId = c.getString(5),
                    playCount = c.getInt(6),
                    completedCount = c.getInt(7),
                    skipCount = c.getInt(8),
                    lastPlayedMs = c.getLong(9)
                )
            }
        }
        return out
    }
}
