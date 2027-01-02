package com.lenomusic.android

import android.content.ContextWrapper
import android.os.Build
import com.lenomusic.android.data.AssistantSession
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.SourceId
import com.lenomusic.engine.sources.QueueAction
import com.lenomusic.engine.sources.ReferenceCatalog
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal object AssistantSmoke {
    fun verify(app: LenoMusicApp): String = runBlocking {
        val dir = File(app.cacheDir, "ma-test-" + UUID.randomUUID()).apply { check(mkdirs()) }
        val sandbox = object : ContextWrapper(app) {
            override fun getNoBackupFilesDir() = dir
        }
        val credential = UUID.randomUUID().toString()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val input = Buffer().also { req.body!!.writeTo(it) }.readUtf8()
            val cmd = JSONObject(input).getString("command")
            val valid = req.header("Authorization") == "Bearer $credential"
            val data = when (cmd) {
                "auth/me" -> """{"username":"mock-account"}"""
                "providers" -> """[{"name":"QQ","instance_id":"qq1","available":true}]"""
                "players/all" -> """[{"player_id":"test","name":"Test player","available":true}]"""
                "music/search" -> """{"tracks":[{"name":"Demo","item_id":"1","provider":"qq1","uri":"qq1://track/1"}]}"""
                "player_queues/play_media" -> {
                    check(JSONObject(input).getJSONObject("args").getString("queue_id") == "test")
                    "null"
                }
                else -> error("Unexpected command")
            }
            Response.Builder().request(req).message("mock").protocol(Protocol.HTTP_1_1)
                .code(if (valid) 200 else 401).body(data.toResponseBody()).build()
        }.build()
        suspend fun AssistantSession.idle() = withTimeout(10000) { state.first { !it.busy } }
        val session = AssistantSession(sandbox, client, this)
        try {
            session.idle()
            session.connect("https://ma.example.invalid", credential, false)
            val connected = session.idle()
            check(connected.info?.account == "mock-account") { connected.message }
            check(!dir.listFiles()!!.single().readBytes().decodeToString().contains(credential))
            val restored = AssistantSession(sandbox, client, this)
            check(restored.idle().address == connected.address)
            restored.refresh()
            val player = restored.idle().info!!.players.single()
            restored.select(player)
            restored.search("Demo", false)
            val item = restored.idle().items.single()
            restored.control(QueueAction.ADD, item)
            check(restored.idle().message.contains(player.name))
            restored.connect("https://ma.example.invalid", "expired", false)
            check(restored.idle().message.contains("令牌"))
            restored.disconnect()
            check(restored.idle().address.isEmpty())
            check(dir.listFiles()!!.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
        val converter = if (Build.VERSION.SDK_INT >= 29)
            android.icu.text.Transliterator.getInstance("Simplified-Traditional") else null
        val refs = ReferenceCatalog(app.httpClient.okHttp) {
            if (Build.VERSION.SDK_INT >= 29) converter?.transliterate(it) ?: it else it
        }
        val local = listOf("稻香", "兰亭序").map { SongTrack(it, it, "周杰伦", "魔杰座") }
        val summary = listOf(SourceId.APPLE_CATALOG, SourceId.MUSICBRAINZ).joinToString { source ->
            val counts = runCatching {
                val report = refs.lookup(local, source, null)
                if (report == null) "no match" else "catalog=" + report.catalog.size + ",matched=" + report.found
            }.getOrElse { it.javaClass.simpleName + " " + it.message?.take(60) }
            source.id + " " + counts
        }
        "Mock auth + vault + search + queue + invalid token + disconnect OK. " + summary
    }
}
