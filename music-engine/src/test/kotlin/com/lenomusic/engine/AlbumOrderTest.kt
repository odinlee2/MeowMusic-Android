package com.lenomusic.engine

import com.lenomusic.engine.model.AlbumOrder
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.SourceId
import com.lenomusic.engine.model.TrackClassifier
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class AlbumOrderTest {
    private fun song(id: String, number: Int = 0, disc: Int = 0, position: Int = 0) =
        SongTrack(id, id, "Artist", "Album", playlistName = "My list",
            trackNumber = number, discNumber = disc, albumPosition = position)

    @Test fun recentAlbumsFollowNewestSongWithoutChangingTrackOrCatalogOrder() {
        val old = (1..7).flatMap { album ->
            (1..3).map { song("old-$album-$it", it).copy(album = "Old $album") }
        }
        val single = song("new", 1).copy(album = "New")
        val input = listOf(single) + old
        assertEquals("New", TrackClassifier.albumsInTrackOrder(input).take(6).first().title)
        assertEquals("New", TrackClassifier.groupByAlbum(input).last().title)
        val extra = song("extra", 4).copy(album = "Old 7")
        val recent = TrackClassifier.albumsInTrackOrder(listOf(extra) + input)
        assertEquals(8, recent.size)
        assertEquals(listOf("Old 7", "New"), recent.take(2).map { it.title })
        assertEquals(listOf(1, 2, 3, 4), recent.first().tracks.map { it.trackNumber })
    }

    @Test fun readsOldRecordsAndFractionalTags() {
        val old = Json.decodeFromString<SongTrack>("""{"id":"a","name":"A","artist":"B"}""")
        assertEquals("", AlbumOrder.label(old))
        assertEquals(3, AlbumOrder.number(" 03 / 12"))
        assertEquals(2, AlbumOrder.number("2/3"))
        for (tag in listOf(null, "0", "-1", "abc")) assertEquals(0, AlbumOrder.number(tag))
    }

    @Test fun sparseAlbumUsesNumericOrderAndKeepsUnknownsStable() {
        val input = listOf(song("z"), song("10", 10), song("a"), song("2", 2), song("7", position = 7))
        val album = TrackClassifier.groupByAlbum(input).single().tracks
        assertEquals(listOf("2", "7", "10", "z", "a"), album.map { it.id })
        assertEquals(listOf("02", "07", "10", "", ""), album.map(AlbumOrder::label))
        assertEquals(input, TrackClassifier.groupByPlaylist(input).single().tracks)
        val loose = input.map { it.copy(album = "") }
        assertEquals(loose, TrackClassifier.groupByAlbum(loose).single().tracks)
    }

    @Test fun discPrecedesTrackAndTagsOverrideConflictingSource() {
        val input = listOf(song("c", 1, 2, 1), song("b", 10, 1, 2), song("a", 2, 1, 3))
        assertEquals(listOf("a", "b", "c"), AlbumOrder.sorted(input).map { it.id })
        assertEquals("2-01", AlbumOrder.label(input.first()))
    }

    @Test fun incompleteDiscTagsUseCompleteFlatOrder() {
        val input = listOf(song("c", 1, 2, 12), song("b", position = 11), song("a", 2, 1, 2))
        assertEquals(listOf("a", "b", "c"), AlbumOrder.sorted(input).map { it.id })
    }

    @Test fun downloadsKeepRecentAlbumFirstWithoutLosingSingles() {
        val input = listOf(song("b", 2), song("single").copy(album = ""), song("a", 1),
            song("other").copy(album = "Other")).map { it.copy(localPath = it.id) }
        val result = TrackClassifier.downloadedOrder(input, TrackClassifier.groupByAlbum(input))
        assertEquals(listOf("a", "b", "single", "other"), result.map { it.id })
    }

    @Test fun migratedAlbumWithoutIdsUsesCatalogNumbersAndValidatesMetadata() {
        val local = listOf(song("双刀"), song("懦夫"), song("以父之名")).map {
            it.copy(id = it.name + ".flac", album = "叶惠美", artist = "周杰伦", durationSec = 240)
        }
        val catalog = local.zip(listOf(11, 2, 1)) { t, n -> t.copy(id = "source$n", trackNumber = n) }
        val matches = AlbumOrder.matchPositions(local, catalog)
        assertEquals(listOf(11, 2, 1), local.map { matches[it] })
        val first = local.first()
        val bad = listOf(first.copy(artist = "Other"), first.copy(durationSec = 200), first.copy(album = "Live"))
        assertEquals(0, AlbumOrder.matchPositions(bad, catalog).size)
        assertEquals(0, AlbumOrder.matchPositions(listOf(first), catalog + catalog.first()).size)
    }

    @Test fun sourceIdentityIgnoresQualityPrefix() {
        assertEquals("mid", AlbumOrder.songId(song("mid#FLAC").copy(source = SourceId.QQ)))
        assertEquals("abc", AlbumOrder.songId(song("ABC").copy(source = SourceId.KUGOU)))
    }
}
