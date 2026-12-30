package com.lenomusic.android.ui.theme

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Normalized coordinates keep a disturbance at the same point when the window resizes. */
internal data class Drop(val x: Float, val depth: Float, val start: Long, val strength: Float)

internal class Lake {
    companion object {
        const val DURATION = 2400L
        const val SPACING = 240L
        const val LIMIT = 6
    }

    private val recent = ArrayDeque<Drop>()
    val drops: List<Drop> get() = recent

    fun disturb(now: Long, x: Float, depth: Float = 0.5f, strength: Float = 1f) {
        val last = recent.lastOrNull()
        if (last != null && now - last.start < 115L) {
            if (last.strength >= strength) return
            recent.removeLast()
        }
        if (recent.size >= LIMIT) recent.removeFirst()
        recent.addLast(Drop(x.coerceIn(0f, 1f), depth.coerceIn(0f, 1f), now, strength))
    }

    fun advance(now: Long) {
        while (recent.isNotEmpty() && now - recent.first().start >= DURATION) recent.removeFirst()
    }
}

internal fun waveOpacity(t: Float): Float {
    if (t <= 0f || t >= 1f) return 0f
    val fade = 1f - t
    return (t * 10f).coerceAtMost(1f) * fade * fade
}

// A seamless strip of multi-scale value noise, generated once off the frame clock.
internal class MistField(seed: Int) {
    private val random = Random(seed)
    private val layers = List(5) { octave ->
        val cells = 5 shl octave
        Array((2 shl octave) + 1) { FloatArray(cells) { random.nextFloat() } }
    }

    private fun smooth(t: Float) = t * t * (3f - 2f * t)
    private fun mix(a: Float, b: Float, f: Float) = a + f * (b - a)

    fun alpha(x: Float, y: Float): Float {
        if (y <= 0f || y >= 1f) return 0f
        val u = x - kotlin.math.floor(x)
        val bend = 0.10f * sin(2f * PI.toFloat() * u) + 0.048f * cos(6f * PI.toFloat() * u)
        val v = (y + bend).coerceIn(0f, 0.9999f)
        var f = 0f
        var weight = 0.56f
        for (grid in layers) {
            val px = grid[0].size * u
            val py = grid.lastIndex * v
            val i = px.toInt() % grid[0].size
            val j = py.toInt()
            val k = (i + 1) % grid[0].size
            val frac = smooth(px - px.toInt())
            val a = mix(grid[j][i], grid[j][k], frac)
            val b = mix(grid[j + 1][i], grid[j + 1][k], frac)
            f += weight * mix(a, b, smooth(py - j))
            weight *= 0.51f
        }
        val edge = (4f * v * (1f - v)).coerceIn(0f, 1f)
        val taper = (6f * minOf(y, 1f - y)).coerceAtMost(1f)
        return smooth(((f - 0.25f) * 1.9f).coerceIn(0f, 1f)) * edge * edge * taper
    }
}
