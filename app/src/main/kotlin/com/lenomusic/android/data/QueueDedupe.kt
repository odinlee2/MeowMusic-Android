package com.lenomusic.android.data

import com.lenomusic.engine.dedupe.CompletedTrackRecord
import com.lenomusic.engine.dedupe.DedupeHit
import com.lenomusic.engine.dedupe.DownloadDeduper
import com.lenomusic.engine.dedupe.HistoryDedupeIndex
import com.lenomusic.engine.model.DownloadStatus
import com.lenomusic.engine.model.DownloadTaskItem
import com.lenomusic.engine.model.SongTrack

/** Scope reservations to a destination so an explicit import can still create its own playlist. */
internal class QueueDedupe(
    tasks: List<DownloadTaskItem>,
    playlist: String,
    lyricOnly: Boolean,
    private val smart: HistoryDedupeIndex?
) {
    private val ids = mutableSetOf<String>()

    init {
        for (task in tasks) {
            if (task.options.playlistName != playlist || task.options.lyricOnly != lyricOnly) continue
            if (task.status in setOf(DownloadStatus.CANCELLED, DownloadStatus.FAILED)) continue
            remember(task.track)
        }
    }

    private fun remember(track: SongTrack) {
        if (track.id.isNotBlank()) ids.add(track.uniqueKey)
        if (smart != null) DownloadDeduper.addRecord(smart, CompletedTrackRecord(
            track.name, track.artist, track.source.id, track.id
        ))
    }

    fun accept(track: SongTrack): Boolean {
        if (track.uniqueKey in ids) return false
        if (smart != null && DownloadDeduper.checkHit(smart, track.name, track.artist,
                track.source.id, track.id) != DedupeHit.NONE) return false
        remember(track)
        return true
    }
}
