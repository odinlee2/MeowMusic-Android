package com.lenomusic.engine.model

import kotlin.math.abs

/** One source release only. A second copy of a local file must not fill another slot. */
data class AlbumReport(
    val catalog: List<SongTrack>,
    val matches: Map<SongTrack, SongTrack>,
    val uncertain: Set<SongTrack>
) {
    private val present = matches.values.toSet()
    val found = present.size
    val missing = catalog.filterNot { it in present || it in uncertain }
    val percent = if (catalog.isEmpty()) 0 else found * 100 / catalog.size
    val multiDisc = catalog.any { it.discNumber > 1 }
    val year = catalog.firstOrNull { it.releaseYear in 1900..2100 }?.releaseYear ?: 0

    fun correct(local: SongTrack): SongTrack {
        val row = matches[local] ?: return local
        val keepDisc = local.discNumber > 1 && !multiDisc
        return local.copy(
            discNumber = if (multiDisc) row.discNumber else local.discNumber,
            trackNumber = if (keepDisc) local.trackNumber else row.trackNumber,
            albumPosition = row.albumPosition,
            releaseYear = local.releaseYear.takeIf { it > 0 } ?: year,
            coverUrl = local.coverUrl.ifBlank { row.coverUrl }
        )
    }
}

object AlbumCatalog {
    private val spaces = Regex("""\s+""")
    private fun title(t: SongTrack) = t.name.trim().lowercase().replace(spaces, " ")
    private fun artist(t: SongTrack) = TrackClassifier.splitArtists(t.artist).first().lowercase()

    fun withDisc(t: SongTrack): SongTrack {
        if (t.discNumber > 0) return t
        val suffix = TrackClassifier.discSuffixNumber(t.album)
        val disc = if (suffix > 0) suffix else {
            val folder = t.localPath.substringBeforeLast('/', "").substringAfterLast('/')
            TrackClassifier.discSuffixNumber(" " + folder)
        }
        return if (disc > 0) t.copy(discNumber = disc) else t
    }

    fun number(raw: List<SongTrack>): List<SongTrack> {
        val tracks = raw.map(::withDisc)
        val multi = tracks.any { it.discNumber > 1 }
        val discs = tracks.groupBy { it.discNumber.coerceAtLeast(1) }.toSortedMap()
        return discs.flatMap { (disc, rows) ->
            val numbered = rows.map { it.trackNumber }.sorted() == (1..rows.size).toList()
            val ordered = if (numbered) rows.sortedBy { it.trackNumber } else rows
            ordered.mapIndexed { index, t -> t.copy(
                discNumber = if (multi) disc else 0, trackNumber = index + 1
            ) }
        }.mapIndexed { index, t -> t.copy(albumPosition = index + 1) }
    }

    fun inspect(local: List<SongTrack>, raw: List<SongTrack>): AlbumReport {
        val rows = number(raw)
        val byTitle = rows.groupBy(::title)
        val matches = mutableMapOf<SongTrack, SongTrack>()
        val conflicts = mutableSetOf<SongTrack>()
        for (song in local) {
            if (song.album.isBlank() || song.name.isBlank() || song.artist.isBlank()) continue
            val names = byTitle[title(song)].orEmpty().filter {
                TrackClassifier.albumKey(it) == TrackClassifier.albumKey(song)
            }
            val possible = names.filter {
                song.durationSec <= 0 || it.durationSec <= 0 || abs(song.durationSec - it.durationSec) <= 5
            }
            val idMatch = possible.singleOrNull {
                song.source == it.source && song.albumId.isNotBlank() && song.albumId == it.albumId &&
                    song.id.isNotBlank() && AlbumOrder.songId(song) == AlbumOrder.songId(it)
            }
            val matched = idMatch ?: possible.singleOrNull()
                ?: possible.singleOrNull { song.discNumber > 0 && song.discNumber == it.discNumber }
            if (matched != null) matches[song] = matched else conflicts.addAll(names)
        }
        // Never offer an ambiguous duplicate or a different primary artist as an automatic download.
        val primary = local.firstOrNull()?.let(::artist)
        rows.filterTo(conflicts) { artist(it) != primary || byTitle[title(it)].orEmpty().size > 1 }
        return AlbumReport(rows, matches, conflicts - matches.values.toSet())
    }

    fun trusted(local: List<SongTrack>, raw: List<SongTrack>): AlbumReport? {
        val first = local.firstOrNull() ?: return null
        if (raw.isEmpty() || raw.size >= 100 || first.album.isBlank()) return null
        val edition = TrackClassifier.normalizeAlbumKeyTitle(first.album)
        if (raw.any { TrackClassifier.normalizeAlbumKeyTitle(it.album) != edition || it.name.isBlank() }) return null
        val ids = raw.map { it.albumId }.filter { it.isNotBlank() && it != "0" }.toSet()
        if (ids.size > 1 || raw.any { it.source != raw.first().source }) return null
        if (ids.isNotEmpty() && local.any {
                it.source == raw.first().source && it.albumId.isNotBlank() && it.albumId != "0" && it.albumId !in ids
            }) return null
        val discs = raw.map(::withDisc).groupBy { it.discNumber.coerceAtLeast(1) }
        if (discs.keys.max() != discs.size) return null
        var offset = 0
        for ((_, tracks) in discs.toSortedMap()) {
            val numbers = tracks.map { it.trackNumber }.sorted()
            if (numbers.first() > 0 && numbers.distinct().size == tracks.size &&
                numbers != (1..tracks.size).toList() && numbers != (offset + 1..offset + tracks.size).toList()) return null
            offset += tracks.size
        }
        val report = inspect(local, raw)
        if (report.found == 0 || report.matches.size * 2 < local.size) return null
        if (local.size > 1 && report.found < 2) return null
        if (local.any { it.discNumber > 1 } && !report.multiDisc) return null
        return report
    }
}
