package com.lenomusic.engine.lyric

import com.lenomusic.engine.model.LyricDocument
import com.lenomusic.engine.model.LyricGapStage
import com.lenomusic.engine.model.LyricLine
import com.lenomusic.engine.model.LyricMode
import com.lenomusic.engine.model.LyricWord

/**
 * Port of LenoMusic's LRC / LRCX parser, translation merger, tag stripper,
 * and intro/interlude stage detector (player.leno + kuwo_lyric.leno + netease_lyric.leno).
 */
object LyricParser {
    private val LINE_TS_REGEX = Regex("""\[(\d{1,3}):(\d{2})(?:\.(\d{1,3}))?]""")
    private val ANGLE_TAG_REGEX = Regex("""<(-?\d+),(-?\d+)(?:,-?\d+)?>""")

    fun stripAngleTags(line: String): String =
        line.replace(ANGLE_TAG_REGEX, "").trim()

    fun stripAngleTagsText(text: String): String =
        text.lineSequence()
            .filter { it.isNotBlank() }
            .joinToString("\r\n") { stripAngleTags(it) }
            .let { if (it.isNotEmpty()) "$it\r\n" else "" }

    fun isKuwoTranslationLine(line: String): Boolean {
        val close = line.indexOf(']')
        if (close < 0) return false
        return line.substring(close + 1).trimStart().startsWith("<0,0>")
    }

    fun filterLrcx(text: String, mode: LyricMode): String {
        if (text.isEmpty() || mode == LyricMode.BOTH) return text
        val keep = mutableListOf<String>()
        var hasTrans = false
        for (ln in text.lineSequence()) {
            if (ln.isBlank()) continue
            val isTrans = isKuwoTranslationLine(ln)
            if (isTrans) hasTrans = true
            when {
                mode == LyricMode.ORIG && !isTrans -> keep += ln
                mode == LyricMode.TRANS && isTrans -> keep += stripAngleTags(ln)
            }
        }
        if (mode == LyricMode.TRANS && (!hasTrans || keep.isEmpty())) return text
        return keep.joinToString("\r\n") + "\r\n"
    }

    fun mergeTranslation(lrc: String, tlyric: String): String {
        if (tlyric.isBlank()) return toCrlf(lrc)
        val transMap = LinkedHashMap<String, String>()
        for (line in tlyric.lineSequence()) {
            val tag = extractTimestampTag(line) ?: continue
            val text = line.substringAfter(tag).trim()
            if (text.isNotEmpty()) transMap[tag] = text
        }
        if (transMap.isEmpty()) return toCrlf(lrc)
        return buildString {
            for (line in lrc.lineSequence()) {
                if (line.isBlank()) continue
                append(line).append("\r\n")
                val tag = extractTimestampTag(line)
                if (tag != null) {
                    val tv = transMap[tag]
                    if (!tv.isNullOrBlank()) {
                        append(tag).append(tv).append("\r\n")
                    }
                }
            }
        }
    }

    fun composeLrc(lrc: String, tlyric: String, mode: LyricMode): String {
        if (lrc.isBlank()) return ""
        return when (mode) {
            LyricMode.ORIG -> toCrlf(lrc)
            LyricMode.TRANS -> if (tlyric.isBlank()) toCrlf(lrc) else toCrlf(tlyric)
            LyricMode.BOTH -> if (tlyric.isBlank()) toCrlf(lrc) else mergeTranslation(lrc, tlyric)
        }
    }

    private fun toCrlf(text: String): String =
        text.lineSequence()
            .filter { it.isNotBlank() }
            .joinToString("\r\n")
            .let { if (it.isNotEmpty()) "$it\r\n" else "" }

    private fun extractTimestampTag(line: String): String? {
        val m = LINE_TS_REGEX.find(line.trimStart()) ?: return null
        return if (m.range.first == 0) m.value else null
    }

    private fun parseTimestampMs(match: MatchResult): Long {
        val min = match.groupValues[1].toLongOrNull() ?: 0L
        val sec = match.groupValues[2].toLongOrNull() ?: 0L
        val fracStr = match.groupValues[3]
        val ms = when (fracStr.length) {
            0 -> 0L
            1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
            2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
            else -> fracStr.take(3).toLongOrNull() ?: 0L
        }
        return min * 60_000L + sec * 1_000L + ms
    }

    fun parse(rawText: String, rawLrcx: String = ""): LyricDocument {
        val source = rawLrcx.ifBlank { rawText }.removePrefix("\uFEFF")
        if (source.isBlank()) return LyricDocument()

        data class RawEntry(
            val startMs: Long,
            val text: String,
            val isKuwoTrans: Boolean,
            val words: List<LyricWord>
        )

        val entries = mutableListOf<RawEntry>()
        var anyWords = false

        for (rawLine in source.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val matches = LINE_TS_REGEX.findAll(line).toList()
            if (matches.isEmpty()) continue
            val afterLast = line.substring(matches.last().range.last + 1)
            val isKuwoTrans = afterLast.trimStart().startsWith("<0,0>")
            val words = if (!isKuwoTrans && ANGLE_TAG_REGEX.containsMatchIn(afterLast)) {
                parseWordTiming(matches.first().let(::parseTimestampMs), afterLast)
            } else emptyList()
            if (words.isNotEmpty()) anyWords = true
            val cleanText = stripAngleTags(afterLast)
            if (cleanText.isEmpty()) continue
            for (m in matches) {
                entries += RawEntry(
                    startMs = parseTimestampMs(m),
                    text = cleanText,
                    isKuwoTrans = isKuwoTrans,
                    words = if (matches.size == 1) words else emptyList()
                )
            }
        }

        if (entries.isEmpty()) return LyricDocument(rawLrc = rawText, rawLrcx = rawLrcx)

        // Group entries with identical timestamps (second line becomes translation)
        val sorted = entries.sortedBy { it.startMs }
        val merged = mutableListOf<LyricLine>()
        var hasTranslation = false
        for (entry in sorted) {
            val prev = merged.lastOrNull()
            if (prev != null && kotlin.math.abs(prev.startMs - entry.startMs) <= 30L && prev.translation.isEmpty()) {
                merged[merged.lastIndex] = prev.copy(translation = entry.text)
                hasTranslation = true
            } else if (!entry.isKuwoTrans) {
                merged += LyricLine(
                    startMs = entry.startMs,
                    text = entry.text,
                    words = entry.words
                )
            } else if (prev != null && prev.translation.isEmpty()) {
                merged[merged.lastIndex] = prev.copy(translation = entry.text)
                hasTranslation = true
            }
        }

        return LyricDocument(
            lines = merged,
            hasWordTiming = anyWords,
            hasTranslation = hasTranslation,
            rawLrc = rawText,
            rawLrcx = rawLrcx
        )
    }

    private fun parseWordTiming(lineStartMs: Long, content: String): List<LyricWord> {
        val matches = ANGLE_TAG_REGEX.findAll(content).toList()
        if (matches.isEmpty()) return emptyList()
        val words = mutableListOf<LyricWord>()
        for (i in matches.indices) {
            val cur = matches[i]
            val textStart = cur.range.last + 1
            val textEnd = if (i + 1 < matches.size) matches[i + 1].range.first else content.length
            val token = content.substring(textStart, textEnd)
            if (token.isEmpty()) continue
            val offsetMs = cur.groupValues[1].toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val durMs = cur.groupValues[2].toLongOrNull()?.coerceAtLeast(80L) ?: 250L
            words += LyricWord(
                startMs = lineStartMs + offsetMs,
                durationMs = durMs,
                text = token
            )
        }
        return words
    }

    /**
     * Port of LenoMusic's player.leno lyric_stage:
     * - INTRO when > 1.5s before first lyric line
     * - INTERLUDE when > 2.5s after current line start and > 6.0s before next line
     */
    fun detectGapStage(lines: List<LyricLine>, positionMs: Long): LyricGapStage {
        if (lines.isEmpty()) return LyricGapStage.NONE
        val first = lines.first()
        if (positionMs < first.startMs) {
            return if (first.startMs - positionMs > 1_500L) LyricGapStage.INTRO else LyricGapStage.NONE
        }
        val activeIdx = activeLineIndex(lines, positionMs)
        if (activeIdx < 0 || activeIdx + 1 >= lines.size) return LyricGapStage.NONE
        val cur = lines[activeIdx]
        val next = lines[activeIdx + 1]
        return if (next.startMs - positionMs > 6_000L && positionMs - cur.startMs > 2_500L) {
            LyricGapStage.INTERLUDE
        } else {
            LyricGapStage.NONE
        }
    }

    fun activeLineIndex(lines: List<LyricLine>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        var lo = 0
        var hi = lines.lastIndex
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].startMs <= positionMs) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return ans
    }
}
