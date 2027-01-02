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
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.util.concurrent.atomic.AtomicBoolean

data class ResolvedLink(
    val url: String,
    val ext: String,
    val sizeBytes: Long
)

/**
 * Port of LenoMusic's thirdparty.leno: third-party lossless & fallback resolvers,
 * HEAD/Range remote content length probe, and Vkeys V2 QQ search fallback.
 */
object ThirdPartyResolver {
    private val json = Json { ignoreUnknownKeys = true }
    private val neteaseQuotaExhausted = AtomicBoolean(false)

    private val NETEASE_LEVELS = listOf("jymaster", "hires", "lossless", "exhigh", "standard")
    private val QQ_QUALITIES = listOf(14, 13, 12, 11, 10, 9)
    private val KUGOU_BRS = listOf("2000", "999000")

    private const val JFJT_API = "https://dm.jfjt.cc/Song_V1"
    private const val JFJT_REFERER = "https://dm.jfjt.cc/"
    private const val QQDIRECT_API = "http://music.xn--q35am7h.site/"
    private const val HYW_API = "http://103.79.184.97/api/music/url"
    private const val HYW_KEY = "6C1F-53W0-GRKI-EVFG"

    fun remoteContentLength(http: EngineHttpClient, url: String, headers: Map<String, String> = emptyMap()): Long {
        val r1 = http.head(url, headers)
        if (r1.isOk) {
            val len = r1.header("content-length").toLongOrNull() ?: 0L
            if (len > 0L) return len
        }
        val rangeHeaders = headers + ("Range" to "bytes=0-0")
        val r2 = http.head(url, rangeHeaders)
        if (r2.code == 206) {
            val total = FormatUtils.parseContentRangeTotal(r2.header("content-range"))
            if (total > 0L) return total
        } else if (r2.code == 200) {
            val len = r2.header("content-length").toLongOrNull() ?: 0L
            if (len > 0L) return len
        }
        return 0L
    }

    fun buildPayload(http: EngineHttpClient, url: String, knownSize: Long = 0L): ResolvedLink {
        val size = if (knownSize > 0L) knownSize else remoteContentLength(http, url)
        return ResolvedLink(url = url, ext = FormatUtils.extFromUrl(url), sizeBytes = size)
    }

    private fun redirectTarget(http: EngineHttpClient, apiUrl: String): String {
        val resp = http.get(apiUrl, followRedirects = false)
        var link = resp.header("location").trim()
        val body = resp.bodyText.trim()
        if (link.isEmpty() && body.startsWith("{")) {
            runCatching {
                val obj = json.parseToJsonElement(body).jsonObject
                link = obj["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            }
        }
        if (!link.startsWith("http") || link == apiUrl) return ""
        return link
    }

    fun resolve(http: EngineHttpClient, source: SourceId, songId: String): ResolvedLink? {
        if (songId.isBlank()) return null
        return when (source) {
            SourceId.NETEASE -> resolveNetease(http, songId)
            SourceId.QQ -> resolveQq(http, songId)
            SourceId.KUGOU -> resolveKugou(http, songId)
            else -> null
        }
    }

    private fun resolveNetease(http: EngineHttpClient, songId: String): ResolvedLink? {
        // 1. jfjt lossless
        runCatching {
            val resp = http.postForm(
                url = JFJT_API,
                formBody = "url=$songId&level=jymaster&type=json",
                headers = mapOf("Referer" to JFJT_REFERER)
            )
            if (resp.isOk) {
                val root = json.parseToJsonElement(resp.bodyText).jsonObject
                if (root["status"]?.jsonPrimitive?.intOrNull == 200) {
                    val data = root["data"] as? JsonObject
                    val link = data?.get("url")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    if (link.startsWith("http")) {
                        val sz = FormatUtils.parseSizeString(data?.get("size")?.jsonPrimitive?.contentOrNull.orEmpty())
                        return buildPayload(http, link, maxOf(0L, sz))
                    }
                }
            }
        }

        // 2. qinglvai fallback
        if (!neteaseQuotaExhausted.get()) {
            for (level in NETEASE_LEVELS) {
                val resp = http.get(
                    "https://music.qinglvai.top/api/index.php?route=/music/url&id=$songId&level=$level&use=play&source=netease"
                )
                if (!resp.isOk) continue
                val parsed = runCatching {
                    val root = json.parseToJsonElement(resp.bodyText).jsonObject
                    val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
                    if (code == 42903) {
                        neteaseQuotaExhausted.set(true)
                        return@runCatching null
                    }
                    if (code != 0) return@runCatching null
                    val song = (root["data"] as? JsonObject)?.get("song") as? JsonObject
                    val link = song?.get("url")?.jsonPrimitive?.contentOrNull.orEmpty()
                    val size = song?.get("size")?.jsonPrimitive?.longOrNull ?: 0L
                    if (link.startsWith("http")) buildPayload(http, link, size) else null
                }.getOrNull()
                if (parsed != null) return parsed
                if (neteaseQuotaExhausted.get()) break
            }
        }

        // 3. haitangw mp3 fallback
        val hResp = http.get("https://musicapi.haitangw.net/music/wy.php?id=$songId&level=jymaster&type=json")
        if (hResp.isOk) {
            val link = runCatching {
                val root = json.parseToJsonElement(hResp.bodyText).jsonObject
                (root["data"] as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull.orEmpty()
            }.getOrDefault("")
            if (link.startsWith("http")) return buildPayload(http, link, 0L)
        }
        return null
    }

    private fun resolveQq(http: EngineHttpClient, mid: String): ResolvedLink? {
        // 1. QQ direct aggregator (full FLAC)
        runCatching {
            val url = "${QQDIRECT_API}?api=get_song_with_source&id=${EngineHttpClient.urlEncode(mid)}&source=${EngineHttpClient.urlEncode("QQ音乐")}"
            val r0 = http.get(url)
            if (r0.isOk) {
                val root = json.parseToJsonElement(r0.bodyText).jsonObject
                val arr = root["data"] as? JsonArray
                arr?.forEach { elem ->
                    val d = elem as? JsonObject ?: return@forEach
                    if (d["type"]?.jsonPrimitive?.contentOrNull.equals("flac", ignoreCase = true)) {
                        val link = d["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                        if (link.startsWith("http")) {
                            val sz = FormatUtils.parseSizeString(d["size"]?.jsonPrimitive?.contentOrNull.orEmpty())
                            return buildPayload(http, link, maxOf(0L, sz))
                        }
                    }
                }
            }
        }

        // 2. vkeys V3
        for (q in QQ_QUALITIES) {
            val resp = http.get("https://api.vkeys.cn/music/tencent/song/link?mid=$mid&quality=$q")
            if (resp.code == -1 || resp.code == 429 || resp.code >= 500) break
            if (!resp.isOk) continue
            val link = runCatching {
                val root = json.parseToJsonElement(resp.bodyText).jsonObject
                (root["data"] as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull.orEmpty()
            }.getOrDefault("")
            if (link.startsWith("http")) return buildPayload(http, link, 0L)
        }

        // 3. baka meting
        val link2 = redirectTarget(http, "https://api.baka.plus/meting/?server=tencent&type=url&id=$mid&br=999000")
        if (link2.isNotEmpty()) return buildPayload(http, link2, 0L)
        return null
    }

    private fun resolveKugou(http: EngineHttpClient, hash: String): ResolvedLink? {
        for (br in KUGOU_BRS) {
            val link = redirectTarget(http, "https://api.baka.plus/meting/?server=kugou&type=url&id=$hash&br=$br")
            if (link.isNotEmpty()) return buildPayload(http, link, 0L)
        }
        runCatching {
            val url = "$HYW_API?source=kg&songId=${EngineHttpClient.urlEncode(hash)}&quality=flac&key=$HYW_KEY"
            val r = http.get(url)
            if (r.isOk) {
                val root = json.parseToJsonElement(r.bodyText).jsonObject
                if (root["code"]?.jsonPrimitive?.intOrNull == 200) {
                    val data = root["data"] as? JsonObject
                    val link = data?.get("url")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    if (link.startsWith("http")) {
                        val sz = FormatUtils.parseSizeString(data?.get("size")?.jsonPrimitive?.contentOrNull.orEmpty())
                        return buildPayload(http, link, maxOf(0L, sz))
                    }
                }
            }
        }
        return null
    }

    fun vkeysSearchQq(http: EngineHttpClient, keyword: String, limit: Int): List<SongTrack> {
        val url = "https://api.vkeys.cn/v2/music/tencent?word=${EngineHttpClient.urlEncode(keyword)}&num=$limit"
        val resp = http.get(url)
        if (!resp.isOk) return emptyList()
        return parseVkeysSearch(resp.bodyText)
    }

    fun parseVkeysSearch(body: String): List<SongTrack> {
        val out = mutableListOf<SongTrack>()
        runCatching {
            val root = json.parseToJsonElement(body).jsonObject
            if (root["code"]?.jsonPrimitive?.intOrNull != 200) return out
            val arr = root["data"] as? JsonArray ?: return out
            for (elem in arr) {
                val s = elem as? JsonObject ?: continue
                val mid = s["mid"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (mid.isBlank()) continue
                val singerList = (s["singer_list"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull }
                    ?.filter { it.isNotBlank() }
                    ?.joinToString("/")
                    .orEmpty()
                val artist = singerList.ifBlank { s["singer"]?.jsonPrimitive?.contentOrNull.orEmpty() }
                val isFree = s["pay"]?.jsonPrimitive?.contentOrNull == "免费"
                val prefix = if (isFree) "M800" else ""
                val ext = if (isFree) "mp3" else ""
                out += SongTrack(
                    id = "$mid#$prefix",
                    name = s["song"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    artist = artist,
                    album = s["album"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    durationSec = parseChineseDuration(s["interval"]?.jsonPrimitive?.contentOrNull.orEmpty()),
                    ext = ext,
                    sizeBytes = 0L,
                    source = SourceId.QQ,
                    coverUrl = s["cover"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    probeState = ProbeState.PROBING
                )
            }
        }
        return out
    }

    fun vkeysChooseQq(http: EngineHttpClient, word: String, expectedMid: String): ResolvedLink? {
        val url = "https://api.vkeys.cn/v2/music/tencent?word=${EngineHttpClient.urlEncode(word)}&choose=1&quality=10"
        val resp = http.get(url)
        if (!resp.isOk) return null
        return runCatching {
            val root = json.parseToJsonElement(resp.bodyText).jsonObject
            if (root["code"]?.jsonPrimitive?.intOrNull != 200) return null
            val d = root["data"] as? JsonObject ?: return null
            val link = d["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val quality = d["quality"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val mid = d["mid"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (!link.startsWith("http") || quality == "音乐试听" || mid != expectedMid) return null
            val sz = FormatUtils.parseSizeString(d["size"]?.jsonPrimitive?.contentOrNull.orEmpty())
            val payload = buildPayload(http, link, maxOf(0L, sz))
            if (payload.sizeBytes > 0L) payload else null
        }.getOrNull()
    }

    private fun parseChineseDuration(raw: String): Int {
        val t = raw.trim()
        if (t.isEmpty()) return 0
        if ('分' in t) {
            val mins = t.substringBefore('分').trim().toIntOrNull() ?: 0
            val secs = t.substringAfter('分').replace("秒", "").trim().toIntOrNull() ?: 0
            return mins * 60 + secs
        }
        if (':' in t) {
            val mins = t.substringBefore(':').trim().toIntOrNull() ?: 0
            val secs = t.substringAfter(':').trim().toIntOrNull() ?: 0
            return mins * 60 + secs
        }
        return t.toIntOrNull() ?: 0
    }
}
