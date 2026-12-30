package com.lenomusic.engine

import com.lenomusic.engine.model.FormatUtils
import com.lenomusic.engine.tag.AudioTagPayload
import com.lenomusic.engine.tag.AudioTagWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Port of LenoMusic `test/test_tag_embed.leno` (issue #37):
 * - Validates 4-byte PNG magic (89 50 4E 47) & 3-byte JPEG magic (FF D8 FF) and rejects non-images
 * - Verifies MP3 ID3v2.3 UTF-16LE CJK title/artist/album/USLT lyrics + PNG APIC round-trip
 * - Verifies FLAC Vorbis dual LYRICS/UNSYNCEDLYRICS + PNG PICTURE + rewrite preserving existing ALBUM
 */
class TagEmbedAndCoverTest {

    private fun fakePng(): ByteArray =
        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(800)

    private fun fakeJpg(): ByteArray =
        byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(800)

    @Test
    fun lyricsOnlyRewritePreservesArtworkAndAudio() {
        val tmp = kotlin.io.path.createTempDirectory("tag_rewrite").toFile()
        try {
            val audio = ByteArray(180_000) { it.toByte() }
            val flac = "fLaC".toByteArray() + byteArrayOf(0x80.toByte(), 0, 0, 34) + ByteArray(34)
            for (ext in listOf("flac", "mp3")) {
                val file = File(tmp, "test.$ext")
                file.writeBytes(if (ext == "mp3") audio else flac + audio)
                assertTrue(AudioTagWriter.writeTags(file, AudioTagPayload("Test", "Artist", coverBytes = fakePng())))
                assertTrue(AudioTagWriter.writeTags(file, AudioTagPayload("", "", lyrics = "new lyrics")))
                val tag = AudioTagWriter.readTags(file)
                assertEquals(fakePng().size, tag.coverBytesSize)
                assertEquals("image/png", tag.coverMime)
                assertEquals("Test", tag.title)
                assertEquals("new lyrics", tag.lyrics)
                val bytes = file.readBytes()
                assertTrue(audio.contentEquals(bytes.copyOfRange(bytes.size - audio.size, bytes.size)))
            }
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun invalidMetadataDoesNotReplaceOriginalFiles() {
        val tmp = kotlin.io.path.createTempDirectory("tag_invalid").toFile()
        try {
            val truncated = mapOf(
                "mp3" to ("ID3".toByteArray() + byteArrayOf(3, 0, 0, 0, 0, 1, 0)),
                "flac" to ("fLaC".toByteArray() + byteArrayOf(0x80.toByte(), 0, 0, 34))
            )
            for ((ext, bytes) in truncated) {
                val file = File(tmp, "invalid.$ext")
                file.writeBytes(bytes)
                assertFalse(AudioTagWriter.writeTags(file, AudioTagPayload("New", "Artist")))
                assertTrue(bytes.contentEquals(file.readBytes()))
            }
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun id3v24RetainsPictureAndFrameSizesWhenAddingLongText() {
        val file = kotlin.io.path.createTempFile("id3v24", ".mp3").toFile()
        try {
            file.writeBytes("ID3".toByteArray() + byteArrayOf(4, 0, 0, 0, 0, 0, 0) + ByteArray(1024))
            val lyrics = "长文本".repeat(256)
            assertTrue(AudioTagWriter.writeTags(file, AudioTagPayload("A", "B", coverBytes = fakeJpg())))
            assertTrue(AudioTagWriter.writeTags(file, AudioTagPayload("", "", lyrics = lyrics)))
            val result = AudioTagWriter.readTags(file)
            assertEquals(lyrics, result.lyrics)
            assertEquals(fakeJpg().size, result.coverBytesSize)
            assertEquals(4, file.readBytes()[3].toInt())
        } finally {
            file.delete()
        }
    }

    @Test
    fun coverMagicValidationRecognizesPngAndJpegAndRejectsGarbage() {
        assertTrue(FormatUtils.isValidCoverImage(fakePng()))
        assertTrue(FormatUtils.isValidCoverImage(fakeJpg()))
        assertFalse(FormatUtils.isValidCoverImage(ByteArray(800)))
        assertFalse(FormatUtils.isValidCoverImage(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x00) + ByteArray(800)))
        assertFalse(FormatUtils.isValidCoverImage(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()))) // < 400 bytes
    }

    @Test
    fun mp3AndFlacEmbedPngCoverAndCjkLyricsRoundTrip() {
        val tmpDir = kotlin.io.path.createTempDirectory("tag_embed_37").toFile()
        try {
            val png = fakePng()
            val jpg = fakeJpg()
            val lyric = "[00:00.000] 作词 : 大原ゆい子\n[00:05.120] 一縷\n"

            // MP3 round-trip
            val mp3 = File(tmpDir, "a.mp3")
            mp3.writeBytes(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00))
            assertTrue(
                AudioTagWriter.writeTags(
                    mp3,
                    AudioTagPayload("一縷", "大原ゆい子", "一縷", lyric, png)
                )
            )
            val m = AudioTagWriter.readTags(mp3)
            assertTrue(m.ok)
            assertEquals("一縷", m.title)
            assertEquals("大原ゆい子", m.artist)
            assertEquals("一縷", m.album)
            assertEquals(lyric, m.lyrics)
            assertEquals(png.size, m.coverBytesSize)
            assertEquals("image/png", m.coverMime)

            // FLAC round-trip + dual LYRICS/UNSYNCEDLYRICS
            val flac = File(tmpDir, "a.flac")
            flac.writeBytes("fLaC".toByteArray(Charsets.ISO_8859_1) + byteArrayOf(0x80.toByte(), 0, 0, 34) + ByteArray(34))
            assertTrue(
                AudioTagWriter.writeTags(
                    flac,
                    AudioTagPayload("一縷", "大原ゆい子", "一縷", lyric, png)
                )
            )
            val f = AudioTagWriter.readTags(flac)
            assertTrue(f.ok)
            assertEquals("一縷", f.title)
            assertEquals("大原ゆい子", f.artist)
            assertEquals("一縷", f.album)
            assertEquals(lyric, f.lyrics)
            assertEquals(png.size, f.coverBytesSize)
            assertEquals("image/png", f.coverMime)
            // Raw file must include both LYRICS= and UNSYNCEDLYRICS=
            val rawFlacText = String(flac.readBytes(), Charsets.UTF_8)
            assertTrue(rawFlacText.contains("LYRICS="))
            assertTrue(rawFlacText.contains("UNSYNCEDLYRICS="))

            // Rewrite FLAC with blank album -> preserves previous album and swaps cover to JPEG
            assertTrue(
                AudioTagWriter.writeTags(
                    flac,
                    AudioTagPayload("新标题", "新歌手", "", lyric, jpg)
                )
            )
            val f2 = AudioTagWriter.readTags(flac)
            assertEquals("新标题", f2.title)
            assertEquals("新歌手", f2.artist)
            assertEquals("一縷", f2.album)
            assertEquals(jpg.size, f2.coverBytesSize)
            assertEquals("image/jpeg", f2.coverMime)
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
