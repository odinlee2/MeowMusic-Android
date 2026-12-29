package com.lenomusic.android.dsp

import kotlinx.serialization.Serializable
import java.util.Locale

@Serializable
enum class PeqFilterType(val code: Int, val apoCode: String, val label: String) {
    PEAK(0, "PK", "Peak"),
    LOW_SHELF(1, "LSC", "Low Shelf"),
    HIGH_SHELF(2, "HSC", "High Shelf"),
    LOW_PASS(3, "LPQ", "Low Pass"),
    HIGH_PASS(4, "HPQ", "High Pass");

    companion object {
        fun fromApoToken(token: String): PeqFilterType? = when (token.uppercase(Locale.ROOT)) {
            "PK", "PEQ", "PEAKING" -> PEAK
            "LS", "LSC", "LOWSHELF" -> LOW_SHELF
            "HS", "HSC", "HIGHSHELF" -> HIGH_SHELF
            "LP", "LPQ", "LOWPASS" -> LOW_PASS
            "HP", "HPQ", "HIGHPASS" -> HIGH_PASS
            else -> null
        }
    }
}

@Serializable
data class PeqBand(
    val id: Int,
    val enabled: Boolean = true,
    val type: PeqFilterType = PeqFilterType.PEAK,
    val freqHz: Double = 1000.0,
    val gainDb: Double = 0.0,
    val q: Double = 1.41
)

@Serializable
data class SavedPeqPreset(
    val id: String,
    val name: String,
    val bands: List<PeqBand>,
    val manualPreampDb: Double = 0.0,
    val isFavorite: Boolean = false,
    val isBuiltIn: Boolean = false
)

@Serializable
data class SavedImpulseItem(
    val id: String,
    val name: String,
    val filePath: String,
    val originalSampleRateHz: Int,
    val channels: Int,
    val frameCount: Int,
    val bitsPerSample: Int,
    val isFavorite: Boolean = false
) {
    val channelLayoutLabel: String
        get() = when (channels) {
            1 -> "Mono (1ch)"
            2 -> "Stereo (2ch)"
            4 -> "True Stereo (4ch)"
            else -> "${channels}ch"
        }
}

@Serializable
data class DspSettings(
    val bitPerfectBypass: Boolean = true,
    val peqEnabled: Boolean = false,
    val peqAutoPreamp: Boolean = true,
    val peqManualPreampDb: Double = 0.0,
    val peqBands: List<PeqBand> = defaultTenBandPeq(),
    val activePeqPresetId: String = "flat_10",
    val convolverEnabled: Boolean = false,
    val convolverWetMix: Double = 1.0,
    val activeImpulseId: String = "",
    val tpdfDitherEnabled: Boolean = true
) {
    val isAnyDspRequested: Boolean
        get() = !bitPerfectBypass && (peqEnabled || (convolverEnabled && activeImpulseId.isNotBlank()))

    companion object {
        fun defaultTenBandPeq(): List<PeqBand> = listOf(
            PeqBand(1, true, PeqFilterType.LOW_SHELF, 32.0, 0.0, 0.71),
            PeqBand(2, true, PeqFilterType.PEAK, 64.0, 0.0, 1.41),
            PeqBand(3, true, PeqFilterType.PEAK, 125.0, 0.0, 1.41),
            PeqBand(4, true, PeqFilterType.PEAK, 250.0, 0.0, 1.41),
            PeqBand(5, true, PeqFilterType.PEAK, 500.0, 0.0, 1.41),
            PeqBand(6, true, PeqFilterType.PEAK, 1000.0, 0.0, 1.41),
            PeqBand(7, true, PeqFilterType.PEAK, 2000.0, 0.0, 1.41),
            PeqBand(8, true, PeqFilterType.PEAK, 4000.0, 0.0, 1.41),
            PeqBand(9, true, PeqFilterType.PEAK, 8000.0, 0.0, 1.41),
            PeqBand(10, true, PeqFilterType.HIGH_SHELF, 16000.0, 0.0, 0.71)
        )

        fun builtInPresets(): List<SavedPeqPreset> = listOf(
            SavedPeqPreset(
                id = "flat_10",
                name = "平直参考 (10 段)",
                bands = defaultTenBandPeq(),
                manualPreampDb = 0.0,
                isFavorite = false,
                isBuiltIn = true
            ),
            SavedPeqPreset(
                id = "harman_iem_2019",
                name = "哈曼 2019 耳塞参考",
                bands = listOf(
                    PeqBand(1, true, PeqFilterType.LOW_SHELF, 105.0, 3.5, 0.71),
                    PeqBand(2, true, PeqFilterType.PEAK, 210.0, -1.5, 1.2),
                    PeqBand(3, true, PeqFilterType.PEAK, 600.0, 0.4, 1.41),
                    PeqBand(4, true, PeqFilterType.PEAK, 1500.0, 0.8, 1.6),
                    PeqBand(5, true, PeqFilterType.PEAK, 3000.0, 2.2, 1.8),
                    PeqBand(6, true, PeqFilterType.PEAK, 5500.0, -1.2, 2.5),
                    PeqBand(7, true, PeqFilterType.PEAK, 8000.0, -1.5, 3.0),
                    PeqBand(8, true, PeqFilterType.HIGH_SHELF, 10000.0, 1.2, 0.71),
                    PeqBand(9, false, PeqFilterType.PEAK, 12000.0, 0.0, 1.41),
                    PeqBand(10, false, PeqFilterType.PEAK, 16000.0, 0.0, 1.41)
                ),
                manualPreampDb = 0.0,
                isFavorite = false,
                isBuiltIn = true
            ),
            SavedPeqPreset(
                id = "warm_analog",
                name = "温润人声 · 模拟韵味",
                bands = listOf(
                    PeqBand(1, true, PeqFilterType.LOW_SHELF, 90.0, 2.5, 0.71),
                    PeqBand(2, true, PeqFilterType.PEAK, 250.0, 1.2, 1.1),
                    PeqBand(3, true, PeqFilterType.PEAK, 1200.0, 1.0, 1.3),
                    PeqBand(4, true, PeqFilterType.PEAK, 2800.0, 1.4, 1.6),
                    PeqBand(5, true, PeqFilterType.PEAK, 6500.0, -1.8, 2.2),
                    PeqBand(6, true, PeqFilterType.HIGH_SHELF, 12000.0, -1.0, 0.71),
                    PeqBand(7, false, PeqFilterType.PEAK, 500.0, 0.0, 1.41),
                    PeqBand(8, false, PeqFilterType.PEAK, 4000.0, 0.0, 1.41),
                    PeqBand(9, false, PeqFilterType.PEAK, 8000.0, 0.0, 1.41),
                    PeqBand(10, false, PeqFilterType.PEAK, 16000.0, 0.0, 1.41)
                ),
                manualPreampDb = 0.0,
                isFavorite = false,
                isBuiltIn = true
            )
        )
    }
}
