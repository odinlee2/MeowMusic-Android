package com.lenomusic.android.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSink
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.SimpleCache
import com.lenomusic.engine.model.FormatUtils
import com.lenomusic.engine.model.SongTrack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.security.MessageDigest
import java.util.TreeSet

/** One process-wide cache. Local file/content URIs are handled outside the HTTP cache. */
@OptIn(UnstableApi::class)
class StreamCacheBridge(private val context: Context) {
    private val used = MutableStateFlow(0L)
    val usedBytes = used.asStateFlow()
    private val evictor = PreviewEvictor { used.value = it }
    private val cache by lazy {
        SimpleCache(File(context.cacheDir, "preview_media3"), evictor, StandaloneDatabaseProvider(context))
    }

    companion object {
        fun computePreviewKey(track: SongTrack): String {
            val identity = track.id.ifBlank {
                "${track.name}\n${track.artist}\n${track.album}\n${track.durationSec}"
            }
            val ext = FormatUtils.extFromUrl(track.directUrl).ifBlank { track.ext.lowercase() }
            val variant = if (track.sizeBytes > 0) track.sizeBytes.toString() else track.directUrl
            val raw = "${track.source.id}\n$identity\n$ext\n$variant"
            return MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
                .joinToString("") { "%02x".format(it) }
        }
    }

    fun playbackFactory(): DataSource.Factory {
        val sinkFactory = CacheDataSink.Factory().setCache(cache).setFragmentSize(2L * 1024 * 1024)
        val http = CacheDataSource.Factory()
            .setCache(cache)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .setUpstreamDataSourceFactory(DefaultHttpDataSource.Factory())
            .setCacheWriteDataSinkFactory {
                val sink = sinkFactory.createDataSink()
                object : DataSink by sink {
                    override fun open(dataSpec: DataSpec) {
                        // Make committed fragments available to downloads during long tracks.
                        sink.open(dataSpec.buildUpon()
                            .setFlags(dataSpec.flags or DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION).build())
                    }
                }
            }
        return DefaultDataSource.Factory(context, http)
    }

    /** Let the player commit its first fragment before an automatic save starts a second request. */
    suspend fun awaitFirstFragment(track: SongTrack) {
        val key = computePreviewKey(track)
        withTimeoutOrNull(6000L) {
            used.first { cache.getCachedLength(key, 0L, Long.MAX_VALUE) > 0L }
        }
    }

    fun reuse(track: SongTrack, total: Long, part: File): Long = runCatching {
        val key = computePreviewKey(track)
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        if (length > 0 && total > 0 && length != total) return 0L
        val slices = cache.getCachedSpans(key).mapNotNull { span ->
            span.file?.let { CachedSlice(span.position, span.length, it) }
        }
        copyCachedPrefix(slices, total, part)
    }.getOrDefault(0L)

    fun setLimit(mb: Int) {
        // Wait for SimpleCache initialization before entering its monitor.
        cache.checkInitialization()
        synchronized(cache) { evictor.resize(cache, mb.coerceIn(100, 1024) * 1024L * 1024) }
    }

    fun clearAll() {
        cache.keys.forEach { cache.removeResource(it) }
    }
}

/** SimpleCache serializes notifications. Spans are sorted by last read, with a stable tie-breaker. */
@OptIn(UnstableApi::class)
private class PreviewEvictor(private val report: (Long) -> Unit) : CacheEvictor {
    private var limit = 1024L * 1024 * 1024
    private val lru = TreeSet(compareBy<CacheSpan>({ it.lastTouchTimestamp }, { it.key }, { it.position }))
    override fun requiresCacheSpanTouches() = true
    override fun onCacheInitialized() = Unit
    override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) = Unit

    fun resize(cache: Cache, maxBytes: Long) {
        limit = maxBytes
        while (cache.cacheSpace > limit) cache.removeSpan(lru.pollFirst() ?: break)
        report(cache.cacheSpace)
    }

    override fun onSpanAdded(cache: Cache, span: CacheSpan) {
        lru.add(span)
        resize(cache, limit)
    }

    override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
        lru.remove(span)
        report(cache.cacheSpace)
    }

    override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) {
        lru.remove(oldSpan)
        lru.add(newSpan)
    }
}
