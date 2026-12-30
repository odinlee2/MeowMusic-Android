package com.lenomusic.android

import com.lenomusic.android.data.listKey
import com.lenomusic.android.data.resumePoint
import com.lenomusic.android.data.savedCopy
import com.lenomusic.engine.model.LoopMode
import com.lenomusic.engine.model.SongTrack
import org.junit.Assert.*
import org.junit.Test

class ListeningTest {
    private val tracks = (0..4).map { SongTrack(it.toString(), "same", "test", durationSec = 90, localPath = "/$it.wav") }

    @Test fun missingPredecessorsShiftBothCurrentAndPinnedIndices() {
        val point = resumePoint(tracks, 2, 3, 3, LoopMode.ONE, 42_000) { it != tracks[0] }!!
        assertEquals(1, point.order.current)
        assertEquals(2, point.order.next)
        assertEquals(42_000L, point.positionMs)
        assertEquals(tracks[2], point.order.currentTrack)
    }

    @Test fun missingCurrentNeverAppliesItsPositionToAnotherSong() {
        val point = resumePoint(tracks, 1, -1, 2, LoopMode.ALL, 42_000) { it != tracks[1] }!!
        assertEquals(tracks[2], point.order.currentTrack)
        assertEquals(0L, point.positionMs)
        assertNull(resumePoint(tracks, 1, -1, 2, LoopMode.ALL, 42_000) { false })
    }

    @Test fun invalidTimesResetAndDuplicateQueueEntriesRemainDistinct() {
        for (time in listOf(-3L, 90_000L, Long.MAX_VALUE)) {
            val point = resumePoint(tracks + tracks, 7, -1, 8, LoopMode.ALL, time) { true }!!
            assertEquals(0L, point.positionMs)
            assertEquals(7, point.order.current)
            assertEquals(10, point.order.tracks.size)
        }
    }

    @Test fun savedSongsExcludeSignedLinksAndKeepDistinctLocalPaths() {
        val first = tracks[0].copy(directUrl = "https://example.invalid/audio?session=temporary")
        val copy = first.savedCopy()
        assertEquals("", copy.directUrl)
        assertEquals(first.listKey, copy.listKey)
        assertNotEquals(copy.listKey, copy.copy(localPath = "/copy.wav").listKey)
    }
}
