package com.lenomusic.android.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.roundToInt

enum class AudioOutputMode(val label: String) {
    BIT_PERFECT_USB("USB Bit-Perfect 直通（已绕过 SRC）"),
    HIRES_MATCHED_USB("USB 高精直出（HAL 未开放 Bit-Perfect）"),
    HIRES_FLOAT_PIPELINE("高精 32-bit 浮点直出"),
    SYSTEM_MIXER("Android 系统标准混音")
}

data class AudioPathSnapshot(
    val bypassEnabled: Boolean = true,
    val fixedDigitalVolume: Boolean = false,
    val rememberDeviceVolume: Boolean = true,
    val activeRouteKey: String = "speaker",
    val activeRouteLabel: String = "本机扬声器",
    val currentVolumePercent: Int = 50,
    val usbConnected: Boolean = false,
    val usbDeviceName: String = "",
    val usbSupportedSampleRates: List<Int> = emptyList(),
    val halExposesBitPerfect: Boolean = false,
    val sourceCodec: String = "",
    val sourceSampleRateHz: Int = 0,
    val sourceBitDepth: Int = 0,
    val sourceChannelCount: Int = 2,
    val negotiatedSampleRateHz: Int = 0,
    val negotiatedEncodingLabel: String = "",
    val outputMode: AudioOutputMode = AudioOutputMode.HIRES_FLOAT_PIPELINE,
    val diagnosticMessage: String = "未检测到 USB 小尾巴，当前走 32-bit 零重采样高精管线"
) {
    val sourceSpecLabel: String
        get() {
            if (sourceSampleRateHz <= 0) return sourceCodec.ifBlank { "待播放" }
            val khz = formatKhz(sourceSampleRateHz)
            val bits = if (sourceBitDepth > 0) " / ${sourceBitDepth}-bit" else ""
            return buildString {
                if (sourceCodec.isNotBlank()) append("$sourceCodec · ")
                append("$khz$bits")
            }
        }

    companion object {
        fun formatKhz(hz: Int): String {
            if (hz <= 0) return "-- kHz"
            return if (hz % 1000 == 0) {
                "${hz / 1000} kHz"
            } else {
                "%.1f kHz".format(hz / 1000.0)
            }
        }

        fun percentToStreamIndex(percent: Int, maxIndex: Int): Int {
            if (maxIndex <= 0) return 0
            return ((percent.coerceIn(0, 100) / 100.0) * maxIndex).roundToInt().coerceIn(0, maxIndex)
        }

        fun streamIndexToPercent(index: Int, maxIndex: Int): Int {
            if (maxIndex <= 0) return 0
            return ((index.coerceIn(0, maxIndex) * 100.0) / maxIndex).roundToInt().coerceIn(0, 100)
        }

        fun routeDisplayName(routeKey: String): String = when {
            routeKey.startsWith("usb:") -> "USB 小尾巴 · ${routeKey.removePrefix("usb:")}"
            routeKey == "bluetooth" -> "蓝牙音频设备"
            routeKey == "wired" -> "有线耳机"
            else -> "本机扬声器"
        }
    }
}

/**
 * Pure selection logic for Android 14+ AudioMixerAttributes (testable without Android framework).
 */
data class MixerCandidate(
    val index: Int,
    val sampleRateHz: Int,
    val bitDepth: Int,
    val isBitPerfect: Boolean
)

object BitPerfectMatcher {
    fun selectBest(
        candidates: List<MixerCandidate>,
        sourceSampleRateHz: Int,
        sourceBitDepth: Int
    ): MixerCandidate? {
        if (candidates.isEmpty()) return null
        val targetRate = if (sourceSampleRateHz > 0) sourceSampleRateHz else 44_100
        val targetBits = if (sourceBitDepth > 0) sourceBitDepth else 16

        fun rateTier(rate: Int): Int = when {
            rate == targetRate -> 0
            targetRate > 0 && rate > targetRate && rate % targetRate == 0 -> 1
            rate > targetRate -> 2
            else -> 3
        }

        fun bitTier(bits: Int): Int = when {
            bits == targetBits -> 0
            bits > targetBits -> 1
            else -> 2
        }

        return candidates.minWithOrNull(
            compareBy<MixerCandidate>(
                { if (it.isBitPerfect) 0 else 1 },
                { rateTier(it.sampleRateHz) },
                { kotlin.math.abs(it.sampleRateHz - targetRate) },
                { bitTier(it.bitDepth) },
                { -it.bitDepth }
            )
        )
    }
}

/**
 * Manages USB DAC detection, Android 14+ Bit-Perfect USB audio mixer negotiation,
 * and per-device media volume memory (auto-restores saved volume on dongle plug-in with ear-protection cap).
 */
class UsbHiResAudioManager(private val context: Context) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val mediaAudioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    private val _snapshot = MutableStateFlow(AudioPathSnapshot())
    val snapshot: StateFlow<AudioPathSnapshot> = _snapshot.asStateFlow()

    @Volatile
    private var activeUsbDevice: AudioDeviceInfo? = null
    @Volatile
    private var activeRouteKey: String = "speaker"
    @Volatile
    private var bypassEnabled: Boolean = true
    @Volatile
    private var fixedDigitalVolume: Boolean = false
    @Volatile
    private var rememberDeviceVolume: Boolean = true
    @Volatile
    private var savedDeviceVolumes: Map<String, Int> = emptyMap()
    @Volatile
    private var suppressVolumeSaveUntilMs: Long = 0L

    @Volatile
    private var lastSourceCodec: String = ""
    @Volatile
    private var lastSourceRate: Int = 0
    @Volatile
    private var lastSourceBits: Int = 0
    @Volatile
    private var lastSourceChannels: Int = 2

    private var pendingRestoreRunnable: Runnable? = null

    var onPreferredDeviceChanged: ((AudioDeviceInfo?) -> Unit)? = null
    var onSaveDeviceVolume: ((routeKey: String, volumePercent: Int) -> Unit)? = null
    var onVolumeRestoredNotice: ((message: String) -> Unit)? = null

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshUsbDeviceAndNegotiate(allowVolumeRestore = true)
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refreshUsbDeviceAndNegotiate(allowVolumeRestore = true)
        }
    }

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != ACTION_VOLUME_CHANGED) return
            val stream = intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1)
            if (stream != AudioManager.STREAM_MUSIC) return
            val pct = readCurrentSystemVolumePercent()
            _snapshot.update { it.copy(currentVolumePercent = pct) }
            if (rememberDeviceVolume && System.currentTimeMillis() >= suppressVolumeSaveUntilMs) {
                val key = activeRouteKey
                savedDeviceVolumes = savedDeviceVolumes + (key to pct)
                onSaveDeviceVolume?.invoke(key, pct)
            }
        }
    }

    init {
        audioManager.registerAudioDeviceCallback(deviceCallback, mainHandler)
        val filter = IntentFilter(ACTION_VOLUME_CHANGED)
        ContextCompat.registerReceiver(context, volumeReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
        refreshUsbDeviceAndNegotiate(allowVolumeRestore = false)
    }

    @Volatile
    private var preferencesInitialized: Boolean = false

    fun updatePreferences(
        bypass: Boolean,
        fixedVolume: Boolean,
        rememberVolume: Boolean,
        deviceVolumes: Map<String, Int>
    ) {
        val prevBypass = bypassEnabled
        val prevFixed = fixedDigitalVolume
        val firstInit = !preferencesInitialized
        preferencesInitialized = true

        bypassEnabled = bypass
        fixedDigitalVolume = fixedVolume
        rememberDeviceVolume = rememberVolume
        savedDeviceVolumes = deviceVolumes

        if (prevBypass && !bypass) {
            clearBitPerfectOnCurrentDevice()
        }

        // Only renegotiate USB audio mixer / preferred device when bypass/fixedVolume changes or on first init.
        // Volume memory updates must NOT re-trigger setPreferredAudioDevice or mixer renegotiation!
        if (firstInit || prevBypass != bypass || prevFixed != fixedVolume) {
            runOnMain { refreshUsbDeviceAndNegotiate(allowVolumeRestore = false) }
        } else {
            _snapshot.update { it.copy(rememberDeviceVolume = rememberVolume) }
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    fun setCurrentDeviceVolumePercent(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        applySystemVolumePercent(clamped, showUi = false)
        val key = activeRouteKey
        _snapshot.update { it.copy(currentVolumePercent = clamped) }
        if (rememberDeviceVolume) {
            savedDeviceVolumes = savedDeviceVolumes + (key to clamped)
            onSaveDeviceVolume?.invoke(key, clamped)
        }
    }

    fun onTrackFormatDetected(
        codecLabel: String,
        sampleRateHz: Int,
        bitDepth: Int,
        channelCount: Int
    ) {
        lastSourceCodec = codecLabel
        lastSourceRate = sampleRateHz
        lastSourceBits = bitDepth
        lastSourceChannels = channelCount
        refreshUsbDeviceAndNegotiate(allowVolumeRestore = false)
    }

    fun currentUsbDevice(): AudioDeviceInfo? = activeUsbDevice

    private fun readCurrentSystemVolumePercent(): Int {
        val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        return AudioPathSnapshot.streamIndexToPercent(cur, max)
    }

    private fun applySystemVolumePercent(percent: Int, showUi: Boolean = false) {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val idx = AudioPathSnapshot.percentToStreamIndex(percent, max)
        suppressVolumeSaveUntilMs = System.currentTimeMillis() + 900L
        val flags = if (showUi) AudioManager.FLAG_SHOW_UI else 0
        runCatching {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, idx, flags)
        }
    }

    private fun detectActiveRoute(usb: AudioDeviceInfo?): Pair<String, String> {
        if (usb != null) {
            val name = usb.productName?.toString()?.trim().orEmpty().ifBlank { "USB Audio DAC" }
            return "usb:$name" to "USB 小尾巴 · $name"
        }
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val bt = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER
        }
        if (bt != null) return "bluetooth" to "蓝牙音频设备"
        val wired = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET
        }
        if (wired != null) return "wired" to "有线耳机"
        return "speaker" to "本机扬声器"
    }

    private fun scheduleVolumeRestoreIfNeeded(newRouteKey: String, newRouteLabel: String, isUsb: Boolean) {
        if (!rememberDeviceVolume) return
        pendingRestoreRunnable?.let { mainHandler.removeCallbacks(it) }
        val runnable = Runnable {
            val saved = savedDeviceVolumes[newRouteKey]
            val currentPct = readCurrentSystemVolumePercent()
            if (saved != null) {
                applySystemVolumePercent(saved, showUi = false)
                _snapshot.update { it.copy(currentVolumePercent = saved) }
                onVolumeRestoredNotice?.invoke("已恢复「$newRouteLabel」记忆音量：$saved%")
            } else if (isUsb && currentPct > SAFE_FIRST_USB_VOLUME_PCT) {
                // First time seeing this USB DAC: protect ears from sudden blast
                applySystemVolumePercent(SAFE_FIRST_USB_VOLUME_PCT, showUi = false)
                savedDeviceVolumes = savedDeviceVolumes + (newRouteKey to SAFE_FIRST_USB_VOLUME_PCT)
                onSaveDeviceVolume?.invoke(newRouteKey, SAFE_FIRST_USB_VOLUME_PCT)
                _snapshot.update { it.copy(currentVolumePercent = SAFE_FIRST_USB_VOLUME_PCT) }
                onVolumeRestoredNotice?.invoke("首次接入「$newRouteLabel」，已自动保护至安全音量 $SAFE_FIRST_USB_VOLUME_PCT%")
            } else if (isUsb) {
                savedDeviceVolumes = savedDeviceVolumes + (newRouteKey to currentPct)
                onSaveDeviceVolume?.invoke(newRouteKey, currentPct)
            }
        }
        pendingRestoreRunnable = runnable
        // Delay 380ms so Android finishes switching USB audio policy stream volume table
        mainHandler.postDelayed(runnable, 380L)
    }

    fun refreshUsbDeviceAndNegotiate(allowVolumeRestore: Boolean = false) {
        val usb = findConnectedUsbDac()
        val prevUsb = activeUsbDevice
        val prevRouteKey = activeRouteKey
        activeUsbDevice = usb

        val (routeKey, routeLabel) = detectActiveRoute(usb)
        activeRouteKey = routeKey

        if (prevUsb != null && (usb == null || usb.id != prevUsb.id)) {
            clearPreferredMixerOn(prevUsb)
        }

        if (allowVolumeRestore && routeKey != prevRouteKey) {
            scheduleVolumeRestoreIfNeeded(routeKey, routeLabel, isUsb = usb != null)
        }

        val preferredTarget = if (bypassEnabled) usb else null
        runOnMain { onPreferredDeviceChanged?.invoke(preferredTarget) }
        val curVol = readCurrentSystemVolumePercent()

        if (usb == null) {
            _snapshot.value = AudioPathSnapshot(
                bypassEnabled = bypassEnabled,
                fixedDigitalVolume = fixedDigitalVolume,
                rememberDeviceVolume = rememberDeviceVolume,
                activeRouteKey = routeKey,
                activeRouteLabel = routeLabel,
                currentVolumePercent = curVol,
                usbConnected = false,
                sourceCodec = lastSourceCodec,
                sourceSampleRateHz = lastSourceRate,
                sourceBitDepth = lastSourceBits,
                sourceChannelCount = lastSourceChannels,
                negotiatedSampleRateHz = lastSourceRate,
                negotiatedEncodingLabel = "32-bit Float",
                outputMode = if (bypassEnabled) AudioOutputMode.HIRES_FLOAT_PIPELINE else AudioOutputMode.SYSTEM_MIXER,
                diagnosticMessage = if (bypassEnabled) {
                    "已开启 USB 直通，插入艾巴索马卡龙等 USB 小尾巴后自动激活"
                } else {
                    "USB 直通已关闭，当前使用系统标准音频通路"
                }
            )
            return
        }

        val devName = usb.productName?.toString()?.trim().orEmpty().ifBlank { "USB Audio DAC" }
        val supportedRates = usb.sampleRates.filter { it > 0 }.distinct().sorted()

        if (!bypassEnabled) {
            clearPreferredMixerOn(usb)
            _snapshot.value = AudioPathSnapshot(
                bypassEnabled = false,
                fixedDigitalVolume = fixedDigitalVolume,
                rememberDeviceVolume = rememberDeviceVolume,
                activeRouteKey = routeKey,
                activeRouteLabel = routeLabel,
                currentVolumePercent = curVol,
                usbConnected = true,
                usbDeviceName = devName,
                usbSupportedSampleRates = supportedRates,
                halExposesBitPerfect = checkHalBitPerfectSupport(usb),
                sourceCodec = lastSourceCodec,
                sourceSampleRateHz = lastSourceRate,
                sourceBitDepth = lastSourceBits,
                sourceChannelCount = lastSourceChannels,
                negotiatedSampleRateHz = 48_000,
                negotiatedEncodingLabel = "系统默认混音",
                outputMode = AudioOutputMode.SYSTEM_MIXER,
                diagnosticMessage = "已连接 $devName，开启「绕过原生 SRC」可尝试原生采样率直通"
            )
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            negotiateApi34(usb, devName, supportedRates, routeKey, routeLabel, curVol)
        } else {
            _snapshot.value = AudioPathSnapshot(
                bypassEnabled = true,
                fixedDigitalVolume = fixedDigitalVolume,
                rememberDeviceVolume = rememberDeviceVolume,
                activeRouteKey = routeKey,
                activeRouteLabel = routeLabel,
                currentVolumePercent = curVol,
                usbConnected = true,
                usbDeviceName = devName,
                usbSupportedSampleRates = supportedRates,
                halExposesBitPerfect = false,
                sourceCodec = lastSourceCodec,
                sourceSampleRateHz = lastSourceRate,
                sourceBitDepth = lastSourceBits,
                sourceChannelCount = lastSourceChannels,
                negotiatedSampleRateHz = lastSourceRate,
                negotiatedEncodingLabel = "32-bit Float",
                outputMode = AudioOutputMode.HIRES_FLOAT_PIPELINE,
                diagnosticMessage = "当前系统低于 Android 14，已启用零重采样 32-bit 浮点直出到 $devName"
            )
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun negotiateApi34(
        usb: AudioDeviceInfo,
        devName: String,
        supportedRates: List<Int>,
        routeKey: String,
        routeLabel: String,
        curVol: Int
    ) {
        val attrs: List<AudioMixerAttributes> = runCatching {
            audioManager.getSupportedMixerAttributes(usb)
        }.getOrDefault(emptyList())

        val halHasBitPerfect = attrs.any {
            it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT
        }

        val candidates = attrs.mapIndexed { idx, attr ->
            MixerCandidate(
                index = idx,
                sampleRateHz = attr.format.sampleRate,
                bitDepth = encodingToBitDepth(attr.format.encoding),
                isBitPerfect = attr.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT
            )
        }

        val chosen = BitPerfectMatcher.selectBest(
            candidates = candidates,
            sourceSampleRateHz = lastSourceRate,
            sourceBitDepth = lastSourceBits
        )

        val chosenAttr = chosen?.let { attrs.getOrNull(it.index) }
        var applied = false
        if (chosenAttr != null) {
            applied = runCatching {
                audioManager.setPreferredMixerAttributes(mediaAudioAttributes, usb, chosenAttr)
            }.getOrDefault(false)
        }

        val isBitPerfectActive = applied && chosen?.isBitPerfect == true
        val negRate = chosenAttr?.format?.sampleRate ?: lastSourceRate
        val negEnc = chosenAttr?.format?.encoding?.let(::encodingLabel) ?: "32-bit Float"

        val mode = when {
            isBitPerfectActive -> AudioOutputMode.BIT_PERFECT_USB
            applied && chosenAttr != null -> AudioOutputMode.HIRES_MATCHED_USB
            else -> AudioOutputMode.HIRES_FLOAT_PIPELINE
        }

        val diag = when {
            isBitPerfectActive -> {
                "已锁定 Android 14+ Bit-Perfect 混音器，绕过原生 SRC 直出 ${AudioPathSnapshot.formatKhz(negRate)} / $negEnc 至 $devName"
            }
            !halHasBitPerfect -> {
                "已识别 $devName（零重采样 32-bit 直出）；当前 ROM 音频 HAL 未暴露官方 BIT_PERFECT 接口，系统混音器可能仍限制采样率"
            }
            else -> {
                "已协商 $devName 高精混音器（${AudioPathSnapshot.formatKhz(negRate)} / $negEnc），但系统拒绝了独占位精确请求"
            }
        }

        _snapshot.value = AudioPathSnapshot(
            bypassEnabled = true,
            fixedDigitalVolume = fixedDigitalVolume,
            rememberDeviceVolume = rememberDeviceVolume,
            activeRouteKey = routeKey,
            activeRouteLabel = routeLabel,
            currentVolumePercent = curVol,
            usbConnected = true,
            usbDeviceName = devName,
            usbSupportedSampleRates = (supportedRates + attrs.map { it.format.sampleRate }.filter { it > 0 }).distinct().sorted(),
            halExposesBitPerfect = halHasBitPerfect,
            sourceCodec = lastSourceCodec,
            sourceSampleRateHz = lastSourceRate,
            sourceBitDepth = lastSourceBits,
            sourceChannelCount = lastSourceChannels,
            negotiatedSampleRateHz = negRate,
            negotiatedEncodingLabel = negEnc,
            outputMode = mode,
            diagnosticMessage = diag
        )
    }

    private fun checkHalBitPerfectSupport(usb: AudioDeviceInfo): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
        return runCatching {
            audioManager.getSupportedMixerAttributes(usb).any {
                it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT
            }
        }.getOrDefault(false)
    }

    private fun clearBitPerfectOnCurrentDevice() {
        activeUsbDevice?.let { clearPreferredMixerOn(it) }
    }

    private fun clearPreferredMixerOn(device: AudioDeviceInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching {
                audioManager.clearPreferredMixerAttributes(mediaAudioAttributes, device)
            }
        }
    }

    private fun findConnectedUsbDac(): AudioDeviceInfo? {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        return outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_USB_DEVICE }
            ?: outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_USB_HEADSET }
    }

    fun release() {
        pendingRestoreRunnable?.let { mainHandler.removeCallbacks(it) }
        clearBitPerfectOnCurrentDevice()
        runCatching { context.unregisterReceiver(volumeReceiver) }
        audioManager.unregisterAudioDeviceCallback(deviceCallback)
    }

    companion object {
        private const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        private const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
        private const val SAFE_FIRST_USB_VOLUME_PCT = 25

        fun encodingToBitDepth(encoding: Int): Int = when (encoding) {
            AudioFormat.ENCODING_PCM_8BIT -> 8
            AudioFormat.ENCODING_PCM_16BIT -> 16
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
            AudioFormat.ENCODING_PCM_32BIT -> 32
            AudioFormat.ENCODING_PCM_FLOAT -> 32
            else -> 16
        }

        fun encodingLabel(encoding: Int): String = when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> "16-bit PCM"
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> "24-bit PCM"
            AudioFormat.ENCODING_PCM_32BIT -> "32-bit PCM"
            AudioFormat.ENCODING_PCM_FLOAT -> "32-bit Float"
            else -> "PCM"
        }
    }
}
