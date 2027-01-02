package com.lenomusic.engine.sources

import com.lenomusic.engine.crypto.NeteaseCrypto
import com.lenomusic.engine.matching.TrackMatchScorer
import com.lenomusic.engine.model.ProbeState
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.SourceId
import com.lenomusic.engine.net.EngineHttpClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Port of LenoMusic's netease_core.leno (weapi search, batch cover & size, third-party lossless upgrade).
 */
object NeteaseSource : MusicSourceAdapter {
    override val sourceId: SourceId = SourceId.NETEASE

    private const val BASE = "https://music.163.com"
    private val SEARCH_PATH get() = SourceConfig.current["netease.SEARCH_PATH"]
    private val URL_PATH get() = SourceConfig.current["netease.URL_PATH"]
    private const val LEVEL = "exhigh"

    private val json = Json { ignoreUnknownKeys = true }

    private val baseHeaders = mapOf(
        "Referer" to "$BASE/"
    )

    override fun downloadHeaders(): Map<String, String> = baseHeaders

    fun coverWithSize(picUrl: String, size: Int = 500): String {
        if (picUrl.isBlank()) return ""
        val clean = picUrl.substringBefore('?')
        val n = maxOf(64, size)
        return "$clean?param=${n}y$n"
    }

    override fun search(http: EngineHttpClient, keyword: String, limit: Int): List<SongTrack> {
        val payload = buildJsonObject {
            put("s", keyword)
            put("type", "1")
            put("limit", limit.toString())
            put("offset", "0")
        }.toString()
        val resp = http.postForm(BASE + SEARCH_PATH, NeteaseCrypto.weapiBody(payload), baseHeaders)
        if (!resp.isOk) return emptyList()

        val tracks = mutableListOf<SongTrack>()
        val ids = mutableListOf<String>()
        runCatching {
            val root = json.parseToJsonElement(resp.bodyText).jsonObject
            if (root["code"]?.jsonPrimitive?.intOrNull != 200) return emptyList()
            val songs = (root["result"] as? JsonObject)?.get("songs") as? JsonArray ?: return emptyList()
            for (elem in songs) {
                val d = elem as? JsonObject ?: continue
                val sid = d["id"]?.jsonPrimitive?.longOrNull?.toString().orEmpty()
                if (sid.isBlank() || sid == "0") continue
                val artistArr = (d["artists"] as? JsonArray) ?: (d["ar"] as? JsonArray)
                val artist = artistArr?.mapNotNull {
                    (it as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull
                }?.filter { it.isNotBlank() }?.joinToString("/").orEmpty()
                val albumObj = (d["album"] as? JsonObject) ?: (d["al"] as? JsonObject)
                val album = albumObj?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
                val albumId = albumObj?.get("id")?.jsonPrimitive?.longOrNull?.takeIf { it > 0L }?.toString().orEmpty()
                val durationMs = d["duration"]?.jsonPrimitive?.longOrNull
                    ?: d["dt"]?.jsonPrimitive?.longOrNull
                    ?: 0L
                tracks += SongTrack(
                    id = sid,
                    name = d["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    artist = artist,
                    album = album,
                    albumId = albumId,
                    durationSec = (durationMs / 1000L).toInt(),
                    source = SourceId.NETEASE,
                    probeState = ProbeState.PROBING
                )
                ids += sid
            }
        }
        if (tracks.isEmpty()) return emptyList()

        val covers = batchCovers(http, ids)
        val sizes = batchSizes(http, ids)
        return tracks.map { t ->
            val sz = sizes[t.id] ?: 0L
            t.copy(
                coverUrl = covers[t.id].orEmpty(),
                ext = if (sz > 0L) "mp3" else "",
                sizeBytes = sz,
                probeState = ProbeState.PROBING
            )
        }
    }

    private fun batchCovers(http: EngineHttpClient, ids: List<String>): Map<String, String> {
        if (ids.isEmpty()) return emptyMap()
        val cParam = ids.joinToString(",", prefix = "[", postfix = "]") { """{"id":$it}""" }
        val url = "$BASE/api/v3/song/detail?${EngineHttpClient.buildQuery(mapOf("c" to cParam))}"
        val resp = http.get(url, baseHeaders)
        if (!resp.isOk) return emptyMap()
        val out = mutableMapOf<String, String>()
        runCatching {
            val root = json.parseToJsonElement(resp.bodyText).jsonObject
            val songs = root["songs"] as? JsonArray ?: return out
            for (elem in songs) {
                val d = elem as? JsonObject ?: continue
                val sid = d["id"]?.jsonPrimitive?.longOrNull?.toString().orEmpty()
                val pic = ((d["al"] as? JsonObject)?.get("picUrl")?.jsonPrimitive?.contentOrNull)
                    ?.ifBlank { (d["album"] as? JsonObject)?.get("picUrl")?.jsonPrimitive?.contentOrNull.orEmpty() }
                    .orEmpty()
                if (sid.isNotBlank() && pic.isNotBlank()) {
                    out[sid] = coverWithSize(pic, 500)
                }
            }
        }
        return out
    }

    private fun batchSizes(http: EngineHttpClient, ids: List<String>): Map<String, Long> {
        if (ids.isEmpty()) return emptyMap()
        val payload = """{"ids":"[${ids.joinToString(",")}]","level":"$LEVEL","encodeType":"mp3"}"""
        val resp = http.postForm(BASE + URL_PATH, NeteaseCrypto.weapiBody(payload), baseHeaders)
        if (!resp.isOk) return emptyMap()
        val out = mutableMapOf<String, Long>()
        runCatching {
            val root = json.parseToJsonElement(resp.bodyText).jsonObject
            val data = root["data"] as? JsonArray ?: return out
            for (elem in data) {
                val d = elem as? JsonObject ?: continue
                val sid = d["id"]?.jsonPrimitive?.longOrNull?.toString().orEmpty()
                val sz = d["size"]?.jsonPrimitive?.longOrNull ?: 0L
                val url = d["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (sid.isNotBlank() && sz > 0L && url.startsWith("http")) {
                    out[sid] = sz
                }
            }
        }
        return out
    }

    override fun probeTrack(http: EngineHttpClient, track: SongTrack): SongTrack {
        val tp = ThirdPartyResolver.resolve(http, SourceId.NETEASE, track.id)
        if (tp != null && tp.url.startsWith("http")) {
            val upgrade = tp.ext == "flac" && track.ext != "flac"
            val replace = track.sizeBytes <= 0L || upgrade || tp.sizeBytes > track.sizeBytes
            if (replace) {
                val finalSize = if (tp.sizeBytes > 0L) tp.sizeBytes else track.sizeBytes
                val finalExt = tp.ext.ifBlank { track.ext }
                return track.copy(
                    directUrl = tp.url,
                    ext = finalExt,
                    sizeBytes = finalSize,
                    probeState = if (finalSize > 0L && finalExt.isNotBlank()) ProbeState.READY else ProbeState.NO_LINK
                )
            }
        }
        return track.copy(
            probeState = if (track.sizeBytes > 0L && track.ext.isNotBlank()) ProbeState.READY else ProbeState.NO_LINK
        )
    }

    override fun resolveDirectUrl(http: EngineHttpClient, track: SongTrack): SongTrack {
        if (track.directUrl.startsWith("http")) return track.copy(probeState = ProbeState.READY)
        val probed = probeTrack(http, track)
        if (probed.directUrl.startsWith("http")) return probed

        val payload = """{"ids":"[${track.id}]","level":"$LEVEL","encodeType":"mp3"}"""
        val resp = http.postForm(BASE + URL_PATH, NeteaseCrypto.weapiBody(payload), baseHeaders)
        if (!resp.isOk) return track.copy(probeState = ProbeState.NO_LINK)
        val link = runCatching {
            val root = json.parseToJsonElement(resp.bodyText).jsonObject
            val data = root["data"] as? JsonArray ?: return@runCatching ""
            data.firstNotNullOfOrNull { elem ->
                val d = elem as? JsonObject ?: return@firstNotNullOfOrNull null
                if (d["id"]?.jsonPrimitive?.longOrNull?.toString() == track.id) {
                    d["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("http") }
                } else null
            }.orEmpty()
        }.getOrDefault("")
        return if (link.isNotEmpty()) {
            track.copy(directUrl = link, ext = track.ext.ifBlank { "mp3" }, probeState = ProbeState.READY)
        } else {
            track.copy(probeState = ProbeState.NO_LINK)
        }
    }

    override fun findAlbumId(http: EngineHttpClient, albumName: String, artistName: String): String {
        val cleanAlbum = albumName.trim()
        if (cleanAlbum.isEmpty() || cleanAlbum == "单曲合集") return ""
        val q = listOf(cleanAlbum, artistName.trim()).filter { it.isNotBlank() }.joinToString(" ")
        val payload = buildJsonObject {
            put("s", q)
            put("type", "10")
            put("limit", "8")
            put("offset", "0")
        }.toString()
        val resp = http.postForm(BASE + SEARCH_PATH, NeteaseCrypto.weapiBody(payload), baseHeaders)
        if (!resp.isOk) return ""
        return runCatching {
            val root = json.parseToJsonElement(resp.bodyText).jsonObject
            if (root["code"]?.jsonPrimitive?.intOrNull != 200) return ""
            val albums = (root["result"] as? JsonObject)?.get("albums") as? JsonArray ?: return ""
            for (elem in albums) {
                val a = elem as? JsonObject ?: continue
                val id = a["id"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0L }?.toString() ?: continue
                val name = a["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val artist = (a["artist"] as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
                if (!TrackMatchScorer.similarTitle(name, cleanAlbum)) continue
                if (artistName.isNotBlank() && artist.isNotBlank() && !TrackMatchScorer.artistMatch(artist, artistName)) continue
                return id
            }
            ""
        }.getOrDefault("")
    }

    override fun fetchAlbumTracks(
        http: EngineHttpClient,
        albumId: String,
        albumNameHint: String,
        artistHint: String
    ): List<SongTrack> {
        val aid = albumId.trim()
        if (aid.isEmpty()) return emptyList()
        val resp = http.get("$BASE/api/v1/album/$aid", baseHeaders)
        if (!resp.isOk) return emptyList()
        val tracks = mutableListOf<SongTrack>()
        val ids = mutableListOf<String>()
        runCatching {
            val root = json.parseToJsonElement(resp.bodyText).jsonObject
            val albObj = root["album"] as? JsonObject
            val albName = albObj?.get("name")?.jsonPrimitive?.contentOrNull?.ifBlank { albumNameHint } ?: albumNameHint
            val year = albObj?.get("publishTime")?.jsonPrimitive?.longOrNull?.takeIf { it > 0 }?.let {
                java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.of("Asia/Shanghai")).year
            } ?: 0
            val albPic = coverWithSize(albObj?.get("picUrl")?.jsonPrimitive?.contentOrNull.orEmpty(), 500)
            val songs = root["songs"] as? JsonArray ?: return emptyList()
            for (elem in songs) {
                val s = elem as? JsonObject ?: continue
                val sid = s["id"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0L }?.toString() ?: continue
                val title = s["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (title.isBlank()) continue
                val artist = ((s["ar"] as? JsonArray) ?: (s["artists"] as? JsonArray))
                    ?.mapNotNull { (it as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull }
                    ?.filter { it.isNotBlank() }
                    ?.joinToString("/")
                    .orEmpty()
                    .ifBlank { artistHint }
                val alObj = (s["al"] as? JsonObject) ?: (s["album"] as? JsonObject)
                val songPic = coverWithSize(alObj?.get("picUrl")?.jsonPrimitive?.contentOrNull.orEmpty(), 500)
                    .ifBlank { albPic }
                val durMs = s["dt"]?.jsonPrimitive?.longOrNull ?: s["duration"]?.jsonPrimitive?.longOrNull ?: 0L
                tracks += SongTrack(
                    id = sid,
                    name = title,
                    artist = artist,
                    album = alObj?.get("name")?.jsonPrimitive?.contentOrNull?.ifBlank { albName } ?: albName,
                    albumId = aid,
                    releaseYear = year,
                    trackNumber = s["no"]?.jsonPrimitive?.intOrNull ?: 0,
                    discNumber = s["cd"]?.jsonPrimitive?.contentOrNull?.removePrefix("CD")?.trim()?.toIntOrNull() ?: 0,
                    durationSec = (durMs / 1000L).toInt(),
                    source = SourceId.NETEASE,
                    coverUrl = songPic,
                    probeState = ProbeState.PROBING
                )
                ids += sid
            }
        }
        if (tracks.isEmpty()) return emptyList()
        val sizes = batchSizes(http, ids)
        return tracks.map { t ->
            val sz = sizes[t.id] ?: 0L
            t.copy(
                ext = if (sz > 0L) "mp3" else "",
                sizeBytes = sz,
                probeState = ProbeState.PROBING
            )
        }
    }

    override fun fetchCoverUrl(http: EngineHttpClient, track: SongTrack): String {
        if (track.coverUrl.isNotBlank()) return track.coverUrl
        return batchCovers(http, listOf(track.id))[track.id].orEmpty()
    }
}
