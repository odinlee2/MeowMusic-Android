package com.lenomusic.android

import com.lenomusic.android.playback.AudioPathSnapshot
import com.lenomusic.android.playback.BitPerfectMatcher
import com.lenomusic.android.playback.MixerCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class BitPerfectMatcherTest {

    @Test
    fun prefersBitPerfectExactSampleRateAndBitDepthForMacaron() {
        val macaronCandidates = listOf(
            MixerCandidate(0, 48_000, 16, isBitPerfect = false),
            MixerCandidate(1, 44_100, 16, isBitPerfect = true),
            MixerCandidate(2, 44_100, 24, isBitPerfect = true),
            MixerCandidate(3, 96_000, 24, isBitPerfect = true),
            MixerCandidate(4, 192_000, 32, isBitPerfect = true),
            MixerCandidate(5, 384_000, 32, isBitPerfect = true)
        )

        val picked44 = BitPerfectMatcher.selectBest(macaronCandidates, 44_100, 16)
        assertNotNull(picked44)
        assertEquals(1, picked44!!.index)

        val picked96 = BitPerfectMatcher.selectBest(macaronCandidates, 96_000, 24)
        assertNotNull(picked96)
        assertEquals(3, picked96!!.index)

        // When 88.2kHz is absent, prefer integer multiple (176.4/none -> nearest higher 96kHz) over downsampling to 48kHz
        val picked88 = BitPerfectMatcher.selectBest(macaronCandidates, 88_200, 24)
        assertNotNull(picked88)
        assertEquals(3, picked88!!.index)
    }

    @Test
    fun formatsKhzCleanly() {
        assertEquals("44.1 kHz", AudioPathSnapshot.formatKhz(44_100))
        assertEquals("96 kHz", AudioPathSnapshot.formatKhz(96_000))
        assertEquals("384 kHz", AudioPathSnapshot.formatKhz(384_000))
    }

    @Test
    fun convertsVolumePercentAndStreamIndicesAccurately() {
        assertEquals(0, AudioPathSnapshot.percentToStreamIndex(0, 15))
        assertEquals(15, AudioPathSnapshot.percentToStreamIndex(100, 15))
        assertEquals(4, AudioPathSnapshot.percentToStreamIndex(25, 15))
        assertEquals(27, AudioPathSnapshot.streamIndexToPercent(4, 15))
        assertEquals("USB 小尾巴 · iBasso Macaron", AudioPathSnapshot.routeDisplayName("usb:iBasso Macaron"))
    }
}
