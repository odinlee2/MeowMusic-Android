package com.lenomusic.engine.sources

import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

data class AssistantProvider(val id: String, val name: String, val online: Boolean)
data class AssistantPlayer(val id: String, val name: String)
data class AssistantInfo(val account: String, val providers: List<AssistantProvider>, val players: List<AssistantPlayer>)
data class AssistantItem(
    val uri: String, val name: String, val artist: String, val kind: String,
    val provider: String, val id: String, val sources: List<String>, val available: Boolean,
    val duration: Int, val number: Int, val disc: Int, val year: Int
)
enum class QueueAction(val command: String) {
    PLAY("play_media"), ADD("play_media"), TOGGLE("play_pause"), NEXT("next")
}
class AssistantFailure(val status: Int) : IOException("Music Assistant HTTP $status")

internal fun JsonObject.str(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
internal fun JsonObject.objects(key: String) = (get(key) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

/** Music Assistant 2.9 POST /api returns the command result directly, unlike WebSocket messages. */
class AssistantClient(base: String, private val token: String, client: OkHttpClient, allowLocalHttp: Boolean = false) {
    val address = normalize(base, allowLocalHttp)
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(18, TimeUnit.SECONDS).build()

    init { require(token.length in 1..8192 && token.all { it.code in 33..126 }) }

    private fun call(command: String, args: JsonObject = buildJsonObject {}): JsonElement {
        val body = buildJsonObject {
            put("message_id", UUID.randomUUID().toString())
            put("command", command)
            put("args", args)
        }
        val req = Request.Builder().url("$address/api").header("Authorization", "Bearer $token")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        return http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw AssistantFailure(resp.code)
            val stream = resp.body?.source() ?: throw IOException()
            require(!stream.request(4L * 1024 * 1024))
            val raw = stream.readUtf8()
            if (raw.isBlank() && command.startsWith("player_queues/")) JsonNull else Json.parseToJsonElement(raw)
        }
    }

    fun inspect(): AssistantInfo {
        val user = call("auth/me").jsonObject
        val account = user.str("username").ifBlank { user.str("display_name") }
        require(account.isNotBlank())
        val providers = call("providers", buildJsonObject { put("provider_type", "music") }).jsonArray.map {
            val p = it.jsonObject
            AssistantProvider(p.str("instance_id"), p.str("name").ifBlank { p.str("domain") }, p.str("available") == "true")
        }
        val players = call("players/all", buildJsonObject { put("return_unavailable", false) }).jsonArray.mapNotNull {
            val p = it.jsonObject
            val id = p.str("player_id")
            if (id.isBlank() || p.str("available") == "false" || p.str("enabled") == "false") null
            else AssistantPlayer(id, p.str("display_name").ifBlank { p.str("name").ifBlank { id } })
        }
        return AssistantInfo(account, providers, players)
    }

    fun search(query: String, libraryOnly: Boolean = false): List<AssistantItem> {
        require(query.isNotBlank())
        val root = call("music/search", buildJsonObject {
            put("search_query", query.trim())
            put("library_only", libraryOnly)
            put("limit", 20)
            putJsonArray("media_types") { add("track"); add("album"); add("playlist") }
        }).jsonObject
        return listOf("tracks", "albums", "playlists").flatMap { type ->
            root.objects(type).mapNotNull { parseItem(it, type.dropLast(1)) }
        }.distinctBy { it.uri }
    }

    fun albumTracks(album: AssistantItem): List<AssistantItem> {
        require(album.kind == "album")
        return call("music/albums/album_tracks", buildJsonObject {
            put("item_id", album.id)
            put("provider_instance_id_or_domain", album.provider)
        }).jsonArray.map { requireNotNull(parseItem(it.jsonObject, "track")) }
    }

    fun control(player: AssistantPlayer, action: QueueAction, item: AssistantItem? = null) {
        require(player.id.isNotBlank())
        call("player_queues/" + action.command, buildJsonObject {
            put("queue_id", player.id)
            if (action == QueueAction.PLAY || action == QueueAction.ADD) {
                require(item != null && item.available && validUri(item.uri))
                put("media", item.uri)
                put("option", if (action == QueueAction.ADD) "add" else "play")
            }
        })
    }

    companion object {
        fun normalize(raw: String, allowLocalHttp: Boolean): String {
            require(raw.length <= 2048)
            val url = raw.trim().toHttpUrl()
            require(url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null)
            val ip = url.host.split('.').mapNotNull { it.toIntOrNull()?.takeIf { n -> n in 0..255 } }
            val local = url.host == "localhost" || url.host == "::1" || url.host.endsWith(".local") ||
                (ip.size == 4 && url.host == ip.joinToString(".") && (ip[0] == 127 || ip[0] == 10 ||
                    ip[0] == 192 && ip[1] == 168 || ip[0] == 172 && ip[1] in 16..31))
            require(url.isHttps || allowLocalHttp && local)
            return url.toString().trimEnd('/').removeSuffix("/api")
        }

        private fun validUri(uri: String) = uri.substringBefore("://").lowercase() !in setOf("http", "https", "file", "data") &&
            uri.matches(Regex("""[a-zA-Z0-9_.-]+://(track|album|playlist)/.+"""))

        internal fun parseItem(row: JsonObject, kind: String): AssistantItem? {
            val uri = row.str("uri")
            val id = row.str("item_id")
            val provider = row.str("provider")
            if (!validUri(uri) || id.isBlank() || provider.isBlank() || row.str("name").isBlank()) return null
            val mappings = row.objects("provider_mappings")
            val available = row.str("available") != "false" &&
                (mappings.isEmpty() || mappings.any { it.str("available") != "false" })
            return AssistantItem(uri, row.str("name"), row.objects("artists").joinToString("/") { it.str("name") },
                kind, provider, id, mappings.map { it.str("provider_instance").ifBlank { it.str("provider_domain") } }
                    .filter { it.isNotBlank() }.distinct().ifEmpty { listOf(provider) }, available,
                row.str("duration").toIntOrNull() ?: 0, row.str("track_number").toIntOrNull() ?: 0,
                row.str("disc_number").toIntOrNull() ?: 0, row.str("year").toIntOrNull() ?: 0)
        }
    }
}
