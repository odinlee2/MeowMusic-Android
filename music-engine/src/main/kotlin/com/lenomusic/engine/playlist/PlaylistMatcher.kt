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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Port of LenoMusic's import_match.leno upgraded for fast Android multi-source matching:
 * - Direct platform-ID fast path when importing from Netease / QQ / Kugou playlists
 * - Concurrent multi-song (up to 4) + concurrent per-source Stage A search with 8s per-source timeout
 * - Per-batch circuit breaker for dead/unreachable sources (e.g. unreachable Yinyueku)
 * - Priority Stage B probing with early exit once high-confidence lossless FLAC is secured
 */
class PlaylistMatcher(
    private val http: EngineHttpClient = EngineHttpClient()
) {
    companion object {
        private const val SOURCE_SEARCH_TIMEOUT_MS = 8_000L
        private const val TRACK_PROBE_TIMEOUT_MS = 9_000L
        private const val CIRCUIT_BREAKER_THRESHOLD = 2

        private val SOURCE_PRIORITY = listOf(
            SourceId.KUWO,
            SourceId.NETEASE,
            SourceId.QQ,
            SourceId.KUGOU,
            SourceId.YINYUEKU
        )

        private fun sourceRank(source: SourceId): Int {
            val idx = SOURCE_PRIORITY.indexOf(source)
            return if (idx >= 0) idx else 99
        }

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
            return !isSameSongCandidate(candidates[0], candidates[1])
        }

        fun sortCandidates(candidates: List<MatchCandidate>): List<MatchCandidate> =
            candidates.sortedWith(
                compareByDescending<MatchCandidate> { it.score }
                    .thenByDescending { extRank(it.track.ext) }
                    .thenByDescending { it.track.sizeBytes }
                    .thenBy { sourceRank(it.track.source) }
            )
    }

    private fun applyTrialFilter(track: SongTrack): SongTrack {
        if (track.probeState == ProbeState.READY &&
            FormatUtils.isTrialClip(track.durationSec, track.sizeBytes, track.ext)
        ) {
            return track.copy(probeState = ProbeState.TRIAL_ONLY)
        }
        return track
    }

    private fun buildDirectPlatformSeed(item: ImportTrackItem, sources: List<SourceId>): MatchCandidate? {
        if (item.platformId.isBlank()) return null
        val src = SourceId.fromId(item.platform) ?: return null
        if (src !in sources) return null
        val id = when (src) {
            SourceId.QQ -> if ('#' in item.platformId) item.platformId else "${item.platformId}#"
            else -> item.platformId
        }
        val seedTrack = SongTrack(
            id = id,
            name = item.title,
            artist = item.artist,
            album = item.album,
            durationSec = item.durationSec,
            source = src,
            probeState = ProbeState.PROBING
        )
        return MatchCandidate(score = 100, track = seedTrack)
    }

    private fun scoreTracks(
        rows: List<SongTrack>,
        item: ImportTrackItem,
        wantPlatformId: String
    ): List<MatchCandidate> = rows.map { track ->
        var pct = TrackMatchScorer.score(
            title1 = item.title,
            artist1 = item.artist,
            album1 = item.album,
            durationSec1 = item.durationSec,
            title2 = track.name,
            artist2 = track.artist,
            album2 = track.album,
            durationSec2 = track.durationSec
        )
        if (wantPlatformId.isNotEmpty() && track.id.substringBefore('#') == wantPlatformId) {
            pct = minOf(100, pct + 10)
        }
        MatchCandidate(score = pct, track = applyTrialFilter(track))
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
        val item = ImportTrackItem(title = title, artist = artist, album = album, durationSec = durationSec)
        val top3 = sortCandidates(scoreTracks(rows, item, wantPlatformId)).take(3)
        if (!probeTop) return top3

        return top3.map { cand ->
            val t = cand.track
            val probed = if (t.probeState == ProbeState.PROBING) {
                runCatching { adapter.probeTrack(http, t) }.getOrDefault(t.copy(probeState = ProbeState.NO_LINK))
            } else t
            cand.copy(track = applyTrialFilter(probed))
        }.filter { it.track.isDownloadable || it.track.directUrl.startsWith("http") }
    }

    private suspend fun collectCandidatesConcurrent(
        item: ImportTrackItem,
        keyword: String,
        sources: List<SourceId>,
        limitPerSource: Int,
        sourceFailStreaks: ConcurrentHashMap<SourceId, AtomicInteger>,
        includeDirectSeed: Boolean
    ): List<MatchCandidate> = coroutineScope {
        val activeSources = sources.filter { src ->
            (sourceFailStreaks[src]?.get() ?: 0) < CIRCUIT_BREAKER_THRESHOLD
        }.ifEmpty { sources }

        val stageACandidates = activeSources.map { src ->
            async(Dispatchers.IO) {
                val adapter = SourceRegistry.get(src)
                val rows = withTimeoutOrNull(SOURCE_SEARCH_TIMEOUT_MS) {
                    runCatching { adapter.search(http, keyword, limitPerSource) }.getOrNull()
                }
                if (rows == null) {
                    // Timeout or exception -> increment failure streak for circuit breaker
                    sourceFailStreaks.computeIfAbsent(src) { AtomicInteger(0) }.incrementAndGet()
                    emptyList()
                } else {
                    if (rows.isNotEmpty()) {
                        sourceFailStreaks[src]?.set(0)
                    } else if (src == SourceId.YINYUEKU) {
                        // Yinyueku returns empty on HTTP -1/dead host
                        sourceFailStreaks.computeIfAbsent(src) { AtomicInteger(0) }.incrementAndGet()
                    }
                    val wantId = if (src.id.equals(item.platform, ignoreCase = true)) item.platformId else ""
                    scoreTracks(rows, item, wantId)
                        .filter { it.score >= 40 }
                        .sortedByDescending { it.score }
                        .take(3)
                }
            }
        }.awaitAll().flatten().toMutableList()

        if (includeDirectSeed) {
            buildDirectPlatformSeed(item, activeSources)?.let { seed ->
                val alreadyHasExact = stageACandidates.any {
                    it.track.source == seed.track.source &&
                        it.track.id.substringBefore('#') == seed.track.id.substringBefore('#')
                }
                if (!alreadyHasExact) {
                    stageACandidates += seed
                }
            }
        }

        // Deduplicate raw candidates by uniqueKey keeping highest score, then pick top candidates to probe
        val bestByKey = LinkedHashMap<String, MatchCandidate>()
        for (c in sortCandidates(stageACandidates)) {
            bestByKey.putIfAbsent(c.track.uniqueKey, c)
        }
        val rankedPool = sortCandidates(bestByKey.values.toList())
        if (rankedPool.isEmpty()) return@coroutineScope emptyList()

        // Already-downloadable tracks (e.g. Kuwo FLAC/MP3, Kugou free) need ZERO probing!
        val resolved = mutableListOf<MatchCandidate>()
        val seenSources = mutableSetOf<SourceId>()
        for (cand in rankedPool) {
            if (cand.track.isDownloadable) {
                resolved += cand
                seenSources += cand.track.source
            }
        }

        val hasHighLossless = resolved.any { it.score >= 85 && it.track.isLossless }
        val toProbe = if (hasHighLossless) {
            // Already have a high-confidence lossless FLAC! Probe at most 1 alternate high-score source
            rankedPool.filter { !it.track.isDownloadable && it.track.probeState == ProbeState.PROBING && it.score >= 80 && it.track.source !in seenSources }
                .take(1)
        } else {
            // Probe up to 4 best candidates (preferring distinct sources)
            val picked = mutableListOf<MatchCandidate>()
            val pickedSrcs = mutableSetOf<SourceId>()
            for (cand in rankedPool) {
                if (cand.track.isDownloadable || cand.track.probeState != ProbeState.PROBING) continue
                if (cand.track.source !in pickedSrcs || picked.size < 2) {
                    picked += cand
                    pickedSrcs += cand.track.source
                    if (picked.size >= 4) break
                }
            }
            picked
        }

        if (toProbe.isNotEmpty()) {
            val probedList = toProbe.map { cand ->
                async(Dispatchers.IO) {
                    val adapter = SourceRegistry.get(cand.track.source)
                    val probed = withTimeoutOrNull(TRACK_PROBE_TIMEOUT_MS) {
                        runCatching { adapter.probeTrack(http, cand.track) }.getOrNull()
                    } ?: cand.track.copy(probeState = ProbeState.NO_LINK)
                    val filtered = applyTrialFilter(probed)
                    if (filtered.isDownloadable || filtered.directUrl.startsWith("http")) {
                        cand.copy(track = filtered)
                    } else null
                }
            }.awaitAll().filterNotNull()
            resolved += probedList
        }

        sortCandidates(resolved.distinctBy { it.track.uniqueKey })
    }

    private suspend fun matchSingleItemSuspend(
        item: ImportTrackItem,
        sources: List<SourceId>,
        limitPerSource: Int,
        dedupeIndex: HistoryDedupeIndex?,
        sourceFailStreaks: ConcurrentHashMap<SourceId, AtomicInteger>,
        onSearchingSource: (SourceId) -> Unit = {}
    ): MatchedImportRow {
        sources.firstOrNull()?.let(onSearchingSource)
        val keyword = if (item.artist.isNotBlank()) "${item.title} ${item.artist}" else item.title
        var sorted = collectCandidatesConcurrent(
            item = item,
            keyword = keyword,
            sources = sources,
            limitPerSource = limitPerSource,
            sourceFailStreaks = sourceFailStreaks,
            includeDirectSeed = true
        )

        // Fallback: retry with title only if "title artist" yielded no downloadable match
        if (item.artist.isNotBlank() && sorted.isEmpty()) {
            sorted = collectCandidatesConcurrent(
                item = item,
                keyword = item.title,
                sources = sources,
                limitPerSource = limitPerSource,
                sourceFailStreaks = sourceFailStreaks,
                includeDirectSeed = false
            )
        }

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
            matchState = ImportMatchState.DONE,
            isTie = tie,
            dedupeHit = dedupeHit,
            checked = autoCheck
        )
    }

    fun matchSingleItem(
        item: ImportTrackItem,
        sources: List<SourceId>,
        limitPerSource: Int = 8,
        dedupeIndex: HistoryDedupeIndex? = null,
        onSearchingSource: (SourceId) -> Unit = {}
    ): MatchedImportRow = runBlocking(Dispatchers.IO) {
        matchSingleItemSuspend(
            item = item,
            sources = sources,
            limitPerSource = limitPerSource,
            dedupeIndex = dedupeIndex,
            sourceFailStreaks = ConcurrentHashMap(),
            onSearchingSource = onSearchingSource
        )
    }

    fun matchPlaylist(
        items: List<ImportTrackItem>,
        sources: List<SourceId>,
        limitPerSource: Int = 8,
        dedupeIndex: HistoryDedupeIndex? = null,
        concurrency: Int = 4
    ): Flow<PlaylistMatchProgress> = channelFlow {
        val rows = items.map { item ->
            val preHit = dedupeIndex?.let {
                DownloadDeduper.checkHit(it, item.title, item.artist, item.platform, item.platformId)
            } ?: DedupeHit.NONE
            MatchedImportRow(
                item = item,
                dedupeHit = preHit,
                matchState = ImportMatchState.PENDING
            )
        }.toMutableList()

        send(PlaylistMatchProgress(doneCount = 0, totalCount = items.size, rows = rows.toList()))
        if (items.isEmpty()) return@channelFlow

        val mutex = Mutex()
        val semaphore = Semaphore(concurrency.coerceIn(1, 6))
        val failStreaks = ConcurrentHashMap<SourceId, AtomicInteger>()
        var doneCount = 0

        withContext(Dispatchers.IO) {
            coroutineScope {
                for (idx in items.indices) {
                    launch {
                        semaphore.withPermit {
                            val item = items[idx]
                            mutex.withLock {
                                rows[idx] = rows[idx].copy(matchState = ImportMatchState.MATCHING)
                                trySend(
                                    PlaylistMatchProgress(
                                        doneCount = doneCount,
                                        totalCount = items.size,
                                        currentTitle = item.title,
                                        rows = rows.toList()
                                    )
                                )
                            }

                            val matched = matchSingleItemSuspend(
                                item = item,
                                sources = sources,
                                limitPerSource = limitPerSource,
                                dedupeIndex = dedupeIndex,
                                sourceFailStreaks = failStreaks
                            )

                            mutex.withLock {
                                rows[idx] = matched
                                doneCount += 1
                                send(
                                    PlaylistMatchProgress(
                                        doneCount = doneCount,
                                        totalCount = items.size,
                                        currentTitle = item.title,
                                        rows = rows.toList()
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
