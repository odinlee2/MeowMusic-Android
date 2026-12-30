package com.lenomusic.android

import com.lenomusic.android.playback.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class UsbNegotiationTest {
    private val alt = UacAltSetting(1, 1, UacVersion.UAC_2, 4, 2, 3, 24, 1, 384, 1, 1)

    @Test fun readsBothWireFormatsAndRejectsShortOrInvalidTransfers() {
        assertEquals(44100, UsbNegotiation.decodeRate(byteArrayOf(68, -84, 0), 3))
        assertEquals(192000, UsbNegotiation.decodeRate(byteArrayOf(0, -18, 2, 0), 4))
        for (n in listOf(-1, 0, 3, 4, 5)) assertNull(UsbNegotiation.decodeRate(ByteArray(4), n))
        assertNull(UsbNegotiation.decodeRate(byteArrayOf(68, -84, 0, 0), 3))
    }

    @Test fun failedWriteCanUseMatchingReadOnlyClockButMismatchNeverStarts() {
        for (profile in UsbProfile.entries) {
            assertFalse(UsbNegotiation.accepts(profile, 96000, 48000, true))
            assertFalse(UsbNegotiation.accepts(profile, 96000, null, false))
        }
        assertTrue(UsbNegotiation.accepts(UsbProfile.VERIFIED, 44100, 44100, false))
        assertFalse(UsbNegotiation.accepts(UsbProfile.VERIFIED, 44100, null, true))
        assertTrue(UsbNegotiation.accepts(UsbProfile.AUTO, 44100, null, true))
        assertFalse(UsbNegotiation.accepts(UsbProfile.SYSTEM, 44100, 44100, true))
    }

    @Test fun descriptorWithTwoClocksUsesSelectedPinAndDetectsInvalidRoutes() {
        val bytes = byteArrayOf(
            9,4,0,0,0,1,1,32,0,
            8,36,10,10,1,1,0,0,
            8,36,10,11,1,3,0,0,
            9,36,11,12,2,10,11,3,0,
            17,36,2,4,1,1,0,12,2,3,0,0,0,0,0,0,0,
            9,4,1,1,1,1,2,32,0,
            16,36,1,4,0,1,1,0,0,0,2,3,0,0,0,0,
            6,36,2,1,3,24,
            7,5,1,5,-128,1,1
        )
        val device = checkNotNull(UacDescriptorParser.parse(bytes))
        assertEquals(alt, device.playbackAltSettings.single())
        assertEquals(12, device.terminalClocks[4])
        assertEquals(1, device.clockControls[10])
        assertEquals(3, device.clockControls[11])
        assertEquals(11, UsbNegotiation.clock(device, 12) { 2 })
        assertEquals(0, UsbNegotiation.clock(device, 12) { 0 })
        assertEquals(0, UsbNegotiation.clock(device.copy(selectors = mapOf(12 to listOf(12))), 12) { 1 })
    }

    @Test fun alternateInterfacesKeepChannelsAndRespectUac1RateLists() {
        val low = alt.copy(altSetting = 2, bitResolution = 16)
        val fixed = low.copy(uacVersion = UacVersion.UAC_1, uac1SampleRates = listOf(48000))
        val options = listOf(low, fixed, alt.copy(channels = 1), alt)
        assertEquals(listOf(alt, low), UsbNegotiation.candidates(options, 96000, 24, 2))
        assertTrue(UsbNegotiation.candidates(options, 48000, 16, 2).contains(fixed))
        assertTrue(UsbNegotiation.candidates(options, 48000, 16, 6).isEmpty())
    }

    @Test fun failureRetriesAlternateThenStopsAndNeverLoopsForever() {
        val options = (1..10).map { alt.copy(altSetting = it) }
        val attempts = mutableListOf<Int>()
        val result = UsbNegotiation.firstWorking(options) {
            attempts.add(it.altSetting)
            it.altSetting == 2
        }
        assertEquals(options[1], result)
        assertEquals(listOf(1, 2), attempts)
        attempts.clear()
        assertNull(UsbNegotiation.firstWorking(options) { attempts.add(it.altSetting); false })
        assertEquals(listOf(1, 2, 3, 4), attempts)
    }

    @Test fun continuousAndDiscreteRangesRespectBounds() {
        val data = ByteBuffer.allocate(14).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(1).putInt(44100).putInt(96000).putInt(0).array()
        val rates = UacDescriptorParser.parseUac2SampleRateRange(data)
        assertEquals(listOf(44100,48000,88200,96000), rates)
        assertTrue(UacDescriptorParser.parseUac2SampleRateRange(data, 13).isEmpty())
        assertTrue(UacDescriptorParser.parseUac2SampleRateRange(data, 999).isEmpty())
    }

    @Test fun reportDoesNotLeakImpulseNameOrPretendThatRequestedMeansMeasured() {
        val model = DacInfo.modelKey(0x1a, 0xbeef)
        assertEquals("001A:BEEF", model)
        val info = DacInfo(model, "test", requested = 192000)
        val report = info.report(AudioPathSnapshot(dspActiveIrName = "PRIVATE.wav"), "test", 36)
        assertTrue(report.contains("未验证"))
        assertFalse(report.contains("PRIVATE"))
        assertTrue(info.copy(measured = 44100).verification.contains("未匹配"))
    }
}
