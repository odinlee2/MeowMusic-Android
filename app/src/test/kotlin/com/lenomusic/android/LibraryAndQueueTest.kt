package com.lenomusic.android

import com.lenomusic.android.data.DownloadQueue
import com.lenomusic.android.data.LibraryIndex
import com.lenomusic.android.data.migrateSong
import com.lenomusic.android.data.QueueDedupe
import com.lenomusic.android.playback.CachedSlice
import com.lenomusic.android.playback.StreamCacheBridge
import com.lenomusic.android.playback.copyCachedPrefix
import com.lenomusic.engine.dedupe.DownloadDeduper
import com.lenomusic.engine.model.DownloadOptions
import com.lenomusic.engine.model.DownloadStatus
import com.lenomusic.engine.model.DownloadTaskItem
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.SourceId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class LibraryAndQueueTest {
    private val song = SongTrack("1", "Ocean Blue", "Artist", ext = "flac", sizeBytes = 1000)
    private fun task(id: String) = DownloadTaskItem(id, song.copy(id = id))

    @Test
    fun migrationKeepsDifferentBytesAndMovesSidecarsToSameSuffix() {
        val root = kotlin.io.path.createTempDirectory().toFile()
        try {
            val dir = File(root, "Music").apply { mkdir() }
            val audio = File(root, "song.flac").apply { writeText("abc") }
            val lyric = File(root, "song.lrc").apply { writeText("new") }
            File(dir, "song.flac").writeText("xyz")
            File(dir, "song.lrc").writeText("old")
            File(dir, "song (2).flac").writeText("busy")
            val target = File(dir, "song (3).flac")
            assertEquals(target, migrateSong(audio, dir))
            assertEquals("abc", target.readText())
            assertEquals("new", File(dir, "song (3).lrc").readText())
            assertEquals("xyz", File(dir, "song.flac").readText())
            assertEquals("old", File(dir, "song.lrc").readText())
            assertEquals("busy", File(dir, "song (2).flac").readText())
            audio.writeText("abc")
            lyric.writeText("new")
            assertEquals(target, migrateSong(audio, dir))
            assertFalse(audio.exists())
            assertFalse(lyric.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun newImportsWithOldFileDatesStayFirstAcrossRescansAndRestart() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        try {
            fun audio(name: String, date: Long) = File(dir, name).apply {
                writeText("audio")
                assertTrue(setLastModified(date))
            }
            val a = audio("a.flac", 3000000L)
            val b = audio("b.flac", 4000000L)
            var index = LibraryIndex(emptyList())
            fun scan(vararg files: File, full: Boolean = true) =
                index.update(files.toList(), full, false, { true },
                    { song.copy(id = it.name, localPath = it.absolutePath) }, { _, _ -> })
            assertEquals(b.name, scan(a, b).first().track.id)
            val c = audio("c.flac", 1000000L)
            val added = scan(c, full = false)
            assertEquals(c.name, added.first().track.id)
            index = LibraryIndex(added.reversed())
            a.appendText("edited tags")
            assertEquals(listOf(c.name, b.name, a.name), scan(a, b, c).map { it.track.id })
            val d = audio("d.flac", 1000000L)
            assertEquals(d.name, scan(a, b, c, d).first().track.id)
            assertEquals(c.name, scan(a, b, c).first().track.id)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun incrementalScanRestoresIndexAndInvalidatesOnlyChangedSongs() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        try {
            val a = File(dir, "a.flac").apply { writeText("a") }
            val b = File(dir, "b.flac").apply { writeText("b") }
            var index = LibraryIndex(emptyList())
            val reads = mutableListOf<String>()
            fun scan(files: List<File>, full: Boolean = true, force: Boolean = false) =
                index.update(files, full, force, { true }, {
                    reads.add(it.name)
                    song.copy(localPath = it.absolutePath)
                }, { _, _ -> })
            val first = scan(listOf(a, b))
            index = LibraryIndex(first)
            reads.clear()
            scan(listOf(a, b))
            assertTrue(reads.isEmpty())
            File(dir, "a.lrc").writeText("example")
            scan(listOf(a, b))
            assertEquals(listOf("a.flac"), reads)
            b.appendText("b")
            assertEquals(2, scan(listOf(b), full = false).size)
            assertEquals(listOf("a.flac", "b.flac"), reads)
            reads.clear()
            File(dir, "b.png").writeText("art")
            assertEquals(1, scan(listOf(b)).size)
            assertEquals(listOf("b.flac"), reads)
            scan(listOf(b), force = true)
            assertEquals(2, reads.size)
            b.delete()
            assertTrue(scan(listOf(b), full = false).isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun reuseNeverBridgesSeekGapsOrShortensAResumeFile() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        try {
            val part = File(dir, "out.part")
            fun slice(start: Long, bytes: String) = CachedSlice(start, bytes.length.toLong(),
                File(dir, "$start").apply { writeText(bytes) })
            val first = slice(0, "abc")
            val tail = slice(6, "ghi")
            assertEquals(0L, copyCachedPrefix(listOf(tail), 9, part))
            assertEquals(3L, copyCachedPrefix(listOf(first, tail), 9, part))
            assertEquals("abc", part.readText())
            assertEquals(9L, copyCachedPrefix(listOf(first, slice(3, "def"), tail), 9, part))
            assertEquals(0L, copyCachedPrefix(listOf(first), 9, part))
            assertEquals("abcdefghi", part.readText())
            assertEquals(StreamCacheBridge.computePreviewKey(song),
                StreamCacheBridge.computePreviewKey(song.copy(directUrl = "https://example.com/new-token.flac")))
            val noSize = song.copy(sizeBytes = 0)
            assertNotEquals(StreamCacheBridge.computePreviewKey(noSize.copy(directUrl = "https://example.com/a")),
                StreamCacheBridge.computePreviewKey(noSize.copy(directUrl = "https://example.com/b")))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun queueAndBatchDedupRespectVersionAndPlaylist() {
        val smart = QueueDedupe(emptyList(), "", false, DownloadDeduper.buildIndex(emptyList()))
        assertTrue(smart.accept(song))
        assertFalse(smart.accept(song.copy(source = SourceId.QQ)))
        assertTrue(smart.accept(song.copy(id = "2", name = "Ocean Blue (Live)")))
        val waiting = listOf(task("1").copy(status = DownloadStatus.PAUSED, options = DownloadOptions(playlistName = "A")))
        assertFalse(QueueDedupe(waiting, "A", false, null).accept(song))
        assertTrue(QueueDedupe(waiting, "B", false, null).accept(song))
        assertTrue(QueueDedupe(waiting, "A", true, null).accept(song))
        assertEquals(DownloadStatus.PAUSED, DownloadQueue.restoredStatus(DownloadStatus.QUEUED))
        assertEquals(DownloadStatus.FAILED, DownloadQueue.restoredStatus(DownloadStatus.FAILED))
    }

    @Test
    fun fifoResizePauseAndImmediateResumeNeverOverlap() = runBlocking {
        withTimeout(5000) {
            val rows = linkedMapOf<String, DownloadTaskItem>()
            val starts = Channel<Pair<String, CompletableDeferred<Unit>>>(Channel.UNLIMITED)
            val finished = mutableListOf<String>()
            val discarded = mutableListOf<String>()
            val queue = DownloadQueue(this, { rows.values.toList() }, { rows[it.taskId] = it }, { rows.remove(it) },
                { discarded.add(it.taskId) },
                { item, _, update ->
                    val release = CompletableDeferred<Unit>()
                    starts.send(item.taskId to release)
                    release.await()
                    update(item.copy(status = DownloadStatus.DOWNLOADING))
                    item.copy(status = DownloadStatus.COMPLETED)
                }, { finished.add(it.taskId); rows.remove(it.taskId) })
            queue.resize(1)
            queue.submit(task("a"))
            queue.submit(task("b"))
            val (a, r1) = starts.receive()
            assertEquals("a", a)
            queue.resize(2)
            val (b, r2) = starts.receive()
            assertEquals("b", b)
            queue.stop("a", cancel = false)
            queue.resume("a")
            queue.resume("a")
            yield()
            assertTrue(starts.tryReceive().isFailure)
            queue.resize(1)
            queue.stop("b", cancel = true, deletePartial = true)
            r1.complete(Unit)
            yield()
            assertTrue(starts.tryReceive().isFailure)
            r2.complete(Unit)
            val (again, r3) = starts.receive()
            assertEquals("a", again)
            assertEquals(listOf("b"), discarded)
            assertEquals(DownloadStatus.QUEUED, rows["a"]?.status)
            assertNull(rows["b"])
            r3.complete(Unit)
            yield()
            assertEquals(listOf("a"), finished)
            assertTrue(rows.isEmpty())
        }
    }
}
