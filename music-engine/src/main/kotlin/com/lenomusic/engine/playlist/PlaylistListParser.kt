package com.lenomusic.engine.playlist

import com.lenomusic.engine.matching.TrackMatchScorer
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Port of LenoMusic's import_list.leno:
 * Parses & exports CSV, M3U/M3U8, and TXT playlists with UTF-8/GB18030 auto-decoding,
 * AI markdown-fence stripping, delimiter auto-detection, header aliasing, and deduplication.
 */
object PlaylistListParser {

    private val GB18030: Charset = runCatching { Charset.forName("GB18030") }.getOrElse { Charsets.UTF_8 }

    fun decodeBytes(raw: ByteArray): String {
        if (raw.isEmpty()) return ""
        val offset = if (raw.size >= 3 &&
            raw[0] == 0xEF.toByte() &&
            raw[1] == 0xBB.toByte() &&
            raw[2] == 0xBF.toByte()
        ) 3 else 0
        val utf8Decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return runCatching {
            utf8Decoder.decode(ByteBuffer.wrap(raw, offset, raw.size - offset)).toString()
        }.getOrElse {
            String(raw, offset, raw.size - offset, GB18030)
        }
    }

    fun decodeText(raw: String): String = raw.removePrefix("\uFEFF")

    private fun stripFence(text: String): String {
        var t = text.trim()
        if (t.startsWith("```")) {
            val nl = t.indexOf('\n')
            if (nl >= 0) t = t.substring(nl + 1)
            t = t.trim()
            if (t.endsWith("```")) t = t.dropLast(3).trim()
        }
        return t
    }

    private fun normHeader(raw: String): String =
        raw.trim().lowercase().replace(" ", "").replace("\t", "").replace("\uFEFF", "")

    private fun headerField(raw: String): String = when (normHeader(raw)) {
        "歌名", "歌曲", "曲名", "标题", "歌曲名", "title", "name", "song" -> "title"
        "歌手", "艺术家", "演唱者", "歌手名", "artist", "artists", "singer" -> "artist"
        "专辑", "专辑名", "album" -> "album"
        "时长", "时长(秒)", "时长（秒）", "秒", "duration", "duration(s)", "time" -> "duration"
        "文件名", "file", "filename", "file_name", "path", "路径" -> "filename"
        "平台", "platform", "source", "音源" -> "platform"
        "平台id", "platform_id", "platformid", "songid" -> "platform_id"
        "歌单", "歌单名", "playlist" -> "playlist"
        "备注", "note", "remark", "备注说明" -> "note"
        else -> ""
    }

    private fun hasAnyHeader(cells: List<String>): Boolean =
        cells.any { headerField(it).isNotEmpty() }

    private fun detectDelimiter(text: String): Char {
        val firstLine = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return ','
        var nc = 0
        var ns = 0
        var nt = 0
        for (ch in firstLine) {
            when (ch) {
                ',' -> nc++
                ';' -> ns++
                '\t' -> nt++
            }
        }
        return when {
            nt > nc && nt > ns -> '\t'
            ns > nc -> ';'
            else -> ','
        }
    }

    fun parseDurationSec(raw: String): Int {
        val s = raw.trim()
        if (s.isEmpty()) return 0
        val parsed = TrackMatchScorer.parseDurationSec(s)
        if (parsed >= 0) return parsed
        val num = s.substringBefore('.').trim()
        return if (num.isNotEmpty() && num.all { it in '0'..'9' }) num.toIntOrNull() ?: 0 else 0
    }

    fun normPlatform(raw: String): String = when (raw.trim().lowercase()) {
        "网易云", "网易", "netease", "网易云音乐" -> "netease"
        "qq", "qq音乐", "qqmusic", "tencent" -> "qq"
        "酷狗", "kugou" -> "kugou"
        "酷我", "kuwo" -> "kuwo"
        "音乐库", "yinyueku" -> "yinyueku"
        else -> ""
    }

    private fun parseCsvRows(text: String, delim: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val currentRow = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        val n = text.length
        while (i < n) {
            val ch = text[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < n && text[i + 1] == '"') {
                        cell.append('"')
                        i += 2
                    } else {
                        inQuotes = false
                        i++
                    }
                } else {
                    cell.append(ch)
                    i++
                }
            } else {
                when {
                    ch == '"' && cell.isEmpty() -> {
                        inQuotes = true
                        i++
                    }
                    ch == delim -> {
                        currentRow += cell.toString()
                        cell.setLength(0)
                        i++
                    }
                    ch == '\r' -> {
                        currentRow += cell.toString()
                        cell.setLength(0)
                        if (currentRow.any { it.isNotBlank() }) rows += currentRow.toList()
                        currentRow.clear()
                        i += if (i + 1 < n && text[i + 1] == '\n') 2 else 1
                    }
                    ch == '\n' -> {
                        currentRow += cell.toString()
                        cell.setLength(0)
                        if (currentRow.any { it.isNotBlank() }) rows += currentRow.toList()
                        currentRow.clear()
                        i++
                    }
                    else -> {
                        cell.append(ch)
                        i++
                    }
                }
            }
        }
        if (cell.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow += cell.toString()
            if (currentRow.any { it.isNotBlank() }) rows += currentRow.toList()
        }
        return rows
    }

    fun parseCsv(text: String): List<ImportTrackItem> {
        val t = stripFence(decodeText(text))
        val delim = detectDelimiter(t)
        val table = parseCsvRows(t, delim)
        if (table.isEmpty()) return emptyList()

        val hasHdr = hasAnyHeader(table[0])
        val fields = if (hasHdr) {
            table[0].map { headerField(it) }
        } else {
            listOf("title", "artist", "album", "duration", "filename")
        }
        val start = if (hasHdr) 1 else 0
        val out = mutableListOf<ImportTrackItem>()

        for (r in start until table.size) {
            val cells = table[r]
            var title = ""
            var artist = ""
            var album = ""
            var duration = 0
            var filename = ""
            var platform = ""
            var pid = ""
            var playlist = ""
            var note = ""
            for (i in cells.indices) {
                val f = fields.getOrElse(i) { "" }
                val v = cells[i].trim()
                when (f) {
                    "title" -> title = v
                    "artist" -> artist = v
                    "album" -> album = v
                    "duration" -> duration = parseDurationSec(v)
                    "filename" -> filename = v
                    "platform" -> platform = normPlatform(v)
                    "platform_id" -> pid = v
                    "playlist" -> playlist = v
                    "note" -> note = v
                }
            }
            if (title.isNotEmpty()) {
                out += ImportTrackItem(
                    title = title,
                    artist = artist,
                    album = album,
                    durationSec = duration,
                    filename = filename,
                    platform = platform,
                    platformId = pid,
                    playlistName = playlist,
                    note = note,
                    origin = "csv"
                )
            }
        }
        return out
    }

    fun parseM3u(text: String): List<ImportTrackItem> {
        val out = mutableListOf<ImportTrackItem>()
        var playlist = ""
        var hasInfo = false
        var dur = 0
        var title = ""
        var artist = ""
        var album = ""
        var filename = ""

        fun flush() {
            if (hasInfo && title.isNotEmpty()) {
                out += ImportTrackItem(
                    title = title,
                    artist = artist,
                    album = album,
                    durationSec = dur,
                    filename = filename,
                    playlistName = playlist,
                    origin = "m3u"
                )
            }
            hasInfo = false
            dur = 0
            title = ""
            artist = ""
            album = ""
            filename = ""
        }

        for (rawLine in decodeText(text).lineSequence()) {
            val ln = rawLine.trim()
            if (ln.isEmpty()) continue
            when {
                ln.startsWith("#PLAYLIST:") -> playlist = ln.removePrefix("#PLAYLIST:").trim()
                ln.startsWith("#EXTINF:") -> {
                    flush()
                    hasInfo = true
                    val rest = ln.removePrefix("#EXTINF:")
                    val comma = rest.indexOf(',')
                    val dpart = if (comma >= 0) rest.substring(0, comma).trim() else rest.trim()
                    if (comma >= 0) {
                        val namepart = rest.substring(comma + 1).trim()
                        val sep = namepart.indexOf(" - ")
                        if (sep >= 0) {
                            artist = namepart.substring(0, sep).trim()
                            title = namepart.substring(sep + 3).trim()
                        } else {
                            title = namepart
                        }
                    }
                    dur = parseDurationSec(dpart)
                }
                ln.startsWith("#EXTALB:") -> album = ln.removePrefix("#EXTALB:").trim()
                ln.startsWith("#EXTART:") -> artist = ln.removePrefix("#EXTART:").trim()
                ln.startsWith("#EXTFILE:") -> filename = ln.removePrefix("#EXTFILE:").trim()
                ln.startsWith("#") -> Unit
                else -> {
                    if (hasInfo && title.isNotEmpty()) {
                        if (filename.isEmpty()) filename = ln
                        flush()
                    }
                }
            }
        }
        flush()
        return out
    }

    fun parseTxt(text: String): List<ImportTrackItem> {
        val out = mutableListOf<ImportTrackItem>()
        for (rawLine in decodeText(text).lineSequence()) {
            val ln = rawLine.trim()
            if (ln.isEmpty() || ln.startsWith("#")) continue
            var title = ""
            var artist = ""
            var album = ""
            var dur = 0
            var filename = ""
            if ('\t' in ln) {
                val cells = ln.split('\t')
                if (cells.isNotEmpty()) title = cells[0].trim()
                if (cells.size > 1) artist = cells[1].trim()
                if (cells.size > 2) album = cells[2].trim()
                if (cells.size > 3) dur = parseDurationSec(cells[3])
                if (cells.size > 4) filename = cells[4].trim()
            } else {
                val parts = ln.split('|')
                val first = parts[0].trim()
                val sep = first.indexOf(" - ")
                if (sep >= 0) {
                    title = first.substring(0, sep).trim()
                    artist = first.substring(sep + 3).trim()
                } else {
                    title = first
                }
                if (parts.size > 1) album = parts[1].trim()
                if (parts.size > 2) dur = parseDurationSec(parts[2])
                if (parts.size > 3) filename = parts[3].trim()
            }
            if (title.isNotEmpty()) {
                out += ImportTrackItem(
                    title = title,
                    artist = artist,
                    album = album,
                    durationSec = dur,
                    filename = filename,
                    origin = "txt"
                )
            }
        }
        return out
    }

    fun detectFormat(filename: String, text: String): String {
        val lower = filename.lowercase()
        if (lower.endsWith(".csv")) return "csv"
        if (lower.endsWith(".m3u8")) return "m3u8"
        if (lower.endsWith(".m3u")) return "m3u"
        if (lower.endsWith(".txt")) return "txt"

        val t = stripFence(decodeText(text)).trim()
        if (t.startsWith("#EXTM3U") || t.contains("#EXTINF")) return "m3u"
        val firstNonEmpty = t.lineSequence().take(5).map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        if (',' in firstNonEmpty && hasAnyHeader(firstNonEmpty.split(','))) return "csv"
        return "txt"
    }

    fun parseText(text: String, filename: String = "", format: String = ""): List<ImportTrackItem> {
        val clean = decodeText(text)
        val fmt = format.ifBlank { detectFormat(filename, clean) }.lowercase()
        return when (fmt) {
            "csv" -> parseCsv(clean)
            "m3u", "m3u8" -> parseM3u(clean)
            else -> parseTxt(clean)
        }
    }

    fun parseFile(file: File): List<ImportTrackItem> {
        if (!file.exists() || !file.isFile) return emptyList()
        val text = runCatching { decodeBytes(file.readBytes()) }.getOrDefault("")
        return parseText(text, file.name)
    }

    fun dedupe(items: List<ImportTrackItem>): List<ImportTrackItem> {
        val seen = HashSet<String>()
        val out = mutableListOf<ImportTrackItem>()
        for (it in items) {
            val key = "${it.title.trim().lowercase()}|${it.artist.trim().lowercase()}"
            if (seen.add(key)) out += it
        }
        return out
    }

    private fun csvEscape(v: String): String {
        return if (v.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"${v.replace("\"", "\"\"")}\""
        } else v
    }

    fun exportCsv(items: List<ImportTrackItem>): String = buildString {
        append("\uFEFF歌名,歌手,专辑,时长(秒),文件名,平台,平台ID,歌单,备注\n")
        for (it in items) {
            val cols = listOf(
                it.title,
                it.artist,
                it.album,
                if (it.durationSec > 0) it.durationSec.toString() else "",
                it.filename,
                it.platform,
                it.platformId,
                it.playlistName,
                it.note
            )
            append(cols.joinToString(",") { c -> csvEscape(c) }).append('\n')
        }
    }

    fun exportM3u8(items: List<ImportTrackItem>, playlistName: String = ""): String = buildString {
        append("#EXTM3U\n")
        if (playlistName.isNotBlank()) append("#PLAYLIST:$playlistName\n")
        for (it in items) {
            append("#EXTINF:${it.durationSec},${it.artist} - ${it.title}\n")
            if (it.album.isNotBlank()) append("#EXTALB:${it.album}\n")
            if (it.artist.isNotBlank()) append("#EXTART:${it.artist}\n")
            if (it.filename.isNotBlank()) append("#EXTFILE:${it.filename}\n")
            append("${it.filename}\n")
        }
    }

    fun templateCsv(): String = buildString {
        append("\uFEFF歌名,歌手,专辑,时长(秒),文件名,备注\n")
        append("晴天,周杰伦,叶惠美,269,晴天.flac,示例行：导入前请删除或替换\n")
        append("夜曲,周杰伦,十一月的萧邦,226,夜曲.mp3,\n")
        append("后来,刘若英,我等你,341,,时长和专辑不知道可留空\n")
    }

    fun templateTxt(): String = buildString {
        append("# 一行一首。格式：歌名 - 歌手 | 专辑 | 时长(秒) | 文件名\n")
        append("晴天 - 周杰伦 | 叶惠美 | 269 | 晴天.flac\n")
        append("夜曲 - 周杰伦 | 十一月的萧邦 | 226 | 夜曲.mp3\n")
        append("后来 - 刘若英 | 我等你 | 341 |\n")
    }
}
