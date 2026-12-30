package com.lenomusic.android.playback

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.lenomusic.android.dsp.DspRepository
import com.lenomusic.android.dsp.DspSettings
import com.lenomusic.android.dsp.DspStoreSnapshot
import com.lenomusic.android.dsp.SavedImpulseItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import kotlin.math.abs

enum class UsbRouteChange { READY, FALLBACK, DETACHED }

enum class UsbExclusivePhase {
    NO_DEVICE,
    NEEDS_PERMISSION,
    READY_IDLE,
    STREAMING,
    ERROR
}

enum class UsbVolumeControlMode(val label: String) {
    FIXED_DIGITAL("固定 100% 数字直出（由小尾巴机身调音）"),
    UAC_HARDWARE("UAC 硬件音量寄存器控制"),
    NATIVE_SOFT_GAIN("64-bit 高精浮点音量衰减")
}

data class UsbExclusiveState(
    val phase: UsbExclusivePhase = UsbExclusivePhase.NO_DEVICE,
    val deviceName: String = "",
    val vendorId: Int = 0,
    val productId: Int = 0,
    val hasPermission: Boolean = false,
    val isClaimed: Boolean = false,
    val uacVersion: UacVersion? = null,
    val supportedSampleRates: List<Int> = emptyList(),
    val activeSampleRateHz: Int = 0,
    val activeBitDepth: Int = 0,
    val activeSubslotBytes: Int = 0,
    val isHighSpeed: Boolean = false,
    val hasFeedbackEndpoint: Boolean = false,
    val feedbackLocked: Boolean = false,
    val feedbackHz: Int = 0,
    val volumeMode: UsbVolumeControlMode = UsbVolumeControlMode.NATIVE_SOFT_GAIN,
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
    val statusDetail: String = ""
)

class UsbExclusiveDacController(private val context: Context) {
    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val wakeLock: PowerManager.WakeLock = powerManager
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MeowMusic:UsbExclusiveAudio")
        .apply { setReferenceCounted(false) }

    private val dspScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()

    private var dspRepositoryRef: DspRepository? = null
    private var latestDspSettings: DspSettings = DspSettings()
    private var latestActiveImpulse: SavedImpulseItem? = null
    private var irLoadJob: Job? = null
    private var lastLoadedIrCacheKey: String = ""

    private val _state = MutableStateFlow(UsbExclusiveState())
    val state: StateFlow<UsbExclusiveState> = _state.asStateFlow()

    private val profiles = context.getSharedPreferences("usb_model_profiles", Context.MODE_PRIVATE)
    private val _info = MutableStateFlow(DacInfo())
    val info = _info.asStateFlow()
    @Volatile private var detectedId: Int? = null
    @Volatile private var failedId: Int? = null
    val systemProfile get() = info.value.profile == UsbProfile.SYSTEM

    private fun identify(dev: UsbDevice) {
        if (detectedId == dev.deviceId) return
        detectedId = dev.deviceId
        failedId = null
        val model = DacInfo.modelKey(dev.vendorId, dev.productId)
        val saved = profiles.getString(model, null)
        val profile = UsbProfile.entries.firstOrNull { it.name == saved } ?: UsbProfile.AUTO
        _info.value = DacInfo(model, dev.productName.orEmpty(), profile)
    }

    fun setProfile(model: String, profile: UsbProfile) {
        val dev = findUsbAudioDevice() ?: return
        if (model != DacInfo.modelKey(dev.vendorId, dev.productId)) return
        identify(dev)
        if (info.value.profile == profile) return
        profiles.edit().putString(model, profile.name).apply()
        _info.value = info.value.copy(profile = profile, failure = "")
        failedId = null
        if (systemProfile) {
            releaseExclusive(reattachKernel = true)
            refreshDeviceState()
            notifyRouteChanged()
        } else {
            val ready = isReadyForStreaming()
            refreshDeviceState()
            if (ready) notifyRouteChanged()
        }
    }

    fun retry() {
        failedId = null
        refreshDeviceState()
    }

    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    @Volatile var callActive = audio.mode != AudioManager.MODE_NORMAL
        private set
    @Volatile private var exclusiveEnabled: Boolean = false
    @Volatile private var fixedDigitalVolume: Boolean = false
    @Volatile private var volumePercent: Int = 25

    private var nativeHandle: Long = if (NativeUsbAudioBridge.isLoaded) {
        NativeUsbAudioBridge.nativeCreate()
    } else 0L

    private var currentUsbDevice: UsbDevice? = null
    private var connection: UsbDeviceConnection? = null
    private var claimedInterfaces: MutableList<UsbInterface> = mutableListOf()
    private var parsedDevice: UacParsedDevice? = null
    private var supportedRates: List<Int> = emptyList()
    private var activeAltSetting: UacAltSetting? = null
    private var volumeRange: UacVolumeRange? = null
    private var activeRateHz: Int = 0
    private var streamingActive: Boolean = false

    var onExclusiveAvailabilityChanged: ((UsbRouteChange) -> Unit)? = null

    private fun notifyRouteChanged() {
        onExclusiveAvailabilityChanged?.invoke(
            if (isReadyForStreaming()) UsbRouteChange.READY else UsbRouteChange.FALLBACK
        )
    }

    // The USB broadcast and AudioDeviceCallback can report the same removal.
    private fun detachClaimedDevice(deviceId: Int? = null) {
        synchronized(lock) {
            val active = currentUsbDevice ?: return
            if (deviceId != null && active.deviceId != deviceId) return
            releaseExclusiveLocked(reattachKernel = false)
        }
        onExclusiveAvailabilityChanged?.invoke(UsbRouteChange.DETACHED)
    }

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_USB_PERMISSION -> {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    val dev = extractUsbDevice(intent) ?: findUsbAudioDevice()
                    Log.i(TAG, "USB permission result: granted=$granted dev=${dev?.productName}")
                    if (granted && dev != null && exclusiveEnabled) {
                        openAndClaimLocked(dev)
                        notifyRouteChanged()
                    } else {
                        refreshDeviceState(false)
                    }
                }

                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val dev = extractUsbDevice(intent)
                    detachClaimedDevice(dev?.deviceId)
                    refreshDeviceState(false)
                }

                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    refreshDeviceState(false)
                }
            }
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(context, usbReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
        refreshDeviceState(false)
    }

    fun updatePreferences(exclusiveBypass: Boolean, fixedDigital: Boolean, volPercent: Int) {
        val prevExclusive = exclusiveEnabled
        exclusiveEnabled = exclusiveBypass
        fixedDigitalVolume = fixedDigital
        volumePercent = volPercent.coerceIn(0, 100)

        if (!exclusiveBypass && prevExclusive) {
            releaseExclusive(reattachKernel = true)
            refreshDeviceState(false)
            onExclusiveAvailabilityChanged?.invoke(UsbRouteChange.FALLBACK)
            return
        }
        if (exclusiveBypass && !prevExclusive) {
            failedId = null
            refreshDeviceState(false)
            return
        }
        applyCurrentVolume()
    }

    fun setVolumePercent(percent: Int) {
        volumePercent = percent.coerceIn(0, 100)
        applyCurrentVolume()
    }

    fun applyDspStoreSnapshot(snapshot: DspStoreSnapshot, repo: DspRepository) {
        dspRepositoryRef = repo
        val settings = snapshot.settings
        val activeIr = snapshot.impulses.firstOrNull { it.id == settings.activeImpulseId }
        latestDspSettings = settings
        latestActiveImpulse = activeIr

        if (nativeHandle == 0L || !NativeUsbAudioBridge.isLoaded) return

        NativeUsbAudioBridge.nativeSetBitPerfectBypass(nativeHandle, settings.bitPerfectBypass)
        NativeUsbAudioBridge.nativeSetPeqEnabled(nativeHandle, settings.peqEnabled)
        NativeUsbAudioBridge.nativeSetConvolverEnabled(nativeHandle, settings.convolverEnabled && activeIr != null)
        NativeUsbAudioBridge.nativeSetConvolverWetMix(nativeHandle, settings.convolverWetMix)
        NativeUsbAudioBridge.nativeSetTpdfDitherEnabled(nativeHandle, settings.tpdfDitherEnabled)

        val bands = settings.peqBands.take(16)
        NativeUsbAudioBridge.nativeSetPeqConfig(
            handle = nativeHandle,
            enabled = BooleanArray(bands.size) { bands[it].enabled },
            types = IntArray(bands.size) { bands[it].type.code },
            freqs = DoubleArray(bands.size) { bands[it].freqHz },
            gainsDb = DoubleArray(bands.size) { bands[it].gainDb },
            qs = DoubleArray(bands.size) { bands[it].q },
            autoPreamp = settings.peqAutoPreamp,
            manualPreampDb = settings.peqManualPreampDb
        )

        if (activeIr == null || !settings.convolverEnabled) {
            if (activeIr == null) {
                NativeUsbAudioBridge.nativeClearImpulse(nativeHandle)
                lastLoadedIrCacheKey = ""
            }
            publishDspTelemetryLocked()
            return
        }
        val targetRate = activeRateHz.takeIf { it > 0 } ?: 48000
        scheduleImpulseAlignment(activeIr, targetRate)
    }

    private fun scheduleImpulseAlignment(item: SavedImpulseItem, targetRateHz: Int) {
        val repo = dspRepositoryRef ?: return
        if (nativeHandle == 0L || !NativeUsbAudioBridge.isLoaded) return
        val cacheKey = "${item.id}:$targetRateHz"
        if (cacheKey == lastLoadedIrCacheKey ||
            NativeUsbAudioBridge.nativeTryActivateCachedImpulse(nativeHandle, cacheKey)
        ) {
            lastLoadedIrCacheKey = cacheKey
            publishDspTelemetryLocked(targetRateHz)
            return
        }
        irLoadJob?.cancel()
        irLoadJob = dspScope.launch {
            val decoded = repo.loadDecodedImpulse(item) ?: return@launch
            val ok = NativeUsbAudioBridge.nativeLoadImpulse(
                handle = nativeHandle,
                cacheKey = cacheKey,
                interleavedSamples = decoded.interleavedSamples,
                irChannels = decoded.channels,
                irSampleRateHz = decoded.sampleRateHz,
                targetSampleRateHz = targetRateHz,
                normalizeLoudness = true
            )
            if (ok) {
                lastLoadedIrCacheKey = cacheKey
                publishDspTelemetryLocked(targetRateHz)
            }
        }
    }

    private fun publishDspTelemetryLocked(alignedIrRateHz: Int? = null) {
        val handle = nativeHandle
        val settings = latestDspSettings
        val ir = latestActiveImpulse
        val autoPreamp = if (handle != 0L && NativeUsbAudioBridge.isLoaded) {
            NativeUsbAudioBridge.nativeGetAutoPreampDb(handle)
        } else 0.0
        val totalPreamp = if (handle != 0L && NativeUsbAudioBridge.isLoaded) {
            NativeUsbAudioBridge.nativeGetTotalPreampDb(handle)
        } else 0.0
        val nativeActive = if (handle != 0L && NativeUsbAudioBridge.isLoaded) {
            NativeUsbAudioBridge.nativeIsDspActive(handle)
        } else false

        val peqOn = !settings.bitPerfectBypass && settings.peqEnabled
        val convOn = !settings.bitPerfectBypass && settings.convolverEnabled && ir != null
        val cur = _state.value
        val resolvedAligned = alignedIrRateHz ?: activeRateHz.takeIf { it > 0 } ?: cur.dspIrAlignedRateHz

        _state.value = cur.copy(
            dspBitPerfectBypass = settings.bitPerfectBypass,
            dspActive = nativeActive || peqOn || convOn,
            dspPeqActive = peqOn,
            dspConvolverActive = convOn,
            dspAutoPreampDb = autoPreamp,
            dspTotalPreampDb = totalPreamp,
            dspActiveIrName = ir?.name.orEmpty(),
            dspIrOriginalRateHz = ir?.originalSampleRateHz ?: 0,
            dspIrAlignedRateHz = if (ir != null) resolvedAligned else 0,
            dspIrChannels = ir?.channels ?: 0
        )
    }

    fun setCallActive(active: Boolean) {
        callActive = active
        if (active) releaseExclusive(reattachKernel = true)
        refreshDeviceState(false)
    }

    fun requestUsbPermission(): Boolean {
        if (callActive || systemProfile) return false
        val dev = findUsbAudioDevice()
        if (dev == null) {
            refreshDeviceState(false)
            return false
        }
        if (usbManager.hasPermission(dev)) {
            if (exclusiveEnabled) {
                openAndClaimLocked(dev)
                notifyRouteChanged()
            }
            return true
        }
        val piIntent = Intent(ACTION_USB_PERMISSION).setPackage(context.packageName)
        val flags = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0) or
            PendingIntent.FLAG_UPDATE_CURRENT
        val pendingIntent = PendingIntent.getBroadcast(context, 0, piIntent, flags)
        usbManager.requestPermission(dev, pendingIntent)
        return true
    }

    fun refreshDeviceState(autoRequestPermission: Boolean = false) {
        val dev = findUsbAudioDevice()
        if (dev == null) {
            detachClaimedDevice()
            detectedId = null
            failedId = null
            _info.value = DacInfo()
            _state.value = UsbExclusiveState(
                phase = UsbExclusivePhase.NO_DEVICE,
                statusDetail = "未检测到 USB Audio 小尾巴，插入后点击「申请 USB 独占权限」即可启用真·绕过 SRC"
            )
            return
        }

        identify(dev)
        val name = dev.productName?.trim().orEmpty().ifBlank { "USB Audio DAC" }
        val hasPerm = usbManager.hasPermission(dev)

        val failed = failedId == dev.deviceId && !callActive && exclusiveEnabled && !systemProfile
        if (!exclusiveEnabled || callActive || systemProfile || failed) {
            _state.value = UsbExclusiveState(
                phase = if (failed) UsbExclusivePhase.ERROR else UsbExclusivePhase.READY_IDLE,
                deviceName = name,
                vendorId = dev.vendorId,
                productId = dev.productId,
                hasPermission = hasPerm,
                isClaimed = false,
                statusDetail = if (failed) info.value.failure else if (callActive) "通话期间由系统管理 USB 音频" else "已检测到 $name（USB 独占已关闭，当前走 Android 系统音频）"
            )
            return
        }

        if (!hasPerm) {
            _state.value = UsbExclusiveState(
                phase = UsbExclusivePhase.NEEDS_PERMISSION,
                deviceName = name,
                vendorId = dev.vendorId,
                productId = dev.productId,
                hasPermission = false,
                isClaimed = false,
                statusDetail = "已检测到 $name，需授权 USB 访问权限以绕过 HyperOS SRC"
            )
            if (autoRequestPermission) {
                requestUsbPermission()
            }
            return
        }

        val alreadyClaimed = synchronized(lock) {
            connection != null && currentUsbDevice?.deviceId == dev.deviceId && parsedDevice != null
        }
        if (!alreadyClaimed) {
            openAndClaimLocked(dev)
            notifyRouteChanged()
        }
    }

    fun isReadyForStreaming(): Boolean = synchronized(lock) {
        exclusiveEnabled && !callActive && !systemProfile &&
            NativeUsbAudioBridge.isLoaded &&
            nativeHandle != 0L &&
            connection != null &&
            parsedDevice != null
    }

    fun getSupportedRatesSnapshot(): List<Int> = synchronized(lock) { supportedRates }

    fun getActiveDeviceName(): String = _state.value.deviceName

    fun configureAndStartStream(
        sourceSampleRateHz: Int,
        sourceBitDepth: Int,
        sourceChannels: Int
    ): Boolean = synchronized(lock) {
        if (!isReadyForStreaming()) return false
        val conn = connection ?: return false
        val parsed = parsedDevice ?: return false
        val fd = conn.fileDescriptor
        if (fd < 0) return failStream("USB 连接已失效")

        if (streamingActive) {
            NativeUsbAudioBridge.nativeStop(nativeHandle)
            activeAltSetting?.let { alt ->
                NativeUsbAudioBridge.nativeSetInterface(fd, alt.interfaceNumber, 0)
            }
            streamingActive = false
        }

        activeAltSetting = null
        activeRateHz = 0
        val targetRate = sourceSampleRateHz
        val candidates = UsbNegotiation.candidates(parsed.playbackAltSettings, targetRate, sourceBitDepth, sourceChannels)
        _info.value = info.value.copy(requested = targetRate, measured = null, selected = "", failure = "")
        var failure = "没有匹配 $targetRate Hz / $sourceChannels 声道的 PCM 接口"
        val ranges = mutableMapOf<Pair<Int, Int>, List<Int>>()
        val alt = UsbNegotiation.firstWorking(candidates) { alt ->
            val uac2 = alt.uacVersion == UacVersion.UAC_2
            val clock = if (uac2) resolveClock(conn, parsed, alt) else 0
            if (uac2 && clock == 0) {
                failure = "无法确认播放时钟源"
                return@firstWorking false
            }
            val ac = parsed.audioControlInterface
            val rates = if (uac2) ranges.getOrPut(ac to clock) { queryUac2SampleRates(conn, ac, clock) } else alt.uac1SampleRates
            val clockLabel = if (uac2) "时钟源 #$clock" else "端点 0x${alt.outEndpointAddress.toString(16)}"
            _info.value = info.value.copy(clock = clockLabel, selected = UsbNegotiation.describe(alt),
                rates = rates, measured = null)
            if (!NativeUsbAudioBridge.nativeSetInterface(fd, alt.interfaceNumber, alt.altSetting)) {
                failure = "接口 ${alt.interfaceNumber}/${alt.altSetting} 启用失败"
                return@firstWorking false
            }
            val wrote = if (uac2) {
                parsed.clockControls[clock] == 3 && setUac2SampleRate(conn, ac, clock, targetRate)
            } else {
                setUac1SampleRate(conn, alt.outEndpointAddress, targetRate)
            }
            val measured = readRate(conn, alt, ac, clock)
            _info.value = info.value.copy(measured = measured)
            val fixed = !uac2 && rates.singleOrNull() == targetRate
            if (!UsbNegotiation.accepts(info.value.profile, targetRate, measured, wrote || fixed)) {
                NativeUsbAudioBridge.nativeSetInterface(fd, alt.interfaceNumber, 0)
                failure = "采样率协商失败，${info.value.verification}"
                return@firstWorking false
            }
            applyCurrentVolumeLocked()
            val started = NativeUsbAudioBridge.nativeStart(
                handle = nativeHandle, fd = fd,
                outEndpoint = alt.outEndpointAddress, outMaxPacketSize = alt.outMaxPacketSize,
                outInterval = alt.outInterval, feedbackEndpoint = alt.feedbackEndpointAddress,
                feedbackMaxPacketSize = alt.feedbackMaxPacketSize, feedbackInterval = alt.feedbackInterval,
                sampleRate = targetRate, channels = alt.channels, subslotBytes = alt.subslotBytes,
                bitResolution = alt.bitResolution, isUac2 = uac2
            )
            if (!started) {
                NativeUsbAudioBridge.nativeSetInterface(fd, alt.interfaceNumber, 0)
                failure = "接口 ${alt.interfaceNumber}/${alt.altSetting} 等时传输启动失败"
                return@firstWorking false
            }
            supportedRates = rates
            true
        } ?: return failStream(failure)
        activeAltSetting = alt
        activeRateHz = targetRate
        streamingActive = true
        acquireWakeLock()

        latestActiveImpulse?.let { ir ->
            if (latestDspSettings.convolverEnabled) {
                scheduleImpulseAlignment(ir, targetRate)
            }
        }

        val isHs = NativeUsbAudioBridge.nativeIsHighSpeed(nativeHandle)
        val devName = currentUsbDevice?.productName?.trim().orEmpty().ifBlank { "USB Audio DAC" }
        val hasFb = alt.feedbackEndpointAddress != 0

        _state.value = _state.value.copy(
            phase = UsbExclusivePhase.STREAMING,
            deviceName = devName,
            supportedSampleRates = supportedRates,
            activeSampleRateHz = info.value.measured ?: 0,
            activeBitDepth = alt.bitResolution,
            activeSubslotBytes = alt.subslotBytes,
            isHighSpeed = isHs,
            hasFeedbackEndpoint = hasFb,
            feedbackLocked = false,
            feedbackHz = 0,
            volumeMode = currentVolumeModeLocked(),
            statusDetail = buildStreamingDetail(
                devName = devName,
                ver = alt.uacVersion,
                bitDepth = alt.bitResolution,
                subslotBytes = alt.subslotBytes,
                isHs = isHs,
                hasFb = hasFb
            ) + " · " + info.value.verification
        )
        publishDspTelemetryLocked(targetRate)
        return true
    }

    fun writePcm(buffer: ByteBuffer, inputEncoding: Int, inputChannels: Int): Int {
        if (callActive) return 0
        if (!streamingActive || nativeHandle == 0L) return -1
        val remaining = buffer.remaining()
        if (remaining <= 0) return 0

        val consumed = when {
            buffer.isDirect -> NativeUsbAudioBridge.nativeWriteDirectBuffer(
                nativeHandle, buffer, buffer.position(), remaining, inputEncoding, inputChannels
            )
            buffer.hasArray() -> NativeUsbAudioBridge.nativeWriteByteArray(
                nativeHandle, buffer.array(), buffer.arrayOffset() + buffer.position(), remaining, inputEncoding, inputChannels
            )
            else -> {
                val tmp = ByteArray(remaining)
                val savedPos = buffer.position()
                buffer.get(tmp)
                buffer.position(savedPos)
                NativeUsbAudioBridge.nativeWriteByteArray(
                    nativeHandle, tmp, 0, remaining, inputEncoding, inputChannels
                )
            }
        }
        if (consumed > 0) {
            buffer.position(buffer.position() + consumed)
        }
        return consumed
    }

    fun setPaused(paused: Boolean) {
        if (nativeHandle != 0L && streamingActive) {
            NativeUsbAudioBridge.nativeSetPaused(nativeHandle, paused)
            if (paused) releaseWakeLock() else acquireWakeLock()
        }
    }

    fun setEndOfStream(eos: Boolean) {
        if (nativeHandle != 0L && streamingActive) {
            NativeUsbAudioBridge.nativeSetEndOfStream(nativeHandle, eos)
        }
    }

    fun flush() {
        if (nativeHandle != 0L && streamingActive) {
            NativeUsbAudioBridge.nativeFlush(nativeHandle)
        }
    }

    fun stopStreamOnly() = synchronized(lock) {
        releaseWakeLock()
        if (nativeHandle != 0L && streamingActive) {
            NativeUsbAudioBridge.nativeStop(nativeHandle)
            val fd = connection?.fileDescriptor ?: -1
            val alt = activeAltSetting
            if (fd >= 0 && alt != null) {
                NativeUsbAudioBridge.nativeSetInterface(fd, alt.interfaceNumber, 0)
            }
            streamingActive = false
            if (connection != null) {
                _state.value = _state.value.copy(
                    phase = UsbExclusivePhase.READY_IDLE,
                    activeSampleRateHz = 0, activeBitDepth = 0, activeSubslotBytes = 0,
                    statusDetail = "USB 独占就绪，等待播放",
                    feedbackLocked = false,
                    feedbackHz = 0
                )
            }
        }
    }

    fun getFramesPlayed(): Long {
        if (nativeHandle == 0L || !streamingActive) return 0L
        return NativeUsbAudioBridge.nativeGetFramesPlayed(nativeHandle)
    }

    fun getBufferedFrames(): Long {
        if (nativeHandle == 0L || !streamingActive) return 0L
        return NativeUsbAudioBridge.nativeGetBufferedFrames(nativeHandle)
    }

    // Release once. Device callbacks cannot restart the failing driver until refresh or reconnect.
    internal fun failStream(reason: String): Boolean = synchronized(lock) {
        if (connection != null && !callActive) {
            releaseExclusiveLocked(reattachKernel = true)
            updateErrorState(reason)
            notifyRouteChanged()
        }
        false
    }

    fun hasStreamError(): Boolean =
        nativeHandle != 0L && streamingActive && NativeUsbAudioBridge.nativeHasError(nativeHandle)

    fun activeSampleRateHz(): Int = activeRateHz

    fun pollFeedbackTelemetry() {
        if (nativeHandle == 0L || !streamingActive) return
        val locked = NativeUsbAudioBridge.nativeIsFeedbackActive(nativeHandle)
        val hz = NativeUsbAudioBridge.nativeGetFeedbackHz(nativeHandle)
        val cur = _state.value
        if (cur.feedbackLocked != locked || abs(cur.feedbackHz - hz) >= 5) {
            _state.value = cur.copy(feedbackLocked = locked, feedbackHz = hz)
        }
    }

    fun releaseExclusive(reattachKernel: Boolean) = synchronized(lock) {
        releaseExclusiveLocked(reattachKernel)
    }

    private fun releaseExclusiveLocked(reattachKernel: Boolean) {
        releaseWakeLock()
        if (nativeHandle != 0L && streamingActive) {
            NativeUsbAudioBridge.nativeStop(nativeHandle)
            streamingActive = false
        }
        val conn = connection
        val fd = conn?.fileDescriptor ?: -1
        activeAltSetting?.let { alt ->
            if (fd >= 0) {
                NativeUsbAudioBridge.nativeSetInterface(fd, alt.interfaceNumber, 0)
            }
        }
        val releasedIntfNums = claimedInterfaces.map { it.id }.distinct()
        claimedInterfaces.forEach { intf ->
            runCatching { conn?.releaseInterface(intf) }
        }
        claimedInterfaces.clear()
        if (reattachKernel && fd >= 0 && NativeUsbAudioBridge.isLoaded) {
            releasedIntfNums.forEach { intfNum ->
                NativeUsbAudioBridge.nativeAttachKernelDriver(fd, intfNum)
            }
        }
        runCatching { conn?.close() }
        connection = null
        currentUsbDevice = null
        parsedDevice = null
        activeAltSetting = null
        volumeRange = null
        supportedRates = emptyList()
        activeRateHz = 0
    }

    private fun openAndClaimLocked(dev: UsbDevice) {
        synchronized(lock) {
            identify(dev)
            if (systemProfile || failedId == dev.deviceId) return
            // Covers hotplug, permission results and preference changes before the mode callback.
            if (callActive || !exclusiveEnabled || audio.mode != AudioManager.MODE_NORMAL) return
            if (currentUsbDevice?.deviceId == dev.deviceId && connection != null) return
            releaseExclusiveLocked(reattachKernel = true)
            if (!NativeUsbAudioBridge.isLoaded || nativeHandle == 0L) {
                updateErrorState("底层 USB 音频原生库未加载")
                return
            }
            val conn = runCatching { usbManager.openDevice(dev) }.getOrNull()
            if (conn == null) {
                updateErrorState("无法打开 USB 设备（请拔插小尾巴后重试授权）")
                return
            }
            val parsed = runCatching { conn.rawDescriptors?.let { UacDescriptorParser.parse(it) } }.getOrNull()
            if (parsed == null) {
                conn.close()
                updateErrorState("未解析出兼容的 UAC 1.0/2.0 PCM 音频流描述符")
                return
            }

            val intfIdsToClaim = buildSet {
                add(parsed.audioControlInterface)
                parsed.playbackAltSettings.forEach { add(it.interfaceNumber) }
            }
            val toClaim = mutableListOf<UsbInterface>()
            for (i in 0 until dev.interfaceCount) {
                val intf = dev.getInterface(i)
                if (intf.id in intfIdsToClaim && toClaim.none { it.id == intf.id }) {
                    toClaim.add(intf)
                }
            }

            if (toClaim.size != intfIdsToClaim.size) {
                conn.close()
                updateErrorState("设备未公开所需的 USB 音频接口")
                return
            }
            for (intf in toClaim) {
                if (!runCatching { conn.claimInterface(intf, true) }.getOrDefault(false)) {
                    connection = conn
                    releaseExclusiveLocked(reattachKernel = true)
                    updateErrorState("独占声明 USB 音频接口 ${intf.id} 失败（可能被其他独占播放器占用）")
                    return
                }
                claimedInterfaces.add(intf)
            }

            parsed.playbackAltSettings.map { it.interfaceNumber }.distinct().forEach { asIntf ->
                NativeUsbAudioBridge.nativeSetInterface(conn.fileDescriptor, asIntf, 0)
            }

            val uac2 = parsed.uacVersion == UacVersion.UAC_2
            val clock = if (uac2) resolveClock(conn, parsed, parsed.playbackAltSettings.first()) else 0
            val rates = when {
                clock > 0 -> queryUac2SampleRates(conn, parsed.audioControlInterface, clock)
                uac2 -> emptyList()
                else -> parsed.playbackAltSettings.flatMap { it.uac1SampleRates }.distinct().sorted()
            }
            _info.value = info.value.copy(version = parsed.uacVersion.label,
                formats = parsed.playbackAltSettings.map(UsbNegotiation::describe),
                rates = rates, clock = when {
                    clock > 0 -> "时钟源 #$clock"
                    uac2 -> "时钟源未知"
                    else -> "端点控制"
                }, failure = "", requested = 0, measured = null, selected = "")

            val volRange = if (parsed.uacVersion == UacVersion.UAC_2 && parsed.featureUnit?.hasVolumeControl == true) {
                queryUac2VolumeRange(conn, parsed.audioControlInterface, parsed.featureUnit.unitId)
            } else null

            if (parsed.uacVersion == UacVersion.UAC_2 && parsed.featureUnit?.hasMuteControl == true) {
                setUac2Mute(conn, parsed.audioControlInterface, parsed.featureUnit.unitId, false)
            }

            currentUsbDevice = dev
            connection = conn
            parsedDevice = parsed
            supportedRates = rates
            volumeRange = volRange
            applyCurrentVolumeLocked()

            val name = dev.productName?.trim().orEmpty().ifBlank { "USB Audio DAC" }
            val maxBits = parsed.playbackAltSettings.maxOfOrNull { it.bitResolution } ?: 24
            val hasFb = parsed.playbackAltSettings.any { it.feedbackEndpointAddress != 0 }

            _state.value = UsbExclusiveState(
                phase = UsbExclusivePhase.READY_IDLE,
                deviceName = name,
                vendorId = dev.vendorId,
                productId = dev.productId,
                hasPermission = true,
                isClaimed = true,
                uacVersion = parsed.uacVersion,
                supportedSampleRates = rates,
                hasFeedbackEndpoint = hasFb,
                volumeMode = currentVolumeModeLocked(),
                statusDetail = "已接管 $name（${parsed.uacVersion.label} · 最高 ${maxBits} bit），等待播放"
            )
            publishDspTelemetryLocked()
            Log.i(TAG, "Claimed USB DAC: $name (${parsed.uacVersion.label}) rates=$rates fu=${parsed.featureUnit} volRange=$volRange")
        }
    }

    private fun currentVolumeModeLocked(): UsbVolumeControlMode = when {
        fixedDigitalVolume -> UsbVolumeControlMode.FIXED_DIGITAL
        volumeRange != null -> UsbVolumeControlMode.UAC_HARDWARE
        else -> UsbVolumeControlMode.NATIVE_SOFT_GAIN
    }

    private fun applyCurrentVolume() = synchronized(lock) {
        applyCurrentVolumeLocked()
    }

    private fun applyCurrentVolumeLocked() {
        val conn = connection
        val parsed = parsedDevice
        val range = volumeRange
        val mode = currentVolumeModeLocked()

        when (mode) {
            UsbVolumeControlMode.FIXED_DIGITAL -> {
                if (nativeHandle != 0L) {
                    NativeUsbAudioBridge.nativeSetSoftwareGain(nativeHandle, 1.0f)
                }
                if (conn != null && parsed?.featureUnit != null && range != null) {
                    setUac2Volume(conn, parsed.audioControlInterface, parsed.featureUnit.unitId, range.maxDb256)
                }
            }

            UsbVolumeControlMode.UAC_HARDWARE -> {
                if (nativeHandle != 0L) {
                    NativeUsbAudioBridge.nativeSetSoftwareGain(nativeHandle, 1.0f)
                }
                if (conn != null && parsed?.featureUnit != null && range != null) {
                    val db256 = UacDescriptorParser.percentToUacDb256(volumePercent, range)
                    setUac2Volume(conn, parsed.audioControlInterface, parsed.featureUnit.unitId, db256)
                }
            }

            UsbVolumeControlMode.NATIVE_SOFT_GAIN -> {
                val gain = UacDescriptorParser.percentToLinearGain(volumePercent)
                if (nativeHandle != 0L) {
                    NativeUsbAudioBridge.nativeSetSoftwareGain(nativeHandle, gain)
                }
            }
        }
        _state.value = _state.value.copy(volumeMode = mode)
    }

    private fun resolveClock(conn: UsbDeviceConnection, parsed: UacParsedDevice, alt: UacAltSetting): Int {
        val selector = parsed.terminalClocks[alt.terminalLink] ?: return 0
        return UsbNegotiation.clock(parsed, selector) { id ->
            val pin = ByteArray(1)
            val n = conn.controlTransfer(0xA1, 0x01, 0x0100,
                (id shl 8) or parsed.audioControlInterface, pin, 1, 250)
            if (n == 1) pin[0].toInt() and 255 else 0
        }
    }

    private fun readRate(conn: UsbDeviceConnection, alt: UacAltSetting, ac: Int, clock: Int): Int? {
        val uac2 = alt.uacVersion == UacVersion.UAC_2
        val buf = ByteArray(if (uac2) 4 else 3)
        val count = if (uac2) {
            conn.controlTransfer(0xA1, 0x01, 0x0100, (clock shl 8) or ac, buf, 4, 250)
        } else {
            conn.controlTransfer(0xA2, 0x81, 0x0100, alt.outEndpointAddress, buf, 3, 250)
        }
        return UsbNegotiation.decodeRate(buf, count)
    }

    private fun queryUac2SampleRates(conn: UsbDeviceConnection, acIntf: Int, clockId: Int): List<Int> {
        val buf = ByteArray(256)
        val n = conn.controlTransfer(0xA1, 0x02, 0x0100, (clockId shl 8) or acIntf, buf, buf.size, 500)
        return if (n >= 2) UacDescriptorParser.parseUac2SampleRateRange(buf, n) else emptyList()
    }

    private fun setUac2SampleRate(conn: UsbDeviceConnection, acIntf: Int, clockId: Int, rateHz: Int): Boolean {
        val data = byteArrayOf(
            (rateHz and 0xFF).toByte(),
            ((rateHz shr 8) and 0xFF).toByte(),
            ((rateHz shr 16) and 0xFF).toByte(),
            ((rateHz shr 24) and 0xFF).toByte()
        )
        return conn.controlTransfer(0x21, 0x01, 0x0100, (clockId shl 8) or acIntf, data, 4, 500) == 4
    }

    private fun setUac1SampleRate(conn: UsbDeviceConnection, epAddr: Int, rateHz: Int): Boolean {
        val data = byteArrayOf(
            (rateHz and 0xFF).toByte(),
            ((rateHz shr 8) and 0xFF).toByte(),
            ((rateHz shr 16) and 0xFF).toByte()
        )
        return conn.controlTransfer(0x22, 0x01, 0x0100, epAddr, data, 3, 500) == 3
    }

    private fun queryUac2VolumeRange(conn: UsbDeviceConnection, acIntf: Int, fuId: Int): UacVolumeRange? {
        val buf = ByteArray(64)
        for (ch in listOf(0, 1)) {
            val n = conn.controlTransfer(0xA1, 0x02, 0x0200 or ch, (fuId shl 8) or acIntf, buf, buf.size, 400)
            val parsed = if (n >= 8) UacDescriptorParser.parseUac2VolumeRange(buf, n) else null
            if (parsed != null) return parsed
        }
        return null
    }

    private fun setUac2Volume(conn: UsbDeviceConnection, acIntf: Int, fuId: Int, db256: Int) {
        val data = byteArrayOf((db256 and 0xFF).toByte(), ((db256 shr 8) and 0xFF).toByte())
        val masterOk = conn.controlTransfer(0x21, 0x01, 0x0200, (fuId shl 8) or acIntf, data, 2, 300) == 2
        if (!masterOk) {
            conn.controlTransfer(0x21, 0x01, 0x0201, (fuId shl 8) or acIntf, data, 2, 300)
            conn.controlTransfer(0x21, 0x01, 0x0202, (fuId shl 8) or acIntf, data, 2, 300)
        }
    }

    private fun setUac2Mute(conn: UsbDeviceConnection, acIntf: Int, fuId: Int, muted: Boolean) {
        val data = byteArrayOf(if (muted) 1 else 0)
        conn.controlTransfer(0x21, 0x01, 0x0100, (fuId shl 8) or acIntf, data, 1, 300)
        conn.controlTransfer(0x21, 0x01, 0x0101, (fuId shl 8) or acIntf, data, 1, 300)
        conn.controlTransfer(0x21, 0x01, 0x0102, (fuId shl 8) or acIntf, data, 1, 300)
    }

    private fun findUsbAudioDevice(): UsbDevice? {
        return usbManager.deviceList.values.firstOrNull { dev ->
            var hasAc = false
            var hasIsoOut = false
            for (i in 0 until dev.interfaceCount) {
                val intf = dev.getInterface(i)
                if (intf.interfaceClass == UsbConstants.USB_CLASS_AUDIO) {
                    if (intf.interfaceSubclass == 1) hasAc = true
                    if (intf.interfaceSubclass == 2) {
                        for (e in 0 until intf.endpointCount) {
                            val ep = intf.getEndpoint(e)
                            if (ep.type == UsbConstants.USB_ENDPOINT_XFER_ISOC &&
                                ep.direction == UsbConstants.USB_DIR_OUT
                            ) {
                                hasIsoOut = true
                            }
                        }
                    }
                }
            }
            hasAc && hasIsoOut
        }
    }

    @Suppress("DEPRECATION")
    private fun extractUsbDevice(intent: Intent): UsbDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }
    }

    private fun updateErrorState(msg: String) {
        Log.e(TAG, msg)
        failedId = detectedId
        _info.value = info.value.copy(failure = msg)
        val dev = findUsbAudioDevice()
        _state.value = UsbExclusiveState(
            deviceName = info.value.name, vendorId = dev?.vendorId ?: 0, productId = dev?.productId ?: 0,
            hasPermission = dev?.let { usbManager.hasPermission(it) } == true,
            phase = UsbExclusivePhase.ERROR,
            statusDetail = msg
        )
    }

    private fun buildStreamingDetail(
        devName: String,
        ver: UacVersion,
        bitDepth: Int,
        subslotBytes: Int,
        isHs: Boolean,
        hasFb: Boolean
    ): String {
        val bus = if (isHs) "USB 2.0 HS" else "USB FS"
        val sync = if (hasFb) "显式反馈端点" else "无显式反馈端点"
        return "已独占直通 $devName（${ver.label} · $bus · $sync） · ${bitDepth}-bit (${subslotBytes * 8}-bit 槽位)，完全绕过 HyperOS SRC"
    }

    private fun acquireWakeLock() {
        runCatching {
            if (!wakeLock.isHeld) {
                wakeLock.acquire(21_600_000L)
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock.isHeld) {
                wakeLock.release()
            }
        }
    }

    fun release() {
        irLoadJob?.cancel()
        dspScope.cancel()
        releaseWakeLock()
        runCatching { context.unregisterReceiver(usbReceiver) }
        synchronized(lock) {
            releaseExclusiveLocked(reattachKernel = true)
            if (nativeHandle != 0L) {
                NativeUsbAudioBridge.nativeDestroy(nativeHandle)
                nativeHandle = 0L
            }
        }
    }

    companion object {
        private const val ACTION_USB_PERMISSION = "com.lenomusic.android.USB_DAC_PERMISSION"
        private const val TAG = "UsbExclusiveDac"
    }
}
