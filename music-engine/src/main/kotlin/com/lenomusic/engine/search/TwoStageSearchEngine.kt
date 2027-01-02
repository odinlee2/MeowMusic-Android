package com.lenomusic.engine.search

import com.lenomusic.engine.model.FormatUtils
import com.lenomusic.engine.model.ProbeState
import com.lenomusic.engine.model.SearchSnapshot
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/**
 * Port of LenoMusic's two-stage parallel search (search_page.leno + dl_engine.leno):
 * - Stage A: concurrent per-source official search (streams results as each source responds)
 * - Stage B: concurrent bounded probing of direct links & sizes for rows that require resolution
 */
class TwoStageSearchEngine(
    private val http: EngineHttpClient = EngineHttpClient()
) {
    private fun applyTrialFilter(track: SongTrack): SongTrack {
        if (track.probeState == ProbeState.READY &&
            FormatUtils.isTrialClip(track.durationSec, track.sizeBytes, track.ext)
        ) {
            return track.copy(probeState = ProbeState.TRIAL_ONLY)
        }
        return track
    }

    fun search(
        keyword: String,
        sources: Set<SourceId>,
        limitPerSource: Int = 20,
        probeConcurrency: Int = 6
    ): Flow<SearchSnapshot> = channelFlow {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty() || sources.isEmpty()) {
            send(SearchSnapshot(keyword = trimmed))
            return@channelFlow
        }

        val clampedLimit = limitPerSource.coerceIn(5, 50)
        val mutex = Mutex()
        val orderedTracks = mutableListOf<SongTrack>()
        val sourceCounts = linkedMapOf<SourceId, Int>()
        val sourceErrors = linkedMapOf<SourceId, String>()

        send(
            SearchSnapshot(
                keyword = trimmed,
                stageAInProgress = true,
                stageBInProgress = false
            )
        )

        // Stage A: concurrent search per source
        coroutineScope {
            sources.map { src ->
                async(Dispatchers.IO) {
                    val adapter = SourceRegistry.get(src)
                    val result = runCatching { http.observeSearch(src.displayName) { adapter.search(http, trimmed, clampedLimit) } }
                    mutex.withLock {
                        result.onSuccess { rows ->
                            val normalized = rows.map(::applyTrialFilter)
                            sourceCounts[src] = normalized.size
                            orderedTracks.addAll(normalized)
                        }.onFailure { err ->
                            sourceErrors[src] = err.message ?: "网络请求失败"
                            sourceCounts[src] = 0
                        }
                        send(
                            SearchSnapshot(
                                keyword = trimmed,
                                stageAInProgress = true,
                                stageBInProgress = false,
                                allTracks = orderedTracks.toList(),
                                sourceCounts = sourceCounts.toMap(),
                                sourceErrors = sourceErrors.toMap()
                            )
                        )
                    }
                }
            }.awaitAll()
        }

        // Identify rows needing Stage B probing
        val toProbeIndices = orderedTracks.indices.filter { idx ->
            orderedTracks[idx].probeState == ProbeState.PROBING
        }

        if (toProbeIndices.isEmpty()) {
            send(
                SearchSnapshot(
                    keyword = trimmed,
                    stageAInProgress = false,
                    stageBInProgress = false,
                    allTracks = orderedTracks.toList(),
                    sourceCounts = sourceCounts.toMap(),
                    sourceErrors = sourceErrors.toMap()
                )
            )
            return@channelFlow
        }

        send(
            SearchSnapshot(
                keyword = trimmed,
                stageAInProgress = false,
                stageBInProgress = true,
                probedCount = 0,
                probeTotal = toProbeIndices.size,
                allTracks = orderedTracks.toList(),
                sourceCounts = sourceCounts.toMap(),
                sourceErrors = sourceErrors.toMap()
            )
        )

        // Stage B: bounded concurrent probing
        val semaphore = Semaphore(probeConcurrency.coerceIn(1, 12))
        var doneCount = 0
        coroutineScope {
            for (idx in toProbeIndices) {
                launch(Dispatchers.IO) {
                    semaphore.withPermit {
                        val original = mutex.withLock { orderedTracks[idx] }
                        val adapter = SourceRegistry.get(original.source)
                        val updated = runCatching {
                            applyTrialFilter(adapter.probeTrack(http, original))
                        }.getOrElse {
                            original.copy(probeState = ProbeState.NO_LINK)
                        }
                        mutex.withLock {
                            orderedTracks[idx] = updated
                            doneCount += 1
                            send(
                                SearchSnapshot(
                                    keyword = trimmed,
                                    stageAInProgress = false,
                                    stageBInProgress = doneCount < toProbeIndices.size,
                                    probedCount = doneCount,
                                    probeTotal = toProbeIndices.size,
                                    allTracks = orderedTracks.toList(),
                                    sourceCounts = sourceCounts.toMap(),
                                    sourceErrors = sourceErrors.toMap()
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    fun retryHidden(
        current: SearchSnapshot,
        probeConcurrency: Int = 6
    ): Flow<SearchSnapshot> = channelFlow {
        val mutable = current.allTracks.toMutableList()
        val retryIndices = mutable.indices.filter { !mutable[it].isDownloadable }
        if (retryIndices.isEmpty()) {
            send(current)
            return@channelFlow
        }
        val mutex = Mutex()
        val semaphore = Semaphore(probeConcurrency.coerceIn(1, 12))
        var doneCount = 0

        send(current.copy(stageBInProgress = true, probedCount = 0, probeTotal = retryIndices.size))

        coroutineScope {
            for (idx in retryIndices) {
                launch(Dispatchers.IO) {
                    semaphore.withPermit {
                        val orig = mutex.withLock { mutable[idx] }
                        val adapter = SourceRegistry.get(orig.source)
                        val updated = runCatching {
                            applyTrialFilter(adapter.probeTrack(http, orig.copy(probeState = ProbeState.PROBING)))
                        }.getOrElse {
                            orig.copy(probeState = ProbeState.NO_LINK)
                        }
                        mutex.withLock {
                            mutable[idx] = updated
                            doneCount += 1
                            send(
                                current.copy(
                                    stageBInProgress = doneCount < retryIndices.size,
                                    probedCount = doneCount,
                                    probeTotal = retryIndices.size,
                                    allTracks = mutable.toList()
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}
