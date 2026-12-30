package com.lenomusic.android.playback

import java.util.Locale

enum class UsbProfile(val label: String, val hint: String) {
    AUTO("自动", "优先独占。写入成功但无法回读时标为未验证，回读不符则切换系统输出。"),
    VERIFIED("严格回读", "仅在设备回读与音源采样率一致时独占，否则切换系统输出。"),
    SYSTEM("系统", "此型号交给 Android 管理，适合独占不稳定或通话后无法识别的设备。")
}

data class DacInfo(
    val model: String = "",
    val name: String = "",
    val profile: UsbProfile = UsbProfile.AUTO,
    val version: String = "",
    val formats: List<String> = emptyList(),
    val clock: String = "",
    val rates: List<Int> = emptyList(),
    val requested: Int = 0,
    val measured: Int? = null,
    val selected: String = "",
    val failure: String = ""
) {
    val verification: String get() = when {
        requested <= 0 -> "尚未协商"
        measured == null -> "请求 $requested Hz · 未验证"
        measured != requested -> "请求 $requested Hz · 回读 $measured Hz，未匹配"
        else -> "已回读 $measured Hz"
    }

    fun report(path: AudioPathSnapshot, appVersion: String, api: Int) = buildString {
        appendLine("MeowMusic $appVersion · Android API $api")
        appendLine("USB ${name.ifBlank { path.usbDeviceName.ifBlank { "未连接" } }} $model $version")
        appendLine("型号档案 ${profile.label} · 全局独占 ${if (path.bypassEnabled) "开" else "关"}")
        appendLine("输出 ${path.outputMode.label}")
        appendLine("音源 ${path.sourceSpecLabel} · ${path.sourceChannelCount} 声道")
        appendLine("时钟 ${clock.ifBlank { "未知" }}")
        appendLine("设备报告的采样率 Hz  ${rates.joinToString().ifBlank { "未知" }}")
        formats.forEach { appendLine(it) }
        val negotiated = path.negotiatedSampleRateHz.takeIf { it > 0 }?.let { "$it Hz" } ?: "未知"
        appendLine("系统或驱动协商值  $negotiated")
        appendLine("最近协商 $verification $selected")
        appendLine("反馈锁定 ${path.usbAsyncFeedbackLocked} · ${path.usbAsyncFeedbackHz} Hz")
        appendLine("DSP ${path.dspActive} · 音量控制 ${path.usbVolumeControlLabel.ifBlank { "系统" }}")
        if (failure.isNotBlank()) appendLine("独占失败 $failure")
        append(path.diagnosticMessage)
    }

    companion object {
        fun modelKey(vid: Int, pid: Int) = String.format(Locale.ROOT, "%04X:%04X", vid, pid)
    }
}

internal object UsbNegotiation {
    // Bound retries for devices exposing many duplicate alternate settings.
    fun firstWorking(options: List<UacAltSetting>, tryStart: (UacAltSetting) -> Boolean): UacAltSetting? =
        options.take(4).firstOrNull(tryStart)

    fun clock(device: UacParsedDevice, terminalClock: Int, readPin: (Int) -> Int): Int {
        var id = terminalClock
        val visited = mutableSetOf<Int>()
        while (id !in device.allClockSourceIds) {
            if (!visited.add(id)) return 0
            val pins = device.selectors[id] ?: return 0
            id = pins.singleOrNull() ?: pins.getOrNull(readPin(id) - 1) ?: return 0
        }
        return id
    }

    fun decodeRate(data: ByteArray, length: Int): Int? {
        if (length != data.size || length !in 3..4) return null
        val rate = data.indices.fold(0) { value, i ->
            value or ((data[i].toInt() and 255) shl (8 * i))
        }
        return rate.takeIf { it in 8000..768000 }
    }

    fun accepts(profile: UsbProfile, requested: Int, measured: Int?, wrote: Boolean): Boolean {
        if (profile == UsbProfile.SYSTEM || requested <= 0) return false
        return if (measured != null) measured == requested else wrote && profile == UsbProfile.AUTO
    }

    fun candidates(alts: List<UacAltSetting>, rate: Int, bits: Int, channels: Int): List<UacAltSetting> =
        alts.filter { alt ->
            (alt.channels == channels || (channels == 1 && alt.channels == 2)) && when {
                alt.uacVersion == UacVersion.UAC_2 -> true
                alt.uac1SampleRates.isNotEmpty() -> rate in alt.uac1SampleRates
                alt.uac1ContinuousMinHz > 0 -> rate in alt.uac1ContinuousMinHz..alt.uac1ContinuousMaxHz
                else -> true
            }
        }.sortedWith(compareBy<UacAltSetting>(
            { it.channels != channels }, { it.bitResolution < bits }, { -it.bitResolution }, { it.feedbackEndpointAddress == 0 }, { -it.outMaxPacketSize }
        ))

    fun describe(alt: UacAltSetting): String {
        val sync = when (alt.syncType) {
            1 -> "异步"
            2 -> "自适应"
            3 -> "同步"
            else -> "未指定同步方式"
        }
        return "IF ${alt.interfaceNumber}/${alt.altSetting} · ${alt.channels} 声道 · ${alt.bitResolution} bit" +
            "（${alt.subslotBytes * 8} 位槽） · $sync" + if (alt.feedbackEndpointAddress != 0) " · 显式反馈" else ""
    }
}
