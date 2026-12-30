package com.lenomusic.android.playback

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal data class CachedSlice(val position: Long, val length: Long, val file: File)

/** Only promote a contiguous, committed prefix. Eviction mid-copy must leave any old resume file intact. */
internal fun copyCachedPrefix(slices: List<CachedSlice>, total: Long, part: File): Long {
    if (total <= 0) return 0
    var bytes = 0L
    val prefix = slices.takeWhile { slice ->
        if (slice.position != bytes || slice.length !in 1..(total - bytes) || slice.file.length() != slice.length) {
            false
        } else {
            bytes += slice.length
            true
        }
    }
    if (bytes <= part.length()) return 0
    val tmp = File.createTempFile(".preview-", ".tmp", part.absoluteFile.parentFile)
    try {
        tmp.outputStream().buffered().use { out ->
            prefix.forEach { slice ->
                if (slice.file.inputStream().use { it.copyTo(out, 65536) } != slice.length) return 0
            }
        }
        Files.move(tmp.toPath(), part.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        return bytes
    } finally {
        tmp.delete()
    }
}
