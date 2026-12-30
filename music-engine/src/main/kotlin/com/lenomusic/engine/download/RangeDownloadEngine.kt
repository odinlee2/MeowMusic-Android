package com.lenomusic.engine.download

import com.lenomusic.engine.lyric.LyricFetcher
import com.lenomusic.engine.model.DownloadStatus
import com.lenomusic.engine.model.DownloadTaskItem
import com.lenomusic.engine.model.FileConflictPolicy
import com.lenomusic.engine.model.FormatUtils
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.net.EngineHttpClient
import com.lenomusic.engine.sources.SourceRegistry
import com.lenomusic.engine.sources.ThirdPartyResolver
import com.lenomusic.engine.tag.AudioTagPayload
import com.lenomusic.engine.tag.AudioTagWriter
import com.lenomusic.engine.template.NameTemplateEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Port of LenoMusic's Range 1MB chunked download engine (dl_engine.leno, aligned through 36aebb3):
 * - 1 MB Range chunks with resume from existing `.part` file (or stream cache file)
 * - Download timeout semantics (`downloadClient`: no total call timeout for slow full-200 transfers)
 * - Strict anti-truncation guards (HTTP 200 Content-Length check, HTTP 206 Content-Range start check,
 *   empty-body guard, mid-stream prefix preservation, HTTP 416 total verification)
 * - Rejects < 32 KB spoken error/prompt clips (issue #17)
 * - File conflict policies (`RENAME`, `SKIP`, `OVERWRITE`) and customizable `{var}` naming/folder templates
 * - Cover magic-byte validation (JPEG/PNG >= 400 B) + 1.5 MB embed cap + dual FLAC lyrics tags (issue #37)
 */
class RangeDownloadEngine(
    private val http: EngineHttpClient = EngineHttpClient(),
    private val lyricFetcher: LyricFetcher = LyricFetcher(http)
) {
    companion object {
        const val CHUNK_SIZE = 1_048_576L // 1 MB
        const val MAX_RETRY = 3
        // Serialize conflicting names, including the automatic " (2)" suffix and shared sidecars.
        private val targetLocks = Array(128) { Mutex() }

        fun partFor(target: File, taskId: String): File =
            File(target.parentFile, ".meow-" + UUID.nameUUIDFromBytes(taskId.toByteArray()) + ".part")
    }

    /**
     * Low-level single-URL Range downloader exposed for deterministic offline truncation tests
     * (mirrors LenoMusic `dl_one` + `test/test_dl_truncate.leno`).
     *
     * Returns downloaded byte count (> 0) on complete transfer, -2L if paused/cancelled, or -1L on failure.
     */
    fun downloadUrlToFile(
        url: String,
        partFile: File,
        headers: Map<String, String> = emptyMap(),
        knownTotalBytes: Long = -1L,
        isPausedOrCancelled: () -> Boolean = { false },
        onProgress: (downloaded: Long, total: Long, speedBytesPerSec: Long) -> Unit = { _, _, _ -> }
    ): Long {
        partFile.parentFile?.mkdirs()
        var downloaded = if (partFile.exists()) partFile.length() else 0L
        var totalBytes = knownTotalBytes
        if (totalBytes > 0L && downloaded > totalBytes) {
            partFile.delete()
            downloaded = 0L
        }

        var windowStartMs = System.currentTimeMillis()
        var windowBytes = 0L
        var currentSpeed = 0L
        var consecutiveRetries = 0

        RandomAccessFile(partFile, "rw").use { raf ->
            raf.seek(downloaded)
            if (totalBytes > 0L && downloaded >= totalBytes) {
                onProgress(downloaded, totalBytes, 0L)
                return downloaded
            }

            while (true) {
                if (isPausedOrCancelled()) return -2L
                val rangeEnd = if (totalBytes > 0L) {
                    minOf(downloaded + CHUNK_SIZE - 1L, totalBytes - 1L)
                } else {
                    downloaded + CHUNK_SIZE - 1L
                }

                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", EngineHttpClient.DEFAULT_UA)
                    .header("Range", "bytes=$downloaded-$rangeEnd")
                    .apply {
                        headers.forEach { (k, v) -> header(k, v) }
                    }
                    .get()
                    .build()

                try {
                    http.downloadClient.newCall(req).execute().use { resp ->
                        // ---- 200: Server ignored Range -> full-body transfer ----
                        if (resp.code == 200) {
                            val cl = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                            if (cl > 0L) totalBytes = cl
                            val stream = resp.body?.byteStream()
                            if (stream == null) {
                                consecutiveRetries++
                                if (consecutiveRetries > MAX_RETRY) return -1L
                                return@use
                            }
                            raf.seek(0L)
                            raf.setLength(0L)
                            downloaded = 0L
                            val buf = ByteArray(16 * 1024)
                            var readTotal = 0L
                            var streamError = false
                            try {
                                while (true) {
                                    if (isPausedOrCancelled()) return -2L
                                    val n = stream.read(buf)
                                    if (n < 0) break
                                    if (n == 0) continue
                                    raf.write(buf, 0, n)
                                    readTotal += n
                                    downloaded = readTotal
                                    windowBytes += n
                                    val now = System.currentTimeMillis()
                                    val elapsed = now - windowStartMs
                                    if (elapsed >= 450L) {
                                        currentSpeed = (windowBytes * 1000L) / elapsed
                                        windowStartMs = now
                                        windowBytes = 0L
                                        onProgress(downloaded, maxOf(totalBytes, downloaded), currentSpeed)
                                    }
                                }
                            } catch (e: IOException) {
                                streamError = true
                            }
                            // Only accept HTTP 200 if stream finished cleanly AND matches declared Content-Length
                            if (!streamError && readTotal > 0L && (cl <= 0L || readTotal >= cl)) {
                                onProgress(readTotal, readTotal, currentSpeed)
                                return readTotal
                            }
                            consecutiveRetries++
                            if (consecutiveRetries > MAX_RETRY) return -1L
                            return@use
                        }

                        // ---- 416: Range Not Satisfiable ----
                        if (resp.code == 416) {
                            val crTotal = FormatUtils.parseContentRangeTotal(resp.header("Content-Range"))
                            if (downloaded > 0L && downloaded == crTotal) {
                                onProgress(downloaded, if (crTotal > 0L) crTotal else downloaded, 0L)
                                return downloaded
                            }
                            if (crTotal > 0L && downloaded > crTotal) {
                                // Oversized/corrupted local .part -> reset and restart cleanly
                                raf.setLength(0L)
                                raf.seek(0L)
                                downloaded = 0L
                            }
                            consecutiveRetries++
                            if (consecutiveRetries > MAX_RETRY) return -1L
                            return@use
                        }

                        // ---- 206: Partial Content ----
                        if (resp.code == 206) {
                            val crHeader = resp.header("Content-Range")
                            val crTotal = FormatUtils.parseContentRangeTotal(crHeader)
                            if (crTotal > 0L && totalBytes > 0L && totalBytes != crTotal && downloaded > 0L) {
                                // The remote variant changed. Do not join the old prefix to the new file.
                                raf.setLength(0L)
                                downloaded = 0L
                                totalBytes = crTotal
                                if (++consecutiveRetries > MAX_RETRY) return -1L
                                return@use
                            }
                            if (crTotal > 0L) totalBytes = crTotal

                            // Verify Content-Range start offset matches requested `downloaded`
                            val crStart = FormatUtils.parseContentRangeStart(crHeader)
                            if (crStart != downloaded) {
                                consecutiveRetries++
                                if (consecutiveRetries > MAX_RETRY) return -1L
                                return@use
                            }

                            val expectedChunkLen = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                            val stream = resp.body?.byteStream()
                            if (stream == null) {
                                consecutiveRetries++
                                if (consecutiveRetries > MAX_RETRY) return -1L
                                return@use
                            }

                            raf.seek(downloaded)
                            val buf = ByteArray(16 * 1024)
                            var readInChunk = 0L
                            var streamError = false
                            try {
                                while (true) {
                                    if (isPausedOrCancelled()) return -2L
                                    val n = stream.read(buf)
                                    if (n < 0) break
                                    if (n == 0) continue
                                    val writeLen = if (totalBytes > 0L) {
                                        val remain = totalBytes - downloaded
                                        if (remain <= 0L) 0 else minOf(n.toLong(), remain).toInt()
                                    } else n
                                    if (writeLen > 0) {
                                        raf.write(buf, 0, writeLen)
                                        downloaded += writeLen
                                        readInChunk += writeLen
                                        windowBytes += writeLen
                                        val now = System.currentTimeMillis()
                                        val elapsed = now - windowStartMs
                                        if (elapsed >= 450L) {
                                            currentSpeed = (windowBytes * 1000L) / elapsed
                                            windowStartMs = now
                                            windowBytes = 0L
                                            onProgress(downloaded, totalBytes, currentSpeed)
                                        }
                                    }
                                    if (totalBytes > 0L && downloaded >= totalBytes) break
                                }
                            } catch (e: IOException) {
                                streamError = true
                            }

                            val shortReadAgainstHeader = expectedChunkLen > 0L && readInChunk < expectedChunkLen

                            if (streamError || shortReadAgainstHeader) {
                                // Partial prefix already written to disk safely advances resume offset;
                                // reset retry count if we made forward progress, else count failure.
                                if (readInChunk > 0L) {
                                    consecutiveRetries = 0
                                    onProgress(downloaded, totalBytes, currentSpeed)
                                    if (totalBytes > 0L && downloaded >= totalBytes) return downloaded
                                } else {
                                    consecutiveRetries++
                                    if (consecutiveRetries > MAX_RETRY) return -1L
                                }
                                return@use
                            }

                            if (readInChunk == 0L) {
                                // Empty 206 body: only complete if we already reached known totalBytes
                                if (totalBytes > 0L && downloaded >= totalBytes) {
                                    onProgress(downloaded, totalBytes, 0L)
                                    return downloaded
                                }
                                consecutiveRetries++
                                if (consecutiveRetries > MAX_RETRY) return -1L
                                return@use
                            }

                            consecutiveRetries = 0
                            onProgress(downloaded, totalBytes, currentSpeed)
                            if (totalBytes > 0L) {
                                if (downloaded >= totalBytes) return downloaded
                                return@use
                            }
                            // Unknown total length: short clean 206 chunk signifies normal EOF
                            if (readInChunk < CHUNK_SIZE) return downloaded
                            return@use
                        }

                        // ---- Any other HTTP status (5xx / 429 / etc.) ----
                        consecutiveRetries++
                        if (consecutiveRetries > MAX_RETRY) return -1L
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    consecutiveRetries++
                    if (consecutiveRetries > MAX_RETRY) return -1L
                }
            }
        }
    }

    suspend fun executeTask(
        initialTask: DownloadTaskItem,
        outputDir: File,
        reusePreview: ((SongTrack, Long, File) -> Long)? = null,
        isPausedOrCancelled: () -> Boolean,
        onUpdate: (DownloadTaskItem) -> Unit
    ): DownloadTaskItem = withContext(Dispatchers.IO) {
        var task = initialTask.copy(updatedAtMs = System.currentTimeMillis())
        outputDir.mkdirs()

        val adapter = SourceRegistry.get(task.track.source)
        val initialCtx = NameTemplateEngine.buildContext(
            track = task.track,
            playlistName = task.options.playlistName,
            trackNumber = task.options.trackNumber
        )
        val subRel = resolveSubdir(task, initialCtx)
        val targetDir = if (subRel.isBlank()) outputDir else File(outputDir, subRel).apply { mkdirs() }

        // Lyric-only mode
        if (task.options.lyricOnly) {
            task = task.copy(status = DownloadStatus.RESOLVING)
            onUpdate(task)
            val stemFile = File(targetDir, resolveFileName(task, initialCtx, task.track.ext.ifBlank { "mp3" }))
            val savedLrc = lyricFetcher.saveAlongsideAudio(task.track, stemFile, task.options.lyricMode)
            return@withContext if (savedLrc != null) {
                val done = task.copy(
                    status = DownloadStatus.COMPLETED,
                    lyricPath = savedLrc.absolutePath,
                    downloadedBytes = savedLrc.length(),
                    totalBytes = savedLrc.length(),
                    speedBytesPerSec = 0L,
                    updatedAtMs = System.currentTimeMillis()
                )
                onUpdate(done)
                done
            } else {
                val fail = task.copy(
                    status = DownloadStatus.FAILED,
                    errorMessage = "未找到该歌曲歌词",
                    updatedAtMs = System.currentTimeMillis()
                )
                onUpdate(fail)
                fail
            }
        }

        // Step 1: Resolve direct URL
        task = task.copy(status = DownloadStatus.RESOLVING, errorMessage = "")
        onUpdate(task)
        val resolvedTrack = adapter.resolveDirectUrl(http, task.track)
        if (!resolvedTrack.directUrl.startsWith("http")) {
            val fail = task.copy(
                track = resolvedTrack,
                status = DownloadStatus.FAILED,
                errorMessage = "未能获取有效音频直链（可能是付费或版权受限）",
                updatedAtMs = System.currentTimeMillis()
            )
            onUpdate(fail)
            return@withContext fail
        }

        val realExt = FormatUtils.extFromUrl(resolvedTrack.directUrl).ifBlank {
            resolvedTrack.ext.ifBlank { "mp3" }
        }
        val finalTrack = resolvedTrack.copy(ext = realExt)
        val finalCtx = NameTemplateEngine.buildContext(
            track = finalTrack,
            playlistName = task.options.playlistName,
            trackNumber = task.options.trackNumber
        )
        val finalSubRel = resolveSubdir(task.copy(track = finalTrack), finalCtx)
        val finalDir = if (finalSubRel.isBlank()) outputDir else File(outputDir, finalSubRel).apply { mkdirs() }
        var targetFile = File(finalDir, resolveFileName(task.copy(track = finalTrack), finalCtx, realExt))

        val base = targetFile.nameWithoutExtension.replace(Regex("""( \(\d+\))+$"""), "").lowercase()
        val lock = targetLocks[(base.hashCode() and Int.MAX_VALUE) % targetLocks.size]
        lock.lock()
        try {
            if (isPausedOrCancelled()) throw CancellationException("Stopped before transfer")
            // File conflict policy (LenoMusic dl_engine.leno: skip / rename / overwrite)
            var forceOverwrite = false
            if (targetFile.exists()) {
                when (task.options.conflictPolicy) {
                    FileConflictPolicy.SKIP -> {
                        val fail = task.copy(
                            track = finalTrack,
                            status = DownloadStatus.FAILED,
                            outputPath = targetFile.absolutePath,
                            errorMessage = "同名文件已存在（跳过）：${targetFile.name}",
                            updatedAtMs = System.currentTimeMillis()
                        )
                        onUpdate(fail)
                        return@withContext fail
                    }
                    FileConflictPolicy.RENAME -> {
                        val baseStem = targetFile.nameWithoutExtension
                        var n = 2
                        var cand = File(finalDir, "$baseStem ($n).$realExt")
                        while (cand.exists() && n < 1000) {
                            n++
                            cand = File(finalDir, "$baseStem ($n).$realExt")
                        }
                        check(!cand.exists()) { "同名文件过多，请调整文件名" }
                        targetFile = cand
                    }
                    FileConflictPolicy.OVERWRITE -> {
                        forceOverwrite = true
                    }
                }
            }

            val partFile = partFor(targetFile, task.taskId)
            val previousPath = task.outputPath
            task = task.copy(track = finalTrack, outputPath = targetFile.absolutePath)
            onUpdate(task)
            // Adopt a 1.6.x resume file only for its recorded destination.
            if (!partFile.exists() && previousPath == targetFile.absolutePath && task.downloadedBytes > 0) {
                val legacy = File(finalDir, targetFile.name + ".part")
                if (legacy.isFile && legacy.length() == task.downloadedBytes) legacy.renameTo(partFile)
            }

            val headers = adapter.downloadHeaders()
            var totalBytes = finalTrack.sizeBytes
            if (totalBytes <= 0L) {
                totalBytes = ThirdPartyResolver.remoteContentLength(http, finalTrack.directUrl, headers)
            }

            if (!forceOverwrite && !isPausedOrCancelled()) reusePreview?.invoke(finalTrack, totalBytes, partFile)
            val initialDownloaded = if (partFile.exists()) partFile.length() else 0L
            task = task.copy(
                track = finalTrack,
                status = DownloadStatus.DOWNLOADING,
                downloadedBytes = initialDownloaded,
                totalBytes = totalBytes,
                outputPath = targetFile.absolutePath,
                updatedAtMs = System.currentTimeMillis()
            )
            onUpdate(task)

            // Step 2: Resilient Range 1MB chunked download loop
            val downloadedResult = try {
                downloadUrlToFile(
                    url = finalTrack.directUrl,
                    partFile = partFile,
                    headers = headers,
                    knownTotalBytes = totalBytes,
                    isPausedOrCancelled = isPausedOrCancelled,
                    onProgress = { dl, tot, speed ->
                        task = task.copy(
                            downloadedBytes = dl,
                            totalBytes = maxOf(tot, 0L),
                            speedBytesPerSec = speed,
                            updatedAtMs = System.currentTimeMillis()
                        )
                        onUpdate(task)
                    }
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val fail = task.copy(
                    status = DownloadStatus.FAILED,
                    speedBytesPerSec = 0L,
                    errorMessage = e.message ?: "写入本地文件失败",
                    updatedAtMs = System.currentTimeMillis()
                )
                onUpdate(fail)
                return@withContext fail
            }

            if (downloadedResult == -2L || isPausedOrCancelled()) {
                return@withContext task.copy(
                    downloadedBytes = if (partFile.exists()) partFile.length() else task.downloadedBytes,
                    speedBytesPerSec = 0L,
                    updatedAtMs = System.currentTimeMillis()
                )
            }

            if (downloadedResult <= 0L) {
                val fail = task.copy(
                    status = DownloadStatus.FAILED,
                    downloadedBytes = if (partFile.exists()) partFile.length() else task.downloadedBytes,
                    speedBytesPerSec = 0L,
                    errorMessage = "下载中断或分片校验失败（已保留断点，可继续）",
                    updatedAtMs = System.currentTimeMillis()
                )
                onUpdate(fail)
                return@withContext fail
            }

            // Guard against spoken error prompt clips (< 32 KB, LenoMusic issue #17)
            if (downloadedResult < FormatUtils.MIN_AUDIO_DOWNLOAD_BYTES) {
                partFile.delete()
                val fail = task.copy(
                    status = DownloadStatus.FAILED,
                    downloadedBytes = 0L,
                    speedBytesPerSec = 0L,
                    errorMessage = "资源暂时无法播放（仅获取到 ${FormatUtils.formatSize(downloadedResult)} 提示音）",
                    updatedAtMs = System.currentTimeMillis()
                )
                onUpdate(fail)
                return@withContext fail
            }

            // Commit is non-interruptible. The queue rejects a late update from a stopped attempt.
            task = task.copy(
                status = DownloadStatus.TAGGING,
                downloadedBytes = partFile.length(),
                totalBytes = partFile.length(),
                speedBytesPerSec = 0L,
                outputPath = targetFile.absolutePath,
                updatedAtMs = System.currentTimeMillis()
            )
            onUpdate(task)
            if (forceOverwrite) {
                Files.move(partFile.toPath(), targetFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } else {
                Files.move(partFile.toPath(), targetFile.toPath())
            }

            var lyricPath = ""
            var lyricsForEmbed = ""
            if (task.options.downloadLyric || task.options.embedTags) {
                val fetched = runCatching { lyricFetcher.fetch(finalTrack, task.options.lyricMode) }.getOrNull()
                if (fetched != null && !fetched.isEmpty) {
                    lyricsForEmbed = fetched.cleanLrc.removePrefix("\uFEFF")
                    if (task.options.downloadLyric) {
                        val lrcFile = File(finalDir, "${targetFile.nameWithoutExtension}.lrc")
                        runCatching {
                            lrcFile.writeText(fetched.cleanLrc, Charsets.UTF_8)
                            lyricPath = lrcFile.absolutePath
                        }
                        if (fetched.sidecarLrcx.isNotBlank() && task.options.lyricMode.id != "trans") {
                            val lrcxFile = File(finalDir, "${targetFile.nameWithoutExtension}.lrcx")
                            runCatching { lrcxFile.writeText(fetched.sidecarLrcx, Charsets.UTF_8) }
                        }
                    }
                }
            }

            var coverPath = ""
            var coverBytes: ByteArray? = null
            if (task.options.saveCoverFile || task.options.embedTags) {
                val primaryCoverUrl = runCatching { adapter.fetchCoverUrl(http, finalTrack) }.getOrDefault(finalTrack.coverUrl)
                val candidateUrls = listOf(primaryCoverUrl, finalTrack.coverUrl)
                    .map { it.trim() }
                    .filter { it.startsWith("http") }
                    .distinct()
                for (u in candidateUrls) {
                    val cResp = http.get(u)
                    // Validate genuine JPEG / PNG header and >= 400 bytes (LenoMusic issue #37)
                    if (cResp.isOk && FormatUtils.isValidCoverImage(cResp.bodyBytes)) {
                        coverBytes = cResp.bodyBytes
                        break
                    }
                }
                if (coverBytes != null && task.options.saveCoverFile) {
                    val covExt = if (AudioTagWriter.detectImageMime(coverBytes) == "image/png") "png" else "jpg"
                    val covFile = File(finalDir, "${targetFile.nameWithoutExtension}.$covExt")
                    runCatching {
                        covFile.writeBytes(coverBytes)
                        coverPath = covFile.absolutePath
                    }
                }
            }

            if (task.options.embedTags) {
                val embedCover = coverBytes?.takeIf { it.size <= FormatUtils.MAX_EMBED_COVER_BYTES }
                AudioTagWriter.writeTags(
                    targetFile,
                    AudioTagPayload(
                        title = finalTrack.name,
                        artist = finalTrack.artist,
                        album = finalTrack.album,
                        lyrics = lyricsForEmbed,
                        coverBytes = embedCover
                    )
                )
            }

            val completed = task.copy(
                status = DownloadStatus.COMPLETED,
                downloadedBytes = targetFile.length(),
                totalBytes = targetFile.length(),
                speedBytesPerSec = 0L,
                outputPath = targetFile.absolutePath,
                lyricPath = lyricPath,
                coverPath = coverPath,
                updatedAtMs = System.currentTimeMillis()
            )
            onUpdate(completed)
            completed
        } finally {
            lock.unlock()
        }
    }

    private fun resolveSubdir(task: DownloadTaskItem, ctx: Map<String, String>): String {
        val tpl = task.options.pathTemplate.trim()
        if (tpl.isNotEmpty() && NameTemplateEngine.validate(tpl).isEmpty()) {
            return NameTemplateEngine.renderSubdir(tpl, ctx)
        }
        val cleanPlaylist = FormatUtils.sanitizeFileName(task.options.playlistName)
        if (cleanPlaylist.isNotEmpty()) {
            return "歌单/$cleanPlaylist"
        }
        return task.track.buildSubFolderPath(task.options.folderMode)
    }

    private fun resolveFileName(task: DownloadTaskItem, ctx: Map<String, String>, ext: String): String {
        val fallbackFull = task.track.buildFileName(task.options.nameOrder, ext)
        val fallbackStem = fallbackFull.substringBeforeLast('.')
        val tpl = task.options.nameTemplate.trim()
        if (tpl.isNotEmpty() && NameTemplateEngine.validate(tpl).isEmpty()) {
            val stem = NameTemplateEngine.renderFileName(tpl, ctx, fallbackStem)
            return "$stem.${ext.lowercase()}"
        }
        return fallbackFull
    }
}
