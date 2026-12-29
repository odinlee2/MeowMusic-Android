package com.lenomusic.engine.matching

import kotlin.math.abs

enum class MatchTier(val code: Int, val label: String) {
    HIGH(0, "高置信"),
    VERIFY(1, "建议核对"),
    LOW(2, "低分"),
    UNMATCHED(3, "未匹配")
}

/**
 * Port of LenoMusic's match_score.leno:
 * Weighted scoring (0..100) for title (60) + artist (30) + album (10), version-tag alignment,
 * duration delta bonus/penalty, word-boundary keyword matching, and Unicode bigram Dice similarity.
 */
object TrackMatchScorer {

    private val VERSION_KEYWORDS = listOf(
        "live", "现场", "伴奏", "instrumental", "inst", "remix", "dj", "cover", "翻唱",
        "demo", "acoustic", "karaoke", "ktv", "remaster", "explicit", "clean", "radio",
        "extended", "unplugged", "piano", "tv size", "solo", "加速", "降速", "升调",
        "降调", "慢摇", "纯音乐", "feat", "ft.", "feat.", "版"
    )

    private val ARTIST_SEPS = listOf(
        "/", "&", "、", ";", "；", ",", "，", " feat. ", " feat ", " ft. ", " ft ", " x ", " × ", " and "
    )

    private fun isAsciiAlnum(c: Int): Boolean =
        (c in 48..57) || (c in 65..90) || (c in 97..122)

    private fun isAsciiOnly(s: String): Boolean = s.all { it.code < 128 }

    private fun keywordHit(lowerText: String, keyword: String): Boolean {
        if (keyword.isEmpty()) return false
        if (!isAsciiOnly(keyword)) return lowerText.contains(keyword)
        val n = lowerText.length
        val m = keyword.length
        if (m > n) return false
        var i = 0
        while (i + m <= n) {
            if (lowerText.regionMatches(i, keyword, 0, m)) {
                val leftOk = i == 0 || !isAsciiAlnum(lowerText[i - 1].code)
                val rightOk = i + m == n || !isAsciiAlnum(lowerText[i + m].code)
                if (leftOk && rightOk) return true
            }
            i++
        }
        return false
    }

    private fun hasVersionKeyword(inner: String): Boolean {
        val low = inner.lowercase()
        return VERSION_KEYWORDS.any { keywordHit(low, it) }
    }

    fun norm(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        val low = raw.trim().lowercase()
        val sb = StringBuilder(low.length)
        var i = 0
        while (i < low.length) {
            val cp = low.codePointAt(i)
            i += Character.charCount(cp)
            val drop = cp <= 32 ||
                cp == 45 || cp == 8211 || cp == 8212 || cp == 95 || cp == 183 ||
                cp == 46 || cp == 44 || cp == 12290 ||
                cp == 40 || cp == 41 || cp == 65288 || cp == 65289 ||
                cp == 91 || cp == 93 || cp == 12304 || cp == 12305 ||
                cp == 39 || cp == 34 || cp == 33 || cp == 63 || cp == 65281 || cp == 65311
            if (!drop) sb.appendCodePoint(cp)
        }
        return sb.toString()
    }

    private fun matchingBracket(cp: Int): Int = when (cp) {
        40 -> 41       // ()
        65288 -> 65289 // （）
        91 -> 93       // []
        12304 -> 12305 // 【】
        else -> -1
    }

    fun versionTags(title: String): List<String> {
        val out = LinkedHashSet<String>()
        val cps = title.codePoints().toArray()
        var i = 0
        while (i < cps.size) {
            val close = matchingBracket(cps[i])
            if (close >= 0) {
                var j = i + 1
                val inner = StringBuilder()
                while (j < cps.size && cps[j] != close) {
                    inner.appendCodePoint(cps[j])
                    j++
                }
                val innerStr = inner.toString()
                if (j < cps.size && innerStr.trim().length <= 24 && hasVersionKeyword(innerStr)) {
                    val t = norm(innerStr)
                    if (t.isNotEmpty()) out += t
                }
                i = j + 1
            } else {
                i++
            }
        }
        return out.toList()
    }

    fun versionTagsKey(title: String): String = versionTags(title).sorted().joinToString("+")

    fun coreTitle(title: String): String {
        val cps = title.codePoints().toArray()
        val keep = StringBuilder()
        var i = 0
        while (i < cps.size) {
            val close = matchingBracket(cps[i])
            if (close >= 0) {
                var j = i + 1
                val inner = StringBuilder()
                while (j < cps.size && cps[j] != close) {
                    inner.appendCodePoint(cps[j])
                    j++
                }
                val innerStr = inner.toString()
                if (j < cps.size && innerStr.trim().length <= 24 && hasVersionKeyword(innerStr)) {
                    i = j + 1
                    continue
                }
                var k = i
                while (k <= j && k < cps.size) {
                    keep.appendCodePoint(cps[k])
                    k++
                }
                i = j + 1
            } else {
                keep.appendCodePoint(cps[i])
                i++
            }
        }
        return norm(keep.toString())
    }

    fun artistTokens(artist: String): List<String> {
        var s = artist.lowercase()
        for (sep in ARTIST_SEPS) {
            s = s.replace(sep, "|")
        }
        val out = LinkedHashSet<String>()
        for (part in s.split('|')) {
            val p = norm(part)
            if (p.isNotEmpty()) out += p
        }
        return out.toList()
    }

    fun parseDurationSec(raw: String): Int {
        val s = raw.trim()
        if (s.isEmpty()) return -1
        val colon = s.indexOf(':')
        if (colon >= 0) {
            val a = s.substring(0, colon).trim()
            val b = s.substring(colon + 1).trim()
            if (a.isEmpty() || b.isEmpty() || !a.all { it in '0'..'9' } || !b.all { it in '0'..'9' }) return -1
            return (a.toIntOrNull() ?: return -1) * 60 + (b.toIntOrNull() ?: return -1)
        }
        if (!s.all { it in '0'..'9' }) return -1
        return s.toIntOrNull() ?: -1
    }

    fun sameSet(a: List<String>, b: List<String>): Boolean =
        a.size == b.size && a.toSet() == b.toSet()

    fun score(
        title1: String,
        artist1: String,
        album1: String = "",
        durationSec1: Int = 0,
        title2: String,
        artist2: String,
        album2: String = "",
        durationSec2: Int = 0
    ): Int {
        var s = 0
        val n1 = norm(title1)
        val n2 = norm(title2)
        val c1 = coreTitle(title1)
        val c2 = coreTitle(title2)
        when {
            n1.isNotEmpty() && n1 == n2 -> s += 60
            c1.isNotEmpty() && c1 == c2 -> s += 55
            n1.isNotEmpty() && n2.isNotEmpty() && (n1.contains(n2) || n2.contains(n1)) -> {
                val small = minOf(n1.length, n2.length)
                val big = maxOf(n1.length, n2.length)
                if (small * 100 >= big * 60) s += 30
            }
        }

        val k1 = artistTokens(artist1)
        val k2 = artistTokens(artist2)
        if (k1.isNotEmpty() && k2.isNotEmpty()) {
            val hasOverlap = k1.any { it in k2 }
            if (hasOverlap) {
                s += 30
            } else {
                val na = norm(artist1)
                val nb = norm(artist2)
                if (na.isNotEmpty() && nb.isNotEmpty() && (na.contains(nb) || nb.contains(na))) {
                    s += 18
                }
            }
        }

        val al1 = norm(album1)
        val al2 = norm(album2)
        if (al1.isNotEmpty() && al2.isNotEmpty()) {
            if (al1 == al2) s += 10
            else if (al1.contains(al2) || al2.contains(al1)) s += 5
        }

        val v1 = versionTags(title1)
        val v2 = versionTags(title2)
        var versionMismatch = false
        when {
            v1.isEmpty() && v2.isEmpty() -> Unit
            v1.isEmpty() || v2.isEmpty() -> {
                s -= 25
                versionMismatch = true
            }
            sameSet(v1, v2) -> Unit
            else -> {
                s -= 25
                versionMismatch = true
            }
        }

        if (durationSec1 > 0 && durationSec2 > 0) {
            val diff = abs(durationSec1 - durationSec2)
            if (diff <= 3) s += 5
            else if (diff > 15) s -= 15
        }

        if (versionMismatch && s > 69) s = 69
        return s.coerceIn(0, 100)
    }

    fun tier(pct: Int, hasArtist: Boolean, isTie: Boolean): MatchTier {
        var p = pct
        if (!hasArtist && p > 69) p = 69
        if (isTie && p > 69) p = 69
        return when {
            p >= 85 -> MatchTier.HIGH
            p >= 70 -> MatchTier.VERIFY
            p >= 50 -> MatchTier.LOW
            else -> MatchTier.UNMATCHED
        }
    }

    fun bigrams(s: String): List<String> {
        val cps = s.codePoints().toArray()
        if (cps.size < 2) return emptyList()
        val out = LinkedHashSet<String>()
        for (i in 0 until cps.size - 1) {
            val bg = StringBuilder(4)
                .appendCodePoint(cps[i])
                .appendCodePoint(cps[i + 1])
                .toString()
            out += bg
        }
        return out.toList()
    }

    fun diceSim(a: List<String>, b: List<String>): Int {
        if (a.isEmpty() || b.isEmpty()) return 0
        val setB = b.toHashSet()
        var hit = 0
        for (x in a) {
            if (x in setB) hit++
        }
        val total = a.size + b.size
        return if (total <= 0) 0 else (hit * 200) / total
    }

    fun titleSim(t1: String, t2: String): Int {
        val c1 = coreTitle(t1)
        val c2 = coreTitle(t2)
        if (c1.isEmpty() || c2.isEmpty()) return 0
        if (c1 == c2) return 100
        val small = minOf(c1.length, c2.length)
        val big = maxOf(c1.length, c2.length)
        if (small * 100 < big * 60) return 0
        return diceSim(bigrams(c1), bigrams(c2))
    }

    fun artistMatch(a1: String, a2: String): Boolean {
        val k1 = artistTokens(a1)
        val k2 = artistTokens(a2)
        if (k1.isEmpty() || k2.isEmpty()) return true
        for (x in k1) {
            for (y in k2) {
                if (x == y) return true
                if (x.length >= 2 && y.length >= 2 && (x.contains(y) || y.contains(x))) return true
            }
        }
        for (x in k1) {
            val bx = bigrams(x)
            for (y in k2) {
                if (diceSim(bx, bigrams(y)) >= 75) return true
            }
        }
        return false
    }

    fun similarTitle(t1: String, t2: String): Boolean {
        val c1 = coreTitle(t1)
        val c2 = coreTitle(t2)
        if (c1.isEmpty() || c2.isEmpty()) return false
        if (c1 == c2) return true
        return titleSim(t1, t2) >= 85
    }
}
