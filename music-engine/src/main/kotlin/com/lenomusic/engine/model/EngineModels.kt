package com.lenomusic.engine.model

import kotlinx.serialization.Serializable

@Serializable
enum class SourceId(val id: String, val displayName: String, val summary: String) {
    KUWO("kuwo", "酷我", "官方加密取链 + 第三方兜底，支持无损与逐字歌词"),
    NETEASE("netease", "网易云", "weapi 搜索 + 无损聚合兜底，支持双语译文歌词"),
    KUGOU("kugou", "酷狗", "移动端三档 + WebFilter 母带升级 + CDN 免签直链"),
    QQ("qq", "QQ音乐", "QIMEI36 设备指纹 + 落月 V2 限流兜底 + 三级直链"),
    YINYUEKU("yinyueku", "音乐库", "聚合站免签搜索，阶段 B 逐首探测直链与体积"),
    APPLE_CATALOG("apple_catalog", "Apple 台湾区", "仅用于核对专辑"),
    MUSICBRAINZ("musicbrainz", "MusicBrainz", "仅用于核对专辑"),
    ASSISTANT("assistant", "Music Assistant", "远端曲库");

    val catalogOnly: Boolean get() = this in catalogs

    companion object {
        fun fromId(raw: String): SourceId? = entries.firstOrNull { it.id.equals(raw, ignoreCase = true) }
        val catalogs = setOf(APPLE_CATALOG, MUSICBRAINZ, ASSISTANT)
        val searchable = entries.filterNot { it in catalogs }
        val defaultEnabled: Set<SourceId> = searchable.toSet()
    }
}

@Serializable
enum class LyricMode(val id: String, val label: String) {
    BOTH("both", "双语"),
    ORIG("orig", "仅原文"),
    TRANS("trans", "仅译文");

    companion object {
        fun fromId(raw: String): LyricMode = entries.firstOrNull { it.id == raw } ?: BOTH
    }
}

@Serializable
enum class NameOrder(val id: String, val label: String) {
    NAME_ARTIST("name_artist", "歌名 - 歌手"),
    ARTIST_NAME("artist_name", "歌手 - 歌名");

    companion object {
        fun fromId(raw: String): NameOrder = entries.firstOrNull { it.id == raw } ?: NAME_ARTIST
    }
}

@Serializable
enum class DownloadFolderMode(val id: String, val label: String, val example: String) {
    FLAT("flat", "扁平目录", "MeowMusic/晴天 - 周杰伦.flac"),
    BY_ARTIST("artist", "按艺人归档", "MeowMusic/周杰伦/晴天 - 周杰伦.flac"),
    BY_ARTIST_ALBUM("artist_album", "按艺人 / 专辑", "MeowMusic/周杰伦/叶惠美/晴天 - 周杰伦.flac"),
    BY_LANGUAGE("language", "按语言归档", "MeowMusic/华语/晴天 - 周杰伦.flac");

    companion object {
        fun fromId(raw: String): DownloadFolderMode = entries.firstOrNull { it.id == raw } ?: BY_ARTIST_ALBUM
    }
}

@Serializable
enum class LoopMode(val code: Int, val label: String) {
    OFF(0, "顺序播放"),
    ALL(1, "列表循环"),
    ONE(2, "单曲循环"),
    SHUFFLE(3, "随机播放");

    companion object {
        fun fromCode(code: Int): LoopMode = entries.firstOrNull { it.code == code } ?: ALL
    }
}

@Serializable
enum class ProbeState {
    READY,
    PROBING,
    NO_LINK,
    TRIAL_ONLY
}

@Serializable
data class SongTrack(
    val id: String,
    val name: String,
    val artist: String,
    val album: String = "",
    val albumId: String = "",
    val playlistName: String = "",
    val durationSec: Int = 0,
    val ext: String = "",
    val sizeBytes: Long = 0L,
    val source: SourceId = SourceId.KUWO,
    val directUrl: String = "",
    val coverUrl: String = "",
    val localPath: String = "",
    val probeState: ProbeState = ProbeState.READY,
    val discNumber: Int = 0,
    val trackNumber: Int = 0,
    // Flat position in the source's album listing, independent of playlist numbering.
    val albumPosition: Int = 0,
    val releaseYear: Int = 0,
    @kotlinx.serialization.Transient val manualRank: Int = 0,
    val discoveryItem: com.lenomusic.engine.playlist.ImportTrackItem? = null
) {
    val uniqueKey: String get() = "${source.id}:$id"

    val sizeText: String
        get() = if (sizeBytes > 0) FormatUtils.formatSize(sizeBytes) else ""

    val durationText: String
        get() = FormatUtils.formatDuration(durationSec)

    val isDownloadable: Boolean
        get() = !source.catalogOnly && sizeBytes > 0 && ext.isNotBlank() && probeState == ProbeState.READY

    val isLossless: Boolean
        get() = ext.equals("flac", ignoreCase = true) ||
            ext.equals("ape", ignoreCase = true) ||
            ext.equals("wav", ignoreCase = true)

    fun buildFileName(order: NameOrder, extensionOverride: String? = null): String {
        val cleanName = FormatUtils.sanitizeFileName(name.ifBlank { "未知曲目" })
        val cleanArtist = FormatUtils.sanitizeFileName(artist)
        val stem = when {
            cleanArtist.isBlank() -> cleanName
            order == NameOrder.ARTIST_NAME -> "$cleanArtist - $cleanName"
            else -> "$cleanName - $cleanArtist"
        }
        val finalExt = (extensionOverride ?: ext).ifBlank { "mp3" }.lowercase()
        return "$stem.$finalExt"
    }

    fun buildSubFolderPath(mode: DownloadFolderMode, detectedLanguage: TrackLanguage? = null): String {
        val primaryArtist = FormatUtils.sanitizeFileName(
            TrackClassifier.splitArtists(artist).firstOrNull().orEmpty().ifBlank { "未知艺人" }
        )
        val cleanAlbum = FormatUtils.sanitizeFileName(album.trim().ifBlank { "单曲合集" })
        val langLabel = (detectedLanguage ?: TrackClassifier.detectLanguage(this)).label
        return when (mode) {
            DownloadFolderMode.FLAT -> ""
            DownloadFolderMode.BY_ARTIST -> primaryArtist
            DownloadFolderMode.BY_ARTIST_ALBUM -> "$primaryArtist/$cleanAlbum"
            DownloadFolderMode.BY_LANGUAGE -> langLabel
        }
    }
}

data class SearchSnapshot(
    val keyword: String = "",
    val stageAInProgress: Boolean = false,
    val stageBInProgress: Boolean = false,
    val probedCount: Int = 0,
    val probeTotal: Int = 0,
    val allTracks: List<SongTrack> = emptyList(),
    val sourceCounts: Map<SourceId, Int> = emptyMap(),
    val sourceErrors: Map<SourceId, String> = emptyMap()
) {
    val downloadableTracks: List<SongTrack>
        get() = allTracks.filter { it.isDownloadable }

    val probingTracks: List<SongTrack>
        get() = allTracks.filter { it.probeState == ProbeState.PROBING }

    val hiddenNoLinkCount: Int
        get() = allTracks.count { !it.isDownloadable && it.probeState != ProbeState.PROBING && it.probeState != ProbeState.TRIAL_ONLY }

    val hiddenTrialCount: Int
        get() = allTracks.count { it.probeState == ProbeState.TRIAL_ONLY }

    val hiddenTotalCount: Int
        get() = hiddenNoLinkCount + hiddenTrialCount

    val isSearching: Boolean
        get() = stageAInProgress || stageBInProgress
}

@Serializable
enum class FileConflictPolicy(val id: String, val label: String) {
    RENAME("rename", "自动改名 (2)"),
    SKIP("skip", "跳过已存在"),
    OVERWRITE("overwrite", "覆盖旧文件");

    companion object {
        fun fromId(raw: String): FileConflictPolicy =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: RENAME
    }
}

@Serializable
data class DownloadOptions(
    val downloadLyric: Boolean = true,
    val lyricOnly: Boolean = false,
    val lyricMode: LyricMode = LyricMode.BOTH,
    val saveCoverFile: Boolean = false,
    val embedTags: Boolean = true,
    val nameOrder: NameOrder = NameOrder.NAME_ARTIST,
    val folderMode: DownloadFolderMode = DownloadFolderMode.BY_ARTIST_ALBUM,
    val conflictPolicy: FileConflictPolicy = FileConflictPolicy.RENAME,
    val nameTemplate: String = "",
    val pathTemplate: String = "",
    val playlistName: String = "",
    val trackNumber: Int = 0
)

@Serializable
enum class DownloadStatus {
    QUEUED,
    RESOLVING,
    DOWNLOADING,
    TAGGING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED
}

@Serializable
data class DownloadTaskItem(
    val taskId: String,
    val track: SongTrack,
    val options: DownloadOptions = DownloadOptions(),
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val outputPath: String = "",
    val lyricPath: String = "",
    val coverPath: String = "",
    val errorMessage: String = "",
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    val progressFraction: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

data class LyricWord(
    val startMs: Long,
    val durationMs: Long,
    val text: String
)

data class LyricLine(
    val startMs: Long,
    val text: String,
    val translation: String = "",
    val words: List<LyricWord> = emptyList()
)

data class LyricDocument(
    val lines: List<LyricLine> = emptyList(),
    val hasWordTiming: Boolean = false,
    val hasTranslation: Boolean = false,
    val rawLrc: String = "",
    val rawLrcx: String = ""
)

enum class LyricGapStage {
    NONE,
    INTRO,
    INTERLUDE
}

object FormatUtils {
    private val ILLEGAL_FILE_CHARS = Regex("""[\\/:*?"<>|]""")
    private val PLAYABLE_EXTS = setOf("mp3", "flac", "m4a", "ogg", "wav", "ape")

    const val MIN_COVER_BYTES = 400
    const val MAX_EMBED_COVER_BYTES = 1_500_000
    const val MIN_AUDIO_DOWNLOAD_BYTES = 32_768L

    fun sanitizeFileName(raw: String): String =
        raw.replace(ILLEGAL_FILE_CHARS, "_").trim()

    fun formatDuration(seconds: Int): String {
        if (seconds <= 0) return "--:--"
        val m = seconds / 60
        val s = seconds % 60
        return "%d:%02d".format(m, s)
    }

    fun formatDurationMs(ms: Long): String {
        if (ms <= 0L) return "0:00"
        val totalSec = (ms / 1000L).toInt()
        return "%d:%02d".format(totalSec / 60, totalSec % 60)
    }

    fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return ""
        return when {
            bytes >= 1_073_741_824L -> "%.2f GB".format(bytes / 1_073_741_824.0)
            bytes >= 1_048_576L -> "%.2f MB".format(bytes / 1_048_576.0)
            bytes >= 1_024L -> "${bytes / 1024L} KB"
            else -> "$bytes B"
        }
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "0 KB/s"
        return when {
            bytesPerSec >= 1_048_576L -> "%.1f MB/s".format(bytesPerSec / 1_048_576.0)
            bytesPerSec >= 1_024L -> "${bytesPerSec / 1024L} KB/s"
            else -> "$bytesPerSec B/s"
        }
    }

    fun isPlayableFormat(ext: String): Boolean = ext.lowercase() in PLAYABLE_EXTS

    fun extFromUrl(url: String): String {
        val clean = url.substringBefore('?').lowercase()
        return PLAYABLE_EXTS.firstOrNull { clean.endsWith(".$it") } ?: ""
    }

    fun parseSizeString(raw: String): Long {
        val s = raw.trim().lowercase()
        if (s.isEmpty()) return -1L
        val (numPart, factor) = when {
            s.endsWith("gb") -> s.dropLast(2).trim() to 1_073_741_824.0
            s.endsWith("mb") -> s.dropLast(2).trim() to 1_048_576.0
            s.endsWith("kb") -> s.dropLast(2).trim() to 1_024.0
            s.endsWith("b") -> s.dropLast(1).trim() to 1.0
            else -> return -1L
        }
        val num = numPart.toDoubleOrNull() ?: return -1L
        return (num * factor).toLong()
    }

    fun parseContentRangeTotal(header: String?): Long {
        if (header.isNullOrBlank()) return -1L
        val tail = header.substringAfter('/', "").trim()
        if (tail.isEmpty() || tail == "*") return -1L
        return tail.toLongOrNull() ?: -1L
    }

    /**
     * Port of LenoMusic dl_engine.leno `rangestart`: extracts start byte offset from
     * `Content-Range: bytes 0-1048575/26012257`, returning -1 if absent or malformed.
     */
    fun parseContentRangeStart(header: String?): Long {
        if (header.isNullOrBlank()) return -1L
        var s = header.trim()
        if (s.startsWith("bytes ", ignoreCase = true)) {
            s = s.substring(6).trim()
        }
        val dash = s.indexOf('-')
        if (dash <= 0) return -1L
        val head = s.substring(0, dash).trim()
        if (head.isEmpty() || !head.all { it in '0'..'9' }) return -1L
        return head.toLongOrNull() ?: -1L
    }

    /**
     * Port of LenoMusic dl_engine.leno `cover_ok` (issue #37):
     * Requires >= 400 bytes and genuine JPEG (`FF D8 FF`) or PNG (`89 50 4E 47`) magic header.
     */
    fun isValidCoverImage(bytes: ByteArray): Boolean {
        if (bytes.size < MIN_COVER_BYTES) return false
        val isJpeg = bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()
        val isPng = bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte()
        return isJpeg || isPng
    }

    /**
     * Port of LenoMusic dl_engine.leno `trial_clip`:
     * Detects 30s/60s trial previews whose byte size is far below real full-song bitrates.
     */
    fun isTrialClip(durationSec: Int, sizeBytes: Long, ext: String): Boolean {
        if (durationSec < 60 || sizeBytes <= 0L) return false
        val e = ext.lowercase()
        val minBytesPerSec = if (e == "flac" || e == "wav" || e == "ape") 20_000L else 5_500L
        return sizeBytes < durationSec.toLong() * minBytesPerSec
    }

    fun isAudioHeaderValid(head: ByteArray, requireFlac: Boolean): Boolean {
        if (head.size < 4) return false
        val isFlac = head[0] == 'f'.code.toByte() &&
            head[1] == 'L'.code.toByte() &&
            head[2] == 'a'.code.toByte() &&
            head[3] == 'C'.code.toByte()
        if (isFlac) return true
        if (requireFlac) return false
        val isId3 = head[0] == 'I'.code.toByte() &&
            head[1] == 'D'.code.toByte() &&
            head[2] == '3'.code.toByte()
        val isOgg = head[0] == 'O'.code.toByte() &&
            head[1] == 'g'.code.toByte() &&
            head[2] == 'g'.code.toByte() &&
            head[3] == 'S'.code.toByte()
        val isRiff = head[0] == 'R'.code.toByte() &&
            head[1] == 'I'.code.toByte() &&
            head[2] == 'F'.code.toByte() &&
            head[3] == 'F'.code.toByte()
        val isMp4 = head.size >= 8 &&
            head[4] == 'f'.code.toByte() &&
            head[5] == 't'.code.toByte() &&
            head[6] == 'y'.code.toByte() &&
            head[7] == 'p'.code.toByte()
        val isMp3Frame = (head[0].toInt() and 0xFF) == 0xFF &&
            ((head[1].toInt() and 0xE0) == 0xE0)
        return isId3 || isOgg || isRiff || isMp4 || isMp3Frame
    }
}
