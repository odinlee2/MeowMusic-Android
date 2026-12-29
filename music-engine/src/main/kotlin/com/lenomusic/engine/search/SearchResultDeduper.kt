package com.lenomusic.engine.search

import com.lenomusic.engine.matching.TrackMatchScorer
import com.lenomusic.engine.model.ProbeState
import com.lenomusic.engine.model.SongTrack
import kotlin.math.abs

data class DeduplicatedSearchItem(
    val primary: SongTrack,
    val alternates: List<SongTrack> = emptyList()
) {
    val totalCount: Int get() = 1 + alternates.size
    val mergedCount: Int get() = alternates.size
}

data class SearchDedupeResult(
    val items: List<DeduplicatedSearchItem>,
    val removedCount: Int
) {
    val tracks: List<SongTrack> get() = items.map { it.primary }
}

/**
 * Cross-platform search result deduplicator:
 * Merges duplicate songs returned by different music platforms while keeping distinct versions
 * (Live / Instrumental / Remix / DJ / Cover) and distinct artists strictly separate.
 *
 * Winner selection prioritizes:
 * 1) Downloadable (`ProbeState.READY` + positive size) > `PROBING` > `NO_LINK` / `TRIAL_ONLY`
 * 2) Higher audio quality tier (FLAC/WAV/APE > M4A/ALAC > MP3 > OGG/AAC)
 * 3) Larger file size (e.g. Hi-Res 24-bit FLAC > 16-bit FLAC; 320k MP3 > 128k MP3)
 * 4) Metadata completeness (cover + album)
 * Group position stays anchored to the earliest appearance in the original search results.
 */
object SearchResultDeduper {

    private class MutableGroup(
        val firstIndex: Int,
        val members: MutableList<SongTrack> = mutableListOf(),
        var repTitle: String = "",
        var repArtist: String = "",
        var repTagsKey: String = "",
        var repDurationSec: Int = 0
    )

    fun extQualityRank(ext: String): Int = when (ext.lowercase()) {
        "flac", "wav", "ape" -> 4
        "m4a", "alac" -> 3
        "mp3" -> 2
        "ogg", "aac", "opus" -> 1
        else -> 0
    }

    private fun probePriority(track: SongTrack): Int = when {
        track.isDownloadable -> 3
        track.probeState == ProbeState.PROBING -> 2
        track.probeState == ProbeState.READY -> 1
        else -> 0
    }

    private fun isBetterPrimary(candidate: SongTrack, current: SongTrack): Boolean {
        val pCand = probePriority(candidate)
        val pCur = probePriority(current)
        if (pCand != pCur) return pCand > pCur

        val qCand = extQualityRank(candidate.ext)
        val qCur = extQualityRank(current.ext)
        if (qCand != qCur) return qCand > qCur

        if (candidate.sizeBytes != current.sizeBytes) {
            return candidate.sizeBytes > current.sizeBytes
        }

        val metaCand = (if (candidate.coverUrl.isNotBlank()) 1 else 0) + (if (candidate.album.isNotBlank()) 1 else 0)
        val metaCur = (if (current.coverUrl.isNotBlank()) 1 else 0) + (if (current.album.isNotBlank()) 1 else 0)
        if (metaCand != metaCur) return metaCand > metaCur

        return false
    }

    fun isDuplicatePair(a: SongTrack, b: SongTrack): Boolean {
        if (a.uniqueKey == b.uniqueKey) return true
        val coreA = TrackMatchScorer.coreTitle(a.name)
        val coreB = TrackMatchScorer.coreTitle(b.name)
        if (coreA.isEmpty() || coreB.isEmpty()) return false
        if (TrackMatchScorer.versionTagsKey(a.name) != TrackMatchScorer.versionTagsKey(b.name)) return false
        if (!TrackMatchScorer.similarTitle(a.name, b.name)) return false
        if (!TrackMatchScorer.artistMatch(a.artist, b.artist)) return false
        if (a.durationSec > 0 && b.durationSec > 0 && abs(a.durationSec - b.durationSec) > 15) return false
        return true
    }

    fun dedupe(tracks: List<SongTrack>): SearchDedupeResult {
        if (tracks.size <= 1) {
            return SearchDedupeResult(
                items = tracks.map { DeduplicatedSearchItem(it) },
                removedCount = 0
            )
        }

        val groups = mutableListOf<MutableGroup>()
        val exactKeyToGroup = HashMap<String, MutableList<Int>>()
        val bigramToGroup = HashMap<String, MutableList<Int>>()
        val seenUniqueKeys = HashMap<String, Int>()

        for ((idx, track) in tracks.withIndex()) {
            var matchedGroupIdx = seenUniqueKeys[track.uniqueKey] ?: -1

            val core = TrackMatchScorer.coreTitle(track.name)
            val tagsKey = TrackMatchScorer.versionTagsKey(track.name)
            val exactKey = "$core|$tagsKey"

            if (matchedGroupIdx < 0 && core.isNotEmpty()) {
                // 1. Fast path: exact core title + version tags bucket
                val exactCandidates = exactKeyToGroup[exactKey]
                if (exactCandidates != null) {
                    for (gid in exactCandidates) {
                        val g = groups[gid]
                        if (matchesGroup(track, g)) {
                            matchedGroupIdx = gid
                            break
                        }
                    }
                }
            }

            if (matchedGroupIdx < 0 && core.isNotEmpty()) {
                // 2. Fuzzy path: bigram inverted index (handles minor title punctuation/wording variance)
                val bgs = TrackMatchScorer.bigrams(core)
                if (bgs.isNotEmpty()) {
                    val candIds = LinkedHashSet<Int>()
                    for (bg in bgs) {
                        bigramToGroup[bg]?.let { candIds.addAll(it) }
                    }
                    for (gid in candIds) {
                        val g = groups[gid]
                        if (g.repTagsKey != tagsKey) continue
                        if (matchesGroup(track, g)) {
                            matchedGroupIdx = gid
                            break
                        }
                    }
                }
            }

            if (matchedGroupIdx >= 0) {
                val g = groups[matchedGroupIdx]
                g.members += track
                if (g.repDurationSec <= 0 && track.durationSec > 0) {
                    g.repDurationSec = track.durationSec
                }
                seenUniqueKeys.putIfAbsent(track.uniqueKey, matchedGroupIdx)
            } else {
                val gid = groups.size
                val g = MutableGroup(
                    firstIndex = idx,
                    members = mutableListOf(track),
                    repTitle = track.name,
                    repArtist = track.artist,
                    repTagsKey = tagsKey,
                    repDurationSec = track.durationSec
                )
                groups += g
                seenUniqueKeys[track.uniqueKey] = gid
                if (core.isNotEmpty()) {
                    exactKeyToGroup.getOrPut(exactKey) { mutableListOf() }.add(gid)
                    for (bg in TrackMatchScorer.bigrams(core)) {
                        bigramToGroup.getOrPut(bg) { mutableListOf() }.add(gid)
                    }
                }
            }
        }

        val items = groups.map { g ->
            var bestIdx = 0
            for (i in 1 until g.members.size) {
                if (isBetterPrimary(g.members[i], g.members[bestIdx])) {
                    bestIdx = i
                }
            }
            var primary = g.members[bestIdx]
            val alternates = g.members.filterIndexed { i, _ -> i != bestIdx }
                .sortedWith(
                    compareByDescending<SongTrack> { probePriority(it) }
                        .thenByDescending { extQualityRank(it.ext) }
                        .thenByDescending { it.sizeBytes }
                )
            // Backfill missing cover / album / duration onto primary from alternates if available
            if (primary.coverUrl.isBlank()) {
                alternates.firstOrNull { it.coverUrl.isNotBlank() }?.let { alt ->
                    primary = primary.copy(coverUrl = alt.coverUrl)
                }
            }
            if (primary.album.isBlank()) {
                alternates.firstOrNull { it.album.isNotBlank() }?.let { alt ->
                    primary = primary.copy(album = alt.album)
                }
            }
            if (primary.durationSec <= 0) {
                alternates.firstOrNull { it.durationSec > 0 }?.let { alt ->
                    primary = primary.copy(durationSec = alt.durationSec)
                }
            }
            DeduplicatedSearchItem(primary = primary, alternates = alternates)
        }

        return SearchDedupeResult(
            items = items,
            removedCount = tracks.size - items.size
        )
    }

    private fun matchesGroup(track: SongTrack, group: MutableGroup): Boolean {
        if (!TrackMatchScorer.similarTitle(track.name, group.repTitle)) return false
        if (!TrackMatchScorer.artistMatch(track.artist, group.repArtist)) return false
        if (track.durationSec > 0 && group.repDurationSec > 0 &&
            abs(track.durationSec - group.repDurationSec) > 15
        ) return false
        return true
    }
}
