package com.lenomusic.android.playback

import android.media.AudioDeviceInfo
import android.os.Build
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.AuxEffectInfo
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioSink
import java.nio.ByteBuffer

@OptIn(UnstableApi::class)
class HybridUsbAudioSink(
    private val fallbackSink: AudioSink,
    private val usbController: UsbExclusiveDacController,
    private val onActiveModeChanged: (usbExclusiveActive: Boolean) -> Unit = {}
) : AudioSink {

    private var listener: AudioSink.Listener? = null
    private var usingUsbDirect: Boolean = false
    private var configuredFormat: Format? = null
    private var inputEncoding: Int = NativeUsbAudioBridge.ENC_PCM_16BIT
    private var inputChannels: Int = 2
    private var usbSampleRateHz: Int = 48000
    private var playing: Boolean = false
    private var startMediaTimeUsSet: Boolean = false
    private var startMediaTimeUs: Long = 0L
    private var handledEndOfStream: Boolean = false
    private var playbackParameters: PlaybackParameters = PlaybackParameters.DEFAULT
    private var audioAttributes: AudioAttributes = AudioAttributes.DEFAULT
    private var lastTelemetryPollMs: Long = 0L

    override fun setListener(listener: AudioSink.Listener) {
        this.listener = listener
        fallbackSink.setListener(listener)
    }

    override fun setPlayerId(playerId: PlayerId?) {
        fallbackSink.setPlayerId(playerId)
    }

    override fun setClock(clock: Clock) {
        fallbackSink.setClock(clock)
    }

    override fun supportsFormat(format: Format): Boolean {
        if (usbController.isReadyForStreaming() && isSupportedRawPcm(format)) {
            return true
        }
        return fallbackSink.supportsFormat(format)
    }

    override fun getFormatSupport(format: Format): Int {
        if (usbController.isReadyForStreaming() && isSupportedRawPcm(format)) {
            return AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
        }
        return fallbackSink.getFormatSupport(format)
    }

    override fun getFormatOffloadSupport(format: Format): AudioOffloadSupport {
        if (usbController.isReadyForStreaming()) {
            return AudioOffloadSupport.DEFAULT_UNSUPPORTED
        }
        return fallbackSink.getFormatOffloadSupport(format)
    }

    override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        configuredFormat = inputFormat
        startMediaTimeUsSet = false
        startMediaTimeUs = 0L
        handledEndOfStream = false

        if (usbController.isReadyForStreaming() && !isSupportedRawPcm(inputFormat)) {
            usbController.failStream("解码格式不适合独占输出")
        }
        if (usbController.isReadyForStreaming() && isSupportedRawPcm(inputFormat)) {
            val nativeEnc = exoToNativeEncoding(inputFormat.pcmEncoding)
            val bits = exoToBitDepth(inputFormat.pcmEncoding)
            val sr = inputFormat.sampleRate
            val ch = inputFormat.channelCount
            val started = usbController.configureAndStartStream(sr, bits, ch)
            if (started && usbController.activeSampleRateHz() == sr) {
                fallbackSink.reset()
                usingUsbDirect = true
                inputEncoding = nativeEnc
                inputChannels = ch
                usbSampleRateHz = sr
                usbController.setPaused(!playing)
                onActiveModeChanged(true)
                return
            }
            usbController.stopStreamOnly()
        }

        if (usingUsbDirect) {
            usbController.stopStreamOnly()
            usingUsbDirect = false
        }
        onActiveModeChanged(false)
        fallbackSink.configure(inputFormat, specifiedBufferSize, outputChannels)
    }

    override fun play() {
        playing = true
        if (usingUsbDirect) {
            usbController.setPaused(false)
        } else {
            fallbackSink.play()
        }
    }

    override fun handleDiscontinuity() {
        if (usingUsbDirect) {
            startMediaTimeUsSet = false
        } else {
            fallbackSink.handleDiscontinuity()
        }
    }

    override fun handleBuffer(
        buffer: ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int
    ): Boolean {
        if (!usingUsbDirect) {
            return fallbackSink.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        }
        if (usbController.hasStreamError()) {
            if (usbController.onExclusiveAvailabilityChanged != null) return usbController.failStream("USB 等时传输中断")
            val fmt = configuredFormat ?: Format.Builder().build()
            throw AudioSink.WriteException(-1, fmt, false)
        }
        if (!startMediaTimeUsSet) {
            startMediaTimeUs = presentationTimeUs
            startMediaTimeUsSet = true
        }
        val consumed = usbController.writePcm(buffer, inputEncoding, inputChannels)
        if (consumed < 0) {
            if (usbController.onExclusiveAvailabilityChanged != null) return usbController.failStream("USB 写入失败（$consumed）")
            val fmt = configuredFormat ?: Format.Builder().build()
            throw AudioSink.WriteException(consumed, fmt, false)
        }
        return !buffer.hasRemaining()
    }

    override fun playToEndOfStream() {
        if (usingUsbDirect) {
            handledEndOfStream = true
            usbController.setEndOfStream(true)
        } else {
            fallbackSink.playToEndOfStream()
        }
    }

    override fun isEnded(): Boolean {
        return if (usingUsbDirect) {
            handledEndOfStream && !hasPendingData()
        } else {
            fallbackSink.isEnded()
        }
    }

    override fun hasPendingData(): Boolean {
        return if (usingUsbDirect) {
            usbController.getBufferedFrames() > 0L
        } else {
            fallbackSink.hasPendingData()
        }
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        if (!usingUsbDirect) {
            return fallbackSink.getCurrentPositionUs(sourceEnded)
        }
        if (!startMediaTimeUsSet || usbSampleRateHz <= 0) {
            return AudioSink.CURRENT_POSITION_NOT_SET
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastTelemetryPollMs >= 250L) {
            lastTelemetryPollMs = now
            usbController.pollFeedbackTelemetry()
        }
        val framesPlayed = usbController.getFramesPlayed()
        val playedUs = (1_000_000L * framesPlayed) / usbSampleRateHz
        return startMediaTimeUs + playedUs
    }

    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        this.playbackParameters = playbackParameters
        if (!usingUsbDirect) {
            fallbackSink.setPlaybackParameters(playbackParameters)
        }
    }

    override fun getPlaybackParameters(): PlaybackParameters {
        return if (usingUsbDirect) PlaybackParameters.DEFAULT else fallbackSink.playbackParameters
    }

    override fun setSkipSilenceEnabled(skipSilenceEnabled: Boolean) {
        fallbackSink.setSkipSilenceEnabled(skipSilenceEnabled)
    }

    override fun getSkipSilenceEnabled(): Boolean = fallbackSink.skipSilenceEnabled

    override fun setAudioAttributes(audioAttributes: AudioAttributes) {
        this.audioAttributes = audioAttributes
        fallbackSink.setAudioAttributes(audioAttributes)
    }

    override fun getAudioAttributes(): AudioAttributes? =
        fallbackSink.audioAttributes ?: audioAttributes

    override fun setAudioSessionId(audioSessionId: Int) {
        fallbackSink.setAudioSessionId(audioSessionId)
    }

    override fun setAuxEffectInfo(auxEffectInfo: AuxEffectInfo) {
        fallbackSink.setAuxEffectInfo(auxEffectInfo)
    }

    override fun setPreferredDevice(audioDeviceInfo: AudioDeviceInfo?) {
        fallbackSink.setPreferredDevice(audioDeviceInfo)
    }

    override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
        fallbackSink.setOutputStreamOffsetUs(outputStreamOffsetUs)
    }

    override fun getAudioTrackBufferSizeUs(): Long {
        return if (usingUsbDirect) 600_000L else fallbackSink.audioTrackBufferSizeUs
    }

    override fun enableTunnelingV21() {
        fallbackSink.enableTunnelingV21()
    }

    override fun disableTunneling() {
        fallbackSink.disableTunneling()
    }

    override fun setOffloadMode(offloadMode: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) fallbackSink.setOffloadMode(offloadMode)
    }

    override fun setOffloadDelayPadding(delayInFrames: Int, paddingInFrames: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) fallbackSink.setOffloadDelayPadding(delayInFrames, paddingInFrames)
    }

    override fun setVolume(volume: Float) {
        fallbackSink.setVolume(volume)
    }

    override fun pause() {
        playing = false
        if (usingUsbDirect) {
            usbController.setPaused(true)
        } else {
            fallbackSink.pause()
        }
    }

    override fun flush() {
        startMediaTimeUsSet = false
        startMediaTimeUs = 0L
        handledEndOfStream = false
        if (usingUsbDirect) {
            usbController.flush()
        }
        fallbackSink.flush()
    }

    override fun reset() {
        playing = false
        startMediaTimeUsSet = false
        startMediaTimeUs = 0L
        handledEndOfStream = false
        if (usingUsbDirect) {
            usbController.stopStreamOnly()
            usingUsbDirect = false
            onActiveModeChanged(false)
        }
        fallbackSink.reset()
    }

    override fun release() {
        reset()
        fallbackSink.release()
    }

    companion object {
        private fun isSupportedRawPcm(format: Format): Boolean {
            if (format.sampleMimeType != MimeTypes.AUDIO_RAW) return false
            if (format.channelCount !in 1..2) return false
            if (format.sampleRate !in 8000..768000) return false
            return exoToNativeEncoding(format.pcmEncoding) > 0
        }

        private fun exoToNativeEncoding(pcmEncoding: Int): Int = when (pcmEncoding) {
            C.ENCODING_PCM_16BIT -> NativeUsbAudioBridge.ENC_PCM_16BIT
            C.ENCODING_PCM_24BIT -> NativeUsbAudioBridge.ENC_PCM_24BIT
            C.ENCODING_PCM_32BIT -> NativeUsbAudioBridge.ENC_PCM_32BIT
            C.ENCODING_PCM_FLOAT -> NativeUsbAudioBridge.ENC_PCM_FLOAT
            else -> 0
        }

        private fun exoToBitDepth(pcmEncoding: Int): Int = when (pcmEncoding) {
            C.ENCODING_PCM_24BIT -> 24
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 32
            else -> 16
        }
    }
}
