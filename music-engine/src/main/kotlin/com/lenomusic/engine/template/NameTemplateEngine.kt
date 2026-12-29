package com.lenomusic.engine.template

import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.TrackClassifier

data class TemplatePreset(
    val id: String,
    val label: String,
    val template: String,
    val description: String
)

/**
 * Port of LenoMusic's name_template.leno:
 * Customizable filename & directory templates with `{var}` and `{track:02}` zero-padding,
 * empty-bracket cleanup, Windows/Android-safe sanitization, and preset catalogs.
 */
object NameTemplateEngine {
    val KNOWN_VARIABLES: Set<String> = setOf(
        "title", "artist", "artists", "album", "year", "platform", "quality", "playlist", "track"
    )

    val NAME_PRESETS: List<TemplatePreset> = listOf(
        TemplatePreset("default", "默认（跟随命名顺序）", "", "沿用设置里的文件名顺序"),
        TemplatePreset("title_artist", "歌名 - 歌手", "{title} - {artist}", "标准格式：晴天 - 周杰伦"),
        TemplatePreset("artist_title", "歌手 - 歌名", "{artist} - {title}", "艺人优先：周杰伦 - 晴天"),
        TemplatePreset("title", "仅歌名", "{title}", "适合按艺人/专辑分目录使用"),
        TemplatePreset("title_artist_q", "歌名 - 歌手 [音质]", "{title} - {artist} [{quality}]", "一眼区分 FLAC / MP3"),
        TemplatePreset("track_title_artist", "序号 歌名 - 歌手", "{track:02} {title} - {artist}", "按歌单序号排列")
    )

    val PATH_PRESETS: List<TemplatePreset> = listOf(
        TemplatePreset("default", "默认（跟随归档模式）", "", "沿用下方分类整理归档模式"),
        TemplatePreset("flat", "平铺", "", "全部直接放到下载根目录"),
        TemplatePreset("artist", "按艺人", "{artist}", "下载目录/艺人/文件名"),
        TemplatePreset("artist_album", "按艺人/专辑", "{artist}/{album}", "下载目录/艺人/专辑/文件名"),
        TemplatePreset("platform_artist", "按平台/艺人", "{platform}/{artist}", "按音源平台区分目录"),
        TemplatePreset("playlist", "按歌单", "{playlist}", "导入歌单时按歌单名建文件夹")
    )

    private val RESERVED_NAMES = setOf(
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9"
    )

    fun sanitize(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            val bad = ch.code < 32 || ch in "\\/:*?\"<>|"
            sb.append(if (bad) '_' else ch)
        }
        var r = sb.toString().trim()
        while (r.endsWith('.')) {
            r = r.dropLast(1)
        }
        r = r.trim()
        if (isReservedName(r)) r = "_$r"
        return r
    }

    private fun isReservedName(name: String): Boolean {
        val stem = name.uppercase().substringBefore('.').trim()
        return stem in RESERVED_NAMES
    }

    fun variables(template: String): List<String> {
        val out = LinkedHashSet<String>()
        var i = 0
        val n = template.length
        while (i < n) {
            val a = template.indexOf('{', i)
            if (a < 0) break
            val b = template.indexOf('}', a + 1)
            if (b < 0) break
            val name = template.substring(a + 1, b).trim().substringBefore(':').trim()
            if (name.isNotEmpty()) out += name
            i = b + 1
        }
        return out.toList()
    }

    fun isKnown(name: String): Boolean = name in KNOWN_VARIABLES

    /** Returns empty string if valid, or a Chinese error description if invalid. */
    fun validate(template: String): String {
        if (template.isEmpty()) return ""
        for (v in variables(template)) {
            if (!isKnown(v)) return "未知变量：{$v}"
        }
        var opens = 0
        var closes = 0
        for (ch in template) {
            if (ch == '{') opens++
            else if (ch == '}') closes++
        }
        if (opens != closes) return "花括号不配对（{ 与 } 数量不一致）"
        return ""
    }

    fun render(template: String, ctx: Map<String, String>): String {
        val out = StringBuilder(template.length + 16)
        var i = 0
        val n = template.length
        while (i < n) {
            val a = template.indexOf('{', i)
            if (a < 0) {
                out.append(template, i, n)
                break
            }
            if (a > i) out.append(template, i, a)
            val b = template.indexOf('}', a + 1)
            if (b < 0) {
                out.append(template, a, n)
                break
            }
            val raw = template.substring(a + 1, b).trim()
            val colon = raw.indexOf(':')
            val name = if (colon >= 0) raw.substring(0, colon).trim() else raw
            val width = if (colon >= 0) raw.substring(colon + 1).trim().toIntOrNull() ?: 0 else 0
            var value = ctx[name].orEmpty()
            if (width > 0 && value.isNotEmpty() && value.all { it in '0'..'9' }) {
                value = value.padStart(width, '0')
            }
            out.append(value)
            i = b + 1
        }
        return out.toString()
    }

    fun stripEmptyBrackets(raw: String): String = raw
        .replace("[]", "").replace("[ ]", "")
        .replace("()", "").replace("( )", "")
        .replace("（）", "").replace("（ ）", "")
        .replace("【】", "").replace("【 】", "")

    fun renderFileName(template: String, ctx: Map<String, String>, fallback: String): String {
        var r = if (template.isBlank()) {
            fallback
        } else {
            val cleaned = sanitize(stripEmptyBrackets(render(template, ctx)))
                .replace(Regex(" {2,}"), " ")
                .trim()
            cleaned.ifEmpty { fallback }
        }
        if (r.length > 120) {
            r = r.substring(0, 120).trim()
        }
        return r
    }

    fun renderSubdir(template: String, ctx: Map<String, String>): String {
        if (template.isBlank()) return ""
        val parts = template.replace('\\', '/').split('/')
        val out = mutableListOf<String>()
        for (rawPart in parts) {
            val trimmed = rawPart.trim()
            if (trimmed.isEmpty()) continue
            val seg = sanitize(stripEmptyBrackets(render(trimmed, ctx)))
            if (seg.isEmpty()) continue
            out += seg
            if (out.size >= 6) break
        }
        return out.joinToString("/")
    }

    fun buildContext(
        track: SongTrack,
        playlistName: String = "",
        trackNumber: Int = 0,
        year: String = ""
    ): Map<String, String> {
        val primaryArtist = TrackClassifier.splitArtists(track.artist).firstOrNull().orEmpty()
        val quality = when {
            track.ext.equals("flac", true) || track.ext.equals("wav", true) || track.ext.equals("ape", true) ->
                track.ext.uppercase()
            track.ext.equals("mp3", true) && track.durationSec > 0 && track.sizeBytes > 0 -> {
                val kbps = (track.sizeBytes * 8L / track.durationSec / 1000L).toInt()
                if (kbps >= 256) "320K" else if (kbps >= 160) "192K" else "128K"
            }
            else -> track.ext.uppercase()
        }
        return mapOf(
            "title" to track.name.trim(),
            "artist" to primaryArtist,
            "artists" to track.artist.trim(),
            "album" to track.album.trim(),
            "year" to year.trim(),
            "platform" to track.source.displayName,
            "quality" to quality,
            "playlist" to playlistName.trim(),
            "track" to if (trackNumber > 0) trackNumber.toString() else ""
        )
    }
}
