package com.lenomusic.engine.model

object AlbumOrder {
    fun number(tag: String?): Int =
        tag?.substringBefore('/')?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: 0

    fun songId(track: SongTrack): String = when (track.source) {
        SourceId.QQ -> track.id.substringBefore('#')
        SourceId.KUGOU -> track.id.lowercase()
        else -> track.id
    }

    private fun normalized(value: String) = value.trim().lowercase()
    private fun artist(t: SongTrack) = normalized(TrackClassifier.splitArtists(t.artist).first())

    // A missing source ID is common after migration or a quality change. Accept only
    // a unique title on the same release, and reject conflicting durations.
    fun matchPositions(local: List<SongTrack>, catalog: List<SongTrack>): Map<SongTrack, Int> {
        val byName = catalog.withIndex().groupBy { normalized(it.value.name) }
        val numbers = catalog.map { it.trackNumber }
        val explicit = numbers.all { it > 0 } && numbers.distinct().size == numbers.size
        return buildMap {
            for (song in local) {
                if (song.name.isBlank() || song.artist.isBlank() || song.album.isBlank()) continue
                val row = byName[normalized(song.name)]?.singleOrNull { (_, other) ->
                    normalized(other.album) == normalized(song.album) && artist(other) == artist(song) &&
                        (other.durationSec <= 0 || song.durationSec <= 0 ||
                            kotlin.math.abs(other.durationSec - song.durationSec) <= 5)
                } ?: continue
                put(song, if (explicit) row.value.trackNumber else row.index + 1)
            }
        }
    }

    fun sorted(tracks: List<SongTrack>): List<SongTrack> {
        val automatic = autoSorted(tracks)
        if (tracks.none { it.manualRank > 0 }) return automatic
        return automatic.sortedBy { if (it.manualRank > 0) it.manualRank else Int.MAX_VALUE }
    }

    private fun autoSorted(tracks: List<SongTrack>): List<SongTrack> {
        // A flattened source position cannot be compared directly to a disc-relative number.
        val multi = tracks.any { it.discNumber > 1 }
        if (multi && tracks.any { it.trackNumber <= 0 || it.discNumber <= 0 } &&
            tracks.all { it.albumPosition > 0 }) return tracks.sortedBy { it.albumPosition }
        fun position(t: SongTrack) = when {
            t.trackNumber > 0 -> t.trackNumber
            !multi && t.albumPosition > 0 -> t.albumPosition
            else -> Int.MAX_VALUE
        }
        return tracks.sortedWith(compareBy<SongTrack>(
            { position(it) == Int.MAX_VALUE }, { it.discNumber.coerceAtLeast(1) }, { position(it) }
        ))
    }

    fun label(track: SongTrack): String = when {
        track.manualRank > 0 -> track.manualRank.toString().padStart(2, '0')
        track.trackNumber > 0 && track.discNumber > 0 -> "${track.discNumber}-${track.trackNumber.toString().padStart(2, '0')}"
        track.trackNumber > 0 -> track.trackNumber.toString().padStart(2, '0')
        track.albumPosition > 0 -> track.albumPosition.toString().padStart(2, '0')
        else -> ""
    }
}
