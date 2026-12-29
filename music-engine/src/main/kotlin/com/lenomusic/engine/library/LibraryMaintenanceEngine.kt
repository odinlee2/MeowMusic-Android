package com.lenomusic.engine.library

import com.lenomusic.engine.download.RangeDownloadEngine
import com.lenomusic.engine.matching.TrackMatchScorer
import com.lenomusic.engine.model.DownloadFolderMode
import com.lenomusic.engine.model.DownloadOptions
import com.lenomusic.engine.model.DownloadStatus
import com.lenomusic.engine.model.DownloadTaskItem
import com.lenomusic.engine.model.FileConflictPolicy
import com.lenomusic.engine.model.FormatUtils
import com.lenomusic.engine.model.SourceId
import com.lenomusic.engine.net.EngineHttpClient
import com.lenomusic.engine.playlist.MatchCandidate
import com.lenomusic.engine.playlist.PlaylistMatcher
import com.lenomusic.engine.tag.AudioTagWriter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

enum class AudioQualityRank(val level: Int, val label: String) {
    UNKNOWN(0, "未知"),
    LOW(1, "低码率"),
    MEDIUM_160K(2, "160K"),
    HIGH_320K(3, "320K"),
    LOSSLESS(4, "无损"),
    HI_RES(5, "Hi-Res");

    companion object {
        fun fromLevel(level: Int): AudioQualityRank = when {
            level >= 5 -> HI_RES
            level == 4 -> LOSSLESS
            level == 3 -> HIGH_320K
            level == 2 -> MEDIUM_160K
            level == 1 -> LOW
            else -> UNKNOWN
        }
    }
}

data class LibraryAudioItem(
    val path: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val ext: String = "",
    val sizeBytes: Long = 0L,
    val durationSec: Int = 0,
    val sampleRate: Int = 0,
    val rank: AudioQualityRank = AudioQualityRank.UNKNOWN,
    val groupId: String = "",
    val recommendedKeep: Boolean = false
)

enum class HealthSeverity(val label: String) {
    SUGGEST("建议"),
    INFO("提示")
}

data class LibraryHealthIssue(
    val path: String,
    val displayName: String,
    val severity: HealthSeverity,
    val issue: String,
    val detail: String
)

data class DuplicateGroup(
    val groupId: String,
    val items: List<LibraryAudioItem>
) {
    val keepItem: LibraryAudioItem? get() = items.firstOrNull { it.recommendedKeep }
    val removableItems: List<LibraryAudioItem> get() = items.filter { !it.recommendedKeep }
}

data class UpgradeResult(
    val ok: Boolean,
    val newPath: String = "",
    val backupPath: String = "",
    val error: String = ""
)

/**
 * Port of LenoMusic's library.leno:
 * - Quality rank classification (Hi-Res / Lossless / 320K / 160K / Low)
 * - Similarity-based duplicate grouping (Dice >= 85 + same version tags + artist match)
 * - Safe recycle bin (`<root>/.recycle/yyyyMMdd/<relativePath>`)
 * - Library health diagnostics
 * - Safe quality upgrade via `.upgrade` staging directory + size/duration verification
 */
object LibraryMaintenanceEngine {

    private val AUDIO_EXTS = setOf("mp3", "flac", "wav", "m4a", "ape", "ogg", "aac", "opus", "wma")

    fun rankOf(ext: String, sizeBytes: Long, durationSec: Int, sampleRate: Int = 0): AudioQualityRank {
        val e = ext.trim().lowercase().removePrefix(".")
        if (e in setOf("flac", "ape", "wav", "alac")) {
            return if (sampleRate >= 88_200) AudioQualityRank.HI_RES else AudioQualityRank.LOSSLESS
        }
        if (e in setOf("mp3", "m4a", "aac", "ogg", "opus", "wma")) {
            if (durationSec <= 0 || sizeBytes <= 0L) return AudioQualityRank.UNKNOWN
            val kbps = (sizeBytes * 8L / durationSec / 1000L).toInt()
            return when {
                kbps >= 256 -> AudioQualityRank.HIGH_320K
                kbps >= 160 -> AudioQualityRank.MEDIUM_160K
                else -> AudioQualityRank.LOW
            }
        }
        return AudioQualityRank.UNKNOWN
    }

    fun isAudioFileName(name: String): Boolean {
        if (name.isEmpty() || name.startsWith('.') || name.startsWith('@')) return false
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in AUDIO_EXTS
    }

    fun collectAudioFiles(rootDir: File, maxDepth: Int = 6): List<File> {
        val out = mutableListOf<File>()
        fun walk(dir: File, depth: Int) {
            if (depth > maxDepth || !dir.exists() || !dir.isDirectory) return
            val children = dir.listFiles() ?: return
            for (f in children) {
                val nm = f.name
                if (nm.isEmpty() || nm.startsWith('.') || nm.startsWith('@')) continue
                if (f.isDirectory) {
                    walk(f, depth + 1)
                } else if (isAudioFileName(nm)) {
                    out += f
                }
            }
        }
        walk(rootDir, 0)
        return out
    }

    fun buildItemFromFile(
        file: File,
        fallbackTitle: String = "",
        fallbackArtist: String = "",
        fallbackAlbum: String = "",
        durationSec: Int = 0,
        sampleRateOverride: Int = 0
    ): LibraryAudioItem {
        val tag = AudioTagWriter.readTags(file)
        val stem = file.nameWithoutExtension
        val sep = stem.lastIndexOf(" - ")
        val guessedTitle = if (sep > 0) stem.substring(0, sep).trim() else stem
        val guessedArtist = if (sep > 0) stem.substring(sep + 3).trim() else ""

        val title = tag.title.trim().ifBlank { fallbackTitle.ifBlank { guessedTitle } }
        val artist = tag.artist.trim().ifBlank { fallbackArtist.ifBlank { guessedArtist } }
        val album = tag.album.trim().ifBlank { fallbackAlbum }
        val sr = if (sampleRateOverride > 0) sampleRateOverride else tag.sampleRate
        val size = if (file.exists()) file.length() else 0L
        val ext = file.extension.lowercase()
        val rank = rankOf(ext, size, durationSec, sr)

        return LibraryAudioItem(
            path = file.absolutePath,
            title = title,
            artist = artist,
            album = album,
            ext = ext,
            sizeBytes = size,
            durationSec = durationSec,
            sampleRate = sr,
            rank = rank
        )
    }

    /**
     * Groups exact & similarity-matched duplicates (titleSim >= 85, matching version tags, matching artist)
     * and marks the highest quality (then largest file size) in each group as `recommendedKeep = true`.
     */
    fun groupAndMarkKeeps(items: List<LibraryAudioItem>): List<LibraryAudioItem> {
        if (items.isEmpty()) return emptyList()

        val repTitle = mutableListOf<String>()
        val repArtist = mutableListOf<String>()
        val repTags = mutableListOf<String>()
        val groupOf = IntArray(items.size) { -1 }
        val bigramsIndex = HashMap<String, MutableList<Int>>()
        val exactKeys = HashMap<String, Int>()

        for (i in items.indices) {
            val item = items[i]
            val tk = TrackMatchScorer.versionTagsKey(item.title)
            val exactKey = "${TrackMatchScorer.norm(item.title)}|${TrackMatchScorer.norm(item.artist)}|$tk"
            var g = -1
            if (exactKey != "||" && exactKey.isNotEmpty()) {
                val existing = exactKeys[exactKey]
                if (existing != null) {
                    g = existing
                } else {
                    val core = TrackMatchScorer.coreTitle(item.title)
                    if (core.isNotEmpty()) {
                        val bgs = TrackMatchScorer.bigrams(core)
                        val cands = HashSet<Int>()
                        for (bg in bgs) {
                            bigramsIndex[bg]?.let { cands.addAll(it) }
                        }
                        for (gid in cands) {
                            if (repTags[gid] != tk) continue
                            if (TrackMatchScorer.titleSim(item.title, repTitle[gid]) < 85) continue
                            if (!TrackMatchScorer.artistMatch(item.artist, repArtist[gid])) continue
                            g = gid
                            break
                        }
                    }
                    if (g < 0) {
                        g = repTitle.size
                        repTitle += item.title
                        repArtist += item.artist
                        repTags += tk
                        for (bg in TrackMatchScorer.bigrams(core)) {
                            bigramsIndex.getOrPut(bg) { mutableListOf() }.add(g)
                        }
                    }
                    exactKeys[exactKey] = g
                }
            }
            groupOf[i] = g
        }

        // Best index per group: highest quality rank -> largest file size
        val bestIdx = HashMap<Int, Int>()
        for (i in items.indices) {
            val g = groupOf[i]
            if (g < 0) continue
            val prev = bestIdx[g]
            if (prev == null) {
                bestIdx[g] = i
            } else {
                val a = items[i]
                val b = items[prev]
                if (a.rank.level > b.rank.level ||
                    (a.rank.level == b.rank.level && a.sizeBytes > b.sizeBytes)
                ) {
                    bestIdx[g] = i
                }
            }
        }

        return items.mapIndexed { idx, item ->
            val g = groupOf[idx]
            item.copy(
                groupId = if (g >= 0) "g$g" else "",
                recommendedKeep = g >= 0 && bestIdx[g] == idx
            )
        }
    }

    fun extractDuplicateGroups(markedItems: List<LibraryAudioItem>): List<DuplicateGroup> =
        markedItems
            .filter { it.groupId.isNotEmpty() }
            .groupBy { it.groupId }
            .values
            .filter { it.size > 1 }
            .map { group ->
                DuplicateGroup(
                    groupId = group.first().groupId,
                    items = group.sortedWith(
                        compareByDescending<LibraryAudioItem> { it.recommendedKeep }
                            .thenByDescending { it.rank.level }
                            .thenByDescending { it.sizeBytes }
                    )
                )
            }

    fun runHealthCheck(
        markedItems: List<LibraryAudioItem>,
        historyPaths: Set<String> = emptySet(),
        historyNameSizes: Set<String> = emptySet()
    ): List<LibraryHealthIssue> {
        val normHistPaths = historyPaths.map { it.replace('\\', '/') }.toHashSet()
        val groupCounts = markedItems.groupingBy { it.groupId }.eachCount()
        val issues = mutableListOf<LibraryHealthIssue>()

        for (item in markedItems) {
            val display = if (item.artist.isNotBlank()) "${item.title} - ${item.artist}" else item.title
            val cnt = if (item.groupId.isNotEmpty()) groupCounts[item.groupId] ?: 1 else 1
            val normPath = item.path.replace('\\', '/')
            val baseName = File(item.path).name
            val histHit = normPath in normHistPaths || "$baseName|${item.sizeBytes}" in historyNameSizes

            if (item.sizeBytes in 1 until 102_400L) {
                issues += LibraryHealthIssue(
                    path = item.path,
                    displayName = display,
                    severity = HealthSeverity.SUGGEST,
                    issue = "文件过小（可能损坏）",
                    detail = "只有 ${FormatUtils.formatSize(item.sizeBytes)}"
                )
            }
            if (item.durationSec <= 0) {
                issues += LibraryHealthIssue(
                    path = item.path,
                    displayName = display,
                    severity = HealthSeverity.INFO,
                    issue = "无法读取时长",
                    detail = "标签或音频头可能缺失"
                )
            } else if (item.durationSec < 20) {
                issues += LibraryHealthIssue(
                    path = item.path,
                    displayName = display,
                    severity = HealthSeverity.SUGGEST,
                    issue = "时长异常",
                    detail = "只有 ${item.durationSec} 秒"
                )
            }
            if (item.title.isBlank() || item.artist.isBlank()) {
                val miss = listOfNotNull(
                    if (item.title.isBlank()) "歌名" else null,
                    if (item.artist.isBlank()) "歌手" else null
                ).joinToString(" / ")
                issues += LibraryHealthIssue(
                    path = item.path,
                    displayName = display,
                    severity = HealthSeverity.INFO,
                    issue = "标签缺失",
                    detail = "缺少：$miss"
                )
            }
            if (item.album.isBlank()) {
                issues += LibraryHealthIssue(
                    path = item.path,
                    displayName = display,
                    severity = HealthSeverity.INFO,
                    issue = "缺少专辑信息",
                    detail = "可补全标签或忽略"
                )
            }
            if (item.rank == AudioQualityRank.UNKNOWN) {
                issues += LibraryHealthIssue(
                    path = item.path,
                    displayName = display,
                    severity = HealthSeverity.INFO,
                    issue = "音质未知",
                    detail = "无法判断码率"
                )
            } else if (item.rank.level <= AudioQualityRank.MEDIUM_160K.level) {
                issues += LibraryHealthIssue(
                    path = item.path,
                    displayName = display,
                    severity = HealthSeverity.SUGGEST,
                    issue = "音质偏低",
                    detail = "${item.rank.label}，可尝试升级至无损或 320K"
                )
            }
            if (cnt > 1 && !item.recommendedKeep) {
                issues += LibraryHealthIssue(
                    path = item.path,
                    displayName = display,
                    severity = HealthSeverity.SUGGEST,
                    issue = "重复文件",
                    detail = "同曲共 $cnt 个，可移至回收目录保留最佳音质"
                )
            }
            if (normHistPaths.isNotEmpty() && !histHit) {
                issues += LibraryHealthIssue(
                    path = item.path,
                    displayName = display,
                    severity = HealthSeverity.INFO,
                    issue = "不在下载记录中",
                    detail = "可能是手动拷入的本地文件"
                )
            }
        }
        return issues
    }

    /**
     * Safely moves a file (and optional sidecars if requested) into `<root>/.recycle/yyyyMMdd/<relPath>`.
     */
    fun moveToRecycle(rootDir: File, file: File): File? {
        if (!file.exists() || !file.isFile) return null
        val stamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        val baseNorm = rootDir.canonicalPath.replace('\\', '/')
        val fileNorm = file.canonicalPath.replace('\\', '/')
        val rel = if (fileNorm.startsWith("$baseNorm/")) {
            fileNorm.substring(baseNorm.length + 1)
        } else {
            file.name
        }
        val recycleRoot = File(File(rootDir, ".recycle"), stamp)
        var target = File(recycleRoot, rel)
        target.parentFile?.mkdirs()
        if (target.exists()) {
            var n = 2
            val stem = target.nameWithoutExtension
            val ext = target.extension
            while (target.exists() && n < 1000) {
                target = File(target.parentFile, "$stem ($n).$ext")
                n++
            }
        }
        val moved = file.renameTo(target) || runCatching {
            file.copyTo(target, overwrite = false)
            file.delete()
        }.getOrDefault(false)
        return if (moved) target else null
    }

    /** Recursively removes leftover files & subdirectories inside `.upgrade` without deleting root itself. */
    fun cleanTempDir(dir: File) {
        if (!dir.exists() || !dir.isDirectory) return
        dir.listFiles()?.forEach { child ->
            if (child.isDirectory) {
                cleanTempDir(child)
                child.delete()
            } else {
                child.delete()
            }
        }
    }

    /**
     * Searches enabled sources for a strictly higher quality rank candidate for `item`
     * (same core title & version tags, match score >= 70, duration delta <= 15s).
     */
    fun findUpgradeCandidate(
        http: EngineHttpClient,
        item: LibraryAudioItem,
        sources: List<SourceId>,
        limitPerSource: Int = 8
    ): MatchCandidate? {
        if (item.title.isBlank()) return null
        if (item.rank.level >= AudioQualityRank.LOSSLESS.level) return null

        val matcher = PlaylistMatcher(http)
        val keyword = if (item.artist.isNotBlank()) "${item.title} ${item.artist}" else item.title
        val all = mutableListOf<MatchCandidate>()
        for (src in sources) {
            all += matcher.searchSourceScored(
                sourceId = src,
                keyword = keyword,
                limit = limitPerSource,
                title = item.title,
                artist = item.artist,
                album = item.album,
                durationSec = item.durationSec
            )
        }
        val sorted = PlaylistMatcher.sortCandidates(all)
        val wantCore = TrackMatchScorer.coreTitle(item.title)
        val wantTags = TrackMatchScorer.versionTags(item.title)

        for (cand in sorted) {
            val t = cand.track
            val candRank = rankOf(t.ext, t.sizeBytes, t.durationSec, 0)
            if (candRank.level <= item.rank.level) continue
            if (TrackMatchScorer.coreTitle(t.name) != wantCore) continue
            if (!TrackMatchScorer.sameSet(wantTags, TrackMatchScorer.versionTags(t.name))) continue
            if (cand.score < 70) continue
            if (item.durationSec > 0 && t.durationSec > 0 && abs(item.durationSec - t.durationSec) > 15) {
                continue
            }
            return cand
        }
        return null
    }

    /**
     * Safe upgrade flow (LenoMusic `upgrade_download` + `upgrade_commit`):
     * Downloads candidate into `<root>/.upgrade/`, validates size (>=32KB) and optional duration callback,
     * moves original file into `.recycle/yyyyMMdd/`, replaces with upgraded file, and restores backup on error.
     */
    suspend fun upgradeTrackSafely(
        downloadEngine: RangeDownloadEngine,
        rootDir: File,
        item: LibraryAudioItem,
        candidate: MatchCandidate,
        options: DownloadOptions = DownloadOptions(),
        probeDurationSec: (File) -> Int = { 0 }
    ): UpgradeResult {
        val oldFile = File(item.path)
        if (!oldFile.exists()) return UpgradeResult(ok = false, error = "原文件不存在")

        val upgradeDir = File(rootDir, ".upgrade").apply { mkdirs() }
        cleanTempDir(upgradeDir)

        val task = DownloadTaskItem(
            taskId = "upg_${UUID.randomUUID()}",
            track = candidate.track,
            options = options.copy(
                folderMode = DownloadFolderMode.FLAT,
                pathTemplate = "",
                nameTemplate = "",
                conflictPolicy = FileConflictPolicy.OVERWRITE
            )
        )

        val result = downloadEngine.executeTask(
            initialTask = task,
            outputDir = upgradeDir,
            isPausedOrCancelled = { false },
            onUpdate = {}
        )

        if (result.status != DownloadStatus.COMPLETED || result.outputPath.isBlank()) {
            cleanTempDir(upgradeDir)
            return UpgradeResult(ok = false, error = result.errorMessage.ifBlank { "升级音频下载失败" })
        }

        val newFile = File(result.outputPath)
        if (!newFile.exists() || newFile.length() < FormatUtils.MIN_AUDIO_DOWNLOAD_BYTES) {
            cleanTempDir(upgradeDir)
            return UpgradeResult(ok = false, error = "下载文件异常（体积过小）")
        }

        val newDur = probeDurationSec(newFile)
        if (item.durationSec > 0 && newDur > 0 && abs(item.durationSec - newDur) > 15) {
            cleanTempDir(upgradeDir)
            return UpgradeResult(ok = false, error = "时长差异超过 15 秒（可能不是同一版本）")
        }

        val backup = moveToRecycle(rootDir, oldFile)
            ?: run {
                cleanTempDir(upgradeDir)
                return UpgradeResult(ok = false, error = "备份原文件到回收目录失败")
            }

        val targetFile = File(oldFile.parentFile, "${oldFile.nameWithoutExtension}.${newFile.extension}")
        val placed = newFile.renameTo(targetFile) || runCatching {
            newFile.copyTo(targetFile, overwrite = true)
            newFile.delete()
        }.getOrDefault(false)

        if (!placed) {
            // Rollback original file
            backup.renameTo(oldFile)
            cleanTempDir(upgradeDir)
            return UpgradeResult(ok = false, error = "替换目标文件失败（已恢复原文件）")
        }

        // Move newly downloaded sidecar lyrics/covers alongside target if present
        val oldStem = newFile.nameWithoutExtension
        val newStem = targetFile.nameWithoutExtension
        listOf("lrc", "lrcx", "jpg", "png").forEach { ext ->
            val side = File(newFile.parentFile, "$oldStem.$ext")
            if (side.exists()) {
                val dst = File(targetFile.parentFile, "$newStem.$ext")
                if (!side.renameTo(dst)) {
                    runCatching { side.copyTo(dst, overwrite = true); side.delete() }
                }
            }
        }

        cleanTempDir(upgradeDir)
        return UpgradeResult(ok = true, newPath = targetFile.absolutePath, backupPath = backup.absolutePath)
    }
}
