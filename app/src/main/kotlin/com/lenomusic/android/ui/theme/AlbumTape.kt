package com.lenomusic.android.ui.theme

import com.lenomusic.engine.model.SongTrack
import kotlin.math.abs

internal enum class TapeStock(val label: String, val ink: Long) {
    C30("C30", 0xFF248DAE), C46("C46", 0xFF20896B), C60("C60", 0xFFEF6829),
    C90("C90", 0xFFC73B32), C120("C120", 0xFFC69C51), DOUBLE("2×", 0xFF76469E),
    UNKNOWN("C—", 0xFF65798C)
}

internal data class TapeSide(val label: String, val start: Int, val endExclusive: Int, val seconds: Long?)

/** A display-only projection of the ordered album. Indexes are always the original queue indexes. */
internal class AlbumTape(tracks: List<SongTrack>) {
    private val offsets = LongArray(tracks.size + 1)
    val year = tracks.map { it.releaseYear }.filter { it in 1000..9999 }
        .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
    val totalSeconds: Long?
    val stock: TapeStock
    val sides: List<TapeSide>

    init {
        // With partial metadata use equal track weights for the split and counter only.
        val known = tracks.isNotEmpty() && tracks.all { it.durationSec > 0 }
        tracks.forEachIndexed { i, track ->
            offsets[i + 1] = offsets[i] + if (known) track.durationSec else 1
        }
        totalSeconds = offsets.last().takeIf { known }
        stock = when {
            totalSeconds == null -> TapeStock.UNKNOWN
            totalSeconds <= 30 * 60 -> TapeStock.C30
            totalSeconds <= 46 * 60 -> TapeStock.C46
            totalSeconds <= 60 * 60 -> TapeStock.C60
            totalSeconds <= 90 * 60 -> TapeStock.C90
            totalSeconds <= 120 * 60 -> TapeStock.C120
            else -> TapeStock.DOUBLE
        }
        sides = buildList {
            fun side(name: String, from: Int, to: Int) {
                if (to > from) add(TapeSide(name, from, to, (offsets[to] - offsets[from]).takeIf { known }))
            }
            fun cassette(number: String, from: Int, to: Int) {
                val split = midpoint(from, to)
                side(number + "A", from, split)
                side(number + "B", split, to)
            }
            if (stock == TapeStock.DOUBLE) {
                // Leave enough tracks on both cassettes for the four faces when possible.
                val cut = midpoint(0, tracks.size, if (tracks.size >= 4) 2 else 1)
                cassette("1", 0, cut)
                cassette("2", cut, tracks.size)
            } else cassette("", 0, tracks.size)
        }
    }

    private fun midpoint(from: Int, to: Int, margin: Int = 1): Int =
        (from + margin..to - margin).minByOrNull { abs(2 * offsets[it] - offsets[from] - offsets[to]) } ?: to

    fun sideAt(index: Int) = sides.firstOrNull { index in it.start until it.endExclusive }

    fun progress(index: Int, fraction: Float): Float {
        if (index !in 0 until offsets.lastIndex) return 0f
        val weight = offsets[index + 1] - offsets[index]
        val progress = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
        val elapsed = offsets[index] + weight * progress.toDouble()
        return (elapsed / offsets.last()).toFloat().coerceIn(0f, 1f)
    }
}

internal fun SongTrack.matchesRecording(other: SongTrack?): Boolean = when {
    other == null -> false
    localPath.isNotBlank() && other.localPath.isNotBlank() -> localPath == other.localPath
    else -> id.isNotBlank() && uniqueKey == other.uniqueKey
}
