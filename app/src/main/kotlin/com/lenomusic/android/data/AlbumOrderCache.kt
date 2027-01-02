package com.lenomusic.android.data

import android.content.Context
import androidx.core.content.edit
import com.lenomusic.engine.model.AlbumOrder
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.SourceId
import com.lenomusic.engine.model.TrackClassifier
import com.lenomusic.engine.net.EngineHttpClient
import com.lenomusic.engine.sources.SourceRegistry
import kotlinx.coroutines.delay

internal class AlbumOrderCache(context: Context, private val http: EngineHttpClient) {
    private val prefs = context.getSharedPreferences("album_order_v2", Context.MODE_PRIVATE)
    private val validId = Regex("[a-zA-Z0-9_-]+")
    private val attempted = mutableMapOf<String, Long>()

    @Synchronized
    private fun begin(key: String): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (attempted[key]?.let { now - it < 300_000L } == true) return false
        attempted[key] = now
        return true
    }

    private fun key(t: SongTrack) = listOf(t.album, t.artist, t.name, t.durationSec.toString(),
        t.source.id, t.albumId, AlbumOrder.songId(t)).joinToString("") { "${it.length}:$it" }

    private fun missing(t: SongTrack) = t.albumPosition <= 0 && t.trackNumber <= 0

    fun cached(tracks: List<SongTrack>) = tracks.map { t ->
        if (!missing(t)) t else prefs.getInt(key(t), 0).takeIf { it > 0 }?.let { t.copy(albumPosition = it) } ?: t
    }

    private suspend fun save(positions: Map<SongTrack, Int>, publish: suspend (Map<SongTrack, Int>) -> Unit) {
        if (positions.isEmpty()) return
        prefs.edit { positions.forEach { (song, position) -> putInt(key(song), position) } }
        publish(positions)
    }

    // Keep automatic background requests limited to albums with download IDs.
    suspend fun resolve(tracks: List<SongTrack>, enabled: Set<SourceId>, publish: suspend (Map<SongTrack, Int>) -> Unit) {
        for (album in TrackClassifier.groupByAlbum(tracks.filter { it.album.isNotBlank() })) {
            val songs = album.tracks
            if (songs.size < 2 || songs.none(::missing)) continue
            val downloads = songs.filter { it.source in enabled && it.source != SourceId.YINYUEKU &&
                it.albumId != "0" && it.albumId.matches(validId) }
            if (downloads.isEmpty()) continue
            for (t in downloads.filter(::missing).distinctBy { it.source to it.albumId }) {
                if (!begin("id:${t.source.id}:${t.albumId}")) continue
                val catalog = runCatching {
                    SourceRegistry.get(t.source).fetchAlbumTracks(http, t.albumId, t.album, t.artist)
                }.getOrDefault(emptyList())
                val unresolved = cached(songs).filter(::missing)
                val positions = AlbumOrder.matchPositions(unresolved, catalog).toMutableMap()
                val ids = catalog.withIndex().associate { AlbumOrder.songId(it.value) to it.index + 1 }
                for (song in unresolved) {
                    if (song.source == t.source && song.albumId == t.albumId && song !in positions) {
                        ids[AlbumOrder.songId(song)]?.let { positions[song] = it }
                    }
                }
                save(positions, publish)
                delay(350)
            }
            lookup(cached(songs), enabled, publish)
        }
    }

    // On opening an old album, only album and primary artist leave the device.
    suspend fun lookup(songs: List<SongTrack>, enabled: Set<SourceId>, publish: suspend (Map<SongTrack, Int>) -> Unit) {
        if (songs.size < 2 || songs.none(::missing)) return
        val album = songs.first().album.trim()
        val artist = TrackClassifier.splitArtists(songs.first().artist).first()
        if (album.isBlank() || artist in listOf("未知艺人", "本地曲目") || !begin("name:$album|$artist")) return
        for (source in listOf(SourceId.KUWO, SourceId.NETEASE, SourceId.KUGOU, SourceId.QQ)) {
            if (source !in enabled) continue
            val remaining = cached(songs).filter(::missing)
            if (remaining.isEmpty()) return
            val adapter = SourceRegistry.get(source)
            val catalog = runCatching {
                val id = adapter.findAlbumId(http, album, artist)
                if (id.isBlank()) emptyList() else adapter.fetchAlbumTracks(http, id, album, artist)
            }.getOrDefault(emptyList())
            save(AlbumOrder.matchPositions(remaining, catalog), publish)
        }
    }
}
