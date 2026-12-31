package com.lenomusic.android.data

import android.content.SharedPreferences
import androidx.core.content.edit
import com.lenomusic.engine.model.*
import com.lenomusic.engine.net.EngineHttpClient
import com.lenomusic.engine.sources.SourceRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Persistent library overlays. Never rewrite media tags or store temporary stream URLs. */
internal class AlbumShelf(private val prefs: SharedPreferences, private val http: EngineHttpClient) {
    private val json = Json { ignoreUnknownKeys = true }
    private val validId = Regex("[a-zA-Z0-9_-]+")

    fun catalog(key: String): List<SongTrack> = runCatching {
        val text = prefs.getString("catalog:$key", null) ?: return emptyList()
        json.decodeFromString<List<SongTrack>>(text)
    }.getOrDefault(emptyList())

    fun save(key: String, report: AlbumReport) {
        val rows = report.catalog.map { it.copy(directUrl = "", localPath = "") }
        prefs.edit { putString("catalog:$key", json.encodeToString(rows)) }
    }

    fun pin(key: String, tracks: List<SongTrack>?) {
        prefs.edit {
            if (tracks == null) remove("pin:$key")
            else putString("pin:$key", json.encodeToString(tracks.map { listOf(it.localPath, it.uniqueKey) }))
        }
    }

    fun project(tracks: List<SongTrack>): List<SongTrack> {
        val base = tracks.map(AlbumCatalog::withDisc)
        val replacements = mutableMapOf<String, SongTrack>()
        for ((key, songs) in base.groupBy(TrackClassifier::albumKey)) {
            val locks = prefs.getString("pin:$key", null)
            if (locks == null && !prefs.contains("catalog:$key")) continue
            val report = AlbumCatalog.trusted(songs, catalog(key))
            val updated = songs.map { report?.correct(it) ?: it }
            val saved = runCatching { json.decodeFromString<List<List<String>>>(locks ?: "[]") }.getOrDefault(emptyList())
            val byPath = updated.associateBy { it.localPath }
            val byId = updated.groupBy { it.uniqueKey }
            val pinned = saved.mapNotNull { pair ->
                byPath[pair.firstOrNull()] ?: byId[pair.getOrNull(1)]?.singleOrNull()
            }.distinctBy { it.localPath }
            val ordered = if (saved.isEmpty()) updated else
                (pinned + AlbumOrder.sorted(updated)).distinctBy { it.localPath }
                    .mapIndexed { i, track -> track.copy(manualRank = i + 1) }
            ordered.forEach { replacements[it.localPath] = it }
        }
        return base.map { replacements[it.localPath] ?: it }
    }

    suspend fun lookup(songs: List<SongTrack>, enabled: Set<SourceId>): List<AlbumReport> = coroutineScope {
        val first = songs.firstOrNull() ?: return@coroutineScope emptyList()
        val album = TrackClassifier.releaseTitle(first.album)
        val artist = TrackClassifier.splitArtists(first.artist).first()
        if (album.isBlank() || artist in listOf("未知艺人", "本地曲目")) return@coroutineScope emptyList()
        val sources = listOf(SourceId.KUWO, SourceId.NETEASE, SourceId.QQ, SourceId.KUGOU)
        sources.filter { it in enabled }.map { src ->
            async(Dispatchers.IO) {
                val source = SourceRegistry.get(src)
                val known = songs.filter { it.source == src && it.albumId != "0" && it.albumId.matches(validId) }
                    .groupingBy { it.albumId }.eachCount().maxByOrNull { it.value }?.key
                val id = known ?: runCatching { source.findAlbumId(http, album, artist) }.getOrNull()
                if (id == null || id == "0" || !id.matches(validId)) return@async null
                ensureActive()
                val rows = runCatching { source.fetchAlbumTracks(http, id, album, artist) }.getOrNull() ?: return@async null
                AlbumCatalog.trusted(songs, rows)
            }
        }.awaitAll().filterNotNull().sortedWith(
            compareByDescending<AlbumReport> { it.found }
                .thenByDescending { report -> report.matches.count { (song, row) ->
                    song.source == row.source && song.albumId.isNotBlank() && song.albumId == row.albumId
                } }
                .thenByDescending { it.multiDisc }
                .thenByDescending { it.catalog.size }
        )
    }

    suspend fun resolveMissing(rows: List<SongTrack>, alternatives: List<AlbumReport>, enabled: Set<SourceId>) =
        coroutineScope {
            val permits = Semaphore(4)
            rows.map { row ->
                async(Dispatchers.IO) {
                    permits.withPermit {
                        val candidates = listOf(row) + alternatives.mapNotNull {
                            AlbumCatalog.inspect(listOf(row), it.catalog).matches[row]
                        }
                        for (song in candidates.distinctBy { it.uniqueKey }) {
                            ensureActive()
                            if (song.source !in enabled) continue
                            val hit = runCatching {
                                if (song.isDownloadable) song else SourceRegistry.get(song.source).probeTrack(http, song)
                            }.getOrNull() ?: continue
                            if (hit.isDownloadable && !FormatUtils.isTrialClip(hit.durationSec, hit.sizeBytes, hit.ext)) {
                                return@withPermit hit.copy(albumPosition = row.albumPosition, trackNumber = row.trackNumber,
                                    discNumber = row.discNumber, releaseYear = row.releaseYear)
                            }
                        }
                        null
                    }
                }
            }.awaitAll().filterNotNull()
        }
}
