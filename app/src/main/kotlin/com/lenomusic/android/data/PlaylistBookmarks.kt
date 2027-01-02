package com.lenomusic.android.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.lenomusic.engine.discovery.DiscoverPlaylistCard
import com.lenomusic.engine.model.FormatUtils
import com.lenomusic.engine.model.PlaylistGroup
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.TrackClassifier
import com.lenomusic.engine.playlist.ImportTrackItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.playlistBookmarks by preferencesDataStore("playlist_bookmarks")

@Serializable
data class SavedPlaylist(val card: DiscoverPlaylistCard, val items: List<ImportTrackItem> = emptyList()) {
    val bookmarkKey get() = card.bookmarkKey
    val folder get() = FormatUtils.sanitizeFileName(card.name)
}

/** Persist a track list for offline browsing. No song URLs, download jobs or audio files. */
internal class PlaylistBookmarks(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.applicationContext.playlistBookmarks)
    private val key = stringPreferencesKey("cards")
    private val json = Json { ignoreUnknownKeys = true }
    private fun read(prefs: Preferences): List<SavedPlaylist> =
        prefs[key]?.let { json.decodeFromString<List<SavedPlaylist>>(it) }.orEmpty()

    val cards = store.data.map(::read).distinctUntilChanged().flowOn(Dispatchers.IO)

    suspend fun set(card: DiscoverPlaylistCard, saved: Boolean, items: List<ImportTrackItem> = emptyList()) {
        require(card.id.isNotBlank() && card.platform.isNotBlank())
        update { old ->
            val rest = old.filterNot { it.bookmarkKey == card.bookmarkKey }
            val previous = old.firstOrNull { it.bookmarkKey == card.bookmarkKey }
            if (saved) listOf(SavedPlaylist(card.copy(reason = ""), items.ifEmpty { previous?.items.orEmpty() })) + rest
            else rest
        }
    }

    suspend fun refresh(card: DiscoverPlaylistCard, items: List<ImportTrackItem>) {
        if (items.isEmpty()) return
        update { old ->
            old.map {
                if (it.bookmarkKey != card.bookmarkKey) it
                else it.copy(items = items, card = it.card.copy(trackCount = maxOf(card.trackCount, items.size)))
            }
        }
    }

    private suspend fun update(change: (List<SavedPlaylist>) -> List<SavedPlaylist>) = withContext(Dispatchers.IO) {
        store.edit { prefs ->
            val old = read(prefs)
            val updated = change(old)
            if (updated != old) {
                if (updated.isEmpty()) prefs.remove(key) else prefs[key] = json.encodeToString(updated)
            }
        }
        Unit
    }
}

internal class OfflineIndex(tracks: List<SongTrack>) {
    private val byTitle = tracks.filter { it.localPath.isNotBlank() }.groupBy { it.name.trim().lowercase() }

    fun match(item: ImportTrackItem): SongTrack? {
        val hits = byTitle[item.title.trim().lowercase()].orEmpty().filter {
            item.durationSec <= 0 || it.durationSec <= 0 || kotlin.math.abs(it.durationSec - item.durationSec) <= 5
        }
        if (item.platformId.isNotBlank()) hits.firstOrNull {
            it.source.id == item.platform && it.id.substringBefore('#') == item.platformId
        }?.let { return it }
        if (item.artist.isBlank()) return null
        if (hits.isEmpty()) return null
        val artists = TrackClassifier.splitArtists(item.artist.lowercase())
        val candidates = hits.filter { TrackClassifier.splitArtists(it.artist.lowercase()) == artists }
        val album = candidates.filter { it.album.trim().equals(item.album.trim(), true) }
        return album.firstOrNull() ?: candidates.singleOrNull()?.takeIf { item.album.isBlank() || it.album.isBlank() }
    }
}

internal data class PlaylistEntry(val saved: SavedPlaylist?, val folder: PlaylistGroup?, val offline: Int) {
    val name get() = saved?.card?.name ?: requireNotNull(folder).name
    val count get() = if (saved == null) folder!!.tracks.size else maxOf(saved.items.size, saved.card.trackCount, offline)
    val key get() = saved?.bookmarkKey ?: "folder/" + name
    val available get() = offline > 0 && offline == count && (saved == null || saved.items.isNotEmpty())
}

internal fun mergedPlaylists(saved: List<SavedPlaylist>, folders: List<PlaylistGroup>, index: OfflineIndex): List<PlaylistEntry> {
    val names = saved.groupingBy { it.folder }.eachCount()
    val unmatched = folders.associateBy { it.name }.toMutableMap()
    val entries = saved.map { list ->
        // Legacy download directories only carry a sanitized title. Do not guess between namesakes.
        val folder = unmatched[list.folder]?.takeIf { group ->
            names[list.folder] == 1 && (list.items.isEmpty() || OfflineIndex(group.tracks).let { files ->
                list.items.any { files.match(it) != null }
            })
        }
        if (folder != null) unmatched.remove(list.folder)
        val offline = if (list.items.isEmpty()) folder?.tracks?.size ?: 0 else list.items.count { index.match(it) != null }
        PlaylistEntry(list, folder, offline)
    }
    return entries + unmatched.values.map { PlaylistEntry(null, it, it.tracks.size) }
}
