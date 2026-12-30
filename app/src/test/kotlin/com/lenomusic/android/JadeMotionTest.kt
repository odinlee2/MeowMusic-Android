package com.lenomusic.android

import com.lenomusic.android.ui.theme.*
import org.junit.Assert.*
import org.junit.Test

class JadeMotionTest {
    @Test fun mistTilesHorizontallyAndFadesAtEdges() {
        val field = MistField(1022)
        var peak = 0f
        for (i in 0..60) {
            val y = i / 60f
            assertEquals(field.alpha(0f, y), field.alpha(1f, y), 0.0001f)
            assertEquals(0f, field.alpha(y, 0f), 0f)
            assertEquals(0f, field.alpha(y, 1f), 0f)
            for (k in 0..36) {
                val x = k / 36f
                val opacity = field.alpha(x, y)
                assertEquals(opacity, field.alpha(x + 1f, y), 0.0001f)
                assertTrue(opacity in 0f..1f)
                peak = maxOf(peak, opacity)
            }
        }
        assertTrue(peak > 0.5f)
    }

    @Test fun wavesFadeAndAllThreeCrestsFinishBeforeExpiry() {
        assertEquals(0f, waveOpacity(-0.1f), 0f)
        assertEquals(0f, waveOpacity(0f), 0f)
        assertTrue(waveOpacity(0.1f) > waveOpacity(0.5f))
        assertEquals(0f, waveOpacity(1f), 0f)
        assertEquals(0f, waveOpacity(1.4f), 0f)
        val lake = Lake()
        lake.disturb(0L, -0.2f, 2f)
        lake.disturb(50L, 0.5f)
        assertEquals(0f, lake.drops.single().x, 0f)
        assertEquals(1f, lake.drops.single().depth, 0f)
        lake.advance(Lake.DURATION - 1)
        assertFalse(lake.drops.isEmpty())
        lake.advance(Lake.DURATION)
        assertTrue(lake.drops.isEmpty())
    }

    @Test fun manualTapWinsOverSimultaneousDrizzle() {
        val lake = Lake()
        lake.disturb(250L, 0.5f, strength = 0.6f)
        lake.disturb(260L, 0.9f)
        lake.disturb(270L, 0.1f, strength = 0.6f)
        assertEquals(0.9f, lake.drops.single().x, 0f)
    }

    @Test fun rapidTouchesNeverCreateAnUnboundedQueue() {
        val lake = Lake()
        repeat(1000) { lake.disturb(it * 120L, it / 1000f) }
        assertEquals(Lake.LIMIT, lake.drops.size)
        assertEquals(0.999f, lake.drops.last().x, 0f)
    }

    @Test fun mistOnlyHasNeitherRainNorTapRipples() {
        val mist = JadeMotion(JadeScene.Player, mist = true, water = false)
        mist.touch(0.9f)
        mist.advance(1500L)
        assertTrue(mist.lake.drops.isEmpty())
        val water = JadeMotion(JadeScene.Player, mist = false, water = true)
        water.advance(1500L)
        assertTrue(water.lake.drops.isNotEmpty())
    }
}
