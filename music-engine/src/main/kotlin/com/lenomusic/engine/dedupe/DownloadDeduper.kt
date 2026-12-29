package com.lenomusic.engine.dedupe

import com.lenomusic.engine.matching.TrackMatchScorer
import java.io.File

enum class DedupeHit(val code: String, val label: String) {
    NONE("", ""),
    EXACT("exact", "已下载"),
    SAME("same", "可能已下载")
}

data class CompletedTrackRecord(
    val title: String,
    val artist: String,
    val sourceId: String = "",
    val songId: String = "",
    val filePath: String = ""
)

class HistoryDedupeIndex internal constructor(
    internal val byId: HashSet<String>,
    internal val byKey: HashSet<String>,
    internal val byAny: HashSet<String>,
    internal val byTitle: HashSet<String>,
    internal val fuzzyTitles: List<String>,
    internal val fuzzyArtists: List<String>,
    internal val fuzzyTags: List<String>,
    internal val fuzzyBigrams: Map<String, List<Int>>
)

/**
 * Port of LenoMusic's dedupe.leno:
 * Two-tier download deduplication (exact `source|songId` + core-title/version-tag/artist intersection
 * + bigram Dice similarity >= 85 fuzzy matching).
 */
object DownloadDeduper {

    fun sameSong(t1: String, a1: String, t2: String, a2: String): Boolean {
        val c1 = TrackMatchScorer.coreTitle(t1)
        val c2 = TrackMatchScorer.coreTitle(t2)
        if (c1.isEmpty() || c2.isEmpty()) return false
        if (TrackMatchScorer.versionTagsKey(t1) != TrackMatchScorer.versionTagsKey(t2)) return false
        if (!TrackMatchScorer.similarTitle(t1, t2)) return false
        return TrackMatchScorer.artistMatch(a1, a2)
    }

    fun buildIndex(
        records: List<CompletedTrackRecord>,
        verifyFileExists: Boolean = true
    ): HistoryDedupeIndex {
        val byId = HashSet<String>()
        val byKey = HashSet<String>()
        val byAny = HashSet<String>()
        val byTitle = HashSet<String>()
        val fTitle = mutableListOf<String>()
        val fArtist = mutableListOf<String>()
        val fTags = mutableListOf<String>()
        val fBig = HashMap<String, MutableList<Int>>()

        for (rec in records) {
            if (verifyFileExists) {
                if (rec.filePath.isBlank()) continue
                val exists = runCatching { File(rec.filePath).exists() }.getOrDefault(false)
                if (!exists) continue
            }
            if (rec.sourceId.isNotBlank() && rec.songId.isNotBlank()) {
                byId += "${rec.sourceId.lowercase()}|${rec.songId}"
            }
            val core = TrackMatchScorer.coreTitle(rec.title)
            if (core.isEmpty()) continue
            val tKey = TrackMatchScorer.versionTagsKey(rec.title)
            val base = "$core|$tKey"
            byTitle += base

            val fid = fTitle.size
            fTitle += rec.title
            fArtist += rec.artist
            fTags += tKey
            for (bg in TrackMatchScorer.bigrams(core)) {
                fBig.getOrPut(bg) { mutableListOf() }.add(fid)
            }

            val toks = TrackMatchScorer.artistTokens(rec.artist)
            if (toks.isEmpty()) {
                byAny += base
            } else {
                for (tk in toks) {
                    byKey += "$base|$tk"
                }
            }
        }

        return HistoryDedupeIndex(
            byId = byId,
            byKey = byKey,
            byAny = byAny,
            byTitle = byTitle,
            fuzzyTitles = fTitle,
            fuzzyArtists = fArtist,
            fuzzyTags = fTags,
            fuzzyBigrams = fBig
        )
    }

    fun checkHit(
        index: HistoryDedupeIndex,
        title: String,
        artist: String,
        sourceId: String = "",
        songId: String = ""
    ): DedupeHit {
        if (sourceId.isNotBlank() && songId.isNotBlank()) {
            if ("${sourceId.lowercase()}|$songId" in index.byId) return DedupeHit.EXACT
        }
        val core = TrackMatchScorer.coreTitle(title)
        if (core.isEmpty()) return DedupeHit.NONE
        val tKey = TrackMatchScorer.versionTagsKey(title)
        val base = "$core|$tKey"
        val toks = TrackMatchScorer.artistTokens(artist)
        if (toks.isEmpty()) {
            if (base in index.byTitle) return DedupeHit.SAME
            if (fuzzyHit(index, title, artist, core, tKey)) return DedupeHit.SAME
            return DedupeHit.NONE
        }
        for (tk in toks) {
            if ("$base|$tk" in index.byKey) return DedupeHit.SAME
        }
        if (base in index.byAny) return DedupeHit.SAME
        if (fuzzyHit(index, title, artist, core, tKey)) return DedupeHit.SAME
        return DedupeHit.NONE
    }

    private fun fuzzyHit(
        index: HistoryDedupeIndex,
        title: String,
        artist: String,
        core: String,
        tagsKey: String
    ): Boolean {
        if (index.fuzzyTitles.isEmpty()) return false
        val bgs = TrackMatchScorer.bigrams(core)
        if (bgs.isEmpty()) return false
        val candidates = HashSet<Int>()
        for (bg in bgs) {
            index.fuzzyBigrams[bg]?.let { candidates.addAll(it) }
        }
        for (id in candidates) {
            if (id !in index.fuzzyTitles.indices) continue
            if (index.fuzzyTags[id] != tagsKey) continue
            if (TrackMatchScorer.titleSim(title, index.fuzzyTitles[id]) < 85) continue
            if (!TrackMatchScorer.artistMatch(artist, index.fuzzyArtists[id])) continue
            return true
        }
        return false
    }
}
