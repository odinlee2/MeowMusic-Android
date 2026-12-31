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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

enum class AudioOutputMode(val label: String) {
    USB_EXCLUSIVE_DIRECT("USB 独占 · DSP 旁路"),
    USB_EXCLUSIVE_DSP("USB 独占 · 64-bit DSP（PEQ / 卷积）"),
    BIT_PERFECT_USB("USB Bit-Perfect 独占直通"),
    HIRES_MATCHED_USB("USB 高精直通（原生采样率匹配）"),
    HIRES_FLOAT_PIPELINE("Android 音频 · 浮点处理"),
    SYSTEM_MIXER("系统默认混音")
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
    val usbExclusiveReady: Boolean = false,
    val usbExclusiveStreaming: Boolean = false,
    val usbNeedsPermission: Boolean = false,
    val usbUacVersionLabel: String = "",
    val usbAsyncFeedbackLocked: Boolean = false,
    val usbAsyncFeedbackHz: Int = 0,
    val usbVolumeControlLabel: String = "",
    val dspBitPerfectBypass: Boolean = true,
    val dspActive: Boolean = false,
    val dspPeqActive: Boolean = false,
    val dspConvolverActive: Boolean = false,
    val dspAutoPreampDb: Double = 0.0,
    val dspTotalPreampDb: Double = 0.0,
    val dspActiveIrName: String = "",
    val dspIrOriginalRateHz: Int = 0,
    val dspIrAlignedRateHz: Int = 0,
    val dspIrChannels: Int = 0,
    val sourceCodec: String = "",
    val sourceSampleRateHz: Int = 0,
    val sourceBitDepth: Int = 0,
    val sourceChannelCount: Int = 2,
    val negotiatedSampleRateHz: Int = 0,
    val negotiatedEncodingLabel: String = "",
    val outputMode: AudioOutputMode = AudioOutputMode.HIRES_FLOAT_PIPELINE,
    val diagnosticMessage: String = ""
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
            return if (hz % 1000 == 0) "${hz / 1000} kHz" else String.format(java.util.Locale.ROOT, "%.1f kHz", hz / 1000.0)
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

data class MixerCandidate(
    val index: Int,
    val sampleRate: Int,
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
        val targetRate = if (sourceSampleRateHz > 0) sourceSampleRateHz else 44100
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
                { rateTier(it.sampleRate) },
                { abs(it.sampleRate - targetRate) },
                { bitTier(it.bitDepth) },
                { -it.bitDepth }
            )
        )
    }
}

class UsbHiResAudioManager(private val context: Context) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val exclusiveController: UsbExclusiveDacController = UsbExclusiveDacController(context)
    private val handoff = CallHandoff(
        if (exclusiveController.callActive) AudioManager.MODE_IN_CALL else AudioManager.MODE_NORMAL,
        { mainHandler.postDelayed(it, 1200L) }, { mainHandler.removeCallbacks(it) },
        { audioManager.mode }, ::changeCallRoute
    )
    private val callMonitor = CallModeMonitor(audioManager, mainHandler, handoff)
    internal var onUsbCallStarted: (() -> Unit)? = null
    internal val usbCallActive: Boolean get() = handoff.active &&
        (exclusiveController.state.value.phase != UsbExclusivePhase.NO_DEVICE || activeUsbDevice != null)

    private fun changeCallRoute(active: Boolean) {
        if (active) {
            pendingRestoreRunnable?.let { mainHandler.removeCallbacks(it) }
            if (usbCallActive) onUsbCallStarted?.invoke()
            clearBitPerfectOnCurrentDevice()
            onPreferredDeviceChanged?.invoke(null)
        }
        exclusiveController.setCallActive(active)
        refreshUsbDeviceAndNegotiate(allowVolumeRestore = false)
    }

    private val mediaAudioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    private val _snapshot = MutableStateFlow(AudioPathSnapshot())
    val snapshot: StateFlow<AudioPathSnapshot> = _snapshot.asStateFlow()

    @Volatile private var activeUsbDevice: AudioDeviceInfo? = null
    @Volatile private var activeRouteKey: String = "speaker"
    @Volatile private var bypassEnabled: Boolean = true
    @Volatile private var fixedDigitalVolume: Boolean = false
    @Volatile private var rememberDeviceVolume: Boolean = true
    @Volatile private var savedDeviceVolumes: Map<String, Int> = emptyMap()
    @Volatile private var suppressVolumeSaveUntilMs: Long = 0L
    @Volatile private var preferencesInitialized: Boolean = false
    @Volatile private var currentVolumePct: Int = 50

    @Volatile private var lastSourceCodec: String = ""
    @Volatile private var lastSourceRate: Int = 0
    @Volatile private var lastSourceBits: Int = 0
    @Volatile private var lastSourceChannels: Int = 2

    private var pendingRestoreRunnable: Runnable? = null

    var onPreferredDeviceChanged: ((AudioDeviceInfo?) -> Unit)? = null
    var onSaveDeviceVolume: ((routeKey: String, volumePercent: Int) -> Unit)? = null
    var onVolumeRestoredNotice: ((message: String) -> Unit)? = null

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            exclusiveController.refreshDeviceState(false)
            refreshUsbDeviceAndNegotiate(allowVolumeRestore = true)
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            exclusiveController.refreshDeviceState(false)
            refreshUsbDeviceAndNegotiate(allowVolumeRestore = true)
        }
    }

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != ACTION_VOLUME_CHANGED) return
            val stream = intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1)
            if (stream != AudioManager.STREAM_MUSIC) return
            val pct = readCurrentSystemVolumePercent()
            currentVolumePct = pct
            exclusiveController.setVolumePercent(pct)
            _snapshot.update { it.copy(currentVolumePercent = pct) }
            if (rememberDeviceVolume && System.currentTimeMillis() >= suppressVolumeSaveUntilMs) {
                val key = activeRouteKey
                savedDeviceVolumes = savedDeviceVolumes + (key to pct)
                onSaveDeviceVolume?.invoke(key, pct)
            }
        }
    }

    init {
        callMonitor.start()
        currentVolumePct = readCurrentSystemVolumePercent()
        audioManager.registerAudioDeviceCallback(deviceCallback, mainHandler)
        ContextCompat.registerReceiver(
            context,
            volumeReceiver,
            IntentFilter(ACTION_VOLUME_CHANGED),
            ContextCompat.RECEIVER_EXPORTED
        )
        scope.launch {
            exclusiveController.state.collect { exc ->
                val allowRestore = exc.phase == UsbExclusivePhase.READY_IDLE ||
                    exc.phase == UsbExclusivePhase.NEEDS_PERMISSION
                refreshUsbDeviceAndNegotiate(allowVolumeRestore = allowRestore)
            }
        }
        refreshUsbDeviceAndNegotiate(allowVolumeRestore = false)
    }

    fun requestUsbExclusivePermission(): Boolean = exclusiveController.requestUsbPermission()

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
        val routeVol = savedDeviceVolumes[activeRouteKey] ?: currentVolumePct
        if (!firstInit && prevBypass == bypass && prevFixed == fixedVolume) {
            _snapshot.update { it.copy(rememberDeviceVolume = rememberVolume) }
            return
        }
        runOnMain {
            exclusiveController.updatePreferences(bypass, fixedVolume, routeVol)
            refreshUsbDeviceAndNegotiate(allowVolumeRestore = false)
        }
    }

    fun setCurrentDeviceVolumePercent(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        currentVolumePct = clamped
        exclusiveController.setVolumePercent(clamped)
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

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private fun readCurrentSystemVolumePercent(): Int {
        val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        return AudioPathSnapshot.streamIndexToPercent(cur, max)
    }

    private fun applySystemVolumePercent(percent: Int, showUi: Boolean = false) {
        val targetIdx = AudioPathSnapshot.percentToStreamIndex(
            percent,
            audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        )
        suppressVolumeSaveUntilMs = System.currentTimeMillis() + 900L
        runCatching {
            audioManager.setStreamVolume(
                AudioManager.STREAM_MUSIC,
                targetIdx,
                if (showUi) AudioManager.FLAG_SHOW_UI else 0
            )
        }
    }

    private fun detectActiveRoute(usbAudioInfo: AudioDeviceInfo?, exc: UsbExclusiveState): Pair<String, String> {
        if (exc.phase != UsbExclusivePhase.NO_DEVICE && exc.deviceName.isNotBlank()) {
            return "usb:${exc.deviceName}" to "USB 小尾巴 · ${exc.deviceName}"
        }
        if (usbAudioInfo != null) {
            val name = usbAudioInfo.productName?.toString()?.trim().orEmpty().ifBlank { "USB Audio DAC" }
            return "usb:$name" to "USB 小尾巴 · $name"
        }
        val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val hasBt = devices.any {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER
        }
        if (hasBt) return "bluetooth" to "蓝牙音频设备"
        val hasWired = devices.any {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET
        }
        return if (hasWired) "wired" to "有线耳机" else "speaker" to "本机扬声器"
    }

    private fun scheduleVolumeRestoreIfNeeded(newRouteKey: String, newRouteLabel: String, isUsb: Boolean) {
        if (!rememberDeviceVolume) return
        pendingRestoreRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable {
            val saved = savedDeviceVolumes[newRouteKey]
            val currentPct = readCurrentSystemVolumePercent()
            if (saved != null) {
                currentVolumePct = saved
                exclusiveController.setVolumePercent(saved)
                applySystemVolumePercent(saved, showUi = false)
                _snapshot.update { it.copy(currentVolumePercent = saved) }
                onVolumeRestoredNotice?.invoke("已恢复「$newRouteLabel」记忆音量：${saved}%")
            } else if (isUsb && currentPct > SAFE_FIRST_USB_VOLUME_PCT) {
                currentVolumePct = SAFE_FIRST_USB_VOLUME_PCT
                exclusiveController.setVolumePercent(SAFE_FIRST_USB_VOLUME_PCT)
                applySystemVolumePercent(SAFE_FIRST_USB_VOLUME_PCT, showUi = false)
                savedDeviceVolumes = savedDeviceVolumes + (newRouteKey to SAFE_FIRST_USB_VOLUME_PCT)
                onSaveDeviceVolume?.invoke(newRouteKey, SAFE_FIRST_USB_VOLUME_PCT)
                _snapshot.update { it.copy(currentVolumePercent = SAFE_FIRST_USB_VOLUME_PCT) }
                onVolumeRestoredNotice?.invoke("首次接入「$newRouteLabel」，已自动保护至安全音量 ${SAFE_FIRST_USB_VOLUME_PCT}%")
            } else if (isUsb) {
                currentVolumePct = currentPct
                exclusiveController.setVolumePercent(currentPct)
                savedDeviceVolumes = savedDeviceVolumes + (newRouteKey to currentPct)
                onSaveDeviceVolume?.invoke(newRouteKey, currentPct)
            }
        }
        pendingRestoreRunnable = r
        mainHandler.postDelayed(r, 380L)
    }

    fun refreshUsbDeviceAndNegotiate(allowVolumeRestore: Boolean = false) {
        val exc = exclusiveController.state.value
        val usb = findConnectedUsbDac()
        val prevUsb = activeUsbDevice
        val prevRouteKey = activeRouteKey
        activeUsbDevice = usb

        val (routeKey, routeLabel) = detectActiveRoute(usb, exc)
        activeRouteKey = routeKey

        val isUsbConnected = exc.phase != UsbExclusivePhase.NO_DEVICE || usb != null

        if (prevUsb != null && (usb == null || usb.id != prevUsb.id)) {
            clearPreferredMixerOn(prevUsb)
        }
        callMonitor.usbPresent(isUsbConnected)
        if (handoff.active) {
            usb?.let { clearPreferredMixerOn(it) }
            _snapshot.update { it.copy(
                usbConnected = isUsbConnected, usbExclusiveReady = false, usbExclusiveStreaming = false,
                activeRouteKey = routeKey, activeRouteLabel = routeLabel,
                outputMode = AudioOutputMode.SYSTEM_MIXER,
                diagnosticMessage = "通话期间由系统管理音频，USB 独占已暂停"
            ) }
            return
        }
        if (allowVolumeRestore && routeKey != prevRouteKey) {
            scheduleVolumeRestoreIfNeeded(routeKey, routeLabel, isUsbConnected)
        }

        val preferredTarget = if (bypassEnabled && !exc.isClaimed && !exclusiveController.systemProfile) usb else null
        runOnMain { onPreferredDeviceChanged?.invoke(preferredTarget) }

        val curVol = if (exc.isClaimed) currentVolumePct else readCurrentSystemVolumePercent()

        // 1. Exclusive USB DAC claimed & active (Scheme B: C++ USBFS Isochronous + 64-bit DSP)
        if (bypassEnabled && exc.isClaimed) {
            val isStreaming = exc.phase == UsbExclusivePhase.STREAMING
            val negRate = exc.activeSampleRateHz
            val negEnc = if (exc.activeBitDepth > 0 && exc.activeSubslotBytes > 0) {
                "${exc.activeBitDepth}-bit PCM (${exc.activeSubslotBytes * 8}-bit USB 槽位)"
            } else {
                "原生 PCM 直通"
            }
            val effectiveMode = if (exc.dspActive) {
                AudioOutputMode.USB_EXCLUSIVE_DSP
            } else {
                AudioOutputMode.USB_EXCLUSIVE_DIRECT
            }
            _snapshot.value = AudioPathSnapshot(
                bypassEnabled = true,
                fixedDigitalVolume = fixedDigitalVolume,
                rememberDeviceVolume = rememberDeviceVolume,
                activeRouteKey = routeKey,
                activeRouteLabel = routeLabel,
                currentVolumePercent = curVol,
                usbConnected = true,
                usbDeviceName = exc.deviceName,
                usbSupportedSampleRates = exc.supportedSampleRates,
                halExposesBitPerfect = usb != null && checkHalBitPerfectSupport(usb),
                usbExclusiveReady = true,
                usbExclusiveStreaming = isStreaming,
                usbNeedsPermission = false,
                usbUacVersionLabel = exc.uacVersion?.label.orEmpty(),
                usbAsyncFeedbackLocked = exc.feedbackLocked,
                usbAsyncFeedbackHz = exc.feedbackHz,
                usbVolumeControlLabel = exc.volumeMode.label,
                dspBitPerfectBypass = exc.dspBitPerfectBypass,
                dspActive = exc.dspActive,
                dspPeqActive = exc.dspPeqActive,
                dspConvolverActive = exc.dspConvolverActive,
                dspAutoPreampDb = exc.dspAutoPreampDb,
                dspTotalPreampDb = exc.dspTotalPreampDb,
                dspActiveIrName = exc.dspActiveIrName,
                dspIrOriginalRateHz = exc.dspIrOriginalRateHz,
                dspIrAlignedRateHz = exc.dspIrAlignedRateHz,
                dspIrChannels = exc.dspIrChannels,
                sourceCodec = lastSourceCodec,
                sourceSampleRateHz = lastSourceRate,
                sourceBitDepth = lastSourceBits,
                sourceChannelCount = lastSourceChannels,
                negotiatedSampleRateHz = negRate,
                negotiatedEncodingLabel = negEnc,
                outputMode = effectiveMode,
                diagnosticMessage = exc.statusDetail
            )
            return
        }

        // 2. USB DAC detected, awaiting user USB permission
        if (bypassEnabled && exc.phase == UsbExclusivePhase.NEEDS_PERMISSION) {
            val devName = exc.deviceName.ifBlank {
                usb?.productName?.toString()?.trim().orEmpty().ifBlank { "USB Audio DAC" }
            }
            val supportedRates = usb?.sampleRates?.filter { it > 0 }?.distinct()?.sorted().orEmpty()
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
                halExposesBitPerfect = usb != null && checkHalBitPerfectSupport(usb),
                usbExclusiveReady = false,
                usbExclusiveStreaming = false,
                usbNeedsPermission = true,
                sourceCodec = lastSourceCodec,
                sourceSampleRateHz = lastSourceRate,
                sourceBitDepth = lastSourceBits,
                sourceChannelCount = lastSourceChannels,
                negotiatedSampleRateHz = 0,
                negotiatedEncodingLabel = "待授权独占",
                outputMode = AudioOutputMode.SYSTEM_MIXER,
                diagnosticMessage = "已发现 $devName。授权后可检测设备接口并尝试独占输出。"
            )
            return
        }

        // 3. No USB DAC connected
        if (usb == null && exc.phase == UsbExclusivePhase.NO_DEVICE) {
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
                    "USB 独占已开启。连接并授权后，播放时会按设备能力协商输出格式。"
                } else {
                    "USB 独占直通已关闭，当前使用 Android 系统标准音频通路"
                }
            )
            return
        }

        val devName = usb?.productName?.toString()?.trim().orEmpty()
            .ifBlank { exc.deviceName.ifBlank { "USB Audio DAC" } }
        val supportedRates = usb?.sampleRates?.filter { it > 0 }?.distinct()?.sorted().orEmpty()

        // 4. Bypass disabled -> system mixer
        if (!bypassEnabled || exclusiveController.systemProfile) {
            usb?.let { clearPreferredMixerOn(it) }
            _snapshot.value = AudioPathSnapshot(
                bypassEnabled = bypassEnabled,
                fixedDigitalVolume = fixedDigitalVolume,
                rememberDeviceVolume = rememberDeviceVolume,
                activeRouteKey = routeKey,
                activeRouteLabel = routeLabel,
                currentVolumePercent = curVol,
                usbConnected = true,
                usbDeviceName = devName,
                usbSupportedSampleRates = supportedRates,
                halExposesBitPerfect = usb != null && checkHalBitPerfectSupport(usb),
                sourceCodec = lastSourceCodec,
                sourceSampleRateHz = lastSourceRate,
                sourceBitDepth = lastSourceBits,
                sourceChannelCount = lastSourceChannels,
                negotiatedSampleRateHz = 0,
                negotiatedEncodingLabel = "系统默认混音",
                outputMode = AudioOutputMode.SYSTEM_MIXER,
                diagnosticMessage = "已连接 $devName，由 Android 管理 USB 音频"
            )
            return
        }

        // 5. Fallback: Android 14+ preferred mixer negotiation if USB exclusive isn't claimed
        if (usb != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            negotiateApi34(usb, devName, supportedRates, routeKey, routeLabel, curVol, exc)
            return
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
            usbSupportedSampleRates = supportedRates,
            halExposesBitPerfect = false,
            usbNeedsPermission = !exc.hasPermission,
            sourceCodec = lastSourceCodec,
            sourceSampleRateHz = lastSourceRate,
            sourceBitDepth = lastSourceBits,
            sourceChannelCount = lastSourceChannels,
            negotiatedSampleRateHz = 0,
            negotiatedEncodingLabel = "系统协商",
            outputMode = AudioOutputMode.HIRES_FLOAT_PIPELINE,
            diagnosticMessage = if (exc.phase == UsbExclusivePhase.ERROR) {
                exc.statusDetail
            } else {
                "当前由 Android 管理输出。点刷新可重新检测 USB 设备。"
            }
        )
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun negotiateApi34(
        usb: AudioDeviceInfo,
        devName: String,
        supportedRates: List<Int>,
        routeKey: String,
        routeLabel: String,
        curVol: Int,
        exc: UsbExclusiveState
    ) {
        val attrs = runCatching { audioManager.getSupportedMixerAttributes(usb) }.getOrDefault(emptyList())
        val halHasBitPerfect = attrs.any { it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT }
        val candidates = attrs.mapIndexed { idx, attr ->
            MixerCandidate(
                index = idx,
                sampleRate = attr.format.sampleRate,
                bitDepth = encodingToBitDepth(attr.format.encoding),
                isBitPerfect = attr.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT
            )
        }
        val chosen = BitPerfectMatcher.selectBest(candidates, lastSourceRate, lastSourceBits)
        val chosenAttr = chosen?.let { attrs.getOrNull(it.index) }

        val applied = if (chosenAttr != null) {
            runCatching {
                audioManager.setPreferredMixerAttributes(mediaAudioAttributes, usb, chosenAttr)
            }.getOrDefault(false)
        } else false

        val isBitPerfectActive = applied && chosen?.isBitPerfect == true
        val negRate = if (applied) chosenAttr?.format?.sampleRate ?: 0 else 0
        val negEnc = chosenAttr?.takeIf { applied }?.format?.encoding?.let { encodingLabel(it) } ?: "系统协商"
        val mode = when {
            isBitPerfectActive -> AudioOutputMode.BIT_PERFECT_USB
            applied && chosenAttr != null -> AudioOutputMode.HIRES_MATCHED_USB
            else -> AudioOutputMode.HIRES_FLOAT_PIPELINE
        }
        val diag = when {
            exc.phase == UsbExclusivePhase.ERROR -> exc.statusDetail
            isBitPerfectActive -> "已锁定系统 Bit-Perfect 混音器：${AudioPathSnapshot.formatKhz(negRate)} / $negEnc"
            else -> "当前使用系统音频路径，可点刷新重新检测 USB 设备。"
        }

        val mergedRates = (supportedRates + attrs.map { it.format.sampleRate }.filter { it > 0 }).distinct().sorted()
        _snapshot.value = AudioPathSnapshot(
            bypassEnabled = true,
            fixedDigitalVolume = fixedDigitalVolume,
            rememberDeviceVolume = rememberDeviceVolume,
            activeRouteKey = routeKey,
            activeRouteLabel = routeLabel,
            currentVolumePercent = curVol,
            usbConnected = true,
            usbDeviceName = devName,
            usbSupportedSampleRates = mergedRates,
            halExposesBitPerfect = halHasBitPerfect,
            usbExclusiveReady = false,
            usbExclusiveStreaming = false,
            usbNeedsPermission = !exc.hasPermission,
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
            audioManager.getSupportedMixerAttributes(usb)
                .any { it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT }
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
        callMonitor.close()
        pendingRestoreRunnable?.let { mainHandler.removeCallbacks(it) }
        scope.cancel()
        exclusiveController.release()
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
            AudioFormat.ENCODING_PCM_32BIT, AudioFormat.ENCODING_PCM_FLOAT -> 32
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
