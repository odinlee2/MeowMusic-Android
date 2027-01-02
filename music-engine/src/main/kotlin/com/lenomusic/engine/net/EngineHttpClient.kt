package com.lenomusic.engine.net

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class HttpResp(
    val code: Int,
    val bodyBytes: ByteArray,
    val headers: Map<String, String>
) {
    val isOk: Boolean get() = code in 200..299
    val bodyText: String get() = bodyBytes.toString(Charsets.UTF_8)
    fun header(name: String): String =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value.orEmpty()
}

/**
 * Shared OkHttp wrapper mirroring LenoMusic's per-source header isolation,
 * redirect inspection, and platform certificate and hostname validation.
 */
class EngineHttpClient(
    private val defaultUserAgent: String = DEFAULT_UA,
    connectTimeoutSec: Long = 15,
    readTimeoutSec: Long = 20
) {
    val okHttp: OkHttpClient
    val downloadClient: OkHttpClient
    private val noRedirectClient: OkHttpClient

    init {
        okHttp = OkHttpClient.Builder()
            .connectTimeout(connectTimeoutSec, TimeUnit.SECONDS)
            .readTimeout(readTimeoutSec, TimeUnit.SECONDS)
            .writeTimeout(readTimeoutSec, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(false)
            .build()
        // Mirrors LenoMusic's setDownloadTimeouts(true): no total call timeout so large full-200
        // audio downloads over slower links finish cleanly, while stalled reads still time out.
        downloadClient = okHttp.newBuilder()
            .callTimeout(0, TimeUnit.SECONDS)
            .connectTimeout(connectTimeoutSec, TimeUnit.SECONDS)
            .readTimeout(maxOf(readTimeoutSec, 30L), TimeUnit.SECONDS)
            .writeTimeout(maxOf(readTimeoutSec, 30L), TimeUnit.SECONDS)
            .build()
        noRedirectClient = okHttp.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    fun resolveFinalUrl(url: String, headers: Map<String, String> = emptyMap()): String {
        val req = Request.Builder().url(url).apply {
            applyHeaders(headers)
        }.get().build()
        return runCatching {
            okHttp.newCall(req).execute().use { resp ->
                resp.request.url.toString().ifBlank { url }
            }
        }.getOrDefault(url)
    }

    fun get(url: String, headers: Map<String, String> = emptyMap(), followRedirects: Boolean = true): HttpResp {
        val req = Request.Builder().url(url).apply {
            applyHeaders(headers)
        }.get().build()
        return execute(if (followRedirects) okHttp else noRedirectClient, req)
    }

    fun head(url: String, headers: Map<String, String> = emptyMap()): HttpResp {
        val req = Request.Builder().url(url).apply {
            applyHeaders(headers)
        }.head().build()
        return execute(okHttp, req)
    }

    fun postForm(url: String, formBody: String, headers: Map<String, String> = emptyMap()): HttpResp {
        val body = formBody.toRequestBody(FORM_MEDIA_TYPE)
        val req = Request.Builder().url(url).apply {
            applyHeaders(headers)
        }.post(body).build()
        return execute(okHttp, req)
    }

    fun postJson(url: String, jsonBody: String, headers: Map<String, String> = emptyMap()): HttpResp {
        val body = jsonBody.toRequestBody(JSON_MEDIA_TYPE)
        val req = Request.Builder().url(url).apply {
            applyHeaders(headers)
        }.post(body).build()
        return execute(okHttp, req)
    }

    private fun Request.Builder.applyHeaders(headers: Map<String, String>) {
        var hasUa = false
        for ((k, v) in headers) {
            if (k.equals("User-Agent", ignoreCase = true)) hasUa = true
            header(k, v)
        }
        if (!hasUa) {
            header("User-Agent", defaultUserAgent)
        }
    }

    // Synchronous adapters may issue several requests on one IO worker for a single track.
    // A stalled service must not consume a full socket timeout for every fallback.
    val health = SourceHealth()
    private val searchName = ThreadLocal<String>()

    internal fun <T> observeSearch(name: String, block: () -> T): T {
        searchName.set(name)
        return try { block() } finally { searchName.remove() }
    }

    private val deadlineNanos = ThreadLocal<Long>()

    internal fun <T> withProbeBudget(millis: Long, block: () -> T): T {
        val previous = deadlineNanos.get()
        val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis)
        deadlineNanos.set(if (previous == null) end else minOf(end, previous))
        return try {
            block()
        } finally {
            if (previous == null) deadlineNanos.remove() else deadlineNanos.set(previous)
        }
    }

    private fun execute(client: OkHttpClient, request: Request): HttpResp {
        val service = when {
            deadlineNanos.get() != null -> request.url.host
            searchName.get() != null -> searchName.get() + " · " + request.url.host
            else -> null
        }
        if (service != null && health.cooling(service)) return HttpResp(-1, ByteArray(0), emptyMap())
        val start = System.nanoTime()
        var failure = ""
        val response = runCatching {
            val call = client.newCall(request)
            deadlineNanos.get()?.let { end ->
                val remaining = end - System.nanoTime()
                if (remaining <= 0) return HttpResp(-1, ByteArray(0), emptyMap())
                call.timeout().timeout(minOf(remaining, TimeUnit.SECONDS.toNanos(3)), TimeUnit.NANOSECONDS)
            }
            call.execute().use { resp ->
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                val map = LinkedHashMap<String, String>()
                for (i in 0 until resp.headers.size) {
                    map[resp.headers.name(i)] = resp.headers.value(i)
                }
                HttpResp(resp.code, bytes, map)
            }
        }.getOrElse {
            failure = when (it) {
                is java.net.UnknownHostException -> "域名解析失败"
                is javax.net.ssl.SSLException -> "TLS 失败"
                is java.io.InterruptedIOException -> "超时"
                else -> "连接失败"
            }
            HttpResp(-1, ByteArray(0), emptyMap())
        }
        if (service != null) health.record(service, response.code,
            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start), failure)
        return response
    }

    companion object {
        const val DEFAULT_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/148.0.0.0 Safari/537.36"
        private val FORM_MEDIA_TYPE = "application/x-www-form-urlencoded; charset=utf-8".toMediaType()
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun urlEncode(value: String): String =
            URLEncoder.encode(value, "UTF-8").replace("+", "%20")

        fun buildQuery(params: Map<String, String>): String =
            params.entries.joinToString("&") { (k, v) -> "${urlEncode(k)}=${urlEncode(v)}" }

        fun formEncode(params: Map<String, String>): String =
            params.entries.joinToString("&") { (k, v) ->
                "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
            }
    }
}
