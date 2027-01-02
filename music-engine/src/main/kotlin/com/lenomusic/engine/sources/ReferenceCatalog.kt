package com.lenomusic.engine.sources

import com.lenomusic.engine.model.*
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

class CatalogFailure(val status: Int) : java.io.IOException("Catalog HTTP $status")

/** Explicit metadata-only lookups. Never retain preview URLs, authorization data or audio links. */
class ReferenceCatalog(
    client: OkHttpClient,
    private val traditional: (String) -> String = { it }
) {
    private val http = client.newBuilder().followRedirects(false).callTimeout(10, TimeUnit.SECONDS).build()
    private val annotation = Regex("""\s*[(（](?:feat\.\s+[^)）]+|bonus track)[)）]\s*$""", RegexOption.IGNORE_CASE)
    private fun norm(s: String) = traditional(s.trim()).lowercase().replace(Regex("""\s+"""), "")
    private fun album(s: String) = norm(TrackClassifier.releaseTitle(s)).replace(Regex("^十一月"), "11月")
    private fun title(s: String) = norm(s.replace(annotation, ""))
    private fun primary(s: String) = TrackClassifier.splitArtists(s).first()

    private fun get(path: String, vararg params: Pair<String, String>): JsonObject {
        val url = path.toHttpUrl().newBuilder().apply { params.forEach { addQueryParameter(it.first, it.second) } }.build()
        val request = Request.Builder().url(url)
            .header("User-Agent", "MeowMusic/2.9.0 (https://github.com/odinlee2/MeowMusic-Android)").build()
        repeat(2) { attempt ->
            if (url.host == "musicbrainz.org") throttle()
            val delaySeconds = http.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val body = checkNotNull(response.body).source()
                    require(!body.request(3L * 1024 * 1024))
                    return Json.parseToJsonElement(body.readUtf8()).jsonObject
                }
                val wait = response.header("Retry-After")?.let { it.toLongOrNull() ?: Long.MAX_VALUE } ?: 3L
                if (attempt > 0 || response.code != 503 || wait !in 0..5) throw CatalogFailure(response.code)
                maxOf(2L, wait)
            }
            Thread.sleep(delaySeconds * 1000)
        }
        throw CatalogFailure(503)
    }

    fun lookup(local: List<SongTrack>, source: SourceId, assistant: AssistantClient?): AlbumReport? {
        val first = local.firstOrNull() ?: return null
        val name = TrackClassifier.releaseTitle(first.album)
        val artist = primary(first.artist)
        if (name.isBlank() || artist in listOf("未知艺人", "本地曲目")) return null
        val rows = when (source) {
            SourceId.ASSISTANT -> {
                val api = assistant ?: return null
                val found = api.search("$artist $name").firstOrNull {
                    it.kind == "album" && album(it.name) == album(name) && norm(primary(it.artist)) == norm(artist)
                } ?: return null
                api.albumTracks(found).map { item ->
                    row(item.id, item.name, item.artist.ifBlank { found.artist }, found.name, found.uri, source,
                        item.duration, item.number, item.disc, found.year)
                }
            }
            SourceId.APPLE_CATALOG -> apple(artist, name)
            SourceId.MUSICBRAINZ -> brainz(artist, name)
            else -> return null
        }
        return verify(local, rows)
    }

    internal fun verify(local: List<SongTrack>, rows: List<SongTrack>): AlbumReport? {
        val first = local.firstOrNull() ?: return null
        val artist = primary(first.artist)
        val named = local.groupBy { title(it.name) }
        if (rows.any { !it.source.catalogOnly || album(it.album) != album(first.album) }) return null
        val normalized = rows.map { track ->
            val sameArtist = norm(primary(track.artist)) == norm(artist)
            val match = if (sameArtist) named[title(track.name)]?.singleOrNull() else null
            track.copy(album = first.album, artist = if (sameArtist) artist else track.artist,
                name = match?.name ?: track.name)
        }
        return AlbumCatalog.trusted(local, normalized)
    }

    private fun row(id: String, name: String, artist: String, album: String, release: String, source: SourceId,
                    duration: Int, number: Int, disc: Int, year: Int): SongTrack {
        require(name.isNotBlank() && id.isNotBlank() && release.isNotBlank())
        return SongTrack(id, name, artist, album, albumId = release, source = source, durationSec = duration,
            trackNumber = number, discNumber = disc, releaseYear = year, probeState = ProbeState.NO_LINK)
    }

    private fun apple(artist: String, name: String): List<SongTrack> {
        val hits = get("https://itunes.apple.com/search", "country" to "tw", "entity" to "album",
            "media" to "music", "limit" to "100", "term" to traditional(artist))
        val release = hits.objects("results").firstOrNull {
            norm(it.str("artistName")) == norm(artist) && album(it.str("collectionName")) == album(name)
        } ?: return emptyList()
        val id = release.str("collectionId")
        require(id.toLongOrNull() != null)
        val tracks = get("https://itunes.apple.com/lookup", "country" to "tw", "id" to id, "entity" to "song", "limit" to "100")
            .objects("results").filter { it.str("wrapperType") == "track" && it.str("collectionId") == id }
        require(tracks.size == release.str("trackCount").toIntOrNull())
        return tracks.map {
            row(it.str("trackId"), it.str("trackName"), it.str("artistName"), it.str("collectionName"), id,
                SourceId.APPLE_CATALOG, (it.str("trackTimeMillis").toIntOrNull() ?: 0) / 1000,
                it.str("trackNumber").toInt(), it.str("discNumber").toIntOrNull() ?: 1,
                release.str("releaseDate").take(4).toIntOrNull() ?: 0)
        }
    }

    private fun brainz(artist: String, name: String): List<SongTrack> {
        val base = "https://musicbrainz.org/ws/2"
        fun term(s: String) = traditional(s).replace("\\", "\\\\").replace("\"", "\\\"")
        val query = "artist:\"" + term(artist) + "\" AND releasegroup:\"" + term(name.replace(Regex("^十一月"), "11月")) + "\""
        val group = get("$base/release-group/", "fmt" to "json", "query" to query, "limit" to "5")
            .objects("release-groups").firstOrNull { album(it.str("title")) == album(name) &&
                it.objects("artist-credit").any { credit -> norm(credit.str("name")) == norm(artist) } }
            ?: return emptyList()
        val releases = get("$base/release", "fmt" to "json", "release-group" to group.str("id"), "inc" to "media")
        val release = releases.objects("releases").filter {
            it.str("status") == "Official" && album(it.str("title")) == album(name)
        }.minByOrNull { it.str("date").ifEmpty { "9999" } } ?: return emptyList()
        val id = release.str("id")
        require(id.matches(Regex("[a-f0-9-]{36}")))
        val info = get("$base/release/$id", "inc" to "recordings+artist-credits", "fmt" to "json")
        return info.objects("media").flatMap { disc ->
            val tracks = disc.objects("tracks")
            require(tracks.size == disc.str("track-count").toInt())
            tracks.map {
                row(it.str("id"), it.str("title"), it.objects("artist-credit").firstOrNull()?.str("name").orEmpty().ifBlank { artist },
                    info.str("title"), id, SourceId.MUSICBRAINZ, (it.str("length").toIntOrNull() ?: 0) / 1000,
                    it.str("position").toInt(), disc.str("position").toInt(), info.str("date").take(4).toIntOrNull() ?: 0)
            }
        }
    }

    private companion object {
        var last: Long? = null
        @Synchronized fun throttle() {
            last?.let {
                val remaining = 1100L - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - it)
                if (remaining > 0L) Thread.sleep(remaining)
            }
            last = System.nanoTime()
        }
    }
}
