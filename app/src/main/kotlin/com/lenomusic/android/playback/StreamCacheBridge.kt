package com.lenomusic.android.playback

import android.content.Context
import com.lenomusic.engine.model.FormatUtils
import com.lenomusic.engine.model.SongTrack
import java.io.File

/**
 * Manages temporary stream-while-playing cache files so:
 * 1) Streaming a track defaults to temporary cache without polluting the user's download folder.
 * 2) Clicking "Download" on a currently streaming track can reuse already-fetched bytes.
 * 3) If user enables "Keep stream cache as download", completed cache can be promoted into downloads.
 */
class StreamCacheBridge(context: Context) {
    private val cacheDir = File(context.cacheDir, "stream_cache").apply { mkdirs() }

    fun cacheFileFor(track: SongTrack): File {
        val safeKey = FormatUtils.sanitizeFileName("${track.source.id}_${track.id}")
        val ext = track.ext.ifBlank { "mp3" }
        return File(cacheDir, "$safeKey.$ext.part")
    }

    fun findReusablePart(track: SongTrack): File? {
        val f = cacheFileFor(track)
        return if (f.exists() && f.length() > 0L) f else null
    }

    fun trimCache(maxBytes: Long = 300L * 1024L * 1024L) {
        val files = cacheDir.listFiles()?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total <= maxBytes) break
            total -= f.length()
            f.delete()
        }
    }

    fun clearAll() {
        cacheDir.listFiles()?.forEach { it.delete() }
    }
}
