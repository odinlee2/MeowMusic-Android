package com.lenomusic.engine.playlist

import com.lenomusic.engine.dedupe.DedupeHit
import com.lenomusic.engine.matching.MatchTier
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.SourceId
import kotlinx.serialization.Serializable

@Serializable
data class ImportTrackItem(
    val title: String,
    val artist: String = "",
    val album: String = "",
    val durationSec: Int = 0,
    val filename: String = "",
    val platform: String = "",
    val platformId: String = "",
    val playlistName: String = "",
    val note: String = "",
    val origin: String = ""
)

data class PlaylistLinkIdentity(
    val platform: String,
    val playlistId: String,
    val error: String = ""
)

data class PlaylistLinkResult(
    val ok: Boolean,
    val name: String = "",
    val platform: String = "",
    val items: List<ImportTrackItem> = emptyList(),
    val error: String = ""
)

data class MatchCandidate(
    val score: Int,
    val track: SongTrack
)

enum class ImportMatchState {
    PENDING,
    MATCHING,
    DONE
}

data class MatchedImportRow(
    val item: ImportTrackItem,
    val candidates: List<MatchCandidate> = emptyList(),
    val selectedCandidateIndex: Int = 0,
    val tier: MatchTier = MatchTier.UNMATCHED,
    val matchState: ImportMatchState = ImportMatchState.PENDING,
    val isTie: Boolean = false,
    val dedupeHit: DedupeHit = DedupeHit.NONE,
    val checked: Boolean = false
) {
    val selectedCandidate: MatchCandidate?
        get() = candidates.getOrNull(selectedCandidateIndex)
    val topScore: Int
        get() = selectedCandidate?.score ?: -1
}

data class PlaylistMatchProgress(
    val doneCount: Int,
    val totalCount: Int,
    val currentTitle: String = "",
    val currentSource: SourceId? = null,
    val rows: List<MatchedImportRow> = emptyList()
)
