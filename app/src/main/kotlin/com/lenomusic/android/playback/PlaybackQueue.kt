package com.lenomusic.android.playback

import com.lenomusic.engine.model.LoopMode
import com.lenomusic.engine.model.SongTrack

/** Keep playlist occurrences in order. Only the active and prebuffered rows need playable sources. */
internal fun discoveryTracks(items: List<com.lenomusic.engine.playlist.ImportTrackItem>) =
    items.mapIndexed { index, item ->
        SongTrack(
            id = "discovery:$index:" + item.platform + ":" + item.platformId + ":" + item.title + ":" + item.artist,
            name = item.title, artist = item.artist, album = item.album, durationSec = item.durationSec,
            discoveryItem = item
        )
    }

/** Positions identify occurrences, including two copies of the same recording. */
data class PlaybackQueue(
    val tracks: List<SongTrack> = emptyList(),
    val current: Int = -1,
    val mode: LoopMode = LoopMode.ALL,
    internal val pinned: Int = -1,
    val next: Int = choose(tracks.size, current, mode, pinned)
) {
    val currentTrack get() = tracks.getOrNull(current)

    fun select(index: Int) = if (index in tracks.indices) PlaybackQueue(tracks, index, mode) else this

    fun withMode(value: LoopMode) = if (value == mode) this else PlaybackQueue(tracks, current, value, pinned)

    fun resolved(track: SongTrack): PlaybackQueue {
        if (currentTrack == null || track == currentTrack) return this
        return copy(tracks = tracks.toMutableList().apply { this[current] = track })
    }

    fun insert(track: SongTrack, playNext: Boolean): PlaybackQueue {
        if (tracks.isEmpty()) return PlaybackQueue(listOf(track), 0, mode)
        val at = if (playNext) current + 1 else tracks.size
        return PlaybackQueue(tracks.toMutableList().apply { add(at, track) }, current, mode,
            if (playNext) at else pinned)
    }

    fun remove(index: Int): PlaybackQueue {
        if (index !in tracks.indices || index == current) return this
        fun shifted(old: Int) = when {
            old == index -> -1
            old > index -> old - 1
            else -> old
        }
        return PlaybackQueue(tracks.toMutableList().apply { removeAt(index) }, shifted(current), mode, shifted(pinned))
    }

    fun move(from: Int, to: Int, pin: Boolean = false): PlaybackQueue {
        if (from !in tracks.indices || to !in tracks.indices || from == current) return this
        val moved = tracks.toMutableList().apply { add(to, removeAt(from)) }
        val active = when {
            from < current && to >= current -> current - 1
            from > current && to <= current -> current + 1
            else -> current
        }
        return PlaybackQueue(moved, active, mode, if (pin) to else -1)
    }

    fun playNext(index: Int) = move(index, if (index < current) current else current + 1, pin = true)
    fun keepCurrent() = currentTrack?.let { PlaybackQueue(listOf(it), 0, mode) } ?: this

    // Manual skips advance even at the end of sequential playback or during repeat-one.
    fun skipIndex(): Int = when {
        tracks.isEmpty() -> -1
        next >= 0 && next != current -> next
        else -> (current + 1) % tracks.size
    }

    companion object {
        private fun choose(size: Int, current: Int, mode: LoopMode, pinned: Int): Int = when {
            current !in 0 until size -> -1
            pinned in 0 until size -> pinned
            mode == LoopMode.OFF && current == size - 1 -> -1
            mode == LoopMode.ONE || size == 1 -> current
            mode == LoopMode.SHUFFLE -> (current + (1 until size).random()) % size
            else -> (current + 1) % size
        }
    }
}

/** Per-track gain only. On short clips each ramp is capped at half the duration. */
internal fun fadeGain(positionMs: Long, durationMs: Long, fadeMs: Long, bypass: Boolean): Float {
    if (bypass || fadeMs <= 0) return 1f
    val ramp = if (durationMs > 0) minOf(fadeMs, (durationMs / 2).coerceAtLeast(1)) else fadeMs
    val edge = if (durationMs > 0) minOf(positionMs, durationMs - positionMs) else positionMs
    return (edge.toFloat() / ramp).coerceIn(0f, 1f)
}
