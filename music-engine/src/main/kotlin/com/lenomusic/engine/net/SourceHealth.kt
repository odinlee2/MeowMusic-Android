package com.lenomusic.engine.net

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.TimeUnit

data class ServiceStatus(val message: String, val millis: Long, val failures: Int, val retryAt: Long)

/** Observe real requests only. Don't probe audio, persist URLs, or disable a source on empty results. */
class SourceHealth(private val now: () -> Long = { TimeUnit.NANOSECONDS.toMillis(System.nanoTime()) }) {
    private val mutable = MutableStateFlow<Map<String, ServiceStatus>>(emptyMap())
    val statuses = mutable.asStateFlow()
    fun cooling(name: String) = (mutable.value[name]?.retryAt ?: Long.MIN_VALUE) > now()

    @Synchronized fun reset() { mutable.value = emptyMap() }

    @Synchronized fun record(name: String, code: Int, millis: Long, reason: String = "") {
        val before = mutable.value[name]
        val failed = code < 0 || code == 429 || code in 500..599
        val count = if (failed) (before?.failures ?: 0) + 1 else 0
        val label = when {
            reason.isNotBlank() -> reason
            code in 200..399 -> "正常响应"
            code == 429 -> "请求过多"
            code == 401 || code == 403 -> "访问受限"
            code < 0 -> "网络异常"
            else -> "HTTP $code"
        }
        val until = if (count >= 3 || code == 429) now() + 60_000 else Long.MIN_VALUE
        mutable.value = mutable.value + (name to ServiceStatus(label, millis, count, until))
    }
}
