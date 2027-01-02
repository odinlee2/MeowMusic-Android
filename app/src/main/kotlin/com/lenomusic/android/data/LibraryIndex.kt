package com.lenomusic.android.data

import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.TrackClassifier
import com.lenomusic.engine.model.TrackLanguage
import java.io.File

internal data class IndexedSong(
    val track: SongTrack,
    val language: TrackLanguage,
    val modified: Long,
    val signature: String,
    val addedAt: Long = modified
)

/** The repository serializes updates. A partial scan may only replace explicitly requested paths. */
internal class LibraryIndex(initial: List<IndexedSong>) {
    private val songs = initial.associateByTo(LinkedHashMap()) { it.track.localPath }

    fun update(
        files: List<File>,
        fullTree: Boolean,
        force: Boolean,
        validCover: (String) -> Boolean,
        extract: (File) -> SongTrack,
        persist: (List<IndexedSong>, Set<String>) -> Unit
    ): List<IndexedSong> {
        // Seed an existing collection from file dates. Later imports may preserve old timestamps.
        val batchTime = if (fullTree && songs.isEmpty()) null else
            maxOf(System.currentTimeMillis(), (songs.values.maxOfOrNull { it.addedAt } ?: 0L) + 1)
        val changed = mutableListOf<IndexedSong>()
        val removed = if (fullTree) songs.keys.toMutableSet() else mutableSetOf()
        for (file in files) {
            val path = file.absolutePath
            if (!file.isFile) {
                removed.add(path)
                continue
            }
            removed.remove(path)
            val modified = file.lastModified()
            val lrc = File(file.parentFile, "${file.nameWithoutExtension}.lrc")
            val signature = buildString {
                append("album-v2:").append(file.length())
                for (side in listOf(lrc, File(file.parentFile, "${file.nameWithoutExtension}.jpg"),
                    File(file.parentFile, "${file.nameWithoutExtension}.png"))) {
                    append(':').append(side.lastModified()).append(':').append(side.length())
                }
            }
            val old = songs[path]
            if (!force && old != null && old.modified == modified && old.signature == signature &&
                validCover(old.track.coverUrl)) continue
            val track = extract(file)
            val sample = if (!lrc.isFile) "" else runCatching {
                lrc.bufferedReader().use { reader ->
                    val buffer = CharArray(800)
                    String(buffer, 0, reader.read(buffer).coerceAtLeast(0))
                }
            }.getOrDefault("")
            changed += IndexedSong(track, TrackClassifier.detectLanguage(track, sample), modified, signature,
                old?.addedAt ?: batchTime ?: modified)
        }
        if (changed.isNotEmpty() || removed.isNotEmpty()) {
            persist(changed, removed)
            removed.forEach { songs.remove(it) }
            changed.forEach { songs[it.track.localPath] = it }
        }
        return songs.values.sortedWith(compareByDescending<IndexedSong> { it.addedAt }
            .thenByDescending { it.modified }.thenBy { it.track.localPath })
    }
}
