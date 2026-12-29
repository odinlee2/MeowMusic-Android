package com.lenomusic.engine

import com.lenomusic.engine.model.DownloadFolderMode
import com.lenomusic.engine.model.FormatUtils
import com.lenomusic.engine.model.NameOrder
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.SourceId
import com.lenomusic.engine.sources.KugouSource
import com.lenomusic.engine.sources.KuwoSource
import com.lenomusic.engine.sources.YinyuekuSource
import com.lenomusic.engine.tag.AudioTagPayload
import com.lenomusic.engine.tag.AudioTagWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ParsingAndTagTest {

    @Test
    fun kuwoMinfoToleratesDirtySizesAndPicksLargest() {
        val minfo = "level:zp,bitrate:4000,format:zp,size:zpMb;level:h,bitrate:128,format:mp3,size:999.06Kb;level:ff,bitrate:2000,format:flac,size:43.64Mb"
        val (ext, bytes) = KuwoSource.parseMinfoBest(minfo)
        assertEquals("flac", ext)
        assertEquals((43.64 * 1048576).toLong(), bytes)
    }

    @Test
    fun kugouMergesWebResMasterAndCover() {
        val tracks = listOf(
            SongTrack(
                id = "abc123",
                name = "晴天",
                artist = "周杰伦",
                ext = "flac",
                sizeBytes = 20_000_000L,
                source = SourceId.KUGOU
            )
        )
        val webJson = """
            {
              "data": {
                "lists": [
                  {
                    "FileHash": "abc123",
                    "ResFileHash": "RES999",
                    "ResFileSize": 45000000,
                    "Image": "http://imge.kugou.com/stdmusic/{size}/20260101.jpg"
                  }
                ]
              }
            }
        """.trimIndent()
        val merged = KugouSource.mergeWebMetadata(
            tracks,
            KugouSource.parseWebRes(webJson),
            KugouSource.parseWebImages(webJson)
        )
        assertEquals("RES999", merged[0].id)
        assertEquals(45_000_000L, merged[0].sizeBytes)
        assertEquals("http://imge.kugou.com/stdmusic/480/20260101.jpg", merged[0].coverUrl)
    }

    @Test
    fun yinyuekuParsesSearchArrayAndCompositeId() {
        val body = """
            [{"id":"186016","name":"晴天","artist":["周杰伦"],"album":"叶惠美","source":"netease","sign":"sig123","lyric_id":"186016","pic_id":"pic77"}]
        """.trimIndent()
        val rows = YinyuekuSource.parseSearchBody(body)
        assertEquals(1, rows.size)
        val parts = YinyuekuSource.parseId(rows[0].id)
        assertEquals("netease", parts[0])
        assertEquals("186016", parts[1])
        assertEquals("sig123", parts[2])
        assertEquals("186016", parts[3])
        assertEquals("pic77", parts[4])
    }

    @Test
    fun audioHeaderAndFileNamingChecks() {
        assertTrue(FormatUtils.isAudioHeaderValid("fLaC\u0000\u0000".toByteArray(), requireFlac = true))
        assertFalse(FormatUtils.isAudioHeaderValid("ID3\u0003\u0000".toByteArray(), requireFlac = true))
        assertTrue(FormatUtils.isAudioHeaderValid("ID3\u0003\u0000".toByteArray(), requireFlac = false))

        val t = SongTrack(id = "1", name = "A/B", artist = "歌手", album = "经典专辑", ext = "flac")
        assertEquals("A_B - 歌手.flac", t.buildFileName(NameOrder.NAME_ARTIST))
        assertEquals("歌手 - A_B.flac", t.buildFileName(NameOrder.ARTIST_NAME))
        assertEquals("", t.buildSubFolderPath(DownloadFolderMode.FLAT))
        assertEquals("歌手", t.buildSubFolderPath(DownloadFolderMode.BY_ARTIST))
        assertEquals("歌手/经典专辑", t.buildSubFolderPath(DownloadFolderMode.BY_ARTIST_ALBUM))
        assertEquals("华语", t.buildSubFolderPath(DownloadFolderMode.BY_LANGUAGE))
    }

    @Test
    fun audioTagWriterWritesValidMp3AndFlacHeaders() {
        val tmpDir = kotlin.io.path.createTempDirectory("leno_tag_test").toFile()
        try {
            val mp3 = File(tmpDir, "test.mp3")
            mp3.writeBytes(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00, 0x11, 0x22))
            assertTrue(
                AudioTagWriter.writeTags(
                    mp3,
                    AudioTagPayload("晴天", "周杰伦", "叶惠美", "[00:01.00]故事", byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()))
                )
            )
            val mp3Bytes = mp3.readBytes()
            assertEquals("ID3", String(mp3Bytes, 0, 3, Charsets.ISO_8859_1))

            val flac = File(tmpDir, "test.flac")
            // Minimal valid FLAC: "fLaC" + last STREAMINFO (type 0, len 4) + fake audio frame
            flac.writeBytes(
                "fLaC".toByteArray(Charsets.ISO_8859_1) +
                    byteArrayOf(0x80.toByte(), 0x00, 0x00, 0x04, 1, 2, 3, 4, 0xFF.toByte(), 0xF8.toByte())
            )
            assertTrue(
                AudioTagWriter.writeTags(
                    flac,
                    AudioTagPayload("晴天", "周杰伦", "叶惠美", "[00:01.00]故事", byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()))
                )
            )
            val flacBytes = flac.readBytes()
            assertEquals("fLaC", String(flacBytes, 0, 4, Charsets.ISO_8859_1))
            assertTrue(flacBytes.size > 40)
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
