package com.lenomusic.engine.sources

import com.lenomusic.engine.crypto.KuwoDes
import com.lenomusic.engine.matching.TrackMatchScorer
import com.lenomusic.engine.model.FormatUtils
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

/**
 * Port of LenoMusic's kuwo_core.leno:
 * - Official searchMusicBykeyWord + resilient MINFO size parser
 * - Signed nmobi + 4 client channels + legacy DES mobi.s + nxinxz/haitangw fallback
 * - Real audio header + minimum size (128KB) & known trial preview size (252992 / 208879) filter
 */
object KuwoSource : MusicSourceAdapter {
    override val sourceId: SourceId = SourceId.KUWO

    private const val SEARCH_BASE = "http://www.kuwo.cn/search/searchMusicBykeyWord?"
    private const val SIGNED_URL = "http://nmobi.kuwo.cn/mobi.s?f=web&type=convert_url_with_sign"
    private const val OFFICIAL_UA = "okhttp/3.10.0"
    private const val MIN_AUDIO_BYTES = 131_072L

    private val SIGNED_SOURCES = listOf(
        "kwplayerhd_ar_4.3.0.8_tianbao_T1A_qirui.apk",
        "kwplayercar_ar_6.0.0.9_B_jiakong_vh.apk",
        "kwplayercar_ar_6.0.1.0_apk_keluze.apk",
        "kwplayer_ar_4.4.2.7_B_nuoweida_vh.apk"
    )

    private val json = Json { ignoreUnknownKeys = true }

    fun isTrialPreviewSize(size: Long): Boolean = size == 252_992L || size == 208_879L

    fun coverFromShort(shot: String): String {
        var s = shot.trim()
        if (s.isEmpty()) return ""
        if (s.startsWith("120/")) s = "500/" + s.removePrefix("120/")
        if (s.startsWith("http://", true) || s.startsWith("https://", true)) return s
        return "https://img2.kuwo.cn/star/albumcover/$s"
    }

    private fun fieldOf(level: String, key: String): String {
        val needle = "$key:"
        val idx = level.indexOf(needle)
        if (idx < 0) return ""
        val tail = level.substring(idx + needle.length)
        return tail.substringBefore(',').substringBefore(';').trim()
    }

    fun parseMinfoBest(minfo: String): Pair<String, Long> {
        var bestSize = -1L
        var bestExt = ""
        for (level in minfo.split(';')) {
            val sz = FormatUtils.parseSizeString(fieldOf(level, "size"))
            if (sz > bestSize) {
                bestSize = sz
                bestExt = fieldOf(level, "format").lowercase()
            }
        }
        return if (bestSize > 0L) bestExt to bestSize else "" to 0L
    }

    fun parseSearchBody(body: String): List<SongTrack> {
        val out = mutableListOf<SongTrack>()
        runCatching {
            val root = json.parseToJsonElement(body).jsonObject
            val items = root["abslist"] as? JsonArray ?: return out
            for (elem in items) {
                val d = elem as? JsonObject ?: continue
                runCatching {
                    val id = d["MUSICRID"]?.jsonPrimitive?.contentOrNull.orEmpty().removePrefix("MUSIC_")
                    if (id.isBlank()) return@runCatching
                    val (ext, sizeBytes) = parseMinfoBest(d["MINFO"]?.jsonPrimitive?.contentOrNull.orEmpty())
                    val track = SongTrack(
                        id = id,
                        name = d["SONGNAME"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        artist = d["ARTIST"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        album = d["ALBUM"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        albumId = d["ALBUMID"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        durationSec = d["DURATION"]?.jsonPrimitive?.intOrNull ?: 0,
                        ext = ext,
                        sizeBytes = sizeBytes,
                        source = SourceId.KUWO,
                        coverUrl = coverFromShort(d["web_albumpic_short"]?.jsonPrimitive?.contentOrNull.orEmpty()),
                        probeState = if (sizeBytes > 0L && ext.isNotBlank()) ProbeState.READY else ProbeState.NO_LINK
                    )
                    out += track
                }
            }
        }
        return out
    }

    override fun search(http: EngineHttpClient, keyword: String, limit: Int): List<SongTrack> {
        val query = EngineHttpClient.buildQuery(
            mapOf(
                "vipver" to "1",
                "client" to "kt",
                "ft" to "music",
                "cluster" to "0",
                "strategy" to "2012",
                "encoding" to "utf8",
                "rformat" to "json",
                "mobi" to "1",
                "issubtitle" to "1",
                "show_copyright_off" to "1",
                "pn" to "0",
                "rn" to limit.toString(),
                "all" to keyword
            )
        )
        val resp = http.get(SEARCH_BASE + query)
        if (!resp.isOk) return emptyList()
        return parseSearchBody(resp.bodyText)
    }

    private fun probeLinkWithSize(http: EngineHttpClient, link: String, wantFlac: Boolean): Long {
        val ext = FormatUtils.extFromUrl(link)
        if (link.isBlank() || ext.isEmpty()) return -1L
        if (wantFlac && ext != "flac") return -1L
        val resp = http.get(link, headers = mapOf("Range" to "bytes=0-63"))
        if (!resp.isOk) return -1L
        val total = if (resp.code == 206) {
            FormatUtils.parseContentRangeTotal(resp.header("content-range"))
        } else {
            resp.header("content-length").toLongOrNull() ?: resp.bodyBytes.size.toLong()
        }
        if (total > 0L && (total < MIN_AUDIO_BYTES || isTrialPreviewSize(total))) return -1L
        if (!FormatUtils.isAudioHeaderValid(resp.bodyBytes, wantFlac)) return -1L
        return if (total > 0L) total else 0L
    }

    private fun linkOk(http: EngineHttpClient, link: String, wantFlac: Boolean): Boolean =
        probeLinkWithSize(http, link, wantFlac) >= 0L

    private fun signedUrl(http: EngineHttpClient, songId: String, fmt: String): String {
        val br = when (fmt) {
            "flac", "2000kflac" -> "2000kflac"
            "mp3128", "128kmp3" -> "128kmp3"
            else -> "320kmp3"
        }
        val wantFlac = fmt == "flac" || fmt == "2000kflac"
        for (channel in SIGNED_SOURCES) {
            val url = "$SIGNED_URL&br=$br&rid=$songId&source=$channel&user=0"
            val resp = http.get(url, headers = mapOf("Accept" to "*/*"))
            if (!resp.isOk) continue
            val link = runCatching {
                val root = json.parseToJsonElement(resp.bodyText).jsonObject
                if (root["code"]?.jsonPrimitive?.intOrNull != 200) return@runCatching ""
                val data = root["data"] as? JsonObject ?: return@runCatching ""
                val cand = data["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val rfmt = data["format"]?.jsonPrimitive?.contentOrNull.orEmpty().lowercase()
                val bitrate = data["bitrate"]?.jsonPrimitive?.intOrNull ?: 0
                if (!cand.startsWith("http")) return@runCatching ""
                if (wantFlac && rfmt != "flac") return@runCatching ""
                if (!FormatUtils.isPlayableFormat(rfmt)) return@runCatching ""
                if (bitrate <= 1) return@runCatching ""
                if (!linkOk(http, cand, wantFlac)) return@runCatching ""
                cand
            }.getOrDefault("")
            if (link.isNotEmpty()) return link
        }
        return ""
    }

    private fun legacyUrl(http: EngineHttpClient, songId: String, fmt: String): String {
        val query = "user=0&corp=kuwo&source=kwplayer_ar_5.1.0.0_B_jiakong_vh.apk&p2p=1&type=convert_url2&sig=0&format=$fmt&rid=$songId"
        val wantFlac = fmt == "flac" || fmt == "2000kflac"
        val resp = http.get(
            url = "http://mobi.kuwo.cn/mobi.s?f=kuwo&q=${KuwoDes.encryptQuery(query)}",
            headers = mapOf("User-Agent" to OFFICIAL_UA)
        )
        if (!resp.isOk) return ""
        val link = resp.bodyText.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("url=") }
            ?.removePrefix("url=")
            ?.substringBefore('$')
            ?.substringBefore(' ')
            ?.trim()
            .orEmpty()
        if (!link.startsWith("http")) return ""
        return if (linkOk(http, link, wantFlac)) link else ""
    }

    private fun thirdPartyUrl(http: EngineHttpClient, songId: String): String {
        val apis = listOf(
            "http://music.nxinxz.com/kw.php?id=$songId&level=lossless&type=json",
            "https://musicapi.haitangw.net/music/kw.php?id=$songId&level=lossless&type=json"
        )
        for (api in apis) {
            val resp = http.get(api, headers = mapOf("Accept" to "*/*"))
            if (!resp.isOk) continue
            val link = runCatching {
                val root = json.parseToJsonElement(resp.bodyText).jsonObject
                (root["data"] as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull.orEmpty()
            }.getOrDefault("")
            if (link.startsWith("http") && linkOk(http, link, false)) return link
        }
        return ""
    }

    override fun probeTrack(http: EngineHttpClient, track: SongTrack): SongTrack {
        if (track.isDownloadable) return track
        val resolved = resolveDirectUrl(http, track)
        if (!resolved.directUrl.startsWith("http")) return track.copy(probeState = ProbeState.NO_LINK)
        val ext = resolved.ext.ifBlank { FormatUtils.extFromUrl(resolved.directUrl).ifBlank { "mp3" } }
        val size = if (resolved.sizeBytes > 0L) {
            resolved.sizeBytes
        } else {
            val probed = probeLinkWithSize(http, resolved.directUrl, ext == "flac")
            if (probed > 0L) probed else ThirdPartyResolver.remoteContentLength(http, resolved.directUrl)
        }
        return resolved.copy(
            ext = ext,
            sizeBytes = size,
            probeState = if (size > 0L) ProbeState.READY else ProbeState.NO_LINK
        )
    }

    override fun findAlbumId(http: EngineHttpClient, albumName: String, artistName: String): String {
        val cleanAlbum = albumName.trim()
        if (cleanAlbum.isEmpty() || cleanAlbum == "单曲合集") return ""
        val kw = listOf(cleanAlbum, artistName.trim()).filter { it.isNotBlank() }.joinToString(" ")
        val hits = search(http, kw, 10)
        val matched = hits.firstOrNull { t ->
            t.albumId.isNotBlank() &&
                t.albumId != "0" &&
                TrackMatchScorer.similarTitle(t.album, cleanAlbum) &&
                (artistName.isBlank() || t.artist.isBlank() || TrackMatchScorer.artistMatch(t.artist, artistName))
        }
        return matched?.albumId.orEmpty()
    }

    override fun fetchAlbumTracks(
        http: EngineHttpClient,
        albumId: String,
        albumNameHint: String,
        artistHint: String
    ): List<SongTrack> {
        val aid = albumId.trim()
        if (aid.isEmpty()) return emptyList()
        val resp = http.get(
            url = "http://wapi.kuwo.cn/api/www/album/albumInfo?albumId=$aid&pn=1&rn=100&httpsStatus=1",
            headers = mapOf(
                "Cookie" to "kw_token=hideme",
                "csrf" to "hideme",
                "Referer" to "https://www.kuwo.cn/"
            )
        )
        if (!resp.isOk) return emptyList()
        return parseAlbumInfoBody(resp.bodyText, aid, albumNameHint, artistHint)
    }

    fun parseAlbumInfoBody(
        body: String,
        albumIdFallback: String = "",
        albumNameHint: String = "",
        artistHint: String = ""
    ): List<SongTrack> {
        val out = mutableListOf<SongTrack>()
        runCatching {
            val root = json.parseToJsonElement(body).jsonObject
            if (root["code"]?.jsonPrimitive?.intOrNull != 200) return out
            val data = root["data"] as? JsonObject ?: return out
            val albumName = data["album"]?.jsonPrimitive?.contentOrNull?.ifBlank { albumNameHint } ?: albumNameHint
            val albumPic = data["pic"]?.jsonPrimitive?.contentOrNull.orEmpty().replace("/300/", "/500/").replace("/120/", "/500/")
            val list = data["musicList"] as? JsonArray ?: return out
            for (elem in list) {
                val s = elem as? JsonObject ?: continue
                val rid = s["rid"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    ?: s["musicrid"]?.jsonPrimitive?.contentOrNull.orEmpty().removePrefix("MUSIC_")
                if (rid.isBlank()) continue
                val name = s["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (name.isBlank()) continue
                val artist = s["artist"]?.jsonPrimitive?.contentOrNull?.ifBlank { artistHint } ?: artistHint
                val alb = s["album"]?.jsonPrimitive?.contentOrNull?.ifBlank { albumName } ?: albumName
                val aid = s["albumid"]?.jsonPrimitive?.contentOrNull?.ifBlank { albumIdFallback } ?: albumIdFallback
                val pic = s["pic"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    .ifBlank { s["albumpic"]?.jsonPrimitive?.contentOrNull.orEmpty() }
                    .ifBlank { albumPic }
                    .replace("/120/", "/500/")
                val dur = s["duration"]?.jsonPrimitive?.intOrNull ?: 0
                out += SongTrack(
                    id = rid,
                    name = name,
                    artist = artist,
                    album = alb,
                    albumId = aid,
                    discNumber = s["disc"]?.jsonPrimitive?.intOrNull ?: 0,
                    releaseYear = data["releaseDate"]?.jsonPrimitive?.contentOrNull?.take(4)?.toIntOrNull() ?: 0,
                    trackNumber = s["track"]?.jsonPrimitive?.intOrNull ?: 0,
                    durationSec = dur,
                    ext = "",
                    sizeBytes = 0L,
                    source = SourceId.KUWO,
                    coverUrl = pic,
                    probeState = ProbeState.PROBING
                )
            }
        }
        return out
    }

    override fun resolveDirectUrl(http: EngineHttpClient, track: SongTrack): SongTrack {
        if (track.directUrl.startsWith("http")) return track
        val link = signedUrl(http, track.id, "flac")
            .ifEmpty { legacyUrl(http, track.id, "flac") }
            .ifEmpty { signedUrl(http, track.id, "mp3") }
            .ifEmpty { legacyUrl(http, track.id, "mp3") }
            .ifEmpty { thirdPartyUrl(http, track.id) }
        if (link.isEmpty()) return track.copy(probeState = ProbeState.NO_LINK)
        val realExt = FormatUtils.extFromUrl(link).ifEmpty { track.ext }
        return track.copy(directUrl = link, ext = realExt, probeState = ProbeState.READY)
    }

    override fun fetchCoverUrl(http: EngineHttpClient, track: SongTrack): String {
        if (track.coverUrl.isNotBlank()) return track.coverUrl
        val resp = http.get(
            url = "http://wapi.kuwo.cn/api/www/music/musicInfo?mid=${track.id}&httpsStatus=1",
            headers = mapOf(
                "Cookie" to "kw_token=hideme",
                "csrf" to "hideme",
                "Referer" to "https://www.kuwo.cn/"
            )
        )
        if (!resp.isOk) return ""
        return runCatching {
            val d = (json.parseToJsonElement(resp.bodyText).jsonObject["data"] as? JsonObject) ?: return ""
            val raw = d["pic"]?.jsonPrimitive?.contentOrNull?.ifBlank {
                d["albumpic"]?.jsonPrimitive?.contentOrNull.orEmpty()
            }.orEmpty()
            raw.replace("/120/", "/500/")
        }.getOrDefault("")
    }
}
