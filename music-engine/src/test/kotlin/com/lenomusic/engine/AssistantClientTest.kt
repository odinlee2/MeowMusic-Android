package com.lenomusic.engine

import com.lenomusic.engine.model.*
import com.lenomusic.engine.net.SourceHealth
import com.lenomusic.engine.sources.*
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

class AssistantClientTest {
    private val server = "https://ma.example.test"
    private val album = """{"name":"Album","item_id":"2","provider":"library","uri":"library://album/2","artists":[{"name":"A"}]}"""
    private val track = """{"name":"Track","item_id":"1","provider":"library","uri":"library://track/1","artists":[{"name":"A"}],"provider_mappings":[{"provider_instance":"qq1"},{"provider_instance":"cloud1"}]}"""

    @Test fun requiresSafeOriginAndExplicitConsentForLocalPlaintext() {
        assertEquals(server, AssistantClient.normalize("$server/api/", false))
        assertEquals("http://192.168.1.42:8095", AssistantClient.normalize("http://192.168.1.42:8095/", true))
        for (url in listOf("http://host.com", "https://user:key@host/", "$server/?key=test",
            "http://192.168.1.1.example.com", "ftp://127.0.0.1")) {
            assertThrows(IllegalArgumentException::class.java) { AssistantClient.normalize(url, true) }
        }
        assertThrows(IllegalArgumentException::class.java) { AssistantClient.normalize("http://10.0.0.1", false) }
    }

    @Test fun verifiesServerAggregatesSourcesAndTargetsChosenQueue() {
        val requests = CopyOnWriteArrayList<JsonObject>()
        val service = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        service.createContext("/api") { exchange ->
            val message = Json.parseToJsonElement(exchange.requestBody.bufferedReader().readText()).jsonObject
            requests += message
            val auth = exchange.requestHeaders.getFirst("Authorization")
            val value = when (message.str("command")) {
                "auth/me" -> """{"username":"tester"}"""
                "providers" -> """[{"instance_id":"qq1","name":"QQ","available":true},{"instance_id":"cloud1","name":"NetEase","available":false}]"""
                "players/all" -> """[{"player_id":"room","display_name":"Living Room","available":true},{"player_id":"offline","available":false}]"""
                "music/search" -> """{"tracks":[$track,$track],"albums":[$album],"playlists":[]}"""
                "music/albums/album_tracks" -> "[$track]"
                else -> "null"
            }.toByteArray()
            val status = when (auth) {
                "Bearer test-token" -> 200
                "Bearer redirect" -> {
                    exchange.responseHeaders.add("Location", "/api")
                    307
                }
                else -> 401
            }
            exchange.sendResponseHeaders(status, value.size.toLong())
            exchange.responseBody.use { it.write(value) }
        }
        service.start()
        try {
            fun api(token: String) = AssistantClient("http://127.0.0.1:" + service.address.port, token, OkHttpClient(), true)
            val client = api("test-token")
            val info = client.inspect()
            assertEquals("tester", info.account)
            assertEquals(listOf(true, false), info.providers.map { it.online })
            val player = info.players.single()
            assertEquals("room", player.id)
            val rows = client.search("a & b", true)
            assertEquals(2, rows.size)
            assertEquals("true", requests.last()["args"]!!.jsonObject.str("library_only"))
            assertEquals(listOf("qq1", "cloud1"), rows.first().sources)
            assertEquals(rows.first(), client.albumTracks(rows.last()).single())
            assertEquals("library", requests.last()["args"]!!.jsonObject.str("provider_instance_id_or_domain"))
            client.control(player, QueueAction.PLAY, rows.first())
            val args = requests.last()["args"]!!.jsonObject
            assertEquals("play", args.str("option"))
            assertEquals("room", args.str("queue_id"))
            assertEquals("library://track/1", args.str("media"))
            client.control(player, QueueAction.ADD, rows.last())
            assertEquals("add", requests.last()["args"]!!.jsonObject.str("option"))
            client.control(player, QueueAction.TOGGLE)
            client.control(player, QueueAction.NEXT)
            assertEquals(listOf("player_queues/play_pause","player_queues/next"), requests.takeLast(2).map { it.str("command") })
            assertTrue(requests.none { "test-token" in it.toString() })
            assertEquals(requests.size, requests.map { it.str("message_id") }.distinct().size)
            assertEquals(401, assertThrows(AssistantFailure::class.java) { api("bad").inspect() }.status)
            assertEquals(307, assertThrows(AssistantFailure::class.java) { api("redirect").inspect() }.status)
        } finally {
            service.stop(0)
        }
    }

    @Test fun musicBrainzMatchesEditionAfterTransientBusyResponse() {
        var calls = 0
        val transport = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            calls++
            val body = when (calls) {
                1 -> ""
                2 -> """{"release-groups":[{"id":"group","title":"Album","artist-credit":[{"name":"Artist"}]}]}"""
                3 -> """{"releases":[{"id":"00000000-0000-0000-0000-000000000000","title":"Album","status":"Official","date":"2004"}]}"""
                else -> """{"title":"Album","date":"2004","media":[{"position":1,"track-count":1,"tracks":[{"id":"track","title":"Song","position":1}]}]}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("mock")
                .code(if (calls == 1) 503 else 200).header("Retry-After", "2").body(body.toResponseBody()).build()
        }.build()
        val report = ReferenceCatalog(transport).lookup(listOf(SongTrack("local", "Song", "Artist", "Album")),
            SourceId.MUSICBRAINZ, null)
        assertEquals(1, report?.found)
        assertEquals(2004, report?.year)
        assertEquals(4, calls)
    }

    @Test fun rejectsWebLinksAsPlayableItems() {
        val bad = track.replace("library://", "https://")
        assertNull(AssistantClient.parseItem(Json.parseToJsonElement(bad).jsonObject, "track"))
    }

    @Test fun circuitRecoversAutomaticallyAndEmptyResultsAreHealthy() {
        var now = 1L
        val health = SourceHealth { now }
        repeat(2) { health.record("A", -1, 500) }
        assertFalse(health.cooling("A"))
        health.record("A", 503, 40)
        assertTrue(health.cooling("A"))
        assertFalse(health.cooling("B"))
        now += 60001
        assertFalse(health.cooling("A"))
        health.record("A", 200, 8)
        assertEquals(0, health.statuses.value.getValue("A").failures)
        health.record("B", 429, 8)
        assertTrue(health.cooling("B"))
        health.reset()
        assertFalse(health.cooling("B"))
    }

    @Test fun referencesCannotEnterDownloadsAndKeepLiveEditionsSeparate() {
        assertEquals(5, SourceRegistry.all().size)
        val catalog = ReferenceCatalog(OkHttpClient()) { it.replace("萧","蕭") }
        val local = SongTrack("1", "Song", "A", "十一月的萧邦")
        val reference = local.copy(source = SourceId.MUSICBRAINZ, name = "Song (feat. B)", album = "11月的蕭邦",
            sizeBytes = 8000, ext = "flac")
        assertFalse(reference.isDownloadable)
        assertEquals(1, catalog.verify(listOf(local), listOf(reference))?.found)
        assertNull(catalog.verify(listOf(local), listOf(reference.copy(name = "Song (Live)"))))
        assertNull(catalog.verify(listOf(local), listOf(reference.copy(artist = "B"))))
    }
}
