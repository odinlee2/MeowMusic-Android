package com.lenomusic.android.playback

import android.content.Context
import com.lenomusic.engine.model.FormatUtils
import com.lenomusic.engine.model.SongTrack
import java.io.File
import java.security.MessageDigest

/**
 * Manages temporary stream-while-playing cache files (aligned with LenoMusic PR #42 `preview_base`):
 * 1) Isolates cached previews by SHA-256(source, id, ext, sizeBytes) so same-name tracks from
 *    different albums/sources/qualities never collide or play stale versions.
 * 2) Clicking "Download" on a currently streaming track can reuse already-fetched bytes.
 * 3) If user enables "Keep stream cache as download", completed cache can be promoted into downloads.
 */
class StreamCacheBridge(context: Context) {
    private val cacheDir = File(context.cacheDir, "stream_cache").apply { mkdirs() }

    fun previewKeyFor(track: SongTrack): String = computePreviewKey(track)

    companion object {
        fun computePreviewKey(track: SongTrack): String {
            val identity = track.id.ifBlank {
                "${track.name}\n${track.artist}\n${track.album}\n${track.durationSec}"
            }
            val raw = "${track.source.id}\n$identity\n${track.ext}\n${track.sizeBytes}"
            val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
            val hex = digest.joinToString("") { "%02x".format(it) }.take(24)
            val label = FormatUtils.sanitizeFileName("${track.name} - ${track.artist}").take(64)
            return "[$hex] $label"
        }
    }

    fun cacheFileFor(track: SongTrack): File {
        val ext = track.ext.ifBlank { "mp3" }.lowercase()
        return File(cacheDir, "${previewKeyFor(track)}.$ext.part")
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
