package com.lenomusic.android.playback

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow

enum class UacVersion(val label: String) {
    UAC_1("UAC 1.0"),
    UAC_2("UAC 2.0")
}

data class UacAltSetting(
    val interfaceNumber: Int,
    val altSetting: Int,
    val uacVersion: UacVersion,
    val terminalLink: Int,
    val channels: Int,
    val subslotBytes: Int,
    val bitResolution: Int,
    val outEndpointAddress: Int,
    val outMaxPacketSize: Int,
    val outInterval: Int,
    val syncType: Int,
    val feedbackEndpointAddress: Int = 0,
    val feedbackMaxPacketSize: Int = 0,
    val feedbackInterval: Int = 1,
    val uac1SampleRates: List<Int> = emptyList(),
    val uac1ContinuousMinHz: Int = 0,
    val uac1ContinuousMaxHz: Int = 0
)

data class UacFeatureUnitInfo(
    val unitId: Int,
    val sourceId: Int,
    val hasVolumeControl: Boolean,
    val hasMuteControl: Boolean
)

data class UacVolumeRange(
    val minDb256: Int,
    val maxDb256: Int,
    val resDb256: Int
)

data class UacParsedDevice(
    val uacVersion: UacVersion,
    val audioControlInterface: Int,
    val playbackClockSourceId: Int,
    val allClockSourceIds: List<Int>,
    val featureUnit: UacFeatureUnitInfo?,
    val playbackAltSettings: List<UacAltSetting>,
    val terminalClocks: Map<Int, Int> = emptyMap(),
    val selectors: Map<Int, List<Int>> = emptyMap(),
    val clockControls: Map<Int, Int> = emptyMap()
)

object UacDescriptorParser {
    private const val DESC_INTERFACE = 4
    private const val DESC_ENDPOINT = 5
    private const val DESC_CS_INTERFACE = 36

    private const val CLASS_AUDIO = 1
    private const val SUBCLASS_AUDIOCONTROL = 1
    private const val SUBCLASS_AUDIOSTREAMING = 2
    private const val PROTOCOL_UAC2 = 32

    private const val AC_INPUT_TERMINAL = 2
    private const val AC_FEATURE_UNIT = 6
    private const val AC_CLOCK_SOURCE = 10
    private const val AC_CLOCK_SELECTOR = 11

    private const val AS_GENERAL = 1
    private const val AS_FORMAT_TYPE = 2

    private val STANDARD_RATES = listOf(
        44100, 48000, 88200, 96000, 176400, 192000, 352800, 384000, 705600, 768000
    )

    private data class MutableAlt(
        val intfNum: Int,
        val altSetting: Int,
        val uacVer: UacVersion,
        var terminalLink: Int = 0,
        var isPcm: Boolean = false,
        var channels: Int = 2,
        var subslotBytes: Int = 0,
        var bitResolution: Int = 0,
        var outEpAddr: Int = 0,
        var outMaxPkt: Int = 0,
        var outInterval: Int = 1,
        var syncType: Int = 0,
        var fbEpAddr: Int = 0,
        var fbMaxPkt: Int = 0,
        var fbInterval: Int = 1,
        val uac1Rates: MutableList<Int> = mutableListOf(),
        var uac1MinHz: Int = 0,
        var uac1MaxHz: Int = 0
    )

    fun parse(raw: ByteArray): UacParsedDevice? {
        if (raw.size < 9) return null

        var detectedVersion = UacVersion.UAC_1
        var audioControlIntf = -1
        val clockSourceIds = mutableListOf<Int>()
        val clockControls = mutableMapOf<Int, Int>()
        val clockSelectors = mutableMapOf<Int, List<Int>>()
        val usbInputTerminalClock = mutableMapOf<Int, Int>()
        val usbStreamingTerminalIds = mutableSetOf<Int>()
        val featureUnits = mutableListOf<UacFeatureUnitInfo>()
        val alts = mutableListOf<MutableAlt>()

        var currentIntfClass = -1
        var currentIntfSubClass = -1
        var currentIntfProtocol = 0
        var currentAlt: MutableAlt? = null

        var pos = 0
        while (pos + 2 <= raw.size) {
            val len = raw[pos].toInt() and 0xFF
            if (len < 2 || pos + len > raw.size) break
            val type = raw[pos + 1].toInt() and 0xFF

            when (type) {
                DESC_INTERFACE -> {
                    if (len >= 9) {
                        val intfNum = raw[pos + 2].toInt() and 0xFF
                        val altSetting = raw[pos + 3].toInt() and 0xFF
                        currentIntfClass = raw[pos + 5].toInt() and 0xFF
                        currentIntfSubClass = raw[pos + 6].toInt() and 0xFF
                        currentIntfProtocol = raw[pos + 7].toInt() and 0xFF
                        val ver = if (currentIntfProtocol == PROTOCOL_UAC2) UacVersion.UAC_2 else UacVersion.UAC_1

                        if (currentIntfClass == CLASS_AUDIO && currentIntfSubClass == SUBCLASS_AUDIOCONTROL) {
                            if (audioControlIntf < 0 || ver == UacVersion.UAC_2) {
                                audioControlIntf = intfNum
                                detectedVersion = ver
                            }
                            currentAlt = null
                        } else if (currentIntfClass == CLASS_AUDIO && currentIntfSubClass == SUBCLASS_AUDIOSTREAMING && altSetting > 0) {
                            val alt = MutableAlt(intfNum = intfNum, altSetting = altSetting, uacVer = ver)
                            alts.add(alt)
                            currentAlt = alt
                        } else {
                            currentAlt = null
                        }
                    }
                }

                DESC_ENDPOINT -> {
                    val alt = currentAlt
                    if (len >= 7 && alt != null && currentIntfClass == CLASS_AUDIO && currentIntfSubClass == SUBCLASS_AUDIOSTREAMING) {
                        val epAddr = raw[pos + 2].toInt() and 0xFF
                        val bmAttr = raw[pos + 3].toInt() and 0xFF
                        val rawMaxPkt = u16(raw, pos + 4)
                        val interval = (raw[pos + 6].toInt() and 0xFF).coerceAtLeast(1)
                        val xferType = bmAttr and 0x03
                        if (xferType == 1) {
                            val isIn = (epAddr and 0x80) != 0
                            val usageType = (bmAttr shr 4) and 0x03
                            val syncType = (bmAttr shr 2) and 0x03
                            val mult = ((rawMaxPkt shr 11) and 0x03) + 1
                            val maxPktBytes = (rawMaxPkt and 0x07FF) * mult

                            if (!isIn && alt.outEpAddr == 0) {
                                alt.outEpAddr = epAddr
                                alt.outMaxPkt = maxPktBytes
                                alt.outInterval = interval
                                alt.syncType = syncType
                            } else if (isIn && (usageType == 1 || alt.outEpAddr != 0) && maxPktBytes <= 8) {
                                alt.fbEpAddr = epAddr
                                alt.fbMaxPkt = maxPktBytes
                                alt.fbInterval = interval
                            }
                        }
                    }
                }

                DESC_CS_INTERFACE -> {
                    if (len >= 3 && currentIntfClass == CLASS_AUDIO) {
                        val subtype = raw[pos + 2].toInt() and 0xFF
                        val isUac2 = currentIntfProtocol == PROTOCOL_UAC2

                        when (currentIntfSubClass) {
                            SUBCLASS_AUDIOCONTROL -> when (subtype) {
                                AC_INPUT_TERMINAL -> {
                                    if (len >= 8) {
                                        val termId = raw[pos + 3].toInt() and 0xFF
                                        val termType = u16(raw, pos + 4)
                                        if (termType == 0x0101) {
                                            usbStreamingTerminalIds.add(termId)
                                            if (isUac2 && len >= 9) {
                                                val cSourceId = raw[pos + 7].toInt() and 0xFF
                                                usbInputTerminalClock[termId] = cSourceId
                                            }
                                        }
                                    }
                                }

                                AC_FEATURE_UNIT -> {
                                    if (len >= 7) {
                                        val unitId = raw[pos + 3].toInt() and 0xFF
                                        val sourceId = raw[pos + 4].toInt() and 0xFF
                                        var hasMute = false
                                        var hasVol = false
                                        if (isUac2 && len >= 10) {
                                            val c0 = u32(raw, pos + 5)
                                            val c1 = if (len >= 14) u32(raw, pos + 9) else 0
                                            hasMute = (c0 and 0x03) == 0x03 || (c1 and 0x03) == 0x03
                                            hasVol = ((c0 shr 2) and 0x03) == 0x03 || ((c1 shr 2) and 0x03) == 0x03
                                        } else if (!isUac2 && len >= 7) {
                                            val ctrlSize = raw[pos + 5].toInt() and 0xFF
                                            if (ctrlSize >= 1 && pos + 6 < pos + len) {
                                                val c0 = raw[pos + 6].toInt() and 0xFF
                                                val c1 = if (pos + 6 + ctrlSize < pos + len) {
                                                    raw[pos + 6 + ctrlSize].toInt() and 0xFF
                                                } else 0
                                                hasMute = (c0 and 0x01) != 0 || (c1 and 0x01) != 0
                                                hasVol = (c0 and 0x02) != 0 || (c1 and 0x02) != 0
                                            }
                                        }
                                        featureUnits.add(UacFeatureUnitInfo(unitId, sourceId, hasVol, hasMute))
                                    }
                                }

                                AC_CLOCK_SOURCE -> {
                                    if (isUac2 && len >= 8) {
                                        val clockId = raw[pos + 3].toInt() and 0xFF
                                        clockSourceIds.add(clockId)
                                        clockControls[clockId] = raw[pos + 5].toInt() and 3
                                    }
                                }

                                AC_CLOCK_SELECTOR -> {
                                    if (isUac2 && len >= 6) {
                                        val selId = raw[pos + 3].toInt() and 0xFF
                                        val nrInPins = raw[pos + 4].toInt() and 0xFF
                                        val pins = mutableListOf<Int>()
                                        for (i in 0 until nrInPins) {
                                            if (pos + 5 + i < pos + len - 2) {
                                                pins.add(raw[pos + 5 + i].toInt() and 0xFF)
                                            }
                                        }
                                        clockSelectors[selId] = pins
                                    }
                                }
                            }

                            SUBCLASS_AUDIOSTREAMING -> {
                                val alt = currentAlt
                                if (alt != null) {
                                    when (subtype) {
                                        AS_GENERAL -> {
                                            if (isUac2 && len >= 16) {
                                                alt.terminalLink = raw[pos + 3].toInt() and 0xFF
                                                val formatType = raw[pos + 5].toInt() and 0xFF
                                                val bmFormats = u32(raw, pos + 6)
                                                alt.isPcm = formatType == 1 && (bmFormats and 0x01) != 0
                                                alt.channels = (raw[pos + 10].toInt() and 0xFF).coerceAtLeast(1)
                                            } else if (!isUac2 && len >= 7) {
                                                alt.terminalLink = raw[pos + 3].toInt() and 0xFF
                                                val wFormatTag = u16(raw, pos + 5)
                                                alt.isPcm = wFormatTag == 1
                                            }
                                        }

                                        AS_FORMAT_TYPE -> {
                                            val formatType = if (len >= 4) raw[pos + 3].toInt() and 0xFF else 0
                                            if (formatType == 1) {
                                                if (isUac2 && len >= 6) {
                                                    alt.subslotBytes = raw[pos + 4].toInt() and 0xFF
                                                    alt.bitResolution = raw[pos + 5].toInt() and 0xFF
                                                } else if (!isUac2 && len >= 8) {
                                                    alt.channels = (raw[pos + 4].toInt() and 0xFF).coerceAtLeast(1)
                                                    alt.subslotBytes = raw[pos + 5].toInt() and 0xFF
                                                    alt.bitResolution = raw[pos + 6].toInt() and 0xFF
                                                    val samFreqType = raw[pos + 7].toInt() and 0xFF
                                                    if (samFreqType == 0 && len >= 14) {
                                                        alt.uac1MinHz = u24(raw, pos + 8)
                                                        alt.uac1MaxHz = u24(raw, pos + 11)
                                                    } else {
                                                        for (i in 0 until samFreqType) {
                                                            val off = pos + 8 + i * 3
                                                            if (off + 3 <= pos + len) {
                                                                alt.uac1Rates.add(u24(raw, off))
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            pos += len
        }

        val validPlaybackAlts = alts
            .filter {
                it.isPcm &&
                    it.outEpAddr != 0 &&
                    it.outMaxPkt > 0 &&
                    it.subslotBytes in 2..4 && it.bitResolution in 1..(it.subslotBytes * 8) &&
                    it.channels in 1..2
            }
            .map {
                UacAltSetting(
                    interfaceNumber = it.intfNum,
                    altSetting = it.altSetting,
                    uacVersion = it.uacVer,
                    terminalLink = it.terminalLink,
                    channels = it.channels,
                    subslotBytes = it.subslotBytes,
                    bitResolution = it.bitResolution.coerceIn(16, 32),
                    outEndpointAddress = it.outEpAddr,
                    outMaxPacketSize = it.outMaxPkt,
                    outInterval = it.outInterval,
                    syncType = it.syncType,
                    feedbackEndpointAddress = it.fbEpAddr,
                    feedbackMaxPacketSize = it.fbMaxPkt,
                    feedbackInterval = it.fbInterval,
                    uac1SampleRates = it.uac1Rates.distinct().sorted(),
                    uac1ContinuousMinHz = it.uac1MinHz,
                    uac1ContinuousMaxHz = it.uac1MaxHz
                )
            }

        if (validPlaybackAlts.isEmpty() || audioControlIntf < 0) return null

        val effectiveVer = if (validPlaybackAlts.any { it.uacVersion == UacVersion.UAC_2 }) {
            UacVersion.UAC_2
        } else {
            detectedVersion
        }

        val primaryTerminal = validPlaybackAlts.first().terminalLink
        val rawClockRef = usbInputTerminalClock[primaryTerminal]
            ?: usbInputTerminalClock.values.firstOrNull()
            ?: clockSourceIds.firstOrNull()
            ?: 0

        val resolvedClockId = when {
            rawClockRef in clockSourceIds -> rawClockRef
            rawClockRef in clockSelectors -> {
                clockSelectors[rawClockRef]?.firstOrNull { it in clockSourceIds }
                    ?: clockSourceIds.firstOrNull()
                    ?: rawClockRef
            }
            else -> clockSourceIds.firstOrNull() ?: rawClockRef
        }

        val playbackFu = featureUnits.firstOrNull { it.sourceId == primaryTerminal && it.hasVolumeControl }
            ?: featureUnits.firstOrNull { it.sourceId in usbStreamingTerminalIds && it.hasVolumeControl }
            ?: featureUnits.firstOrNull { it.hasVolumeControl }
            ?: featureUnits.firstOrNull()

        return UacParsedDevice(
            uacVersion = effectiveVer,
            audioControlInterface = audioControlIntf,
            playbackClockSourceId = resolvedClockId,
            allClockSourceIds = clockSourceIds.distinct(),
            featureUnit = playbackFu,
            playbackAltSettings = validPlaybackAlts,
            terminalClocks = usbInputTerminalClock, selectors = clockSelectors, clockControls = clockControls
        )
    }

    fun parseUac2SampleRateRange(buf: ByteArray, length: Int = buf.size): List<Int> {
        if (length !in 2..buf.size) return emptyList()
        val numTriplets = u16(buf, 0)
        val rates = linkedSetOf<Int>()
        for (i in 0 until numTriplets) {
            val off = 2 + i * 12
            if (off + 12 > length) break
            val minHz = u32(buf, off)
            val maxHz = u32(buf, off + 4)
            val resHz = u32(buf, off + 8)
            if (minHz > 0 && maxHz >= minHz && resHz >= 0) {
                if (minHz == maxHz) {
                    rates.add(minHz)
                } else {
                    for (std in STANDARD_RATES) {
                        if (std in minHz..maxHz && (resHz == 0 || (std - minHz) % resHz == 0)) {
                            rates.add(std)
                        }
                    }
                    rates.add(minHz)
                    rates.add(maxHz)
                }
            }
        }
        return rates.filter { it in 8000..768000 }.sorted()
    }

    fun parseUac2VolumeRange(buf: ByteArray, length: Int = buf.size): UacVolumeRange? {
        if (length < 8) return null
        val count = u16(buf, 0)
        if (count < 1) return null
        val min = s16(buf, 2)
        val max = s16(buf, 4)
        val res = u16(buf, 6).coerceAtLeast(1)
        if (min >= max) return null
        return UacVolumeRange(min, max, res)
    }

    fun selectBestAltSetting(
        alts: List<UacAltSetting>,
        desiredBitDepth: Int,
        desiredChannels: Int = 2
    ): UacAltSetting? {
        if (alts.isEmpty()) return null
        val targetBits = desiredBitDepth.coerceIn(16, 32)
        return alts.minWithOrNull(
            compareBy<UacAltSetting>(
                { if (it.channels == desiredChannels) 0 else 1 },
                { if (it.bitResolution >= targetBits) 0 else 1 },
                { -it.bitResolution },
                { if (it.feedbackEndpointAddress != 0) 0 else 1 },
                { -it.outMaxPacketSize }
            )
        )
    }

    fun selectBestSampleRate(supportedRates: List<Int>, sourceSampleRateHz: Int): Int {
        val valid = supportedRates.filter { it > 0 }.distinct().sorted()
        if (valid.isEmpty()) return if (sourceSampleRateHz > 0) sourceSampleRateHz else 48000
        val target = if (sourceSampleRateHz > 0) sourceSampleRateHz else 48000
        if (target in valid) return target
        valid.firstOrNull { it > target && it % target == 0 }?.let { return it }
        valid.firstOrNull { it > target }?.let { return it }
        return valid.minBy { abs(it - target) }
    }

    fun percentToUacDb256(percent: Int, range: UacVolumeRange): Int {
        val p = percent.coerceIn(0, 100)
        if (p <= 0) return -32768
        if (p >= 100) return range.maxDb256
        val floorDb256 = max(range.minDb256, -15360)
        val span = (range.maxDb256 - floorDb256).coerceAtLeast(1)
        val raw = ((p / 100.0) * span).toInt() + floorDb256
        val steps = (raw - range.minDb256) / range.resDb256
        return (range.minDb256 + range.resDb256 * steps).coerceIn(range.minDb256, range.maxDb256)
    }

    fun percentToLinearGain(percent: Int): Float {
        val p = percent.coerceIn(0, 100)
        if (p <= 0) return 0f
        if (p >= 100) return 1f
        val db = (1.0 - p / 100.0) * -54.0
        return 10.0.pow(db / 20.0).toFloat().coerceIn(0f, 1f)
    }

    private fun u16(buf: ByteArray, off: Int): Int =
        (buf[off].toInt() and 0xFF) or ((buf[off + 1].toInt() and 0xFF) shl 8)

    private fun s16(buf: ByteArray, off: Int): Int = u16(buf, off).toShort().toInt()

    private fun u24(buf: ByteArray, off: Int): Int =
        (buf[off].toInt() and 0xFF) or
            ((buf[off + 1].toInt() and 0xFF) shl 8) or
            ((buf[off + 2].toInt() and 0xFF) shl 16)

    private fun u32(buf: ByteArray, off: Int): Int =
        (buf[off].toInt() and 0xFF) or
            ((buf[off + 1].toInt() and 0xFF) shl 8) or
            ((buf[off + 2].toInt() and 0xFF) shl 16) or
            ((buf[off + 3].toInt() and 0xFF) shl 24)
}
