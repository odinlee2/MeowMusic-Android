package com.lenomusic.android.dsp

import com.lenomusic.android.playback.UacDescriptorParser
import com.lenomusic.android.playback.UacVolumeRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SchemeBAndDspTest {

    @Test
    fun autoEqParserRoundTripPreservesPreampAndBands() {
        val sample = """
            # iBasso Jr. Macaron + IEM AutoEq
            Preamp: -4.2 dB
            Filter 1: ON LSC Fc 105 Hz Gain 3.5 dB Q 0.71
            Filter 2: ON PK Fc 210 Hz Gain -1.5 dB Q 1.20
            Filter 3: OFF HSC Fc 10000 Hz Gain 1.2 dB Q 0.71
            Filter 4: ON HPQ Fc 25 Hz Q 0.707
        """.trimIndent()

        val parsed = AutoEqParser.parse(sample)
        assertEquals(-4.2, parsed.preampDb, 0.001)
        assertEquals(4, parsed.bands.size)
        assertEquals(PeqFilterType.LOW_SHELF, parsed.bands[0].type)
        assertEquals(105.0, parsed.bands[0].freqHz, 0.001)
        assertEquals(3.5, parsed.bands[0].gainDb, 0.001)
        assertEquals(false, parsed.bands[2].enabled)
        assertEquals(PeqFilterType.HIGH_PASS, parsed.bands[3].type)

        val serialized = AutoEqParser.serialize(parsed.preampDb, parsed.bands)
        val reparsed = AutoEqParser.parse(serialized)
        assertEquals(parsed.preampDb, reparsed.preampDb, 0.01)
        assertEquals(parsed.bands.size, reparsed.bands.size)
        assertEquals(parsed.bands[1].freqHz, reparsed.bands[1].freqHz, 0.1)
    }

    @Test
    fun wavIrParserDecodes16BitStereoWav() {
        val frames = 4
        val channels = 2
        val sampleRate = 48000
        val dataSize = frames * channels * 2
        val buf = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(36 + dataSize)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16)
        buf.putShort(1) // PCM
        buf.putShort(channels.toShort())
        buf.putInt(sampleRate)
        buf.putInt(sampleRate * channels * 2)
        buf.putShort((channels * 2).toShort())
        buf.putShort(16)
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(dataSize)
        // Impulse at frame 0: [16384, -16384], then zeros
        buf.putShort(16384)
        buf.putShort(-16384)
        repeat((frames - 1) * channels) { buf.putShort(0) }

        val decoded = WavIrParser.parse(buf.array())
        assertNotNull(decoded)
        assertEquals(48000, decoded!!.sampleRateHz)
        assertEquals(2, decoded.channels)
        assertEquals(16, decoded.bitsPerSample)
        assertEquals(4, decoded.frameCount)
        assertEquals(0.5, decoded.interleavedSamples[0], 0.001)
        assertEquals(-0.5, decoded.interleavedSamples[1], 0.001)
    }

    @Test
    fun uacDescriptorParserSelectsExactAndIntegerMultipleRatesAndVolume() {
        val rates = listOf(44100, 48000, 88200, 96000, 176400, 192000, 384000)
        assertEquals(44100, UacDescriptorParser.selectBestSampleRate(rates, 44100))
        assertEquals(192000, UacDescriptorParser.selectBestSampleRate(rates, 192000))
        assertEquals(96000, UacDescriptorParser.selectBestSampleRate(listOf(96000, 192000), 48000))

        val range = UacVolumeRange(minDb256 = -16384, maxDb256 = 0, resDb256 = 256)
        assertEquals(-32768, UacDescriptorParser.percentToUacDb256(0, range))
        assertEquals(0, UacDescriptorParser.percentToUacDb256(100, range))
        val mid = UacDescriptorParser.percentToUacDb256(50, range)
        assertTrue(mid in range.minDb256..range.maxDb256)
    }
}
