package com.lenomusic.engine

import com.lenomusic.engine.model.*
import org.junit.Assert.*
import org.junit.Test

class AlbumCatalogTest {
    private val rows = listOf("以父之名", "懦夫", "晴天", "双刀").mapIndexed { i, title ->
        SongTrack("$i", title, "周杰伦", "叶惠美", albumId = "42", trackNumber = i + 1,
            durationSec = 240, releaseYear = 2003, coverUrl = "art")
    }
    private val songs = rows.reversed().drop(1).mapIndexed { i, t ->
        t.copy(localPath = "/$i.flac", trackNumber = i + 1, releaseYear = 0, coverUrl = "")
    }

    @Test fun correctsBadTagsWithoutCountingDuplicateCopies() {
        val report = AlbumCatalog.trusted(songs + songs.first().copy(localPath = "/copy"), rows)!!
        assertEquals(75, report.percent)
        assertEquals("双刀", report.missing.single().name)
        val fixed = AlbumOrder.sorted(songs.map(report::correct))
        assertEquals(rows.take(3).map { it.name }, fixed.map { it.name })
        assertEquals(2003, fixed.first().releaseYear)
        assertEquals("art", fixed.first().coverUrl)
        assertEquals(1, songs.first().trackNumber)
    }

    @Test fun rejectsUnreliableCatalogs() {
        assertNull(AlbumCatalog.trusted(songs, rows.map { it.copy(album = "叶惠美 重制版") }))
        assertNull(AlbumCatalog.trusted(songs, rows.map { it.copy(albumId = "52") }))
        assertNull(AlbumCatalog.trusted(songs, rows.filterNot { it.trackNumber == 2 }))
        assertNull(AlbumCatalog.trusted(songs, rows.map { it.copy(artist = "其他") }))
        assertNull(AlbumCatalog.trusted(songs, List(100) { rows[it % 4] }))
    }

    @Test fun blocksUnresolvedNamesAndDurationConflicts() {
        val raw = rows + rows.last().copy(id = "new", trackNumber = 5)
        val report = AlbumCatalog.trusted(songs + rows.last().copy(durationSec = 90), raw)!!
        assertTrue(report.missing.isEmpty())
        assertEquals(2, report.uncertain.size)
        assertEquals(1, AlbumCatalog.inspect(songs + rows.last().copy(durationSec = 90), rows).uncertain.size)
    }

    @Test fun groupsDiscsAndHonorsPinnedOrder() {
        val second = songs[0].copy(album = "叶惠美（Disc 2）", trackNumber = 1)
        val first = songs[1].copy(album = "叶惠美CD1", trackNumber = 1)
        val tracks = TrackClassifier.groupByAlbum(listOf(second, first)).single().tracks
        assertEquals(listOf(1, 2), tracks.map { it.discNumber })
        assertEquals(2, AlbumCatalog.withDisc(songs[0].copy(localPath = "/music/CD02/song.flac")).discNumber)
        val locked = AlbumOrder.sorted(listOf(first.copy(manualRank = 2), second.copy(manualRank = 1)))
        assertEquals(second.id, locked.first().id)
    }
}
