package com.lenomusic.engine.playlist

import com.lenomusic.engine.dedupe.DedupeHit
import com.lenomusic.engine.dedupe.DownloadDeduper
import com.lenomusic.engine.dedupe.HistoryDedupeIndex
import com.lenomusic.engine.matching.MatchTier
import com.lenomusic.engine.matching.TrackMatchScorer
import com.lenomusic.engine.model.FormatUtils
import com.lenomusic.engine.model.ProbeState
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.SourceId
import com.lenomusic.engine.net.EngineHttpClient
import com.lenomusic.engine.sources.SourceRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.withContext

/**
 * Port of LenoMusic's import_match.leno:
 * Searches imported tracks across enabled music sources, scores each candidate (0..100 + platform ID bonus),
 * prefers lossless quality on ties, detects ambiguous ties, and marks high-confidence non-duplicate tracks.
 */
class PlaylistMatcher(
    private val http: EngineHttpClient = EngineHttpClient()
) {
    companion object {
        fun extRank(ext: String): Int = when (ext.lowercase()) {
            "flac", "ape", "wav" -> 4
            "m4a", "alac" -> 3
            "mp3" -> 2
            "ogg", "aac", "opus" -> 1
            else -> 0
        }

        fun isSameSongCandidate(a: MatchCandidate, b: MatchCandidate): Boolean {
            val ca = TrackMatchScorer.coreTitle(a.track.name)
            val cb = TrackMatchScorer.coreTitle(b.track.name)
            if (ca.isEmpty() || ca != cb) return false
            val ka = TrackMatchScorer.artistTokens(a.track.artist)
            val kb = TrackMatchScorer.artistTokens(b.track.artist)
            if (ka.isEmpty() || kb.isEmpty()) return true
            return ka.any { it in kb }
        }

        fun isTie(candidates: List<MatchCandidate>): Boolean {
            if (candidates.size < 2) return false
            if (candidates[0].score != candidates[1].score) return false
            // Same song across different sources is NOT an ambiguous tie
            return !isSameSongCandidate(candidates[0], candidates[1])
        }

        fun sortCandidates(candidates: List<MatchCandidate>): List<MatchCandidate> =
            candidates.sortedWith(
                compareByDescending<MatchCandidate> { it.score }
                    .thenByDescending { extRank(it.track.ext) }
                    .thenByDescending { it.track.sizeBytes }
            )
    }

    fun searchSourceScored(
        sourceId: SourceId,
        keyword: String,
        limit: Int,
        title: String,
        artist: String,
        album: String = "",
        durationSec: Int = 0,
        wantPlatformId: String = "",
        probeTop: Boolean = true
    ): List<MatchCandidate> {
        val adapter = SourceRegistry.get(sourceId)
        val rows = runCatching { adapter.search(http, keyword, limit) }.getOrDefault(emptyList())
        val scored = rows.map { track ->
            var pct = TrackMatchScorer.score(
                title1 = title,
                artist1 = artist,
                album1 = album,
                durationSec1 = durationSec,
                title2 = track.name,
                artist2 = track.artist,
                album2 = track.album,
                durationSec2 = track.durationSec
            )
            if (wantPlatformId.isNotEmpty() && track.id.substringBefore('#') == wantPlatformId) {
                pct = minOf(100, pct + 10)
            }
            MatchCandidate(score = pct, track = track)
        }
        val top3 = sortCandidates(scored).take(3)
        if (!probeTop) return top3

        return top3.map { cand ->
            val t = cand.track
            val probed = if (t.probeState == ProbeState.PROBING) {
                runCatching { adapter.probeTrack(http, t) }.getOrDefault(t.copy(probeState = ProbeState.NO_LINK))
            } else t
            val filtered = if (probed.probeState == ProbeState.READY &&
                FormatUtils.isTrialClip(probed.durationSec, probed.sizeBytes, probed.ext)
            ) {
                probed.copy(probeState = ProbeState.TRIAL_ONLY)
            } else probed
            cand.copy(track = filtered)
        }.filter { it.track.isDownloadable || it.track.directUrl.startsWith("http") }
    }

    fun matchSingleItem(
        item: ImportTrackItem,
        sources: List<SourceId>,
        limitPerSource: Int = 8,
        dedupeIndex: HistoryDedupeIndex? = null,
        onSearchingSource: (SourceId) -> Unit = {}
    ): MatchedImportRow {
        val keyword = if (item.artist.isNotBlank()) "${item.title} ${item.artist}" else item.title
        val all = mutableListOf<MatchCandidate>()

        for (src in sources) {
            onSearchingSource(src)
            val wantId = if (src.id.equals(item.platform, ignoreCase = true)) item.platformId else ""
            all += searchSourceScored(
                sourceId = src,
                keyword = keyword,
                limit = limitPerSource,
                title = item.title,
                artist = item.artist,
                album = item.album,
                durationSec = item.durationSec,
                wantPlatformId = wantId
            )
        }

        // Fallback: retry with title only if "title artist" yielded no downloadable match
        if (item.artist.isNotBlank() && all.isEmpty()) {
            for (src in sources) {
                val wantId = if (src.id.equals(item.platform, ignoreCase = true)) item.platformId else ""
                all += searchSourceScored(
                    sourceId = src,
                    keyword = item.title,
                    limit = limitPerSource,
                    title = item.title,
                    artist = item.artist,
                    album = item.album,
                    durationSec = item.durationSec,
                    wantPlatformId = wantId
                )
            }
        }

        val sorted = sortCandidates(all)
        val topScore = sorted.firstOrNull()?.score ?: -1
        val tie = isTie(sorted)
        val tier = TrackMatchScorer.tier(
            pct = topScore.coerceAtLeast(0),
            hasArtist = item.artist.isNotBlank(),
            isTie = tie
        ).let { if (sorted.isEmpty()) MatchTier.UNMATCHED else it }

        val bestTrack = sorted.firstOrNull()?.track
        val dedupeHit = if (dedupeIndex != null) {
            val hitByItem = DownloadDeduper.checkHit(
                index = dedupeIndex,
                title = item.title,
                artist = item.artist,
                sourceId = item.platform,
                songId = item.platformId
            )
            if (hitByItem != DedupeHit.NONE) hitByItem
            else if (bestTrack != null) {
                DownloadDeduper.checkHit(
                    index = dedupeIndex,
                    title = bestTrack.name,
                    artist = bestTrack.artist,
                    sourceId = bestTrack.source.id,
                    songId = bestTrack.id
                )
            } else DedupeHit.NONE
        } else DedupeHit.NONE

        val autoCheck = tier == MatchTier.HIGH && dedupeHit == DedupeHit.NONE
        return MatchedImportRow(
            item = item,
            candidates = sorted,
            selectedCandidateIndex = 0,
            tier = tier,
            isTie = tie,
            dedupeHit = dedupeHit,
            checked = autoCheck
        )
    }

    fun matchPlaylist(
        items: List<ImportTrackItem>,
        sources: List<SourceId>,
        limitPerSource: Int = 8,
        dedupeIndex: HistoryDedupeIndex? = null
    ): Flow<PlaylistMatchProgress> = channelFlow {
        val rows = items.map { item ->
            val preHit = dedupeIndex?.let {
                DownloadDeduper.checkHit(it, item.title, item.artist, item.platform, item.platformId)
            } ?: DedupeHit.NONE
            MatchedImportRow(item = item, dedupeHit = preHit)
        }.toMutableList()

        send(PlaylistMatchProgress(doneCount = 0, totalCount = items.size, rows = rows.toList()))

        withContext(Dispatchers.IO) {
            for (idx in items.indices) {
                val item = items[idx]
                val matched = matchSingleItem(
                    item = item,
                    sources = sources,
                    limitPerSource = limitPerSource,
                    dedupeIndex = dedupeIndex,
                    onSearchingSource = { src ->
                        trySend(
                            PlaylistMatchProgress(
                                doneCount = idx,
                                totalCount = items.size,
                                currentTitle = item.title,
                                currentSource = src,
                                rows = rows.toList()
                            )
                        )
                    }
                )
                rows[idx] = matched
                send(
                    PlaylistMatchProgress(
                        doneCount = idx + 1,
                        totalCount = items.size,
                        currentTitle = item.title,
                        rows = rows.toList()
                    )
                )
            }
        }
    }
}
