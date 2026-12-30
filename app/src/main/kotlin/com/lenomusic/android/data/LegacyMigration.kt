package com.lenomusic.android.data

import java.io.File
import java.nio.file.Files

/** Compare bytes only for name collisions. A size match alone is not enough to discard a file. */
private fun sameContents(first: File, second: File): Boolean {
    if (!second.isFile || first.length() != second.length()) return false
    val left = ByteArray(64 * 1024)
    val right = ByteArray(left.size)
    first.inputStream().use { a ->
        second.inputStream().use { b ->
            while (true) {
                val size = a.read(left)
                if (size < 0) return b.read() < 0
                var count = 0
                while (count < size) {
                    val n = b.read(right, count, size - count)
                    if (n < 0) return false
                    count += n
                }
                for (i in 0 until size) if (left[i] != right[i]) return false
            }
        }
    }
}

/** Publish audio last so a failed copy can be retried from the original directory. */
internal fun migrateSong(source: File, directory: File): File? = runCatching {
    val sides = listOf("lrc", "lrcx", "jpg", "png").map {
        File(source.parentFile, "${source.nameWithoutExtension}.$it")
    }.filter { it.isFile }
    for (number in 1..1000) {
        val stem = source.nameWithoutExtension + if (number == 1) "" else " ($number)"
        val audio = File(directory, "$stem.${source.extension}")
        val files = sides.map { it to File(directory, "$stem.${it.extension}") } + (source to audio)
        val (existing, missing) = files.partition { it.second.exists() }
        if (existing.any { (src, dst) -> !sameContents(src, dst) }) continue
        for ((src, dst) in missing) {
            val tmp = File.createTempFile(".migrate-", ".tmp", directory)
            try {
                src.inputStream().use { input -> tmp.outputStream().use { input.copyTo(it, 65536) } }
                check(tmp.length() == src.length())
                Files.move(tmp.toPath(), dst.toPath())
            } finally {
                tmp.delete()
            }
        }
        check(source.delete())
        sides.forEach { it.delete() }
        return@runCatching audio
    }
    null
}.getOrNull()
