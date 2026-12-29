package com.lenomusic.engine.tag

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class AudioTagPayload(
    val title: String,
    val artist: String,
    val album: String = "",
    val lyrics: String = "",
    val coverBytes: ByteArray? = null,
    val coverMime: String = "image/jpeg"
)

/**
 * Pure Kotlin zero-dependency metadata writer for Android & JVM:
 * - MP3: writes standard ID3v2.3 header (TIT2, TPE1, TALB, USLT, APIC)
 * - FLAC: updates/inserts VORBIS_COMMENT (TITLE/ARTIST/ALBUM/LYRICS) and METADATA_BLOCK_PICTURE
 */
object AudioTagWriter {

    fun detectImageMime(bytes: ByteArray): String {
        if (bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte()
        ) return "image/png"
        return "image/jpeg"
    }

    fun writeTags(file: File, payload: AudioTagPayload): Boolean {
        if (!file.exists() || !file.isFile) return false
        return runCatching {
            val ext = file.extension.lowercase()
            when (ext) {
                "mp3" -> writeMp3Id3v23(file, payload)
                "flac" -> writeFlacMetadata(file, payload)
                else -> false
            }
        }.getOrDefault(false)
    }

    private fun writeMp3Id3v23(file: File, payload: AudioTagPayload): Boolean {
        val original = file.readBytes()
        var audioStart = 0
        if (original.size >= 10 &&
            original[0] == 'I'.code.toByte() &&
            original[1] == 'D'.code.toByte() &&
            original[2] == '3'.code.toByte()
        ) {
            val tagSize = decodeSyncSafe(original, 6)
            val totalHeader = 10 + tagSize
            if (totalHeader in 10..original.size) {
                audioStart = totalHeader
            }
        }

        val frames = ByteArrayOutputStream()
        if (payload.title.isNotBlank()) frames.write(buildId3TextFrame("TIT2", payload.title))
        if (payload.artist.isNotBlank()) frames.write(buildId3TextFrame("TPE1", payload.artist))
        if (payload.album.isNotBlank()) frames.write(buildId3TextFrame("TALB", payload.album))
        if (payload.lyrics.isNotBlank()) frames.write(buildId3UsltFrame(payload.lyrics))
        val cover = payload.coverBytes
        if (cover != null && cover.isNotEmpty()) {
            val mime = detectImageMime(cover)
            frames.write(buildId3ApicFrame(mime, cover))
        }

        val body = frames.toByteArray()
        val header = ByteArray(10)
        header[0] = 'I'.code.toByte()
        header[1] = 'D'.code.toByte()
        header[2] = '3'.code.toByte()
        header[3] = 3 // ID3v2.3
        header[4] = 0
        header[5] = 0
        encodeSyncSafe(body.size, header, 6)

        val tmp = File(file.parentFile, "${file.name}.tagtmp")
        tmp.outputStream().buffered().use { out ->
            out.write(header)
            out.write(body)
            out.write(original, audioStart, original.size - audioStart)
        }
        if (file.delete() && tmp.renameTo(file)) return true
        // Fallback overwrite
        file.writeBytes(tmp.readBytes())
        tmp.delete()
        return true
    }

    private fun buildId3TextFrame(id: String, text: String): ByteArray {
        val utf16 = text.toByteArray(Charsets.UTF_16)
        val payload = ByteArray(1 + utf16.size)
        payload[0] = 0x01 // UTF-16 with BOM
        System.arraycopy(utf16, 0, payload, 1, utf16.size)
        return wrapId3Frame(id, payload)
    }

    private fun buildId3UsltFrame(lyrics: String): ByteArray {
        val utf16 = lyrics.toByteArray(Charsets.UTF_16)
        val out = ByteArrayOutputStream()
        out.write(0x01) // UTF-16 with BOM
        out.write("eng".toByteArray(Charsets.ISO_8859_1))
        out.write(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x00)) // empty UTF-16 description
        out.write(utf16)
        return wrapId3Frame("USLT", out.toByteArray())
    }

    private fun buildId3ApicFrame(mime: String, imageBytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x00) // ISO-8859-1 description
        out.write(mime.toByteArray(Charsets.ISO_8859_1))
        out.write(0x00)
        out.write(0x03) // Front Cover
        out.write(0x00) // Empty description
        out.write(imageBytes)
        return wrapId3Frame("APIC", out.toByteArray())
    }

    private fun wrapId3Frame(id: String, payload: ByteArray): ByteArray {
        val buf = ByteBuffer.allocate(10 + payload.size).order(ByteOrder.BIG_ENDIAN)
        buf.put(id.toByteArray(Charsets.ISO_8859_1), 0, 4)
        buf.putInt(payload.size)
        buf.putShort(0)
        buf.put(payload)
        return buf.array()
    }

    private fun decodeSyncSafe(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0x7F) shl 21) or
            ((bytes[offset + 1].toInt() and 0x7F) shl 14) or
            ((bytes[offset + 2].toInt() and 0x7F) shl 7) or
            (bytes[offset + 3].toInt() and 0x7F)

    private fun encodeSyncSafe(value: Int, out: ByteArray, offset: Int) {
        out[offset] = ((value ushr 21) and 0x7F).toByte()
        out[offset + 1] = ((value ushr 14) and 0x7F).toByte()
        out[offset + 2] = ((value ushr 7) and 0x7F).toByte()
        out[offset + 3] = (value and 0x7F).toByte()
    }

    private fun writeFlacMetadata(file: File, payload: AudioTagPayload): Boolean {
        val raw = file.readBytes()
        if (raw.size < 4 ||
            raw[0] != 'f'.code.toByte() ||
            raw[1] != 'L'.code.toByte() ||
            raw[2] != 'a'.code.toByte() ||
            raw[3] != 'C'.code.toByte()
        ) return false

        val keptBlocks = mutableListOf<Pair<Int, ByteArray>>()
        var pos = 4
        var isLast = false
        while (!isLast && pos + 4 <= raw.size) {
            val headerByte = raw[pos].toInt() and 0xFF
            isLast = (headerByte and 0x80) != 0
            val blockType = headerByte and 0x7F
            val len = ((raw[pos + 1].toInt() and 0xFF) shl 16) or
                ((raw[pos + 2].toInt() and 0xFF) shl 8) or
                (raw[pos + 3].toInt() and 0xFF)
            pos += 4
            if (pos + len > raw.size) return false
            val blockData = raw.copyOfRange(pos, pos + len)
            pos += len
            // Replace existing Vorbis comment (4) and Picture (6) blocks
            val replaceVorbis = blockType == 4
            val replacePicture = blockType == 6 && payload.coverBytes != null && payload.coverBytes.isNotEmpty()
            if (!replaceVorbis && !replacePicture) {
                keptBlocks += blockType to blockData
            }
        }
        val audioOffset = pos

        val vorbisBlock = buildVorbisCommentBlock(payload)
        keptBlocks += 4 to vorbisBlock

        val cover = payload.coverBytes
        if (cover != null && cover.isNotEmpty()) {
            keptBlocks += 6 to buildFlacPictureBlock(detectImageMime(cover), cover)
        }

        val tmp = File(file.parentFile, "${file.name}.tagtmp")
        tmp.outputStream().buffered().use { out ->
            out.write("fLaC".toByteArray(Charsets.ISO_8859_1))
            keptBlocks.forEachIndexed { idx, (type, data) ->
                val lastFlag = if (idx == keptBlocks.lastIndex) 0x80 else 0x00
                out.write(lastFlag or (type and 0x7F))
                out.write((data.size ushr 16) and 0xFF)
                out.write((data.size ushr 8) and 0xFF)
                out.write(data.size and 0xFF)
                out.write(data)
            }
            out.write(raw, audioOffset, raw.size - audioOffset)
        }
        if (file.delete() && tmp.renameTo(file)) return true
        file.writeBytes(tmp.readBytes())
        tmp.delete()
        return true
    }

    private fun buildVorbisCommentBlock(payload: AudioTagPayload): ByteArray {
        val vendor = "LenoMusicAndroid".toByteArray(Charsets.UTF_8)
        val comments = mutableListOf<String>()
        if (payload.title.isNotBlank()) comments += "TITLE=${payload.title}"
        if (payload.artist.isNotBlank()) comments += "ARTIST=${payload.artist}"
        if (payload.album.isNotBlank()) comments += "ALBUM=${payload.album}"
        if (payload.lyrics.isNotBlank()) comments += "LYRICS=${payload.lyrics}"

        val out = ByteArrayOutputStream()
        fun writeLeInt(v: Int) {
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
            out.write((v ushr 16) and 0xFF)
            out.write((v ushr 24) and 0xFF)
        }
        writeLeInt(vendor.size)
        out.write(vendor)
        writeLeInt(comments.size)
        for (c in comments) {
            val cb = c.toByteArray(Charsets.UTF_8)
            writeLeInt(cb.size)
            out.write(cb)
        }
        return out.toByteArray()
    }

    private fun buildFlacPictureBlock(mime: String, imageBytes: ByteArray): ByteArray {
        val mimeBytes = mime.toByteArray(Charsets.ISO_8859_1)
        val buf = ByteBuffer.allocate(32 + mimeBytes.size + imageBytes.size).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(3) // Cover (front)
        buf.putInt(mimeBytes.size)
        buf.put(mimeBytes)
        buf.putInt(0) // Description length
        buf.putInt(0) // Width
        buf.putInt(0) // Height
        buf.putInt(0) // Color depth
        buf.putInt(0) // Indexed colors
        buf.putInt(imageBytes.size)
        buf.put(imageBytes)
        return buf.array()
    }
}
