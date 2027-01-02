package com.lenomusic.engine.sources

import com.lenomusic.engine.model.FormatUtils
import com.lenomusic.engine.model.ProbeState
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.SourceId
import com.lenomusic.engine.net.EngineHttpClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Port of LenoMusic's yinyueku_core.leno (http://yinyueku.cn/api.php).
 */
object YinyuekuSource : MusicSourceAdapter {
    override val sourceId: SourceId = SourceId.YINYUEKU

    val API_URL get() = SourceConfig.current["yinyueku.API"]
    private const val SEP = "#"
    private val json = Json { ignoreUnknownKeys = true }

    fun makeId(usrc: String, sid: String, sign: String, lyricId: String, picId: String = ""): String {
        val base = "$usrc$SEP$sid$SEP$sign$SEP$lyricId"
        return if (picId.isBlank()) base else "$base$SEP$picId"
    }

    fun parseId(songId: String): List<String> {
        val parts = songId.split(SEP, limit = 5).toMutableList()
        while (parts.size < 5) parts.add("")
        return parts
    }

    fun parseSearchBody(body: String): List<SongTrack> {
        val out = mutableListOf<SongTrack>()
        runCatching {
            val arr = json.parseToJsonElement(body).jsonArray
            for (elem in arr) {
                val s = elem as? JsonObject ?: continue
                val sid = s["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val usrc = s["source"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (sid.isBlank() || usrc.isBlank()) continue
                val sign = s["sign"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val lyricId = s["lyric_id"]?.jsonPrimitive?.contentOrNull?.ifBlank { sid } ?: sid
                val picId = s["pic_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val artist = (s["artist"] as? JsonArray)
                    ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                    ?.filter { it.isNotBlank() }
                    ?.joinToString("/")
                    .orEmpty()
                out += SongTrack(
                    id = makeId(usrc, sid, sign, lyricId, picId),
                    name = s["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    artist = artist,
                    album = s["album"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    durationSec = 0,
                    source = SourceId.YINYUEKU,
                    probeState = ProbeState.PROBING
                )
            }
        }
        return out
    }

    override fun search(http: EngineHttpClient, keyword: String, limit: Int): List<SongTrack> {
        val form = EngineHttpClient.formEncode(
            mapOf("types" to "search", "count" to limit.toString(), "pages" to "1", "name" to keyword)
        )
        val resp = http.postForm(API_URL, form)
        if (!resp.isOk) return emptyList()
        return parseSearchBody(resp.bodyText)
    }

    private fun fetchUrl(http: EngineHttpClient, songId: String): String {
        val parts = parseId(songId)
        val usrc = parts[0]
        val sid = parts[1]
        val sign = parts[2]
        if (usrc.isBlank() || sid.isBlank()) return ""
        val form = EngineHttpClient.formEncode(
            mapOf("types" to "url", "id" to sid, "source" to usrc, "sign" to sign)
        )
        val resp = http.postForm(API_URL, form)
        if (!resp.isOk) return ""
        val text = resp.bodyText.trim()
        val link = runCatching {
            json.parseToJsonElement(text).jsonObject["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        }.getOrElse { if (text.startsWith("http")) text else "" }
        return if (link.startsWith("http")) link else ""
    }

    override fun probeTrack(http: EngineHttpClient, track: SongTrack): SongTrack {
        if (track.ext.isNotBlank() && track.sizeBytes > 0L) {
            return track.copy(probeState = ProbeState.READY)
        }
        val link = fetchUrl(http, track.id)
        if (link.isEmpty()) return track.copy(probeState = ProbeState.NO_LINK)
        val ext = FormatUtils.extFromUrl(link).ifBlank { "mp3" }
        val size = ThirdPartyResolver.remoteContentLength(http, link)
        return track.copy(
            directUrl = link,
            ext = ext,
            sizeBytes = size,
            probeState = if (size > 0L) ProbeState.READY else ProbeState.NO_LINK
        )
    }

    override fun resolveDirectUrl(http: EngineHttpClient, track: SongTrack): SongTrack {
        val link = fetchUrl(http, track.id).ifEmpty { track.directUrl }
        if (!link.startsWith("http")) return track.copy(probeState = ProbeState.NO_LINK)
        val ext = FormatUtils.extFromUrl(link).ifBlank { track.ext.ifBlank { "mp3" } }
        return track.copy(directUrl = link, ext = ext, probeState = ProbeState.READY)
    }

    override fun fetchCoverUrl(http: EngineHttpClient, track: SongTrack): String {
        if (track.coverUrl.isNotBlank()) return track.coverUrl
        val parts = parseId(track.id)
        val usrc = parts[0]
        val sid = parts[1]
        val sign = parts[2]
        val picId = parts[4]
        if (usrc.isBlank() || sid.isBlank() || sign.isBlank() || picId.isBlank()) return ""
        val form = EngineHttpClient.formEncode(
            mapOf("types" to "pic", "id" to picId, "source" to usrc, "song" to sid, "sign" to sign)
        )
        val resp = http.postForm(API_URL, form)
        if (!resp.isOk) return ""
        return runCatching {
            val link = json.parseToJsonElement(resp.bodyText).jsonObject["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (link.startsWith("http")) link.substringBefore('?') + "?param=500y500" else ""
        }.getOrDefault("")
    }
}
