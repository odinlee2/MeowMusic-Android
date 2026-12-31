package com.lenomusic.android

import com.lenomusic.android.playback.PlaybackQueue
import com.lenomusic.android.playback.fadeGain
import com.lenomusic.engine.model.LoopMode
import com.lenomusic.engine.model.SongTrack
import org.junit.Assert.*
import org.junit.Test

class PlaybackQueueTest {
    private val songs = ('A'..'E').map { SongTrack(it.toString(), it.toString(), "Artist") }

    @Test fun discoveryStartsAtTappedOccurrenceAndRetainsNeighborsAfterResolutionAndRestore() {
        val items = listOf("A", "B", "A", "C").map {
            com.lenomusic.engine.playlist.ImportTrackItem(it, "Artist", platform = "test", platformId = it)
        }
        val rows = com.lenomusic.android.playback.discoveryTracks(items)
        assertNotEquals(rows[0].uniqueKey, rows[2].uniqueKey)
        val order = PlaybackQueue(rows, 2).resolved(songs.first())
        assertEquals(4, order.tracks.size)
        assertNull(order.currentTrack!!.discoveryItem)
        assertEquals("B", order.select(1).currentTrack!!.name)
        assertEquals(3, order.next)
        assertEquals(3, order.withMode(LoopMode.ONE).skipIndex())
        val json = kotlinx.serialization.json.Json
        val encoded = json.encodeToString(SongTrack.serializer(), order.tracks[3])
        assertEquals(items.last(), json.decodeFromString(SongTrack.serializer(), encoded).discoveryItem)
        assertEquals(0, order.select(3).resolved(songs[2]).next)
    }

    @Test fun naturalAndManualAdvanceDifferAtBoundaries() {
        val last = PlaybackQueue(songs, songs.lastIndex, LoopMode.OFF)
        assertEquals(-1, last.next)
        assertEquals(0, last.skipIndex())
        assertEquals(0, last.withMode(LoopMode.ALL).next)
        assertEquals(4, last.withMode(LoopMode.ONE).next)
        assertEquals(0, last.withMode(LoopMode.ONE).skipIndex())
        assertEquals(-1, PlaybackQueue().next)
        assertEquals(-1, PlaybackQueue().skipIndex())
        assertEquals(0, PlaybackQueue(songs.take(1), 0, LoopMode.SHUFFLE).next)
    }

    @Test fun shuffleChoosesOnceForPreloadAndManualNext() {
        repeat(100) {
            val order = PlaybackQueue(songs, 2, LoopMode.SHUFFLE)
            assertNotEquals(2, order.next)
            assertEquals(order.next, order.skipIndex())
            assertEquals(order.next, order.resolved(songs[2].copy(album = "resolved")).next)
        }
    }

    @Test fun moveAndRemovePreserveActiveOccurrenceAcrossAllPositions() {
        for (active in songs.indices) for (from in songs.indices) {
            val order = PlaybackQueue(songs, active)
            assertEquals(songs[active], order.remove(from).currentTrack)
            for (to in songs.indices) {
                val moved = order.move(from, to)
                assertEquals(songs[active], moved.currentTrack)
                assertEquals(songs.toSet(), moved.tracks.toSet())
                if (active != from) assertEquals(songs[from], moved.tracks[to])
            }
            if (active != from) {
                val next = order.playNext(from)
                assertEquals(songs[active], next.currentTrack)
                assertEquals(next.current + 1, next.next)
                assertEquals(songs[from], next.tracks[next.next])
            }
        }
    }

    @Test fun pinnedChoiceOverridesRepeatOnceAndSurvivesUnrelatedRemoval() {
        val edited = PlaybackQueue(songs, 2, LoopMode.ONE).playNext(4).remove(0)
        assertEquals("C", edited.currentTrack?.id)
        assertEquals("E", edited.tracks[edited.next].id)
        val advanced = edited.select(edited.next)
        assertEquals(advanced.current, advanced.next)
        val kept = advanced.keepCurrent()
        assertEquals(listOf(songs.last()), kept.tracks)
        assertEquals(0, kept.current)
    }

    @Test fun identicalEntriesRemainIndependent() {
        val order = PlaybackQueue(listOf(songs[0], songs[0]), 1).insert(songs[0], true)
        assertEquals(3, order.tracks.size)
        assertEquals(2, order.next)
        val removed = order.remove(0)
        assertEquals(0, removed.current)
        assertEquals(1, removed.next)
        assertSame(removed, removed.remove(0))
        assertEquals(3, removed.insert(songs[1], false).tracks.size)
    }

    @Test fun gainUsesPositionNotWallClockAndBypassesDirectOutput() {
        fun gain(position: Long) = fadeGain(position, 10000, 2000, false)
        assertEquals(0f, gain(0))
        assertEquals(0.5f, gain(1000))
        assertEquals(1f, gain(2000))
        assertEquals(1f, gain(8000))
        assertEquals(0.5f, gain(9000))
        assertEquals(0f, gain(10000))
        assertEquals(1f, fadeGain(500, 1000, 5000, false))
        assertEquals(1f, fadeGain(0, 10000, 1000, true))
        assertEquals(1f, fadeGain(0, 10000, 0, false))
        assertEquals(0.5f, fadeGain(500, -1, 1000, false))
    }
}
