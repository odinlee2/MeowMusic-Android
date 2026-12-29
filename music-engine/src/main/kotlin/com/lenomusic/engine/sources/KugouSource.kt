package com.lenomusic.engine.sources

import com.lenomusic.engine.crypto.QqCrypto
import com.lenomusic.engine.matching.TrackMatchScorer
import com.lenomusic.engine.model.ProbeState
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.SourceId
import com.lenomusic.engine.net.EngineHttpClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Port of LenoMusic's kugou_core.leno (mobile 3-tier + WebFilter Res master upgrade + cover + CDN key).
 */
object KugouSource : MusicSourceAdapter {
    override val sourceId: SourceId = SourceId.KUGOU

    private const val SEARCH_API = "https://mobilecdn.kugou.com/api/v3/search/song?"
    private const val WEB_SEARCH_API = "https://songsearch.kugou.com/song_search_v2?"
    private const val CDN_API = "https://trackercdn.kugou.com/i/v2/"

    private val json = Json { ignoreUnknownKeys = true }

    fun cdnKey(hash: String): String = QqCrypto.md5Hex(hash + "kgcloudv2")

    fun cdnUrl(hash: String): String =
        "$CDN_API?cdnBackup=1&behavior=download&pid=1&cmd=21&appid=1001&hash=$hash&key=${cdnKey(hash)}"

    private fun tierOk(s: JsonObject, hashKey: String, sizeKey: String, payKey: String, priceKey: String, privKey: String): Boolean {
        if (s[hashKey]?.jsonPrimitive?.contentOrNull.isNullOrBlank()) return false
        if ((s[sizeKey]?.jsonPrimitive?.longOrNull ?: 0L) <= 0L) return false
        if ((s[payKey]?.jsonPrimitive?.intOrNull ?: 0) != 0) return false
        if ((s[priceKey]?.jsonPrimitive?.intOrNull ?: 0) != 0) return false
        if ((s[privKey]?.jsonPrimitive?.intOrNull ?: 0) != 0) return false
        return true
    }

    override fun search(http: EngineHttpClient, keyword: String, limit: Int): List<SongTrack> {
        val q = EngineHttpClient.buildQuery(
            mapOf(
                "format" to "json",
                "keyword" to keyword,
                "page" to "1",
                "pagesize" to limit.toString(),
                "showtype" to "1"
            )
        )
        val resp = http.get(SEARCH_API + q)
        if (!resp.isOk) return emptyList()

        val rows = mutableListOf<SongTrack>()
        runCatching {
            val root = json.parseToJsonElement(resp.bodyText).jsonObject
            val info = (root["data"] as? JsonObject)?.get("info") as? JsonArray ?: return emptyList()
            for (elem in info) {
                val s = elem as? JsonObject ?: continue
                val h128 = s["hash"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (h128.isBlank()) continue
                var id = h128
                var ext = ""
                var sizeBytes = 0L
                when {
                    tierOk(s, "sqhash", "sqfilesize", "pay_type_sq", "price_sq", "sqprivilege") -> {
                        id = s["sqhash"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        ext = "flac"
                        sizeBytes = s["sqfilesize"]?.jsonPrimitive?.longOrNull ?: 0L
                    }
                    tierOk(s, "320hash", "320filesize", "pay_type_320", "price_320", "320privilege") -> {
                        id = s["320hash"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        ext = "mp3"
                        sizeBytes = s["320filesize"]?.jsonPrimitive?.longOrNull ?: 0L
                    }
                    tierOk(s, "hash", "filesize", "pay_type", "price", "privilege") -> {
                        id = h128
                        ext = "mp3"
                        sizeBytes = s["filesize"]?.jsonPrimitive?.longOrNull ?: 0L
                    }
                }
                rows += SongTrack(
                    id = id,
                    name = s["songname"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    artist = s["singername"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    album = s["album_name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    albumId = s["album_id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    durationSec = s["duration"]?.jsonPrimitive?.intOrNull ?: 0,
                    ext = ext,
                    sizeBytes = sizeBytes,
                    source = SourceId.KUGOU,
                    probeState = if (ext.isNotBlank() && sizeBytes > 0L) ProbeState.READY else ProbeState.PROBING
                )
            }
        }
        if (rows.isEmpty()) return rows

        val wq = EngineHttpClient.buildQuery(
            mapOf(
                "format" to "json",
                "keyword" to keyword,
                "platform" to "WebFilter",
                "page" to "1",
                "pagesize" to limit.toString()
            )
        )
        val wResp = http.get(WEB_SEARCH_API + wq)
        if (!wResp.isOk) return rows

        val resMap = parseWebRes(wResp.bodyText)
        val imgMap = parseWebImages(wResp.bodyText)
        return mergeWebMetadata(rows, resMap, imgMap)
    }

    fun parseWebRes(body: String): Map<String, Pair<String, Long>> {
        val out = mutableMapOf<String, Pair<String, Long>>()
        runCatching {
            val root = json.parseToJsonElement(body).jsonObject
            val lists = (root["data"] as? JsonObject)?.get("lists") as? JsonArray ?: return out
            for (elem in lists) {
                val s = elem as? JsonObject ?: continue
                val resHash = s["ResFileHash"]?.jsonPrimitive?.contentOrNull.orEmpty().uppercase()
                val resSize = s["ResFileSize"]?.jsonPrimitive?.longOrNull ?: 0L
                if (resHash.isBlank() || resSize <= 0L) continue
                listOf("FileHash", "HQFileHash", "SQFileHash").forEach { key ->
                    val h = s[key]?.jsonPrimitive?.contentOrNull.orEmpty().uppercase()
                    if (h.isNotBlank()) out[h] = resHash to resSize
                }
            }
        }
        return out
    }

    fun parseWebImages(body: String): Map<String, String> {
        val out = mutableMapOf<String, String>()
        runCatching {
            val root = json.parseToJsonElement(body).jsonObject
            val lists = (root["data"] as? JsonObject)?.get("lists") as? JsonArray ?: return out
            for (elem in lists) {
                val s = elem as? JsonObject ?: continue
                val img = s["Image"]?.jsonPrimitive?.contentOrNull?.ifBlank {
                    s["AlbumImage"]?.jsonPrimitive?.contentOrNull.orEmpty()
                }.orEmpty()
                if (!img.contains("imge.kugou.com/stdmusic")) continue
                val sized = img.replace("{size}", "480")
                listOf("FileHash", "HQFileHash", "SQFileHash", "ResFileHash").forEach { key ->
                    val h = s[key]?.jsonPrimitive?.contentOrNull.orEmpty().uppercase()
                    if (h.isNotBlank()) out[h] = sized
                }
            }
        }
        return out
    }

    fun mergeWebMetadata(
        tracks: List<SongTrack>,
        resMap: Map<String, Pair<String, Long>>,
        imgMap: Map<String, String>
    ): List<SongTrack> {
        return tracks.map { t ->
            var cur = t
            val key = cur.id.uppercase()
            if (cur.ext.isNotBlank() && cur.sizeBytes > 0L) {
                val res = resMap[key]
                if (res != null && res.second > cur.sizeBytes) {
                    cur = cur.copy(
                        id = res.first,
                        ext = "flac",
                        sizeBytes = res.second,
                        directUrl = ""
                    )
                }
            }
            val cov = imgMap[cur.id.uppercase()] ?: imgMap[key]
            if (!cov.isNullOrBlank()) {
                cur = cur.copy(coverUrl = cov)
            }
            cur
        }
    }

    override fun probeTrack(http: EngineHttpClient, track: SongTrack): SongTrack {
        if (track.ext.isNotBlank() && track.sizeBytes > 0L) {
            return track.copy(probeState = ProbeState.READY)
        }
        val tp = ThirdPartyResolver.resolve(http, SourceId.KUGOU, track.id)
        return if (tp != null && tp.url.startsWith("http") && tp.ext.isNotBlank() && tp.sizeBytes > 0L) {
            track.copy(
                directUrl = tp.url,
                ext = tp.ext,
                sizeBytes = tp.sizeBytes,
                probeState = ProbeState.READY
            )
        } else {
            track.copy(probeState = ProbeState.NO_LINK)
        }
    }

    override fun resolveDirectUrl(http: EngineHttpClient, track: SongTrack): SongTrack {
        if (track.directUrl.startsWith("http")) return track.copy(probeState = ProbeState.READY)
        val resp = http.get(cdnUrl(track.id))
        if (resp.isOk) {
            val link = runCatching {
                val root = json.parseToJsonElement(resp.bodyText).jsonObject
                if (root["status"]?.jsonPrimitive?.intOrNull != 1) return@runCatching ""
                val urls = root["mp3Url"] as? JsonArray ?: return@runCatching ""
                urls.firstNotNullOfOrNull { it.jsonPrimitive.contentOrNull?.takeIf { u -> u.startsWith("http") } }.orEmpty()
            }.getOrDefault("")
            if (link.isNotEmpty()) {
                return track.copy(directUrl = link, probeState = ProbeState.READY)
            }
        }
        val tp = ThirdPartyResolver.resolve(http, SourceId.KUGOU, track.id)
        return if (tp != null && tp.url.startsWith("http")) {
            track.copy(
                directUrl = tp.url,
                ext = tp.ext.ifBlank { track.ext },
                sizeBytes = if (tp.sizeBytes > 0L) tp.sizeBytes else track.sizeBytes,
                probeState = ProbeState.READY
            )
        } else {
            track.copy(probeState = ProbeState.NO_LINK)
        }
    }

    override fun findAlbumId(http: EngineHttpClient, albumName: String, artistName: String): String {
        val cleanAlbum = albumName.trim()
        if (cleanAlbum.isEmpty() || cleanAlbum == "单曲合集") return ""
        val kw = listOf(cleanAlbum, artistName.trim()).filter { it.isNotBlank() }.joinToString(" ")
        val q = EngineHttpClient.buildQuery(
            mapOf("format" to "json", "keyword" to kw, "page" to "1", "pagesize" to "8")
        )
        val resp = http.get("https://mobilecdn.kugou.com/api/v3/search/album?$q")
        if (!resp.isOk) return ""
        return runCatching {
            val root = json.parseToJsonElement(resp.bodyText).jsonObject
            val list = (root["data"] as? JsonObject)?.get("info") as? JsonArray ?: return ""
            for (elem in list) {
                val a = elem as? JsonObject ?: continue
                val id = a["albumid"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0L }?.toString() ?: continue
                val name = a["albumname"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val singer = a["singername"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val count = a["songcount"]?.jsonPrimitive?.intOrNull ?: 0
                if (count > 80) continue // avoid massive DJ / compilation dumps
                if (!TrackMatchScorer.similarTitle(name, cleanAlbum)) continue
                if (artistName.isNotBlank() && singer.isNotBlank() && !TrackMatchScorer.artistMatch(singer, artistName)) continue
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
        if (aid.isEmpty() || aid == "0") return emptyList()
        val resp = http.get("https://mobilecdn.kugou.com/api/v3/album/song?albumid=$aid&page=1&pagesize=100&format=json")
        if (!resp.isOk) return emptyList()
        val rows = mutableListOf<SongTrack>()
        runCatching {
            val root = json.parseToJsonElement(resp.bodyText).jsonObject
            val info = (root["data"] as? JsonObject)?.get("info") as? JsonArray ?: return emptyList()
            for (elem in info) {
                val s = elem as? JsonObject ?: continue
                val h128 = s["hash"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (h128.isBlank()) continue
                var id = h128
                var ext = ""
                var sizeBytes = 0L
                when {
                    tierOk(s, "sqhash", "sqfilesize", "pay_type_sq", "price_sq", "sqprivilege") -> {
                        id = s["sqhash"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        ext = "flac"
                        sizeBytes = s["sqfilesize"]?.jsonPrimitive?.longOrNull ?: 0L
                    }
                    tierOk(s, "320hash", "320filesize", "pay_type_320", "price_320", "320privilege") -> {
                        id = s["320hash"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        ext = "mp3"
                        sizeBytes = s["320filesize"]?.jsonPrimitive?.longOrNull ?: 0L
                    }
                    tierOk(s, "hash", "filesize", "pay_type", "price", "privilege") -> {
                        id = h128
                        ext = "mp3"
                        sizeBytes = s["filesize"]?.jsonPrimitive?.longOrNull ?: 0L
                    }
                }
                val filename = s["filename"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val sep = filename.indexOf(" - ")
                val parsedArtist = if (sep > 0) filename.substring(0, sep).trim() else artistHint
                val parsedTitle = if (sep > 0) filename.substring(sep + 3).trim() else filename.trim()
                if (parsedTitle.isBlank()) continue
                rows += SongTrack(
                    id = id,
                    name = parsedTitle,
                    artist = parsedArtist.ifBlank { artistHint },
                    album = albumNameHint,
                    albumId = aid,
                    durationSec = s["duration"]?.jsonPrimitive?.intOrNull ?: 0,
                    ext = ext,
                    sizeBytes = sizeBytes,
                    source = SourceId.KUGOU,
                    probeState = if (ext.isNotBlank() && sizeBytes > 0L) ProbeState.READY else ProbeState.PROBING
                )
            }
        }
        return rows
    }

    override fun fetchCoverUrl(http: EngineHttpClient, track: SongTrack): String {
        if (track.coverUrl.isNotBlank()) return track.coverUrl
        val resp = http.get("http://m.kugou.com/app/i/getSongInfo.php?cmd=playInfo&hash=${track.id}")
        if (!resp.isOk) return ""
        return runCatching {
            val root = json.parseToJsonElement(resp.bodyText).jsonObject
            val img = root["album_img"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (img.contains("imge.kugou.com/stdmusic")) img.replace("{size}", "480") else ""
        }.getOrDefault("")
    }
}
