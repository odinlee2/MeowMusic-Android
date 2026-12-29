package com.lenomusic.android.dsp

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.min

data class DecodedImpulseWav(
    val sampleRateHz: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val isFloat: Boolean,
    val frameCount: Int,
    val interleavedSamples: DoubleArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DecodedImpulseWav) return false
        return sampleRateHz == other.sampleRateHz &&
            channels == other.channels &&
            bitsPerSample == other.bitsPerSample &&
            isFloat == other.isFloat &&
            frameCount == other.frameCount &&
            interleavedSamples.contentEquals(other.interleavedSamples)
    }

    override fun hashCode(): Int {
        var result = sampleRateHz
        result = 31 * result + channels
        result = 31 * result + bitsPerSample
        result = 31 * result + isFloat.hashCode()
        result = 31 * result + frameCount
        result = 31 * result + interleavedSamples.contentHashCode()
        return result
    }
}

object WavIrParser {
    private const val FORMAT_PCM = 1
    private const val FORMAT_IEEE_FLOAT = 3
    private const val FORMAT_EXTENSIBLE = 0xFFFE

    fun parse(bytes: ByteArray): DecodedImpulseWav? {
        if (bytes.size < 44) return null
        if (ascii(bytes, 0, 4) != "RIFF") return null
        if (ascii(bytes, 8, 4) != "WAVE") return null

        var audioFormat = 0
        var channels = 0
        var sampleRate = 0
        var bitsPerSample = 0
        var dataOffset = -1
        var dataSize = 0

        var pos = 12
        while (pos + 8 <= bytes.size) {
            val chunkId = ascii(bytes, pos, 4)
            val chunkSize = u32LE(bytes, pos + 4)
            val payloadStart = pos + 8
            if (chunkSize < 0 || payloadStart > bytes.size) break
            val availablePayload = min(chunkSize, bytes.size - payloadStart)

            when (chunkId) {
                "fmt " -> {
                    if (availablePayload >= 16) {
                        val rawFmt = u16LE(bytes, payloadStart)
                        channels = u16LE(bytes, payloadStart + 2)
                        sampleRate = u32LE(bytes, payloadStart + 4)
                        bitsPerSample = u16LE(bytes, payloadStart + 14)
                        audioFormat = if (rawFmt == FORMAT_EXTENSIBLE && availablePayload >= 40) {
                            u16LE(bytes, payloadStart + 24)
                        } else {
                            rawFmt
                        }
                    }
                }

                "data" -> {
                    dataOffset = payloadStart
                    dataSize = availablePayload
                    break
                }
            }

            val step = chunkSize + 8 + (chunkSize and 1)
            if (step <= 0) break
            pos += step
        }

        if (dataOffset < 0 || dataSize <= 0) return null
        if (channels != 1 && channels != 2 && channels != 4) return null
        if (sampleRate !in 8000..768000) return null

        val isFloat = when (audioFormat) {
            FORMAT_PCM -> false
            FORMAT_IEEE_FLOAT -> true
            else -> return null
        }

        if (!isFloat && bitsPerSample != 16 && bitsPerSample != 24 && bitsPerSample != 32) return null
        if (isFloat && bitsPerSample != 32) return null

        val bytesPerSample = bitsPerSample / 8
        val frameBytes = bytesPerSample * channels
        if (frameBytes <= 0) return null

        val rawFrames = dataSize / frameBytes
        val frameCount = min(rawFrames, sampleRate * 10)
        if (frameCount <= 0) return null

        val totalSamples = frameCount * channels
        val out = DoubleArray(totalSamples)

        if (isFloat) {
            val bb = ByteBuffer.wrap(bytes, dataOffset, frameCount * frameBytes)
                .order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until totalSamples) {
                val f = bb.float
                out[i] = if (abs(f) <= Float.MAX_VALUE) f.toDouble() else 0.0
            }
        } else {
            var p = dataOffset
            when (bitsPerSample) {
                16 -> {
                    val scale = 1.0 / 32768.0
                    for (i in 0 until totalSamples) {
                        val s16 = (((bytes[p + 1].toInt() and 0xFF) shl 8) or (bytes[p].toInt() and 0xFF)).toShort()
                        out[i] = s16.toDouble() * scale
                        p += 2
                    }
                }

                24 -> {
                    val scale = 1.0 / 8388608.0
                    for (i in 0 until totalSamples) {
                        val b0 = bytes[p].toInt() and 0xFF
                        val b1 = bytes[p + 1].toInt() and 0xFF
                        val b2 = bytes[p + 2].toInt() and 0xFF
                        val s24 = ((b0 or (b1 shl 8) or (b2 shl 16)) shl 8) shr 8
                        out[i] = s24.toDouble() * scale
                        p += 3
                    }
                }

                32 -> {
                    val scale = 1.0 / 2147483648.0
                    for (i in 0 until totalSamples) {
                        val s32 = (bytes[p].toInt() and 0xFF) or
                            ((bytes[p + 1].toInt() and 0xFF) shl 8) or
                            ((bytes[p + 2].toInt() and 0xFF) shl 16) or
                            ((bytes[p + 3].toInt() and 0xFF) shl 24)
                        out[i] = s32.toDouble() * scale
                        p += 4
                    }
                }
            }
        }

        return DecodedImpulseWav(
            sampleRateHz = sampleRate,
            channels = channels,
            bitsPerSample = bitsPerSample,
            isFloat = isFloat,
            frameCount = frameCount,
            interleavedSamples = out
        )
    }

    private fun ascii(buf: ByteArray, off: Int, len: Int): String =
        String(buf, off, len, Charsets.US_ASCII)

    private fun u16LE(buf: ByteArray, off: Int): Int =
        (buf[off].toInt() and 0xFF) or ((buf[off + 1].toInt() and 0xFF) shl 8)

    private fun u32LE(buf: ByteArray, off: Int): Int =
        (buf[off].toInt() and 0xFF) or
            ((buf[off + 1].toInt() and 0xFF) shl 8) or
            ((buf[off + 2].toInt() and 0xFF) shl 16) or
            ((buf[off + 3].toInt() and 0xFF) shl 24)
}
