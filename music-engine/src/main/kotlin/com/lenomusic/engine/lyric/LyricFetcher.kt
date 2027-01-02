package com.lenomusic.engine.lyric

import com.lenomusic.engine.crypto.NeteaseCrypto
import com.lenomusic.engine.model.LyricDocument
import com.lenomusic.engine.model.LyricMode
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.SourceId
import com.lenomusic.engine.net.EngineHttpClient
import com.lenomusic.engine.sources.QqSource
import com.lenomusic.engine.sources.YinyuekuSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.util.Base64
import java.util.zip.Inflater

data class FetchedLyric(
    val cleanLrc: String,
    val sidecarLrcx: String = ""
) {
    val isEmpty: Boolean get() = cleanLrc.isBlank() && sidecarLrcx.isBlank()
    fun toDocument(): LyricDocument = LyricParser.parse(cleanLrc, sidecarLrcx)
}

/**
 * Port of all five LenoMusic lyric fetchers (Kuwo lrcx/lrc, Netease weapi, Kugou krcs, QQ, Yinyueku).
 */
class LyricFetcher(
    private val http: EngineHttpClient = EngineHttpClient()
) {
    private val json = Json { ignoreUnknownKeys = true }

    companion object {
        private const val KUWO_KEY = "yeelion"
        private const val KUWO_URL = "http://newlyric.kuwo.cn/newlyric.lrc?"
        private const val KUWO_REFERER = "http://www.kuwo.cn/"
        private val NETEASE_LYRIC_URL get() = "https://music.163.com" + com.lenomusic.engine.sources.SourceConfig.current["netease_lyric.LYRIC_PATH"]
        private const val KUGOU_KRCS_URL = "https://krcs.kugou.com/search?"
        private const val KUGOU_DL_URL = "https://lyrics.kugou.com/download?"
        private const val QQ_LYRIC_URL = "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg"
        private const val BOM = "\uFEFF"

        private val GB18030: Charset = runCatching { Charset.forName("GB18030") }.getOrElse { Charsets.UTF_8 }

        fun kuwoEncryptParams(songId: String, lrcx: Boolean = false): String {
            val plain = "user=12345,web,web,web&requester=localhost&req=1&rid=MUSIC_$songId" +
                if (lrcx) "&lrcx=1" else ""
            val key = KUWO_KEY.toByteArray(Charsets.UTF_8)
            val data = plain.toByteArray(Charsets.UTF_8)
            val mixed = ByteArray(data.size) { i -> (data[i].toInt() xor key[i % key.size].toInt()).toByte() }
            return Base64.getEncoder().encodeToString(mixed).replace("+", "%2B")
        }

        fun kuwoUnzlib(raw: ByteArray): ByteArray? {
            if (raw.size < 16) return null
            val headerPrefix = raw.copyOfRange(0, 10).toString(Charsets.ISO_8859_1)
            if (headerPrefix != "tp=content") return null
            var bodyStart = indexOfBytes(raw, byteArrayOf('\r'.code.toByte(), '\n'.code.toByte(), '\r'.code.toByte(), '\n'.code.toByte()))
            if (bodyStart >= 0) {
                bodyStart += 4
            } else {
                bodyStart = indexOfBytes(raw, byteArrayOf('\n'.code.toByte(), '\n'.code.toByte()))
                if (bodyStart < 0) return null
                bodyStart += 2
            }
            if (bodyStart + 2 >= raw.size) return null
            if ((raw[bodyStart].toInt() and 0x0F) != 8) return null
            return inflateZlib(raw, bodyStart, raw.size - bodyStart)
        }

        fun decodeKuwoLrcxInner(innerBytes: ByteArray): String {
            val cleaned = innerBytes.toString(Charsets.ISO_8859_1).trim()
            if (cleaned.isEmpty()) return ""
            val decoded = runCatching { Base64.getMimeDecoder().decode(cleaned) }.getOrNull() ?: return ""
            val key = KUWO_KEY.toByteArray(Charsets.UTF_8)
            val out = ByteArray(decoded.size) { i -> (decoded[i].toInt() xor key[i % key.size].toInt()).toByte() }
            val text = String(out, GB18030)
            return if (text.contains("[0") && text.contains("<")) text else ""
        }

        private fun indexOfBytes(haystack: ByteArray, needle: ByteArray): Int {
            outer@ for (i in 0..(haystack.size - needle.size)) {
                for (j in needle.indices) {
                    if (haystack[i + j] != needle[j]) continue@outer
                }
                return i
            }
            return -1
        }

        private fun inflateZlib(data: ByteArray, offset: Int, length: Int): ByteArray? {
            return runCatching {
                val inflater = Inflater()
                inflater.setInput(data, offset, length)
                val out = ByteArrayOutputStream()
                val buf = ByteArray(4096)
                while (!inflater.finished()) {
                    val count = inflater.inflate(buf)
                    if (count <= 0) {
                        if (inflater.needsInput() || inflater.needsDictionary()) break
                    } else {
                        out.write(buf, 0, count)
                    }
                }
                inflater.end()
                out.toByteArray()
            }.getOrNull()
        }
    }

    fun fetch(track: SongTrack, mode: LyricMode = LyricMode.BOTH): FetchedLyric {
        return when (track.source) {
            SourceId.KUWO -> fetchKuwo(track.id, mode)
            SourceId.NETEASE -> fetchNetease(track.id, mode)
            SourceId.KUGOU -> fetchKugou(track)
            SourceId.QQ -> fetchQq(track.id, mode)
            SourceId.YINYUEKU -> fetchYinyueku(track.id, mode)
            SourceId.APPLE_CATALOG, SourceId.MUSICBRAINZ, SourceId.ASSISTANT -> FetchedLyric("")
        }
    }

    fun saveAlongsideAudio(track: SongTrack, audioFile: File, mode: LyricMode = LyricMode.BOTH): File? {
        val fetched = fetch(track, mode)
        if (fetched.isEmpty) return null
        val lrcFile = File(audioFile.parentFile, "${audioFile.nameWithoutExtension}.lrc")
        lrcFile.writeText(fetched.cleanLrc, Charsets.UTF_8)
        if (fetched.sidecarLrcx.isNotBlank() && mode != LyricMode.TRANS) {
            val lrcxFile = File(audioFile.parentFile, "${audioFile.nameWithoutExtension}.lrcx")
            runCatching { lrcxFile.writeText(fetched.sidecarLrcx, Charsets.UTF_8) }
        }
        return lrcFile
    }

    private fun fetchKuwo(songId: String, mode: LyricMode): FetchedLyric {
        val headers = mapOf("Referer" to KUWO_REFERER)
        val respX = http.get(KUWO_URL + kuwoEncryptParams(songId, lrcx = true), headers)
        val rawLrcx = if (respX.isOk) {
            kuwoUnzlib(respX.bodyBytes)?.let(::decodeKuwoLrcxInner).orEmpty()
        } else ""

        if (rawLrcx.isNotEmpty()) {
            val filtered = LyricParser.filterLrcx(rawLrcx, mode)
            val clean = LyricParser.stripAngleTagsText(filtered)
            if (clean.isNotBlank()) {
                val sidecar = if (mode != LyricMode.TRANS && filtered.contains("<") && filtered != clean) filtered else ""
                return FetchedLyric(cleanLrc = BOM + clean.removePrefix(BOM), sidecarLrcx = sidecar)
            }
        }

        val respStd = http.get(KUWO_URL + kuwoEncryptParams(songId, lrcx = false), headers)
        if (!respStd.isOk) return FetchedLyric("")
        val inflated = kuwoUnzlib(respStd.bodyBytes) ?: return FetchedLyric("")
        val text = String(inflated, GB18030)
        return if (text.isNotBlank()) FetchedLyric(BOM + text.removePrefix(BOM)) else FetchedLyric("")
    }

    private fun fetchNetease(songId: String, mode: LyricMode): FetchedLyric {
        val payload = """{"id":"$songId","lv":"-1","kv":"-1","tv":"-1","csrf_token":""}"""
        val resp = http.postForm(
            url = NETEASE_LYRIC_URL,
            formBody = NeteaseCrypto.weapiBody(payload),
            headers = mapOf("Referer" to "https://music.163.com/")
        )
        if (!resp.isOk) return FetchedLyric("")
        return runCatching {
            val root = json.parseToJsonElement(resp.bodyText).jsonObject
            if (root["code"]?.jsonPrimitive?.intOrNull != 200) return FetchedLyric("")
            val lrc = (root["lrc"] as? JsonObject)?.get("lyric")?.jsonPrimitive?.contentOrNull.orEmpty()
                .replace("\r\n", "\n")
            val tly = (root["tlyric"] as? JsonObject)?.get("lyric")?.jsonPrimitive?.contentOrNull.orEmpty()
                .replace("\r\n", "\n")
            if (lrc.isBlank()) return FetchedLyric("")
            val composed = LyricParser.composeLrc(lrc, tly, mode)
            if (composed.isBlank()) FetchedLyric("") else FetchedLyric(BOM + composed)
        }.getOrDefault(FetchedLyric(""))
    }

    private fun fetchKugou(track: SongTrack): FetchedLyric {
        if (track.id.isBlank()) return FetchedLyric("")
        val q = EngineHttpClient.buildQuery(
            mapOf(
                "ver" to "1",
                "man" to "yes",
                "client" to "mobi",
                "keyword" to "${track.name} - ${track.artist}",
                "duration" to track.durationSec.toString(),
                "hash" to track.id
            )
        )
        val r1 = http.get(KUGOU_KRCS_URL + q)
        if (!r1.isOk) return FetchedLyric("")
        return runCatching {
            val j1 = json.parseToJsonElement(r1.bodyText).jsonObject
            val cand = (j1["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return FetchedLyric("")
            val lid = cand["id"]?.jsonPrimitive?.longOrNull?.toString().orEmpty()
            val akey = cand["accesskey"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (lid.isBlank() || akey.isBlank()) return FetchedLyric("")
            val r2 = http.get("${KUGOU_DL_URL}ver=1&client=pc&id=$lid&accesskey=$akey&fmt=lrc&charset=utf8")
            if (!r2.isOk) return FetchedLyric("")
            val j2 = json.parseToJsonElement(r2.bodyText).jsonObject
            if (j2["status"]?.jsonPrimitive?.intOrNull != 200) return FetchedLyric("")
            val b64 = j2["content"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (b64.isBlank()) return FetchedLyric("")
            val lrc = String(Base64.getMimeDecoder().decode(b64), Charsets.UTF_8)
            if (lrc.length > 16) FetchedLyric(lrc) else FetchedLyric("")
        }.getOrDefault(FetchedLyric(""))
    }

    private fun fetchQq(songId: String, mode: LyricMode): FetchedLyric {
        val mid = QqSource.songMidOf(songId)
        if (mid.isBlank()) return FetchedLyric("")
        val url = "$QQ_LYRIC_URL?songmid=$mid&format=json&g_tk=5381&loginUin=0&hostUin=0&inCharset=utf8&outCharset=utf-8&notice=0&platform=yqq&needNewCode=0"
        val resp = http.get(url, headers = mapOf("Referer" to "https://y.qq.com/portal/player.html"))
        if (!resp.isOk) return FetchedLyric("")
        return runCatching {
            val root = json.parseToJsonElement(resp.bodyText).jsonObject
            if (root["retcode"]?.jsonPrimitive?.intOrNull != 0) return FetchedLyric("")
            val lrcB64 = root["lyric"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (lrcB64.isBlank()) return FetchedLyric("")
            val lrc = String(Base64.getMimeDecoder().decode(lrcB64), Charsets.UTF_8).replace("\r\n", "\n")
            val transB64 = root["trans"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val trans = if (transB64.isNotBlank()) {
                runCatching { String(Base64.getMimeDecoder().decode(transB64), Charsets.UTF_8).replace("\r\n", "\n") }.getOrDefault("")
            } else ""
            val composed = LyricParser.composeLrc(lrc, trans, mode)
            if (composed.isBlank()) FetchedLyric("") else FetchedLyric(BOM + composed.removePrefix(BOM))
        }.getOrDefault(FetchedLyric(""))
    }

    private fun fetchYinyueku(songId: String, mode: LyricMode): FetchedLyric {
        val parts = YinyuekuSource.parseId(songId)
        val usrc = parts[0]
        val sid = parts[1]
        val sign = parts[2]
        val lyricId = parts[3].ifBlank { sid }
        if (usrc.isBlank() || lyricId.isBlank()) return FetchedLyric("")
        val form = EngineHttpClient.formEncode(
            mapOf("types" to "lyric", "id" to lyricId, "source" to usrc, "song" to sid, "sign" to sign)
        )
        val resp = http.postForm(YinyuekuSource.API_URL, form)
        if (!resp.isOk) return FetchedLyric("")
        return runCatching {
            val root = json.parseToJsonElement(resp.bodyText).jsonObject
            val lrc = root["lyric"]?.jsonPrimitive?.contentOrNull.orEmpty().replace("\r\n", "\n")
            val tly = root["tlyric"]?.jsonPrimitive?.contentOrNull.orEmpty().replace("\r\n", "\n")
            if (lrc.isBlank()) return FetchedLyric("")
            val composed = LyricParser.composeLrc(lrc, tly, mode)
            if (composed.isBlank()) FetchedLyric("") else FetchedLyric(BOM + composed)
        }.getOrDefault(FetchedLyric(""))
    }
}
