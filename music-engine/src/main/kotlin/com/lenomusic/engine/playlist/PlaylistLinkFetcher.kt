package com.lenomusic.engine.playlist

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
 * Port of LenoMusic's playlist_link.leno:
 * Extracts share-text URLs, resolves short links, identifies Netease / QQ Music / Kugou public playlists,
 * and fetches all track metadata without requiring user login.
 */
object PlaylistLinkFetcher {
    private val json = Json { ignoreUnknownKeys = true }
    private val URL_STOP_CHARS = setOf(' ', '\n', '\r', '\t', '）', ')', '，', '。', ']', '】', '"', '\'')

    fun extractUrls(text: String): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i < text.length) {
            val a = text.indexOf("http://", i)
            val b = text.indexOf("https://", i)
            val s = when {
                a >= 0 && b >= 0 -> minOf(a, b)
                a >= 0 -> a
                b >= 0 -> b
                else -> -1
            }
            if (s < 0) break
            var e = s
            while (e < text.length && text[e] !in URL_STOP_CHARS) e++
            val u = text.substring(s, e)
            if (u.isNotEmpty()) out += u
            i = e + 1
        }
        return out
    }

    private fun queryParam(url: String, key: String): String {
        val q = url.indexOf('?')
        if (q < 0) return ""
        val rest = url.substring(q + 1).substringBefore('#')
        for (part in rest.split('&')) {
            val eq = part.indexOf('=')
            if (eq > 0 && part.substring(0, eq) == key) {
                return part.substring(eq + 1)
            }
        }
        return ""
    }

    private fun pathDigits(url: String, marker: String): String {
        val k = url.indexOf(marker)
        if (k < 0) return ""
        var s = k + marker.length
        val sb = StringBuilder()
        while (s < url.length && url[s] in '0'..'9') {
            sb.append(url[s])
            s++
        }
        return sb.toString()
    }

    fun identify(url: String): PlaylistLinkIdentity {
        val u = url.trim()
        val low = u.lowercase()
        if (low.contains("music.163.com") || low.contains("163cn.tv")) {
            val id = queryParam(u, "id").ifBlank { pathDigits(u, "/playlist/") }
            return PlaylistLinkIdentity("netease", id)
        }
        if (low.contains("y.qq.com") || low.contains("c6.y.qq.com") || low.contains("i.y.qq.com")) {
            val id = pathDigits(u, "/playlist/")
                .ifBlank { queryParam(u, "disstid") }
                .ifBlank { if (low.contains("taoge.html")) queryParam(u, "id") else "" }
            return PlaylistLinkIdentity("qq", id)
        }
        if (low.contains("kugou.com")) {
            val id = pathDigits(u, "/special/single/")
                .ifBlank { pathDigits(u, "/plist/list/") }
                .ifBlank { queryParam(u, "specialid") }
            return PlaylistLinkIdentity("kugou", id)
        }
        if (low.contains("kuwo.cn")) {
            val id = pathDigits(u, "/playlist_detail/").ifBlank { queryParam(u, "pid") }
            return PlaylistLinkIdentity(
                "kuwo",
                id,
                "酷我歌单需要登录令牌，暂不支持链接导入；可导出清单后粘贴/导入文本"
            )
        }
        return PlaylistLinkIdentity("", "", "无法识别的链接（支持网易云 / QQ 音乐 / 酷狗 公开歌单）")
    }

    private fun resolveShortUrl(http: EngineHttpClient, url: String): String {
        val low = url.lowercase()
        val isShort = low.contains("163cn.tv") ||
            low.contains("c6.y.qq.com") ||
            low.contains("t1.kugou.com") ||
            low.contains("m.kugou.com")
        return if (isShort) http.resolveFinalUrl(url) else url
    }

    fun fetch(http: EngineHttpClient, text: String): PlaylistLinkResult {
        val urls = extractUrls(text)
        if (urls.isEmpty()) {
            return PlaylistLinkResult(ok = false, error = "没有找到链接（请粘贴歌单链接或分享文案）")
        }
        val finalUrl = resolveShortUrl(http, urls.first())
        val info = identify(finalUrl)
        if (info.error.isNotEmpty()) {
            return PlaylistLinkResult(ok = false, platform = info.platform, error = info.error)
        }
        return runCatching {
            when (info.platform) {
                "netease" -> fetchNetease(http, info.playlistId)
                "qq" -> fetchQq(http, info.playlistId)
                "kugou" -> fetchKugou(http, info.playlistId)
                else -> PlaylistLinkResult(ok = false, error = "暂不支持该平台")
            }
        }.getOrElse {
            PlaylistLinkResult(ok = false, platform = info.platform, error = "网络异常或平台接口变化，请稍后重试")
        }
    }

    private fun fetchNetease(http: EngineHttpClient, id: String): PlaylistLinkResult {
        if (id.isBlank()) return PlaylistLinkResult(ok = false, platform = "netease", error = "网易云歌单链接里没找到 id")
        val headers = mapOf("Referer" to "https://music.163.com/", "Origin" to "https://music.163.com")

        // Prefer v6 API which returns the full `playlist.trackIds` list (even for 500+ song playlists
        // and user "我喜欢的音乐"), falling back to legacy v1 if v6 fails.
        var res: JsonObject? = null
        val v6Resp = http.get("https://music.163.com/api/v6/playlist/detail?id=$id&n=100000&s=8", headers)
        if (v6Resp.isOk) {
            val v6Root = runCatching { json.parseToJsonElement(v6Resp.bodyText).jsonObject }.getOrNull()
            res = (v6Root?.get("playlist") as? JsonObject) ?: (v6Root?.get("result") as? JsonObject)
        }
        if (res == null) {
            val v1Resp = http.get("https://music.163.com/api/playlist/detail?id=$id", headers)
            if (!v1Resp.isOk) {
                return PlaylistLinkResult(ok = false, platform = "netease", error = "网易云歌单请求失败（HTTP ${v1Resp.code}）")
            }
            val v1Root = runCatching { json.parseToJsonElement(v1Resp.bodyText).jsonObject }.getOrNull()
                ?: return PlaylistLinkResult(ok = false, platform = "netease", error = "网易云返回内容无法解析")
            res = (v1Root["result"] as? JsonObject) ?: (v1Root["playlist"] as? JsonObject)
        }
        if (res == null) {
            return PlaylistLinkResult(ok = false, platform = "netease", error = "网易云歌单不存在或需要登录（私密歌单）")
        }

        val playlistName = res["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val ids = mutableListOf<String>()
        val trackIds = res["trackIds"] as? JsonArray
        if (trackIds != null) {
            for (elem in trackIds) {
                val sid = (elem as? JsonObject)?.get("id")?.jsonPrimitive?.longOrNull?.toString().orEmpty()
                if (sid.isNotBlank() && sid != "0") ids += sid
            }
        }
        if (ids.isEmpty()) {
            val tracks = res["tracks"] as? JsonArray
            tracks?.forEach { elem ->
                val sid = (elem as? JsonObject)?.get("id")?.jsonPrimitive?.longOrNull?.toString().orEmpty()
                if (sid.isNotBlank() && sid != "0") ids += sid
            }
        }
        if (ids.isEmpty()) {
            return PlaylistLinkResult(ok = true, name = playlistName, platform = "netease", items = emptyList())
        }

        val byId = LinkedHashMap<String, ImportTrackItem>(ids.size)
        var pos = 0
        while (pos < ids.size) {
            val end = minOf(pos + 80, ids.size)
            val cParam = ids.subList(pos, end).joinToString(",", prefix = "[", postfix = "]") { """{"id":$it}""" }
            val detailUrl = "https://music.163.com/api/v3/song/detail?c=${EngineHttpClient.urlEncode(cParam)}"
            val dr = http.get(detailUrl, headers)
            if (dr.isOk) {
                runCatching {
                    val songs = json.parseToJsonElement(dr.bodyText).jsonObject["songs"] as? JsonArray
                    songs?.forEach { elem ->
                        val s = elem as? JsonObject ?: return@forEach
                        val sid = s["id"]?.jsonPrimitive?.longOrNull?.toString().orEmpty()
                        val title = s["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        if (sid.isBlank() || title.isBlank()) return@forEach
                        val artist = (s["ar"] as? JsonArray)
                            ?.mapNotNull { (it as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull }
                            ?.filter { it.isNotBlank() }
                            ?.joinToString("/")
                            .orEmpty()
                        val album = (s["al"] as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
                        val dt = s["dt"]?.jsonPrimitive?.longOrNull ?: 0L
                        byId[sid] = ImportTrackItem(
                            title = title,
                            artist = artist,
                            album = album,
                            durationSec = (dt / 1000L).toInt(),
                            platform = "netease",
                            platformId = sid,
                            playlistName = playlistName,
                            origin = "link"
                        )
                    }
                }
            }
            pos = end
        }
        // Preserve original playlist order from trackIds
        val orderedItems = ids.mapNotNull { byId[it] }
        return PlaylistLinkResult(ok = true, name = playlistName, platform = "netease", items = orderedItems)
    }

    private fun fetchQq(http: EngineHttpClient, id: String): PlaylistLinkResult {
        if (id.isBlank()) return PlaylistLinkResult(ok = false, platform = "qq", error = "QQ 音乐歌单链接里没找到 id")
        val headers = mapOf("Referer" to "https://y.qq.com/", "Origin" to "https://y.qq.com")
        val url = "https://c.y.qq.com/qzone/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg?type=1&json=1&utf8=1&onlysong=0&disstid=$id&format=json&inCharset=utf8&outCharset=utf-8&platform=yqq.json"
        val resp = http.get(url, headers)
        if (!resp.isOk) {
            return PlaylistLinkResult(ok = false, platform = "qq", error = "QQ 音乐歌单请求失败（HTTP ${resp.code}）")
        }
        val root = runCatching { json.parseToJsonElement(resp.bodyText).jsonObject }.getOrNull()
            ?: return PlaylistLinkResult(ok = false, platform = "qq", error = "QQ 音乐返回内容无法解析")
        val cd = (root["cdlist"] as? JsonArray)?.firstOrNull() as? JsonObject
            ?: return PlaylistLinkResult(ok = false, platform = "qq", error = "QQ 音乐歌单不存在或需要登录（私密歌单）")

        val playlistName = cd["dissname"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val items = mutableListOf<ImportTrackItem>()
        val songs = cd["songlist"] as? JsonArray
        songs?.forEach { elem ->
            val s = elem as? JsonObject ?: return@forEach
            val title = s["songname"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (title.isBlank()) return@forEach
            val mid = s["songmid"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val artist = (s["singer"] as? JsonArray)
                ?.mapNotNull { (it as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull }
                ?.filter { it.isNotBlank() }
                ?.joinToString("/")
                .orEmpty()
            val album = s["albumname"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val interval = s["interval"]?.jsonPrimitive?.intOrNull ?: 0
            items += ImportTrackItem(
                title = title,
                artist = artist,
                album = album,
                durationSec = interval,
                platform = "qq",
                platformId = mid,
                playlistName = playlistName,
                origin = "link"
            )
        }
        return PlaylistLinkResult(ok = true, name = playlistName, platform = "qq", items = items)
    }

    private fun fetchKugou(http: EngineHttpClient, id: String): PlaylistLinkResult {
        if (id.isBlank()) return PlaylistLinkResult(ok = false, platform = "kugou", error = "酷狗歌单链接里没找到 id")
        var playlistName = ""
        runCatching {
            val infoResp = http.get("https://mobilecdn.kugou.com/api/v3/special/info?specialid=$id")
            if (infoResp.isOk) {
                val data = json.parseToJsonElement(infoResp.bodyText).jsonObject["data"] as? JsonObject
                playlistName = data?.get("specialname")?.jsonPrimitive?.contentOrNull.orEmpty()
            }
        }

        val items = mutableListOf<ImportTrackItem>()
        var page = 1
        var total = -1
        while (page <= 50) {
            val resp = http.get("https://mobilecdn.kugou.com/api/v3/special/song?specialid=$id&page=$page&pagesize=100")
            if (!resp.isOk) {
                return PlaylistLinkResult(ok = false, platform = "kugou", error = "酷狗歌单请求失败（HTTP ${resp.code}）")
            }
            val data = runCatching { json.parseToJsonElement(resp.bodyText).jsonObject["data"] as? JsonObject }.getOrNull()
                ?: return PlaylistLinkResult(ok = false, platform = "kugou", error = "酷狗歌单不存在或需要登录")
            if (total < 0) total = data["total"]?.jsonPrimitive?.intOrNull ?: 0
            val info = data["info"] as? JsonArray ?: break
            if (info.isEmpty()) break
            for (elem in info) {
                val s = elem as? JsonObject ?: continue
                val filename = s["filename"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val sep = filename.indexOf(" - ")
                val artist = if (sep >= 0) filename.substring(0, sep).trim() else ""
                val title = if (sep >= 0) filename.substring(sep + 3).trim() else filename.trim()
                if (title.isBlank()) continue
                val hash = s["sqhash"]?.jsonPrimitive?.contentOrNull?.ifBlank { null }
                    ?: s["320hash"]?.jsonPrimitive?.contentOrNull?.ifBlank { null }
                    ?: s["hash"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val dur = s["duration"]?.jsonPrimitive?.intOrNull ?: 0
                items += ImportTrackItem(
                    title = title,
                    artist = artist,
                    durationSec = dur,
                    platform = "kugou",
                    platformId = hash,
                    playlistName = playlistName,
                    origin = "link"
                )
            }
            if (total >= 0 && page * 100 >= total) break
            page++
        }
        return PlaylistLinkResult(ok = true, name = playlistName, platform = "kugou", items = items)
    }
}
