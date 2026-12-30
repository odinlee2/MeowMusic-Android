package com.lenomusic.engine

import com.lenomusic.engine.download.RangeDownloadEngine
import com.lenomusic.engine.model.FormatUtils
import com.lenomusic.engine.model.DownloadOptions
import com.lenomusic.engine.model.DownloadStatus
import com.lenomusic.engine.model.DownloadTaskItem
import com.lenomusic.engine.model.SongTrack
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import com.lenomusic.engine.net.EngineHttpClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Offline deterministic regression tests ported from LenoMusic `test/test_dl_truncate.leno`:
 * 1) Normal multi-chunk 206 download
 * 2) HTTP 200 full response truncated mid-stream -> must fail (-1), never report completion
 * 3) HTTP 206 chunk 2 disconnects mid-stream -> must preserve prefix and resume cleanly
 * 4) HTTP 206 chunk 2 returns empty body -> must retry instead of treating partial file as done
 * 5) HTTP 206 returns wrong Content-Range start offset -> must reject duplicate prefix
 */
class RangeDownloadTruncateTest {

    private val totalSize = (RangeDownloadEngine.CHUNK_SIZE + 524_288L).toInt() // 1.5 MB (> 1MB chunk)

    private fun makePayload(): ByteArray = ByteArray(totalSize) { idx -> ('A'.code + (idx % 26)).toByte() }

    private fun parseRangeStart(req: String): Int {
        val idx = req.indexOf("Range: bytes=", ignoreCase = true)
        if (idx < 0) return 0
        val tail = req.substring(idx + 13)
        val dash = tail.indexOf('-')
        val head = if (dash > 0) tail.substring(0, dash) else tail
        return head.trim().toIntOrNull() ?: 0
    }

    private fun startMockServer(
        full: ByteArray,
        handler: (req: String, start: Int, attempt: Int, out: java.io.OutputStream) -> Unit
    ): Pair<ServerSocket, Thread> {
        val srv = ServerSocket(0)
        val counter = AtomicInteger(0)
        val t = thread(isDaemon = true) {
            while (!srv.isClosed) {
                val cli = try {
                    srv.accept()
                } catch (_: Exception) {
                    break
                }
                try {
                    cli.soTimeout = 5000
                    val inp = cli.getInputStream()
                    val buf = ByteArray(4096)
                    val sb = StringBuilder()
                    while (!sb.contains("\r\n\r\n")) {
                        val n = inp.read(buf)
                        if (n <= 0) break
                        sb.append(String(buf, 0, n, Charsets.ISO_8859_1))
                    }
                    val req = sb.toString()
                    if (req.isNotEmpty()) {
                        val start = parseRangeStart(req)
                        handler(req, start, counter.incrementAndGet(), cli.getOutputStream())
                        cli.getOutputStream().flush()
                    }
                } catch (_: Exception) {
                    // Expected on simulated disconnects
                } finally {
                    runCatching { cli.close() }
                }
            }
        }
        return srv to t
    }

    private fun send206(out: java.io.OutputStream, full: ByteArray, start: Int, chunkSize: Int) {
        val end = minOf(start + chunkSize - 1, full.size - 1)
        val len = end - start + 1
        val hdr = "HTTP/1.1 206 Partial Content\r\n" +
            "Content-Type: application/octet-stream\r\n" +
            "Accept-Ranges: bytes\r\n" +
            "Content-Range: bytes $start-$end/${full.size}\r\n" +
            "Content-Length: $len\r\n" +
            "Connection: close\r\n\r\n"
        out.write(hdr.toByteArray(Charsets.ISO_8859_1))
        out.write(full, start, len)
    }

    @Test
    fun parseContentRangeStartAndTotal() {
        assertEquals(0L, FormatUtils.parseContentRangeStart("bytes 0-1048575/26012257"))
        assertEquals(1048576L, FormatUtils.parseContentRangeStart("bytes 1048576-2097151/26012257"))
        assertEquals(-1L, FormatUtils.parseContentRangeStart("bytes */26012257"))
        assertEquals(26012257L, FormatUtils.parseContentRangeTotal("bytes */26012257"))
    }

    @Test
    fun changedLengthForcesFreshTransfer() {
        val full = makePayload()
        val (srv, _) = startMockServer(full) { _, start, _, out ->
            send206(out, full, start, RangeDownloadEngine.CHUNK_SIZE.toInt())
        }
        val part = File.createTempFile("changed", ".part")
        try {
            part.writeBytes(ByteArray(512))
            val size = RangeDownloadEngine().downloadUrlToFile("http://127.0.0.1:" + srv.localPort + "/data",
                part, knownTotalBytes = full.size.toLong() + 1)
            assertEquals(full.size.toLong(), size)
            assertArrayEquals(full, part.readBytes())
        } finally {
            srv.close()
            part.delete()
        }
    }

    @Test
    fun cachedPrefixStartsFirstRangeAtExactOffset() = runBlocking {
        val full = makePayload()
        val first = AtomicInteger(-1)
        val (srv, _) = startMockServer(full) { _, start, _, out ->
            first.compareAndSet(-1, start)
            send206(out, full, start, RangeDownloadEngine.CHUNK_SIZE.toInt())
        }
        val dir = kotlin.io.path.createTempDirectory().toFile()
        try {
            val song = SongTrack("1", "fixture", "test", ext = "flac", sizeBytes = full.size.toLong(),
                directUrl = "http://127.0.0.1:" + srv.localPort + "/test.flac")
            val task = DownloadTaskItem("test", song, DownloadOptions(embedTags = false, downloadLyric = false))
            val result = RangeDownloadEngine().executeTask(task, dir, { _, _, part ->
                part.writeBytes(full.copyOf(128000))
                part.length()
            }, { false }, {})
            assertEquals(128000, first.get())
            assertEquals(DownloadStatus.COMPLETED, result.status)
            assertArrayEquals(full, File(result.outputPath).readBytes())
        } finally {
            srv.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun simultaneousSameNameDownloadsKeepBothVersionsAndSeparateParts() = runBlocking {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        try {
            val engine = RangeDownloadEngine()
            val results = (1..2).map { id ->
                async {
                    val song = SongTrack(id.toString(), "fixture", "test", ext = "flac", sizeBytes = 65536,
                        directUrl = "http://127.0.0.1:1/test.flac")
                    val task = DownloadTaskItem("task$id", song, DownloadOptions(embedTags = false, downloadLyric = false))
                    engine.executeTask(task, dir, { _, _, part ->
                        part.writeBytes(ByteArray(65536) { id.toByte() })
                        part.length()
                    }, { false }, {})
                }
            }.awaitAll()
            assertEquals(2, results.map { it.outputPath }.distinct().size)
            results.forEachIndexed { index, result ->
                assertEquals(DownloadStatus.COMPLETED, result.status)
                assertArrayEquals(ByteArray(65536) { (index + 1).toByte() }, File(result.outputPath).readBytes())
            }
            assertTrue(dir.walkTopDown().none { it.extension == "part" })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun normalMultiChunk206MatchesByteForByte() {
        val full = makePayload()
        val (srv, _) = startMockServer(full) { _, start, _, out ->
            send206(out, full, start, RangeDownloadEngine.CHUNK_SIZE.toInt())
        }
        val tmpDir = kotlin.io.path.createTempDirectory("dl_trunc_ok").toFile()
        try {
            val outFile = File(tmpDir, "song.flac.part")
            val engine = RangeDownloadEngine(EngineHttpClient(connectTimeoutSec = 5, readTimeoutSec = 5))
            val got = engine.downloadUrlToFile("http://127.0.0.1:${srv.localPort}/song.flac", outFile)
            assertEquals(full.size.toLong(), got)
            assertArrayEquals(full, outFile.readBytes())
        } finally {
            srv.close()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun truncated200MustFailNeverReportSuccess() {
        val full = makePayload()
        val (srv, _) = startMockServer(full) { _, _, _, out ->
            // Declares full length in Content-Length, sends only half and closes socket
            val hdr = "HTTP/1.1 200 OK\r\n" +
                "Content-Type: application/octet-stream\r\n" +
                "Content-Length: ${full.size}\r\n" +
                "Connection: close\r\n\r\n"
            out.write(hdr.toByteArray(Charsets.ISO_8859_1))
            out.write(full, 0, full.size / 2)
        }
        val tmpDir = kotlin.io.path.createTempDirectory("dl_trunc_200").toFile()
        try {
            val outFile = File(tmpDir, "half.flac.part")
            val engine = RangeDownloadEngine(EngineHttpClient(connectTimeoutSec = 5, readTimeoutSec = 5))
            val got = engine.downloadUrlToFile("http://127.0.0.1:${srv.localPort}/half.flac", outFile)
            assertEquals(-1L, got)
        } finally {
            srv.close()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun midStream206DisconnectResumesWithoutCorruption() {
        val full = makePayload()
        val faultInjected = AtomicInteger(0)
        val (srv, _) = startMockServer(full) { _, start, _, out ->
            if (start > 0 && faultInjected.compareAndSet(0, 1)) {
                val end = minOf(start + RangeDownloadEngine.CHUNK_SIZE.toInt() - 1, full.size - 1)
                val len = end - start + 1
                val hdr = "HTTP/1.1 206 Partial Content\r\n" +
                    "Content-Range: bytes $start-$end/${full.size}\r\n" +
                    "Content-Length: $len\r\n" +
                    "Connection: close\r\n\r\n"
                out.write(hdr.toByteArray(Charsets.ISO_8859_1))
                out.write(full, start, 100) // cut after 100 bytes
            } else {
                send206(out, full, start, RangeDownloadEngine.CHUNK_SIZE.toInt())
            }
        }
        val tmpDir = kotlin.io.path.createTempDirectory("dl_trunc_206_drop").toFile()
        try {
            val outFile = File(tmpDir, "resume.flac.part")
            val engine = RangeDownloadEngine(EngineHttpClient(connectTimeoutSec = 5, readTimeoutSec = 5))
            val got = engine.downloadUrlToFile("http://127.0.0.1:${srv.localPort}/resume.flac", outFile)
            assertEquals(full.size.toLong(), got)
            assertArrayEquals(full, outFile.readBytes())
        } finally {
            srv.close()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun emptyBody206RetriesAndCompletes() {
        val full = makePayload()
        val emptyInjected = AtomicInteger(0)
        val (srv, _) = startMockServer(full) { _, start, _, out ->
            if (start > 0 && emptyInjected.compareAndSet(0, 1)) {
                val hdr = "HTTP/1.1 206 Partial Content\r\n" +
                    "Content-Range: bytes $start-$start/${full.size}\r\n" +
                    "Content-Length: 0\r\n" +
                    "Connection: close\r\n\r\n"
                out.write(hdr.toByteArray(Charsets.ISO_8859_1))
            } else {
                send206(out, full, start, RangeDownloadEngine.CHUNK_SIZE.toInt())
            }
        }
        val tmpDir = kotlin.io.path.createTempDirectory("dl_trunc_206_empty").toFile()
        try {
            val outFile = File(tmpDir, "empty206.flac.part")
            val engine = RangeDownloadEngine(EngineHttpClient(connectTimeoutSec = 5, readTimeoutSec = 5))
            val got = engine.downloadUrlToFile("http://127.0.0.1:${srv.localPort}/empty206.flac", outFile)
            assertEquals(full.size.toLong(), got)
            assertArrayEquals(full, outFile.readBytes())
            assertTrue(emptyInjected.get() == 1)
        } finally {
            srv.close()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun mismatched206StartOffsetRejectedInsteadOfCorrupting() {
        val full = makePayload()
        val badRangeInjected = AtomicInteger(0)
        val (srv, _) = startMockServer(full) { _, start, _, out ->
            if (start > 0 && badRangeInjected.compareAndSet(0, 1)) {
                // Server ignores Range offset and returns bytes starting from 0
                send206(out, full, 0, RangeDownloadEngine.CHUNK_SIZE.toInt())
            } else {
                send206(out, full, start, RangeDownloadEngine.CHUNK_SIZE.toInt())
            }
        }
        val tmpDir = kotlin.io.path.createTempDirectory("dl_trunc_206_badstart").toFile()
        try {
            val outFile = File(tmpDir, "badstart.flac.part")
            val engine = RangeDownloadEngine(EngineHttpClient(connectTimeoutSec = 5, readTimeoutSec = 5))
            val got = engine.downloadUrlToFile("http://127.0.0.1:${srv.localPort}/badstart.flac", outFile)
            assertEquals(full.size.toLong(), got)
            assertArrayEquals(full, outFile.readBytes())
        } finally {
            srv.close()
            tmpDir.deleteRecursively()
        }
    }
}
