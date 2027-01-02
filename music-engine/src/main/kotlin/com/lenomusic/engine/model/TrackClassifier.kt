package com.lenomusic.engine.model

import kotlinx.serialization.Serializable

@Serializable
enum class TrackLanguage(val id: String, val label: String, val subtitle: String) {
    CHINESE("zh", "华语", "国语 / 粤语 / 华语流行"),
    ENGLISH("en", "英语", "欧美 / 英文歌曲"),
    JAPANESE("ja", "日语", "J-Pop / 动漫 / 日系"),
    KOREAN("ko", "韩语", "K-Pop / 韩语歌曲"),
    INSTRUMENTAL("inst", "纯音乐", "器乐 / 钢琴 / 伴奏"),
    OTHER("other", "其他语种", "小语种 / 未知语言")
}

data class AlbumGroup(
    val key: String,
    val title: String,
    val artist: String,
    val coverUrl: String,
    val tracks: List<SongTrack>
) {
    val totalSizeBytes: Long get() = tracks.sumOf { it.sizeBytes }
    val hasLossless: Boolean get() = tracks.any { it.isLossless }
}

data class ArtistGroup(
    val name: String,
    val coverUrl: String,
    val tracks: List<SongTrack>,
    val albums: List<AlbumGroup>
)

data class LanguageGroup(
    val language: TrackLanguage,
    val coverUrl: String,
    val tracks: List<SongTrack>
)

data class PlaylistGroup(
    val name: String,
    val coverUrl: String,
    val tracks: List<SongTrack>
) {
    val totalSizeBytes: Long get() = tracks.sumOf { it.sizeBytes }
    val hasLossless: Boolean get() = tracks.any { it.isLossless }
}

/**
 * Pure Kotlin classifier for Apple Music style Library organization:
 * groups local tracks by Album, Artist (splitting featured artists), Language, and Lossless quality.
 */
object TrackClassifier {
    private val INSTRUMENTAL_HINTS = listOf(
        "纯音乐", "钢琴版", "钢琴纯享", "伴奏", "instrumental", "karaoke", "off vocal", "piano ver", "bgm"
    )

    fun detectLanguage(track: SongTrack, lyricSample: String = ""): TrackLanguage {
        val titleLower = "${track.name} ${track.album}".lowercase()
        if (INSTRUMENTAL_HINTS.any { it in titleLower }) {
            return TrackLanguage.INSTRUMENTAL
        }

        // Prioritize actual lyrics when available, fall back to track name + album + artist
        val corpus = lyricSample.ifBlank { "${track.name} ${track.album} ${track.artist}" }
        var kana = 0
        var hangul = 0
        var cjk = 0
        var latin = 0

        for (ch in corpus) {
            val code = ch.code
            when {
                code in 0x3040..0x309F || code in 0x30A0..0x30FF -> kana++
                code in 0xAC00..0xD7A3 || code in 0x1100..0x11FF -> hangul++
                code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF -> cjk++
                ch in 'a'..'z' || ch in 'A'..'Z' -> latin++
            }
        }

        return when {
            kana >= 2 -> TrackLanguage.JAPANESE
            hangul >= 2 -> TrackLanguage.KOREAN
            cjk >= 2 -> TrackLanguage.CHINESE
            latin >= 4 -> TrackLanguage.ENGLISH
            cjk > 0 -> TrackLanguage.CHINESE
            latin > 0 -> TrackLanguage.ENGLISH
            else -> TrackLanguage.OTHER
        }
    }

    fun splitArtists(rawArtist: String): List<String> {
        val cleaned = rawArtist.trim()
        if (cleaned.isEmpty()) return listOf("未知艺人")
        val parts = cleaned.split("/", "、", "&", ",", " feat. ", " ft. ")
            .map { it.trim() }
            .filter { it.isNotBlank() }
        return parts.ifEmpty { listOf(cleaned) }
    }

    // Disc suffixes belong to a release. Edition names remain part of its identity.
    private val discSuffix = Regex(
        """(?:\s*[(（\[【]|[\s_-]+|(?<=[一-龥]))(?:disc|disk|cd)\s*0*([1-9]\d?)(?:\s*[/／]\s*\d+)?[)）\]】]?\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val spaces = Regex("""\s+""")

    fun discSuffixNumber(title: String) = discSuffix.find(title)?.groupValues?.get(1)?.toIntOrNull() ?: 0

    fun releaseTitle(title: String): String = title.trim().let { raw ->
        discSuffix.replace(raw, "").trim().ifBlank { raw }
    }

    fun normalizeAlbumKeyTitle(raw: String) =
        releaseTitle(raw).replace(spaces, " ").lowercase().ifBlank { "单曲合集" }

    fun albumKey(t: SongTrack) = normalizeAlbumKeyTitle(t.album) + "|" + splitArtists(t.artist).first().lowercase()

    /** Keep the most recently updated album first. Unnumbered singles stay in place. */
    fun downloadedOrder(tracks: List<SongTrack>, albums: List<AlbumGroup>): List<SongTrack> {
        val byPath = mutableMapOf<String, AlbumGroup>()
        for (album in albums) {
            if (album.tracks.size < 2 || album.tracks.none { it.manualRank > 0 || it.trackNumber > 0 || it.albumPosition > 0 }) continue
            album.tracks.filter { it.album.isNotBlank() && it.localPath.isNotBlank() }
                .forEach { byPath[it.localPath] = album }
        }
        val seen = mutableSetOf<String>()
        return buildList {
            for (track in tracks) {
                val album = byPath[track.localPath]
                if (album == null) add(track)
                else if (seen.add(album.key)) addAll(album.tracks.filter { byPath[it.localPath] === album })
            }
        }
    }

    fun groupByAlbum(tracks: List<SongTrack>): List<AlbumGroup> =
        byAlbumSize(albumsInTrackOrder(tracks))

    fun byAlbumSize(albums: List<AlbumGroup>): List<AlbumGroup> =
        albums.sortedWith(compareByDescending<AlbumGroup> { it.tracks.size }.thenBy { it.title })

    // groupBy preserves first occurrence, independently of disc/track sorting inside each album.
    fun albumsInTrackOrder(tracks: List<SongTrack>): List<AlbumGroup> {
        return tracks.map(AlbumCatalog::withDisc)
            .groupBy(::albumKey)
            .map { (key, list) ->
                val title = list.map { releaseTitle(it.album) }
                    .filter { it.isNotBlank() }
                    .minByOrNull { it.length }
                    ?: "单曲合集"
                val artist = splitArtists(list.first().artist).first()
                val cover = list.firstNotNullOfOrNull { it.coverUrl.takeIf(String::isNotBlank) }.orEmpty()
                AlbumGroup(
                    key = key,
                    title = title,
                    artist = artist,
                    coverUrl = cover,
                    tracks = if (list.first().album.isBlank()) list else AlbumOrder.sorted(list)
                )
            }
    }

    fun groupByArtist(tracks: List<SongTrack>): List<ArtistGroup> {
        val bucket = LinkedHashMap<String, MutableList<SongTrack>>()
        for (track in tracks) {
            for (artistName in splitArtists(track.artist)) {
                bucket.getOrPut(artistName) { mutableListOf() }.add(track)
            }
        }
        return bucket.map { (name, list) ->
            val distinct = list.distinctBy { it.localPath.ifBlank { it.uniqueKey } }
            val cover = distinct.firstNotNullOfOrNull { it.coverUrl.takeIf(String::isNotBlank) }.orEmpty()
            ArtistGroup(
                name = name,
                coverUrl = cover,
                tracks = distinct,
                albums = groupByAlbum(distinct)
            )
        }.sortedWith(compareByDescending<ArtistGroup> { it.tracks.size }.thenBy { it.name })
    }

    fun groupByLanguage(
        tracks: List<SongTrack>,
        languageByKey: Map<String, TrackLanguage>
    ): List<LanguageGroup> {
        return tracks
            .groupBy { t -> languageByKey[t.localPath.ifBlank { t.uniqueKey }] ?: detectLanguage(t) }
            .map { (lang, list) ->
                val cover = list.firstNotNullOfOrNull { it.coverUrl.takeIf(String::isNotBlank) }.orEmpty()
                LanguageGroup(language = lang, coverUrl = cover, tracks = list)
            }
            .sortedByDescending { it.tracks.size }
    }

    fun groupByPlaylist(tracks: List<SongTrack>): List<PlaylistGroup> {
        return tracks
            .filter { it.playlistName.isNotBlank() }
            .groupBy { it.playlistName.trim() }
            .map { (name, list) ->
                val cover = list.firstNotNullOfOrNull { it.coverUrl.takeIf(String::isNotBlank) }.orEmpty()
                PlaylistGroup(name = name, coverUrl = cover, tracks = list)
            }
            .sortedWith(compareByDescending<PlaylistGroup> { it.tracks.size }.thenBy { it.name })
    }
}
