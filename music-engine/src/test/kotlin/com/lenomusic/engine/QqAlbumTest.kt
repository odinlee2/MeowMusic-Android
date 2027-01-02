package com.lenomusic.engine

import com.lenomusic.engine.model.*
import com.lenomusic.engine.net.EngineHttpClient
import com.lenomusic.engine.search.AlbumCompletionEngine
import com.lenomusic.engine.sources.MusicSourceAdapter
import com.lenomusic.engine.sources.QqSource
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.system.measureTimeMillis

class QqAlbumTest {
    private val seed = SongTrack("a#M500", "One", "Artist", "Album", albumId = "abc",
        ext = "mp3", sizeBytes = 4000000, source = SourceId.QQ, probeState = ProbeState.PROBING)

    @Test fun matchesAlbumAndArtistTogether() {
        val rows = listOf(seed.copy(albumId = "wrong", artist = "Other"),
            seed.copy(albumId = "wrong2", album = "Album Live"), seed)
        assertEquals("abc", QqSource.matchingAlbumId(rows, "Album", "Artist"))
        assertEquals("", QqSource.matchingAlbumId(rows, "Album", "Unknown"))
    }

    @Test fun showAllSongsBeforeProbeAndKeepFailedSlots() = runBlocking {
        val rows = listOf(seed, seed.copy(id = "b", name = "Two"), seed.copy(id = "c", name = "Three"))
        val attempts = mutableListOf<String>()
        val fake = object : MusicSourceAdapter by QqSource {
            override fun fetchAlbumTracks(http: EngineHttpClient, albumId: String, albumNameHint: String, artistHint: String) = rows
            override fun probeTrack(http: EngineHttpClient, track: SongTrack): SongTrack {
                attempts.add(track.id)
                return when (track.id) {
                    "b" -> track.copy(probeState = ProbeState.READY, directUrl = "https://example.invalid/test.mp3")
                    "c" -> throw java.io.IOException()
                    else -> track.copy(probeState = ProbeState.NO_LINK)
                }
            }
        }
        val states = AlbumCompletionEngine(adapterFor = { fake }).completeAlbum(
            "key", "Album", "Artist", listOf(seed), setOf(SourceId.QQ), 1).toList()
        val first = states.first { it.probeTotal == 3 }
        assertEquals(0, first.probedCount)
        assertEquals(rows.map { it.id }, first.catalog.map { it.id })
        assertEquals(3, attempts.size)
        val done = states.last()
        assertTrue(done.completed && done.hasOfficialList)
        assertEquals(2, done.unavailableCount)
        assertEquals("b", done.tracks.single().id)
        assertEquals(listOf(1, 2, 3), done.catalog.map { it.albumPosition })
        assertFalse(done.catalog.any { it.probeState == ProbeState.PROBING })
    }

    @Test fun timeoutStopsStalledRequestAndDoesNotAffectNextCall() {
        val http = EngineHttpClient()
        ServerSocket(0, 2, java.net.InetAddress.getByName("127.0.0.1")).use { server ->
            val url = "http://127.0.0.1:" + server.localPort + "/"
            val worker = thread(isDaemon = true) {
                server.accept().use {
                    server.accept().use { socket ->
                        socket.getInputStream().bufferedReader().readLine()
                        socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n".toByteArray())
                    }
                }
            }
            val elapsed = measureTimeMillis {
                http.withProbeBudget(450) {
                    assertEquals(-1, http.get(url).code)
                    assertEquals(-1, http.withProbeBudget(5000) { http.get(url).code })
                }
            }
            assertTrue(elapsed < 2500)
            assertEquals(200, http.get(url).code)
            worker.join(1000)
        }
    }
}
