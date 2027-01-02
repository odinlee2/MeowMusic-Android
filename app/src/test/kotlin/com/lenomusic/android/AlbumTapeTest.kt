package com.lenomusic.android

import com.lenomusic.android.ui.theme.*
import com.lenomusic.engine.model.SongTrack
import org.junit.Assert.*
import org.junit.Test

class AlbumTapeTest {
    private fun tape(vararg durations: Int) = AlbumTape(durations.mapIndexed { i, sec ->
        SongTrack("$i", "曲目 $i", "歌手", durationSec = sec)
    })

    @Test fun exactLimitsAndTheFollowingSecond() {
        val stocks = listOf(TapeStock.C30, TapeStock.C46, TapeStock.C60, TapeStock.C90, TapeStock.C120, TapeStock.DOUBLE)
        listOf(30, 46, 60, 90, 120).forEachIndexed { i, minutes ->
            assertEquals(stocks[i], tape(60, minutes * 60 - 60).stock)
            assertEquals(stocks[i + 1], tape(60, minutes * 60 - 59).stock)
        }
        assertEquals(6, stocks.map { it.ink }.distinct().size)
    }

    @Test fun splitAtNearestBoundaryWithoutReorderingOrCuttingTracks() {
        val album = tape(580, 125, 122, 110, 150)
        assertEquals(listOf(TapeSide("A", 0, 1, 580L), TapeSide("B", 1, 5, 507L)), album.sides)
        assertEquals("B", album.sideAt(1)?.label)
        assertEquals(1, tape(7200).sides.size)
        assertTrue(tape().sides.isEmpty())
    }

    @Test fun longAlbumsHaveContiguousFacesAndNoEmptyFaces() {
        val album = tape(1800, 1801, 1200, 600, 1800)
        assertEquals(listOf("1A", "1B", "2A", "2B"), album.sides.map { it.label })
        assertEquals((0..4).toList(), album.sides.flatMap { it.start until it.endExclusive })
        assertEquals(listOf(1800L, 1801L, 1800L, 1800L), album.sides.map { it.seconds })
        assertEquals(listOf("1A", "2A"), tape(4500, 3500).sides.map { it.label })
        assertEquals(4294967294L, tape(Int.MAX_VALUE, Int.MAX_VALUE).totalSeconds)
    }

    @Test fun rewindAndSeekFollowWholeAlbumTime() {
        val album = tape(100, 300, 600)
        assertEquals(.25f, album.progress(1, .5f), .00001f)
        assertEquals(.4f, album.progress(2, 0f), .00001f)
        assertEquals(album.progress(0, 1f), album.progress(1, 0f), 0f)
        assertEquals(1f, album.progress(2, 2f), 0f)
        assertEquals(0f, album.progress(-1, .8f), 0f)
        assertEquals(0f, album.progress(0, Float.NaN), 0f)
    }

    @Test fun missingDurationsNeverClaimAFormatOrTime() {
        val album = tape(120, 0, 160, -1)
        assertEquals(TapeStock.UNKNOWN, album.stock)
        assertNull(album.totalSeconds)
        assertTrue(album.sides.all { it.seconds == null })
        assertEquals(.5f, album.progress(2, 0f), .00001f)
        assertNull(album.year)
    }

    @Test fun spineUsesMostCommonTaggedYearAndPlaybackMatchesActualFile() {
        val song = SongTrack("a", "曲目", "歌手", localPath = "/A")
        assertEquals(2003, AlbumTape(listOf(0, 1999, 2003, 2003).map { song.copy(releaseYear = it) }).year)
        assertFalse(song.matchesRecording(song.copy(localPath = "/B")))
        assertTrue(song.matchesRecording(song.copy(id = "b")))
        assertFalse(song.copy(localPath = "").matchesRecording(song.copy(id = "b", localPath = "")))
    }
}
