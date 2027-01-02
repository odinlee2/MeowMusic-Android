package com.lenomusic.android

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.lenomusic.android.data.*
import com.lenomusic.engine.discovery.DiscoverPlaylistCard
import com.lenomusic.engine.model.*
import com.lenomusic.engine.playlist.ImportTrackItem
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlaylistBookmarksTest {
    @get:Rule val temp = TemporaryFolder()
    private val card = DiscoverPlaylistCard("123", "夜色 / 漫游", "cover", trackCount = 2, reason = "推荐")
    private val rows = listOf("雨", "晴").map { ImportTrackItem(it, "歌手", "唱片", durationSec = 200) }
    private val tracks = rows.map {
        SongTrack(it.title, it.title, it.artist, it.album, durationSec = 201,
            playlistName = "夜色 _ 漫游", localPath = "/music/" + it.title)
    }
    private val saved = SavedPlaylist(card, rows)

    @Test fun bookmarksSurviveRestart() = runBlocking {
        val file = temp.root.resolve("saved.preferences_pb")
        suspend fun open(block: suspend (PlaylistBookmarks) -> Unit) {
            val job = SupervisorJob()
            val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file }
            try { block(PlaylistBookmarks(store)) } finally { job.cancelAndJoin() }
        }
        open { it.set(card, true, rows) }
        open { assertEquals(saved.copy(card = card.copy(reason = "")), it.cards.first().single()) }
    }

    @Test fun editsPreserveOrderAndDelayedRefreshCannotUndoRemoval() = runBlocking {
        // Windows File.renameTo cannot replace an existing DataStore file in JVM tests.
        val store = PlaylistBookmarks(object : DataStore<Preferences> {
            override val data = MutableStateFlow(emptyPreferences())
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
                return transform(data.value).also { data.value = it }
            }
        })
        store.set(card, true)
        store.refresh(card, rows)
        store.set(card.copy(coverUrl = "new"), true)
        store.set(card.copy(id = "456"), true)
        val all = store.cards.first()
        assertEquals(listOf("456", "123"), all.map { it.card.id })
        assertEquals(rows, all.last().items)
        assertEquals("new", all.last().card.coverUrl)
        store.set(card, false)
        store.refresh(card, rows)
        assertEquals("456", store.cards.first().single().card.id)
        store.set(card.copy(id = "456"), false)
        assertTrue(store.cards.first().isEmpty())
    }

    @Test fun mergedRowReflectsRealDownloadsAndSurvivesUnsave() {
        fun entries(local: List<SongTrack>, lists: List<SavedPlaylist> = listOf(saved)) =
            mergedPlaylists(lists, TrackClassifier.groupByPlaylist(local), OfflineIndex(local))
        assertEquals(0, entries(emptyList()).single().offline)
        assertEquals(1, entries(tracks.take(1)).single().offline)
        assertFalse(entries(tracks.take(1)).single().available)
        assertTrue(entries(tracks).single().available)
        assertEquals(tracks, entries(tracks, emptyList()).single().folder!!.tracks)
        val other = tracks.map { it.copy(playlistName = "") }
        assertTrue(entries(other).single().available)
    }

    @Test fun doesNotMarkDifferentRecordingsOrStreamsAsOffline() {
        val song = tracks.first()
        for (other in listOf(song.copy(localPath = ""), song.copy(album = "现场"),
                song.copy(durationSec = 20), song.copy(artist = "同名歌手"))) {
            assertNull(OfflineIndex(listOf(other)).match(rows.first()))
        }
    }

    @Test fun sameTitleDifferentPlaylistIdsStaySeparate() {
        val other = SavedPlaylist(card.copy(id = "321"))
        val entries = mergedPlaylists(listOf(saved, other), emptyList(), OfflineIndex(emptyList()))
        assertEquals(2, entries.map { it.key }.distinct().size)
    }
}
