package com.lenomusic.engine.search

import com.lenomusic.engine.model.FormatUtils
import com.lenomusic.engine.model.ProbeState
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.SourceId
import com.lenomusic.engine.net.EngineHttpClient
import com.lenomusic.engine.sources.SourceRegistry
import com.lenomusic.engine.sources.MusicSourceAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

data class AlbumCompletionState(
    val albumKey: String,
    val albumTitle: String,
    val artistName: String,
    val inProgress: Boolean = false,
    val completed: Boolean = false,
    val probedCount: Int = 0,
    val probeTotal: Int = 0,
    val tracks: List<SongTrack> = emptyList(),
    val catalog: List<SongTrack> = emptyList(),
    val hasOfficialList: Boolean = false,
    val alternatesByKey: Map<String, List<SongTrack>> = emptyMap(),
    val totalOfficialTracks: Int = 0,
    val unavailableCount: Int = 0,
    val errorMessage: String = ""
)

/**
 * Fetches the complete official tracklist of an album across enabled music sources
 * (e.g. when a user searches an artist name and expands an album that only had 3-5 tracks
 * in the artist's top-20 search results), probes playable direct links slot-by-slot in
 * fast-source priority order, and deduplicates across platforms picking the highest quality.
 */
class AlbumCompletionEngine(
    private val http: EngineHttpClient = EngineHttpClient(),
    private val adapterFor: (SourceId) -> MusicSourceAdapter = SourceRegistry::get
) {
    private val sourcePriorityOrder = listOf(
        SourceId.KUWO,
        SourceId.NETEASE,
        SourceId.QQ,
        SourceId.KUGOU,
        SourceId.YINYUEKU
    )

    private fun sourceRank(source: SourceId): Int {
        val idx = sourcePriorityOrder.indexOf(source)
        return if (idx >= 0) idx else 99
    }

    private fun applyTrialFilter(track: SongTrack): SongTrack {
        if (track.probeState == ProbeState.READY &&
            FormatUtils.isTrialClip(track.durationSec, track.sizeBytes, track.ext)
        ) {
            return track.copy(probeState = ProbeState.TRIAL_ONLY)
        }
        return track
    }

    fun completeAlbum(
        albumKey: String,
        albumTitle: String,
        artistName: String,
        seedTracks: List<SongTrack>,
        enabledSources: Set<SourceId>,
        probeConcurrency: Int = 8
    ): Flow<AlbumCompletionState> = channelFlow {
        val initialDedupe = SearchResultDeduper.dedupe(seedTracks.filter { it.isDownloadable })
        send(
            AlbumCompletionState(
                albumKey = albumKey,
                albumTitle = albumTitle,
                artistName = artistName,
                inProgress = true,
                completed = false,
                tracks = initialDedupe.tracks,
                alternatesByKey = initialDedupe.items.associate { it.primary.uniqueKey to it.alternates }
            )
        )

        if (albumTitle.isBlank() || albumTitle == "单曲合集" || enabledSources.isEmpty()) {
            send(
                AlbumCompletionState(
                    albumKey = albumKey,
                    albumTitle = albumTitle,
                    artistName = artistName,
                    inProgress = false,
                    completed = true,
                    tracks = initialDedupe.tracks,
                    alternatesByKey = initialDedupe.items.associate { it.primary.uniqueKey to it.alternates },
                    totalOfficialTracks = initialDedupe.tracks.size
                )
            )
            return@channelFlow
        }

        // Index already-downloadable seed tracks so we never waste HTTP requests re-probing them
        val readyByUniqueKey = HashMap<String, SongTrack>()
        for (t in seedTracks) {
            if (t.isDownloadable) {
                readyByUniqueKey[t.uniqueKey] = t
            }
        }

        // 1. Collect known albumId per source from seed tracks, and discover missing albumIds concurrently
        val albumIdBySource = linkedMapOf<SourceId, String>()
        for (t in seedTracks) {
            if (t.source in enabledSources && t.albumId.isNotBlank() && t.albumId != "0") {
                albumIdBySource.putIfAbsent(t.source, t.albumId)
            }
        }

        val sourcesToDiscover = sourcePriorityOrder.filter { src ->
            src in enabledSources && src !in albumIdBySource && src != SourceId.YINYUEKU
        }
        if (sourcesToDiscover.isNotEmpty()) {
            val discovered = coroutineScope {
                sourcesToDiscover.map { src ->
                    async(Dispatchers.IO) {
                        val aid = runCatching {
                            adapterFor(src).findAlbumId(http, albumTitle, artistName)
                        }.getOrDefault("")
                        src to aid
                    }
                }.awaitAll()
            }
            for ((src, aid) in discovered) {
                if (aid.isNotBlank() && aid != "0") {
                    albumIdBySource[src] = aid
                }
            }
        }

        // 2. Fetch full official tracklists concurrently from every source that has an albumId
        val fetchedBySource: List<Pair<SourceId, List<SongTrack>>> = coroutineScope {
            albumIdBySource.entries.map { (src, aid) ->
                async(Dispatchers.IO) {
                    val tracks = runCatching {
                        adapterFor(src).fetchAlbumTracks(http, aid, albumTitle, artistName)
                    }.getOrDefault(emptyList())
                    src to tracks.mapIndexed { i, track -> track.copy(albumPosition = i + 1) }
                }
            }.awaitAll()
        }

        // Order fetched tracklists: longest official tracklist first (preserves album track 1..N order!)
        val orderedSourceLists = fetchedBySource
            .filter { it.second.isNotEmpty() }
            .sortedWith(
                compareByDescending<Pair<SourceId, List<SongTrack>>> { it.second.size }
                    .thenBy { sourceRank(it.first) }
            )

        val combinedRaw = mutableListOf<SongTrack>()
        for ((_, list) in orderedSourceLists) {
            for (t in list) {
                val reused = readyByUniqueKey[t.uniqueKey]
                combinedRaw += if (reused != null) {
                    reused.copy(
                        album = reused.album.ifBlank { t.album },
                        albumId = reused.albumId.ifBlank { t.albumId },
                        albumPosition = if (reused.albumId.isBlank() || reused.albumId == t.albumId) t.albumPosition else 0,
                        coverUrl = reused.coverUrl.ifBlank { t.coverUrl },
                        durationSec = if (reused.durationSec > 0) reused.durationSec else t.durationSec
                    )
                } else {
                    applyTrialFilter(t)
                }
            }
        }
        // Append any seed tracks that weren't in official lists (safety net)
        for (t in seedTracks) {
            combinedRaw += t
        }

        if (combinedRaw.isEmpty()) {
            send(
                AlbumCompletionState(
                    albumKey = albumKey,
                    albumTitle = albumTitle,
                    artistName = artistName,
                    inProgress = false,
                    completed = true,
                    tracks = initialDedupe.tracks,
                    alternatesByKey = initialDedupe.items.associate { it.primary.uniqueKey to it.alternates },
                    totalOfficialTracks = initialDedupe.tracks.size
                )
            )
            return@channelFlow
        }

        // 3. Group all raw candidates by song slot BEFORE probing so each track slot only probes
        //    until it secures a lossless/playable link (cuts redundant probes by 3-4x!)
        val slotGrouping = SearchResultDeduper.dedupe(combinedRaw)
        val totalSlots = slotGrouping.items.size
        val slotMembers = Array(totalSlots) { idx ->
            val item = slotGrouping.items[idx]
            (listOf(item.primary) + item.alternates).distinctBy { it.uniqueKey }.toMutableList()
        }

        // Identify slots that still need probing (no downloadable track yet, or only non-lossless when a lossless-capable source hasn't been probed)
        val slotsToProbe = slotMembers.indices.filter { idx ->
            val members = slotMembers[idx]
            val bestReady = members.firstOrNull { it.isDownloadable }
            val hasUnprobed = members.any { it.probeState == ProbeState.PROBING }
            hasUnprobed && (bestReady == null || !bestReady.isLossless)
        }

        fun buildState(probed: Int, total: Int, done: Boolean): AlbumCompletionState {
            val catalog = mutableListOf<SongTrack>()
            val resolvedPlayable = mutableListOf<DeduplicatedSearchItem>()
            var unavailable = 0
            for (members in slotMembers) {
                val playable = members.filter { it.isDownloadable }
                if (playable.isEmpty()) {
                    val pending = members.firstOrNull { it.probeState == ProbeState.PROBING }
                    if (pending == null) unavailable++
                    catalog += pending ?: members.first()
                } else {
                    val slotRes = SearchResultDeduper.dedupe(playable)
                    val best = slotRes.items.first()
                    resolvedPlayable += best
                    catalog += best.primary
                }
            }
            return AlbumCompletionState(
                albumKey = albumKey,
                albumTitle = albumTitle,
                artistName = artistName,
                inProgress = !done,
                completed = done,
                probedCount = probed,
                probeTotal = total,
                tracks = resolvedPlayable.map { it.primary },
                catalog = catalog,
                hasOfficialList = orderedSourceLists.isNotEmpty(),
                alternatesByKey = resolvedPlayable.associate { it.primary.uniqueKey to it.alternates },
                totalOfficialTracks = totalSlots,
                unavailableCount = unavailable
            )
        }

        if (slotsToProbe.isEmpty()) {
            send(buildState(0, 0, done = true))
            return@channelFlow
        }

        send(buildState(0, slotsToProbe.size, done = false))

        // 4. Bounded concurrent probing per song slot (fast sources first; stops early once FLAC is secured)
        val mutex = Mutex()
        val semaphore = Semaphore(probeConcurrency.coerceIn(1, 12))
        var doneCount = 0

        coroutineScope {
            for (slotIdx in slotsToProbe) {
                launch(Dispatchers.IO) {
                    semaphore.withPermit {
                        val snapshotMembers = mutex.withLock { slotMembers[slotIdx].toList() }
                        val updatedMembers = snapshotMembers.toMutableList()
                        val candidatesByPriority = snapshotMembers.indices
                            .filter { updatedMembers[it].probeState == ProbeState.PROBING }
                            .sortedBy { sourceRank(updatedMembers[it].source) }

                        for (mIdx in candidatesByPriority) {
                            val currentBest = updatedMembers.filter { it.isDownloadable }
                                .maxByOrNull { SearchResultDeduper.extQualityRank(it.ext) }
                            if (currentBest != null && currentBest.isLossless) break

                            val orig = updatedMembers[mIdx]
                            val adapter = adapterFor(orig.source)
                            val probed = runCatching {
                                applyTrialFilter(adapter.probeTrack(http, orig))
                            }.getOrElse {
                                orig.copy(probeState = ProbeState.NO_LINK)
                            }
                            updatedMembers[mIdx] = probed
                            if (probed.isDownloadable && probed.isLossless) break
                        }

                        mutex.withLock {
                            slotMembers[slotIdx] = updatedMembers
                            doneCount += 1
                            send(buildState(doneCount, slotsToProbe.size, done = doneCount >= slotsToProbe.size))
                        }
                    }
                }
            }
        }
    }
}
