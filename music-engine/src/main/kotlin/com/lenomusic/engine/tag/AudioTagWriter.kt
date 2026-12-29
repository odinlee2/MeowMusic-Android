package com.lenomusic.engine.tag

import com.lenomusic.engine.model.FormatUtils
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

data class ReadAudioTag(
    val ok: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val lyrics: String = "",
    val coverBytesSize: Int = 0,
    val coverMime: String = "",
    val sampleRate: Int = 0
)

/**
 * Pure Kotlin zero-dependency metadata reader/writer for Android & JVM (aligned with LenoMusic cd5054c / issue #37):
 * - MP3: writes standard ID3v2.3 header (TIT2, TPE1, TALB, USLT, APIC) using UTF-16LE with BOM
 * - FLAC: updates/inserts VORBIS_COMMENT (TITLE/ARTIST/ALBUM + dual LYRICS/UNSYNCEDLYRICS, preserving untouched fields)
 *   and METADATA_BLOCK_PICTURE (detecting both JPEG and PNG 4-byte magic, capping embed art at 1.5MB)
 */
object AudioTagWriter {

    fun detectImageMime(bytes: ByteArray): String? {
        if (bytes.size >= 4 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte()
        ) return "image/png"
        if (bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()
        ) return "image/jpeg"
        return null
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

    fun readTags(file: File): ReadAudioTag {
        if (!file.exists() || !file.isFile) return ReadAudioTag()
        return runCatching {
            when (file.extension.lowercase()) {
                "mp3" -> readMp3Id3v2(file)
                "flac" -> readFlacMetadata(file)
                else -> ReadAudioTag()
            }
        }.getOrDefault(ReadAudioTag())
    }

    private fun writeMp3Id3v23(file: File, payload: AudioTagPayload): Boolean {
        val original = file.readBytes()
        val existing = parseMp3TagBytes(original)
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

        val finalTitle = payload.title.ifBlank { existing.title }
        val finalArtist = payload.artist.ifBlank { existing.artist }
        val finalAlbum = payload.album.ifBlank { existing.album }
        val finalLyrics = payload.lyrics.ifBlank { existing.lyrics }

        val frames = ByteArrayOutputStream()
        if (finalTitle.isNotBlank()) frames.write(buildId3TextFrame("TIT2", finalTitle))
        if (finalArtist.isNotBlank()) frames.write(buildId3TextFrame("TPE1", finalArtist))
        if (finalAlbum.isNotBlank()) frames.write(buildId3TextFrame("TALB", finalAlbum))
        if (finalLyrics.isNotBlank()) frames.write(buildId3UsltFrame(finalLyrics))

        val cover = payload.coverBytes
        if (cover != null && cover.isNotEmpty() && cover.size <= FormatUtils.MAX_EMBED_COVER_BYTES) {
            val mime = detectImageMime(cover)
            if (mime != null) {
                frames.write(buildId3ApicFrame(mime, cover))
            }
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
        file.writeBytes(tmp.readBytes())
        tmp.delete()
        return true
    }

    private fun buildId3TextFrame(id: String, text: String): ByteArray {
        val utf16le = text.toByteArray(Charsets.UTF_16LE)
        val out = ByteArrayOutputStream(3 + utf16le.size)
        out.write(0x01) // UTF-16 with BOM (ID3v2.3)
        out.write(0xFF)
        out.write(0xFE)
        out.write(utf16le)
        return wrapId3Frame(id, out.toByteArray())
    }

    private fun buildId3UsltFrame(lyrics: String): ByteArray {
        val utf16le = lyrics.toByteArray(Charsets.UTF_16LE)
        val out = ByteArrayOutputStream(10 + utf16le.size)
        out.write(0x01) // UTF-16 with BOM (ID3v2.3)
        out.write("eng".toByteArray(Charsets.ISO_8859_1))
        out.write(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x00)) // empty UTF-16LE description + NUL
        out.write(0xFF)
        out.write(0xFE)
        out.write(utf16le)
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

    private fun readMp3Id3v2(file: File): ReadAudioTag = parseMp3TagBytes(file.readBytes())

    private fun parseMp3TagBytes(raw: ByteArray): ReadAudioTag {
        if (raw.size < 10 ||
            raw[0] != 'I'.code.toByte() ||
            raw[1] != 'D'.code.toByte() ||
            raw[2] != '3'.code.toByte()
        ) return ReadAudioTag()

        val majorVer = raw[3].toInt() and 0xFF
        val tagSize = decodeSyncSafe(raw, 6)
        val tagEnd = minOf(10 + tagSize, raw.size)
        var pos = 10

        var title = ""
        var artist = ""
        var album = ""
        var lyrics = ""
        var coverSize = 0
        var coverMime = ""

        while (pos + 10 <= tagEnd) {
            if (raw[pos] == 0.toByte()) break
            val frameId = String(raw, pos, 4, Charsets.ISO_8859_1)
            val frameSize = if (majorVer >= 4) {
                decodeSyncSafe(raw, pos + 4)
            } else {
                ByteBuffer.wrap(raw, pos + 4, 4).order(ByteOrder.BIG_ENDIAN).int
            }
            pos += 10
            if (frameSize <= 0 || pos + frameSize > tagEnd) break
            val data = raw.copyOfRange(pos, pos + frameSize)
            pos += frameSize

            when (frameId) {
                "TIT2" -> title = decodeId3String(data, 0)
                "TPE1" -> artist = decodeId3String(data, 0)
                "TALB" -> album = decodeId3String(data, 0)
                "USLT" -> {
                    if (data.size >= 5) {
                        val enc = data[0].toInt() and 0xFF
                        val descStart = 4
                        val textStart = findNullTerminatorAfter(data, descStart, enc)
                        if (textStart in descStart..data.size) {
                            lyrics = decodeEncodedBytes(enc, data, textStart, data.size - textStart)
                        }
                    }
                }
                "APIC" -> {
                    if (data.size > 4) {
                        val enc = data[0].toInt() and 0xFF
                        var idx = 1
                        while (idx < data.size && data[idx] != 0.toByte()) idx++
                        coverMime = String(data, 1, idx - 1, Charsets.ISO_8859_1)
                        val descStart = idx + 2 // skip NUL + picture type byte
                        if (descStart <= data.size) {
                            val imgStart = findNullTerminatorAfter(data, descStart, enc)
                            if (imgStart in descStart..data.size) {
                                coverSize = data.size - imgStart
                            }
                        }
                    }
                }
            }
        }
        return ReadAudioTag(
            ok = true,
            title = title,
            artist = artist,
            album = album,
            lyrics = lyrics,
            coverBytesSize = coverSize,
            coverMime = coverMime
        )
    }

    private fun decodeId3String(data: ByteArray, offset: Int): String {
        if (offset >= data.size) return ""
        val enc = data[offset].toInt() and 0xFF
        return decodeEncodedBytes(enc, data, offset + 1, data.size - offset - 1)
    }

    private fun decodeEncodedBytes(enc: Int, data: ByteArray, offset: Int, len: Int): String {
        if (len <= 0) return ""
        val slice = data.copyOfRange(offset, offset + len)
        val rawStr = when (enc) {
            0 -> String(slice, Charsets.ISO_8859_1)
            1 -> {
                if (slice.size >= 2 && slice[0] == 0xFF.toByte() && slice[1] == 0xFE.toByte()) {
                    String(slice, 2, slice.size - 2, Charsets.UTF_16LE)
                } else if (slice.size >= 2 && slice[0] == 0xFE.toByte() && slice[1] == 0xFF.toByte()) {
                    String(slice, 2, slice.size - 2, Charsets.UTF_16BE)
                } else {
                    String(slice, Charsets.UTF_16)
                }
            }
            2 -> String(slice, Charsets.UTF_16BE)
            3 -> String(slice, Charsets.UTF_8)
            else -> String(slice, Charsets.UTF_8)
        }
        return rawStr.trimEnd('\u0000')
    }

    private fun findNullTerminatorAfter(data: ByteArray, start: Int, enc: Int): Int {
        var i = start
        if (enc == 1 || enc == 2) {
            while (i + 1 < data.size) {
                if (data[i] == 0.toByte() && data[i + 1] == 0.toByte()) return i + 2
                i += 2
            }
        } else {
            while (i < data.size) {
                if (data[i] == 0.toByte()) return i + 1
                i++
            }
        }
        return data.size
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

        val cover = payload.coverBytes
        val validCoverMime = if (cover != null && cover.isNotEmpty() && cover.size <= FormatUtils.MAX_EMBED_COVER_BYTES) {
            detectImageMime(cover)
        } else null

        val keptBlocks = mutableListOf<Pair<Int, ByteArray>>()
        var existingVorbis: List<String> = emptyList()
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

            when (blockType) {
                4 -> existingVorbis = parseVorbisComments(blockData)
                6 -> {
                    // Keep existing picture if no valid replacement cover was provided
                    if (validCoverMime == null) keptBlocks += blockType to blockData
                }
                else -> keptBlocks += blockType to blockData
            }
        }
        val audioOffset = pos

        val vorbisBlock = buildVorbisCommentBlock(payload, existingVorbis)
        keptBlocks += 4 to vorbisBlock

        if (cover != null && validCoverMime != null) {
            keptBlocks += 6 to buildFlacPictureBlock(validCoverMime, cover)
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

    private fun readFlacMetadata(file: File): ReadAudioTag {
        val raw = file.readBytes()
        if (raw.size < 4 ||
            raw[0] != 'f'.code.toByte() ||
            raw[1] != 'L'.code.toByte() ||
            raw[2] != 'a'.code.toByte() ||
            raw[3] != 'C'.code.toByte()
        ) return ReadAudioTag()

        var title = ""
        var artist = ""
        var album = ""
        var lyrics = ""
        var coverSize = 0
        var coverMime = ""
        var sampleRate = 0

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
            if (pos + len > raw.size) break
            val blockData = raw.copyOfRange(pos, pos + len)
            pos += len

            when (blockType) {
                0 -> {
                    // STREAMINFO: bytes 10..12 hold 20-bit sample rate
                    if (blockData.size >= 14) {
                        sampleRate = ((blockData[10].toInt() and 0xFF) shl 12) or
                            ((blockData[11].toInt() and 0xFF) shl 4) or
                            ((blockData[12].toInt() and 0xF0) ushr 4)
                    }
                }
                4 -> {
                    for (entry in parseVorbisComments(blockData)) {
                        val eq = entry.indexOf('=')
                        if (eq <= 0) continue
                        val key = entry.substring(0, eq).uppercase()
                        val value = entry.substring(eq + 1)
                        when (key) {
                            "TITLE" -> if (title.isEmpty()) title = value
                            "ARTIST" -> if (artist.isEmpty()) artist = value
                            "ALBUM" -> if (album.isEmpty()) album = value
                            "LYRICS", "UNSYNCEDLYRICS" -> if (lyrics.isEmpty()) lyrics = value
                        }
                    }
                }
                6 -> {
                    if (blockData.size >= 32) {
                        val buf = ByteBuffer.wrap(blockData).order(ByteOrder.BIG_ENDIAN)
                        buf.int // picture type
                        val mimeLen = buf.int
                        if (mimeLen >= 0 && 8 + mimeLen + 24 <= blockData.size) {
                            val mimeBytes = ByteArray(mimeLen)
                            buf.get(mimeBytes)
                            coverMime = String(mimeBytes, Charsets.ISO_8859_1)
                            val descLen = buf.int
                            if (descLen >= 0 && buf.remaining() >= descLen + 20) {
                                buf.position(buf.position() + descLen + 16) // desc + w + h + depth + colors
                                coverSize = buf.int
                            }
                        }
                    }
                }
            }
        }
        return ReadAudioTag(
            ok = true,
            title = title,
            artist = artist,
            album = album,
            lyrics = lyrics,
            coverBytesSize = coverSize,
            coverMime = coverMime,
            sampleRate = sampleRate
        )
    }

    private fun parseVorbisComments(blockData: ByteArray): List<String> {
        if (blockData.size < 8) return emptyList()
        val buf = ByteBuffer.wrap(blockData).order(ByteOrder.LITTLE_ENDIAN)
        val vendorLen = buf.int
        if (vendorLen < 0 || vendorLen + 8 > blockData.size) return emptyList()
        buf.position(4 + vendorLen)
        val count = buf.int
        if (count <= 0) return emptyList()
        val out = mutableListOf<String>()
        repeat(count) {
            if (buf.remaining() < 4) return out
            val len = buf.int
            if (len < 0 || buf.remaining() < len) return out
            val bytes = ByteArray(len)
            buf.get(bytes)
            out += String(bytes, Charsets.UTF_8)
        }
        return out
    }

    private fun buildVorbisCommentBlock(payload: AudioTagPayload, existingComments: List<String>): ByteArray {
        val vendor = "MeowMusicAndroid".toByteArray(Charsets.UTF_8)
        val replaceKeys = mutableSetOf<String>()
        if (payload.title.isNotBlank()) replaceKeys += "TITLE"
        if (payload.artist.isNotBlank()) replaceKeys += "ARTIST"
        if (payload.album.isNotBlank()) replaceKeys += "ALBUM"
        if (payload.lyrics.isNotBlank()) {
            replaceKeys += "LYRICS"
            replaceKeys += "UNSYNCEDLYRICS"
        }

        val comments = mutableListOf<String>()
        // Preserve untouched existing tags (e.g., ALBUM when rewriting with empty album, DATE, TRACKNUMBER)
        for (c in existingComments) {
            val eq = c.indexOf('=')
            val key = if (eq > 0) c.substring(0, eq).uppercase() else ""
            if (key !in replaceKeys) {
                comments += c
            }
        }
        if (payload.title.isNotBlank()) comments += "TITLE=${payload.title}"
        if (payload.artist.isNotBlank()) comments += "ARTIST=${payload.artist}"
        if (payload.album.isNotBlank()) comments += "ALBUM=${payload.album}"
        // Dual-write LYRICS and UNSYNCEDLYRICS (LenoMusic cd5054c / issue #37)
        if (payload.lyrics.isNotBlank()) {
            comments += "LYRICS=${payload.lyrics}"
            comments += "UNSYNCEDLYRICS=${payload.lyrics}"
        }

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
