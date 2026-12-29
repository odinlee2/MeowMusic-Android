package com.lenomusic.android.dsp

import java.util.Locale

data class ParsedAutoEqProfile(
    val preampDb: Double,
    val bands: List<PeqBand>
)

object AutoEqParser {
    private val preampRegex = Regex("""(?i)^\s*Preamp\s*:\s*([+-]?\d+(?:\.\d+)?)\s*(?:dB)?""")
    private val filterRegex = Regex(
        """(?i)^\s*Filter\s+\d+\s*:\s*(ON|OFF)\s+([A-Z]+)\s+Fc\s+(\d+(?:\.\d+)?)\s*(?:Hz)?(?:\s+Gain\s+([+-]?\d+(?:\.\d+)?)\s*(?:dB)?)?(?:\s+Q\s+(\d+(?:\.\d+)?))?"""
    )

    fun parse(text: String): ParsedAutoEqProfile {
        var preampDb = 0.0
        val bands = mutableListOf<PeqBand>()
        var nextId = 1

        text.lineSequence().forEach { rawLine ->
            val line = rawLine.substringBefore('#').trim()
            if (line.isEmpty()) return@forEach

            val preampMatch = preampRegex.find(line)
            if (preampMatch != null) {
                preampDb = preampMatch.groupValues[1].toDoubleOrNull()?.coerceIn(-24.0, 12.0) ?: 0.0
                return@forEach
            }

            val filterMatch = filterRegex.find(line)
            if (filterMatch != null && bands.size < 16) {
                val enabled = filterMatch.groupValues[1].equals("ON", ignoreCase = true)
                val type = PeqFilterType.fromApoToken(filterMatch.groupValues[2]) ?: return@forEach
                val freq = filterMatch.groupValues[3].toDoubleOrNull()?.coerceIn(10.0, 24000.0) ?: return@forEach
                val gain = filterMatch.groupValues[4].toDoubleOrNull()?.coerceIn(-24.0, 24.0) ?: 0.0
                val q = filterMatch.groupValues[5].toDoubleOrNull()?.coerceIn(0.1, 30.0) ?: 0.707
                bands.add(
                    PeqBand(
                        id = nextId++,
                        enabled = enabled,
                        type = type,
                        freqHz = freq,
                        gainDb = gain,
                        q = q
                    )
                )
            }
        }
        return ParsedAutoEqProfile(preampDb = preampDb, bands = bands)
    }

    fun serialize(preampDb: Double, bands: List<PeqBand>): String {
        val sb = StringBuilder()
        sb.append(String.format(Locale.US, "Preamp: %.2f dB", preampDb)).append('\n')
        bands.take(16).forEachIndexed { idx, band ->
            val state = if (band.enabled) "ON" else "OFF"
            val freqStr = if (band.freqHz % 1.0 == 0.0) {
                band.freqHz.toInt().toString()
            } else {
                String.format(Locale.US, "%.1f", band.freqHz)
            }
            if (band.type == PeqFilterType.LOW_PASS || band.type == PeqFilterType.HIGH_PASS) {
                sb.append(
                    String.format(
                        Locale.US,
                        "Filter %d: %s %s Fc %s Hz Q %.3f",
                        idx + 1,
                        state,
                        band.type.apoCode,
                        freqStr,
                        band.q
                    )
                ).append('\n')
            } else {
                sb.append(
                    String.format(
                        Locale.US,
                        "Filter %d: %s %s Fc %s Hz Gain %.2f dB Q %.3f",
                        idx + 1,
                        state,
                        band.type.apoCode,
                        freqStr,
                        band.gainDb,
                        band.q
                    )
                ).append('\n')
            }
        }
        return sb.toString()
    }
}
