package com.lenomusic.android

import android.app.Instrumentation
import android.os.Bundle
import com.lenomusic.android.playback.PlaybackController
import com.lenomusic.android.playback.discoveryTracks
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.playlist.ImportTrackItem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Exercise the real controller and service with a silent fixture instead of online music. */
internal fun Instrumentation.verifyDiscoveryQueue(app: LenoMusicApp) {
    val file = File.createTempFile("queue", ".wav", app.cacheDir)
    val lyrics = File(file.parentFile, file.nameWithoutExtension + ".lrc")
    val bytes = 44100 * 2 * 3
    file.writeBytes(ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()); putInt(36 + bytes); put("WAVEfmt ".toByteArray())
        putInt(16); putShort(1); putShort(1); putInt(44100); putInt(88200)
        putShort(2); putShort(16); put("data".toByteArray()); putInt(bytes)
    }.array())
    lyrics.writeText("[00:00.00]test")
    val controller = PlaybackController(app, app.httpClient, app.repository.lyricFetcher) { item ->
        SongTrack(item.title, item.title, "test", localPath = file.absolutePath, durationSec = 3)
    }
    val rows = discoveryTracks(listOf("A", "B", "C").map { ImportTrackItem(it, "test") })
    fun playing(name: String) = runBlocking {
        withTimeout(8000) {
            controller.state.first {
                it.queue.size == 3 && it.currentTrack?.id == name && it.isPlaying && !it.isBuffering
            }
        }
    }
    try {
        runOnMainSync { controller.playTracks(rows, 1) }
        playing("B")
        runOnMainSync { controller.nextTrack() }
        playing("C")
        runOnMainSync { controller.previousTrack() }
        playing("B")
        playing("C")
        sendStatus(1, Bundle().apply { putString("queue", "B next C previous B auto C") })
    } finally {
        runOnMainSync {
            if (controller.state.value.isPlaying) controller.togglePlayPause()
            controller.release()
        }
        file.delete()
        lyrics.delete()
    }
}
