package com.lenomusic.android.playback

import java.nio.ByteBuffer

object NativeUsbAudioBridge {
    const val ENC_PCM_16BIT: Int = 1
    const val ENC_PCM_24BIT: Int = 2
    const val ENC_PCM_32BIT: Int = 3
    const val ENC_PCM_FLOAT: Int = 4

    val isLoaded: Boolean = runCatching {
        System.loadLibrary("meow_usb_audio")
        true
    }.getOrDefault(false)

    external fun nativeCreate(): Long
    external fun nativeDestroy(handle: Long)
    external fun nativeSetInterface(fd: Int, interfaceNumber: Int, altSetting: Int): Boolean
    external fun nativeAttachKernelDriver(fd: Int, interfaceNumber: Int): Boolean
    external fun nativeStart(
        handle: Long,
        fd: Int,
        outEndpoint: Int,
        outMaxPacketSize: Int,
        outInterval: Int,
        feedbackEndpoint: Int,
        feedbackMaxPacketSize: Int,
        feedbackInterval: Int,
        sampleRate: Int,
        channels: Int,
        subslotBytes: Int,
        bitResolution: Int,
        isUac2: Boolean
    ): Boolean

    external fun nativeStop(handle: Long)
    external fun nativeSetPaused(handle: Long, paused: Boolean)
    external fun nativeSetEndOfStream(handle: Long, eos: Boolean)
    external fun nativeFlush(handle: Long)
    external fun nativeSetSoftwareGain(handle: Long, gain: Float)
    external fun nativeWriteDirectBuffer(
        handle: Long,
        directBuf: ByteBuffer,
        offset: Int,
        length: Int,
        inputEncoding: Int,
        inputChannels: Int
    ): Int

    external fun nativeWriteByteArray(
        handle: Long,
        array: ByteArray,
        offset: Int,
        length: Int,
        inputEncoding: Int,
        inputChannels: Int
    ): Int

    external fun nativeGetFramesPlayed(handle: Long): Long
    external fun nativeGetBufferedFrames(handle: Long): Long
    external fun nativeHasError(handle: Long): Boolean
    external fun nativeIsFeedbackActive(handle: Long): Boolean
    external fun nativeGetFeedbackHz(handle: Long): Int
    external fun nativeIsHighSpeed(handle: Long): Boolean
    external fun nativeGetUnderrunCount(handle: Long): Long
    external fun nativeGetUrbErrorCount(handle: Long): Long

    // 64-bit double-precision Native DSP (TDF-II PEQ + Partitioned FFT Convolver + TPDF Dither)
    external fun nativeSetBitPerfectBypass(handle: Long, bypass: Boolean)
    external fun nativeSetPeqEnabled(handle: Long, enabled: Boolean)
    external fun nativeSetPeqConfig(
        handle: Long,
        enabled: BooleanArray,
        types: IntArray,
        freqs: DoubleArray,
        gainsDb: DoubleArray,
        qs: DoubleArray,
        autoPreamp: Boolean,
        manualPreampDb: Double
    )

    external fun nativeSetConvolverEnabled(handle: Long, enabled: Boolean)
    external fun nativeSetConvolverWetMix(handle: Long, wetMix: Double)
    external fun nativeSetTpdfDitherEnabled(handle: Long, enabled: Boolean)
    external fun nativeClearImpulse(handle: Long)
    external fun nativeTryActivateCachedImpulse(handle: Long, cacheKey: String): Boolean
    external fun nativeLoadImpulse(
        handle: Long,
        cacheKey: String,
        interleavedSamples: DoubleArray,
        irChannels: Int,
        irSampleRateHz: Int,
        targetSampleRateHz: Int,
        normalizeLoudness: Boolean
    ): Boolean

    external fun nativeGetAutoPreampDb(handle: Long): Double
    external fun nativeGetTotalPreampDb(handle: Long): Double
    external fun nativeIsDspActive(handle: Long): Boolean
}
