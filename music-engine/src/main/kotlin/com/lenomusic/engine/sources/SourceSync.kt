package com.lenomusic.engine.sources

import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

class SourceSync(client: OkHttpClient) {
    private val http = client.newBuilder().followRedirects(false)
        .callTimeout(15, TimeUnit.SECONDS).build()

    private fun read(url: String, accept: String = "text/plain"): String {
        val request = Request.Builder().url(url).header("Accept", accept).build()
        return http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val stream = response.body?.source() ?: throw IOException("Empty response")
            require(!stream.request(256 * 1024L))
            stream.readUtf8()
        }
    }

    suspend fun fetch(previousRevision: String?): Pair<String, SourceConfig>? = withContext(Dispatchers.IO) {
        val repo = "cheng8214/LenoMusicSources"
        val sha = read("https://api.github.com/repos/$repo/commits/main", "application/vnd.github.sha").trim()
        require(sha.matches(Regex("[a-f0-9]{40}")))
        if (sha == previousRevision) return@withContext null
        val base = "https://raw.githubusercontent.com/$repo/$sha/"
        val manifest = read(base + "plugins/sources-manifest.json")
        val modules = SourceConfig.files.values.associateWith { async { read(base + it) } }
        sha to SourceConfig.fromUpstream(manifest, modules.mapValues { it.value.await() })
    }
}
