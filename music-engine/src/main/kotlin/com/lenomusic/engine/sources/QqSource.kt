package com.lenomusic.engine.sources

import com.lenomusic.engine.crypto.QqCrypto
import com.lenomusic.engine.model.FormatUtils
import com.lenomusic.engine.model.TrackClassifier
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
import java.security.SecureRandom
import java.time.Instant
import java.util.concurrent.atomic.AtomicReference

/**
 * Port of LenoMusic's qq_core.leno (QIMEI36 + musicu.fcg + Vkeys V2 rate-limit fallback + 3-tier link resolution).
 */
object QqSource : MusicSourceAdapter {
    override val sourceId: SourceId = SourceId.QQ

    private val API get() = SourceConfig.current["qq.API"]
    private const val MOD_SEARCH = "music.search.SearchCgiService"
    private const val METH_SEARCH = "DoSearchForQQMusicMobile"
    private const val MOD_VKEY = "music.vkey.GetVkey"
    private const val METH_VKEY = "UrlGetVkey"
    private val CV get() = SourceConfig.current["qq.CV"]
    private const val UID = "3931641530"
    private const val GUID = "1000000000"

    private val cachedQ36 = AtomicReference("")
    private val random = SecureRandom()
    private val json = Json { ignoreUnknownKeys = true }

    private val baseHeaders = mapOf(
        "Referer" to "https://y.qq.com/",
        "Origin" to "https://y.qq.com"
    )

    override fun downloadHeaders(): Map<String, String> = baseHeaders

    private val TIERS = listOf(
        Triple("F000", "flac", "size_flac"),
        Triple("A000", "ape", "size_ape"),
        Triple("M800", "mp3", "size_320mp3"),
        Triple("O600", "ogg", "size_192ogg"),
        Triple("M500", "mp3", "size_128mp3")
    )

    fun parseCompositeId(songId: String): Pair<String, String> {
        val idx = songId.indexOf('#')
        if (idx < 0) return songId to "M500"
        val mid = songId.substring(0, idx)
        val prefix = songId.substring(idx + 1).ifBlank { "M500" }
        return mid to prefix
    }

    fun songMidOf(songId: String): String = parseCompositeId(songId).first

    fun coverFromAlbumMid(albumMid: String): String {
        val m = albumMid.trim()
        if (m.isEmpty()) return ""
        return "https://y.gtimg.cn/music/photo_new/T002R500x500M000$m.jpg"
    }

    private fun extFromPrefix(prefix: String): String = when (prefix) {
        "F000" -> "flac"
        "A000" -> "ape"
        "O600" -> "ogg"
        else -> "mp3"
    }

    private fun getQ36(http: EngineHttpClient, forceRefresh: Boolean = false): String {
        if (!forceRefresh) {
            val existing = cachedQ36.get()
            if (existing.isNotEmpty()) return existing
        }
        val reg = QqCrypto.registerQimei(http).ifBlank { QqCrypto.FALLBACK_Q36 }
        cachedQ36.set(reg)
        return reg
    }

    private fun searchId(): String {
        val t = (1 + random.nextInt(20)).toLong() * 18_014_398_509_481_984L
        val n = random.nextInt(4_194_304).toLong() * 4_294_967_296L
        val r = Instant.now().epochSecond % 86400L
        return (t + n + r).toString()
    }

    private fun commJson(ct: String, q36: String): String =
        """{"ct":$ct,"cv":$CV,"v":$CV,"QIMEI36":"$q36","tmeAppID":"qqmusic","format":"json","inCharset":"-utf-8","outCharset":"-utf-8","uid":"$UID"}"""

    private fun searchOnce(http: EngineHttpClient, keyword: String, limit: Int): Pair<List<SongTrack>, Int> {
        val param = buildJsonObject {
            put("searchid", searchId())
            put("query", keyword)
            put("search_type", 0)
            put("num_per_page", limit)
            put("page_num", 1)
            put("highlight", 1)
            put("grp", 1)
        }.toString()
        val body = """{"comm":${commJson("11", getQ36(http))},"$MOD_SEARCH.$METH_SEARCH":{"module":"$MOD_SEARCH","method":"$METH_SEARCH","param":$param}}"""
        val resp = http.postJson(API, body, baseHeaders)
        if (!resp.isOk) return emptyList<SongTrack>() to -1

        val out = mutableListOf<SongTrack>()
        var lastCode = 0
        runCatching {
            val root = json.parseToJsonElement(resp.bodyText).jsonObject
            val mod = root["$MOD_SEARCH.$METH_SEARCH"] as? JsonObject ?: return out to -1
            val modCode = mod["code"]?.jsonPrimitive?.intOrNull ?: 0
            val data = mod["data"] as? JsonObject ?: return out to (if (modCode != 0) modCode else -1)
            val dataCode = data["code"]?.jsonPrimitive?.intOrNull ?: 0
            lastCode = if (modCode != 0) modCode else dataCode
            if (lastCode != 0) return out to lastCode
            val items = (data["body"] as? JsonObject)?.get("item_song") as? JsonArray ?: return out to 0
            for (elem in items) {
                val s = elem as? JsonObject ?: continue
                val mid = s["mid"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val fileObj = s["file"] as? JsonObject ?: continue
                if (mid.isBlank()) continue
                val payDown = (s["pay"] as? JsonObject)?.get("pay_down")?.jsonPrimitive?.intOrNull ?: 0
                val artist = (s["singer"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull }
                    ?.filter { it.isNotBlank() }
                    ?.joinToString("/")
                    .orEmpty()
                val albumObj = s["album"] as? JsonObject
                val album = albumObj?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
                val albumMid = listOf(albumObj?.get("mid"), albumObj?.get("albummid"), s["albummid"])
                    .firstNotNullOfOrNull { it?.jsonPrimitive?.contentOrNull?.takeIf { id -> id.isNotBlank() && id != "0" } }
                    .orEmpty()

                var prefix = ""
                var ext = ""
                var sizeBytes = 0L
                if (payDown == 0) {
                    for ((p, e, key) in TIERS) {
                        val sz = fileObj[key]?.jsonPrimitive?.longOrNull ?: 0L
                        if (sz > 0L) {
                            prefix = p
                            ext = e
                            sizeBytes = sz
                            break
                        }
                    }
                }
                out += SongTrack(
                    id = "$mid#$prefix",
                    name = s["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    artist = artist,
                    album = album,
                    albumId = albumMid,
                    durationSec = s["interval"]?.jsonPrimitive?.intOrNull ?: 0,
                    ext = ext,
                    sizeBytes = sizeBytes,
                    source = SourceId.QQ,
                    coverUrl = coverFromAlbumMid(albumMid),
                    probeState = ProbeState.PROBING
                )
            }
        }
        return out to lastCode
    }

    override fun search(http: EngineHttpClient, keyword: String, limit: Int): List<SongTrack> {
        val (firstRows, code) = searchOnce(http, keyword, limit)
        if (firstRows.isNotEmpty()) return firstRows
        val vkeysRows = ThirdPartyResolver.vkeysSearchQq(http, keyword, limit)
        if (vkeysRows.isNotEmpty()) return vkeysRows
        if (code == 2001) {
            getQ36(http, forceRefresh = true)
            val (retryRows, _) = searchOnce(http, keyword, limit)
            if (retryRows.isNotEmpty()) return retryRows
        }
        return emptyList()
    }

    private fun queryVkey(http: EngineHttpClient, mid: String, prefix: String): String {
        val filename = "$prefix$mid.${extFromPrefix(prefix)}"
        val param = """{"guid":"$GUID","songmid":["$mid"],"songtype":[0],"uin":"0","loginflag":1,"platform":"20","filename":["$filename"]}"""
        val body = """{"comm":${commJson("19", getQ36(http))},"$MOD_VKEY.$METH_VKEY":{"module":"$MOD_VKEY","method":"$METH_VKEY","param":$param}}"""
        val resp = http.postJson(API, body, baseHeaders)
        if (!resp.isOk) return ""
        return runCatching {
            val root = json.parseToJsonElement(resp.bodyText).jsonObject
            val d = (root["$MOD_VKEY.$METH_VKEY"] as? JsonObject)?.get("data") as? JsonObject ?: return ""
            val sip = (d["sip"] as? JsonArray)?.firstOrNull()?.jsonPrimitive?.contentOrNull.orEmpty()
            val purl = (d["midurlinfo"] as? JsonArray)
                ?.firstNotNullOfOrNull { (it as? JsonObject)?.get("purl")?.jsonPrimitive?.contentOrNull?.takeIf { p -> p.isNotBlank() } }
                .orEmpty()
            if (sip.isNotEmpty() && purl.isNotEmpty()) sip + purl else ""
        }.getOrDefault("")
    }

    private fun officialDirectUrl(http: EngineHttpClient, songId: String): String {
        val (mid, want) = parseCompositeId(songId)
        val first = queryVkey(http, mid, want)
        if (first.isNotEmpty()) return first
        for (fallback in listOf("M800", "M500")) {
            if (fallback == want) continue
            val link = queryVkey(http, mid, fallback)
            if (link.isNotEmpty()) return link
        }
        return ""
    }

    override fun probeTrack(http: EngineHttpClient, track: SongTrack): SongTrack =
        http.withProbeBudget(12_000) { probeOnce(http, track) }

    private fun probeOnce(http: EngineHttpClient, track: SongTrack, allowUnknownSize: Boolean = false): SongTrack {
        val mid = songMidOf(track.id)
        // 1. Third-party aggregator (lossless first)
        val tp = http.withProbeBudget(4_000) { ThirdPartyResolver.resolve(http, SourceId.QQ, mid) }
        if (tp != null && tp.url.startsWith("http") && tp.ext.isNotBlank()) {
            val sz = if (tp.sizeBytes > 0L) tp.sizeBytes else if (track.ext == tp.ext) track.sizeBytes else 0L
            if (sz > 0L) {
                return track.copy(
                    directUrl = tp.url,
                    ext = tp.ext,
                    sizeBytes = sz,
                    probeState = ProbeState.READY
                )
            }
        }
        // 2. Official vkey + HEAD size
        val official = officialDirectUrl(http, track.id)
        if (official.startsWith("http")) {
            val payload = ThirdPartyResolver.buildPayload(http, official, 0L)
            if (payload.sizeBytes > 0L || allowUnknownSize) {
                return track.copy(
                    directUrl = payload.url,
                    ext = payload.ext.ifBlank { FormatUtils.extFromUrl(official).ifBlank { "mp3" } },
                    sizeBytes = payload.sizeBytes,
                    probeState = ProbeState.READY
                )
            }
        }
        // 3. Vkeys V2 choose fallback
        val word = listOf(track.name, track.artist).filter { it.isNotBlank() }.joinToString(" ")
        if (word.isNotBlank()) {
            val chosen = ThirdPartyResolver.vkeysChooseQq(http, word, mid)
            if (chosen != null && chosen.sizeBytes > 0L) {
                return track.copy(
                    directUrl = chosen.url,
                    ext = chosen.ext.ifBlank { "mp3" },
                    sizeBytes = chosen.sizeBytes,
                    probeState = ProbeState.READY
                )
            }
        }
        // File sizes in the catalogue are metadata, not evidence of a usable URL.
        return track.copy(directUrl = "", probeState = ProbeState.NO_LINK)
    }

    override fun findAlbumId(http: EngineHttpClient, albumName: String, artistName: String): String {
        if (albumName.isBlank() || artistName.isBlank()) return ""
        val rows = http.withProbeBudget(6_000) { searchOnce(http, "$artistName $albumName", 20).first }
        return matchingAlbumId(rows, albumName, artistName)
    }

    internal fun matchingAlbumId(rows: List<SongTrack>, albumName: String, artistName: String): String {
        val title = TrackClassifier.normalizeAlbumKeyTitle(albumName)
        val artist = TrackClassifier.splitArtists(artistName).first()
        return rows.filter {
            it.albumId.isNotBlank() && it.albumId != "0" &&
                TrackClassifier.normalizeAlbumKeyTitle(it.album) == title &&
                TrackClassifier.splitArtists(it.artist).any { name -> name.equals(artist, ignoreCase = true) }
        }.groupingBy { it.albumId }.eachCount().maxByOrNull { it.value }?.key.orEmpty()
    }

    override fun fetchAlbumTracks(
        http: EngineHttpClient,
        albumId: String,
        albumNameHint: String,
        artistHint: String
    ): List<SongTrack> {
        val mid = albumId.trim()
        if (mid.isEmpty()) return emptyList()
        val url = "https://c.y.qq.com/v8/fcg-bin/fcg_v8_album_info_cp.fcg?albummid=${EngineHttpClient.urlEncode(mid)}&format=json&inCharset=utf8&outCharset=utf-8"
        val resp = http.get(url, baseHeaders)
        if (!resp.isOk) return emptyList()
        return parseAlbumInfoBody(resp.bodyText, mid, albumNameHint, artistHint)
    }

    fun parseAlbumInfoBody(
        body: String,
        albumMidFallback: String = "",
        albumNameHint: String = "",
        artistHint: String = ""
    ): List<SongTrack> {
        val out = mutableListOf<SongTrack>()
        runCatching {
            val root = json.parseToJsonElement(body).jsonObject
            if (root["code"]?.jsonPrimitive?.intOrNull != 0) return out
            val data = root["data"] as? JsonObject ?: return out
            val albumName = data["name"]?.jsonPrimitive?.contentOrNull?.ifBlank { albumNameHint } ?: albumNameHint
            val aMid = data["mid"]?.jsonPrimitive?.contentOrNull?.ifBlank { albumMidFallback } ?: albumMidFallback
            val cover = coverFromAlbumMid(aMid)
            val list = data["list"] as? JsonArray ?: return out
            val albumTiers = listOf(
                Triple("F000", "flac", "sizeflac"),
                Triple("A000", "ape", "sizeape"),
                Triple("M800", "mp3", "size320"),
                Triple("O600", "ogg", "sizeogg"),
                Triple("M500", "mp3", "size128")
            )
            for (elem in list) {
                val s = elem as? JsonObject ?: continue
                val songMid = s["songmid"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val songName = s["songname"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (songMid.isBlank() || songName.isBlank()) continue
                val artist = (s["singer"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull }
                    ?.filter { it.isNotBlank() }
                    ?.joinToString("/")
                    .orEmpty()
                    .ifBlank { artistHint }
                val payDown = (s["pay"] as? JsonObject)?.get("paydownload")?.jsonPrimitive?.intOrNull ?: 0
                var prefix = ""
                var ext = ""
                var sizeBytes = 0L
                if (payDown == 0) {
                    for ((p, e, key) in albumTiers) {
                        val sz = s[key]?.jsonPrimitive?.longOrNull ?: 0L
                        if (sz > 0L) {
                            prefix = p
                            ext = e
                            sizeBytes = sz
                            break
                        }
                    }
                }
                out += SongTrack(
                    id = "$songMid#$prefix",
                    name = songName,
                    artist = artist,
                    album = s["albumname"]?.jsonPrimitive?.contentOrNull?.ifBlank { albumName } ?: albumName,
                    albumId = aMid,
                    releaseYear = data["aDate"]?.jsonPrimitive?.contentOrNull?.take(4)?.toIntOrNull() ?: 0,
                    discNumber = s["index_cd"]?.jsonPrimitive?.intOrNull ?: 0,
                    trackNumber = s["index_album"]?.jsonPrimitive?.intOrNull ?: 0,
                    durationSec = s["interval"]?.jsonPrimitive?.intOrNull ?: 0,
                    ext = ext,
                    sizeBytes = sizeBytes,
                    source = SourceId.QQ,
                    coverUrl = cover,
                    probeState = ProbeState.PROBING
                )
            }
        }
        return out
    }

    override fun resolveDirectUrl(http: EngineHttpClient, track: SongTrack): SongTrack {
        if (track.directUrl.startsWith("http")) return track.copy(probeState = ProbeState.READY)
        return http.withProbeBudget(12_000) { probeOnce(http, track, allowUnknownSize = true) }
    }
}
