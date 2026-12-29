package com.lenomusic.engine.download

import com.lenomusic.engine.lyric.LyricFetcher
import com.lenomusic.engine.model.DownloadOptions
import com.lenomusic.engine.model.DownloadStatus
import com.lenomusic.engine.model.DownloadTaskItem
import com.lenomusic.engine.model.FormatUtils
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.net.EngineHttpClient
import com.lenomusic.engine.sources.SourceRegistry
import com.lenomusic.engine.sources.ThirdPartyResolver
import com.lenomusic.engine.tag.AudioTagPayload
import com.lenomusic.engine.tag.AudioTagWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile

/**
 * Port of LenoMusic's Range 1MB chunked download engine (dl_engine.leno):
 * - 1 MB Range chunks with resume from existing `.part` file (or stream cache file)
 * - Up to 3 retries per chunk on transient errors
 * - Real-time speed & determinate byte progress callbacks
 * - Optional lyric (.lrc + .lrcx), standalone cover (.jpg), and embedded ID3v2/FLAC tag writing
 */
class RangeDownloadEngine(
    private val http: EngineHttpClient = EngineHttpClient(),
    private val lyricFetcher: LyricFetcher = LyricFetcher(http)
) {
    companion object {
        const val CHUNK_SIZE = 1_048_576L // 1 MB
        const val MAX_RETRY = 3
    }

    suspend fun executeTask(
        initialTask: DownloadTaskItem,
        outputDir: File,
        preCachedPartFile: File? = null,
        isPausedOrCancelled: () -> Boolean,
        onUpdate: (DownloadTaskItem) -> Unit
    ): DownloadTaskItem = withContext(Dispatchers.IO) {
        var task = initialTask.copy(updatedAtMs = System.currentTimeMillis())
        outputDir.mkdirs()

        val adapter = SourceRegistry.get(task.track.source)
        val subRel = task.track.buildSubFolderPath(task.options.folderMode)
        val targetDir = if (subRel.isBlank()) outputDir else File(outputDir, subRel).apply { mkdirs() }

        // Lyric-only mode
        if (task.options.lyricOnly) {
            task = task.copy(status = DownloadStatus.RESOLVING)
            onUpdate(task)
            val stemFile = File(targetDir, task.track.buildFileName(task.options.nameOrder))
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
        val finalSubRel = finalTrack.buildSubFolderPath(task.options.folderMode)
        val finalDir = if (finalSubRel.isBlank()) outputDir else File(outputDir, finalSubRel).apply { mkdirs() }
        val targetFile = File(finalDir, finalTrack.buildFileName(task.options.nameOrder, realExt))
        val partFile = File(finalDir, "${targetFile.name}.part")

        // Reuse stream-while-playing cache if provided and larger than existing .part
        if (preCachedPartFile != null && preCachedPartFile.exists() && preCachedPartFile.length() > partFile.length()) {
            runCatching { preCachedPartFile.copyTo(partFile, overwrite = true) }
        }

        val headers = adapter.downloadHeaders()
        var totalBytes = finalTrack.sizeBytes
        if (totalBytes <= 0L) {
            totalBytes = ThirdPartyResolver.remoteContentLength(http, finalTrack.directUrl, headers)
        }

        var downloaded = if (partFile.exists()) partFile.length() else 0L
        if (totalBytes > 0L && downloaded > totalBytes) {
            partFile.delete()
            downloaded = 0L
        }

        task = task.copy(
            track = finalTrack,
            status = DownloadStatus.DOWNLOADING,
            downloadedBytes = downloaded,
            totalBytes = totalBytes,
            outputPath = targetFile.absolutePath,
            updatedAtMs = System.currentTimeMillis()
        )
        onUpdate(task)

        // Step 2: Range 1MB chunked download loop
        var windowStartMs = System.currentTimeMillis()
        var windowBytes = 0L
        var currentSpeed = 0L

        try {
            RandomAccessFile(partFile, "rw").use { raf ->
                raf.seek(downloaded)
                var finished = totalBytes > 0L && downloaded >= totalBytes

                while (!finished) {
                    if (isPausedOrCancelled()) {
                        return@withContext task.copy(
                            downloadedBytes = downloaded,
                            speedBytesPerSec = 0L,
                            updatedAtMs = System.currentTimeMillis()
                        )
                    }

                    val rangeEnd = if (totalBytes > 0L) {
                        minOf(downloaded + CHUNK_SIZE - 1L, totalBytes - 1L)
                    } else {
                        downloaded + CHUNK_SIZE - 1L
                    }

                    var chunkOk = false
                    var lastErr = "网络连接失败"

                    for (attempt in 1..MAX_RETRY) {
                        if (isPausedOrCancelled()) break
                        val req = Request.Builder()
                            .url(finalTrack.directUrl)
                            .header("User-Agent", EngineHttpClient.DEFAULT_UA)
                            .header("Range", "bytes=$downloaded-$rangeEnd")
                            .apply {
                                headers.forEach { (k, v) -> header(k, v) }
                            }
                            .get()
                            .build()

                        try {
                            http.okHttp.newCall(req).execute().use { resp ->
                                if (resp.code == 416 && totalBytes > 0L && downloaded >= totalBytes) {
                                    finished = true
                                    chunkOk = true
                                    return@use
                                }
                                if (!resp.isSuccessful) {
                                    lastErr = "HTTP ${resp.code}"
                                    return@use
                                }
                                if (resp.code == 206) {
                                    val crTotal = FormatUtils.parseContentRangeTotal(resp.header("Content-Range"))
                                    if (crTotal > 0L) totalBytes = crTotal
                                } else if (resp.code == 200) {
                                    val cl = resp.header("Content-Length")?.toLongOrNull() ?: 0L
                                    if (cl > 0L) totalBytes = cl
                                    // Server ignored Range: rewrite from 0
                                    raf.seek(0L)
                                    downloaded = 0L
                                }

                                val stream = resp.body?.byteStream() ?: return@use
                                val buf = ByteArray(16 * 1024)
                                var readInChunk = 0L
                                while (true) {
                                    if (isPausedOrCancelled()) break
                                    val n = stream.read(buf)
                                    if (n <= 0) break
                                    raf.write(buf, 0, n)
                                    downloaded += n
                                    readInChunk += n
                                    windowBytes += n

                                    val now = System.currentTimeMillis()
                                    val elapsed = now - windowStartMs
                                    if (elapsed >= 450L) {
                                        currentSpeed = (windowBytes * 1000L) / elapsed
                                        windowStartMs = now
                                        windowBytes = 0L
                                        task = task.copy(
                                            downloadedBytes = downloaded,
                                            totalBytes = totalBytes,
                                            speedBytesPerSec = currentSpeed,
                                            updatedAtMs = now
                                        )
                                        onUpdate(task)
                                    }
                                }
                                chunkOk = true
                                if (resp.code == 200 || (totalBytes > 0L && downloaded >= totalBytes) || readInChunk < (rangeEnd - downloaded + readInChunk + 1L)) {
                                    if (totalBytes <= 0L || downloaded >= totalBytes) {
                                        finished = true
                                    }
                                }
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            lastErr = e.message ?: "分片读取超时"
                        }
                        if (chunkOk) break
                    }

                    if (isPausedOrCancelled()) {
                        return@withContext task.copy(
                            downloadedBytes = downloaded,
                            speedBytesPerSec = 0L,
                            updatedAtMs = System.currentTimeMillis()
                        )
                    }

                    if (!chunkOk) {
                        val fail = task.copy(
                            status = DownloadStatus.FAILED,
                            downloadedBytes = downloaded,
                            speedBytesPerSec = 0L,
                            errorMessage = "下载中断：$lastErr（已保留断点，可继续）",
                            updatedAtMs = System.currentTimeMillis()
                        )
                        onUpdate(fail)
                        return@withContext fail
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val fail = task.copy(
                status = DownloadStatus.FAILED,
                downloadedBytes = downloaded,
                speedBytesPerSec = 0L,
                errorMessage = e.message ?: "写入本地文件失败",
                updatedAtMs = System.currentTimeMillis()
            )
            onUpdate(fail)
            return@withContext fail
        }

        // Rename .part -> final audio file
        if (targetFile.exists()) targetFile.delete()
        if (!partFile.renameTo(targetFile)) {
            partFile.copyTo(targetFile, overwrite = true)
            partFile.delete()
        }

        // Step 3: Post-processing (lyrics, cover, embedded tags)
        task = task.copy(
            status = DownloadStatus.TAGGING,
            downloadedBytes = targetFile.length(),
            totalBytes = targetFile.length(),
            speedBytesPerSec = 0L,
            outputPath = targetFile.absolutePath,
            updatedAtMs = System.currentTimeMillis()
        )
        onUpdate(task)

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
                if (cResp.isOk && cResp.bodyBytes.size > 256) {
                    coverBytes = cResp.bodyBytes
                    break
                }
            }
            if (coverBytes != null && task.options.saveCoverFile) {
                val covFile = File(finalDir, "${targetFile.nameWithoutExtension}.jpg")
                runCatching {
                    covFile.writeBytes(coverBytes)
                    coverPath = covFile.absolutePath
                }
            }
        }

        if (task.options.embedTags) {
            AudioTagWriter.writeTags(
                targetFile,
                AudioTagPayload(
                    title = finalTrack.name,
                    artist = finalTrack.artist,
                    album = finalTrack.album,
                    lyrics = lyricsForEmbed,
                    coverBytes = coverBytes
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
    }
}
