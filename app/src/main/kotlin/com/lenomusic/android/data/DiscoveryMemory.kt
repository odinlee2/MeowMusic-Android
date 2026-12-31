package com.lenomusic.android.data

import android.content.SharedPreferences
import androidx.core.content.edit
import com.lenomusic.engine.discovery.DiscoveryPlan
import com.lenomusic.engine.discovery.Exploration
import com.lenomusic.engine.discovery.songKey
import com.lenomusic.engine.model.SongTrack
import java.time.LocalTime

// Only normalized identifiers and expiry times are stored, never playable URLs.
internal class DiscoveryMemory(private val prefs: SharedPreferences) {
    private val day = 86_400_000L
    var mode: Exploration
        get() = Exploration.entries.firstOrNull { it.name == prefs.getString("mode", null) } ?: Exploration.BALANCED
        set(value) { prefs.edit { putString("mode", value.name) } }

    fun active(prefix: String): Set<String> {
        val now = System.currentTimeMillis()
        return prefs.all.mapNotNull { (key, until) ->
            if (key.startsWith(prefix) && until is Long && until > now) key.removePrefix(prefix) else null
        }.toSet()
    }

    fun plan(prefix: String) = DiscoveryPlan(
        mode, active("seen:$prefix") + if (prefix == "song") active("played:") else emptySet(),
        active("hide:$prefix") + if (prefix == "song") active("skip:") else emptySet(),
        LocalTime.now().hour,
        excludedLists = active("hide:list")
    )

    fun rememberBatch(prefix: String, keys: List<String>) {
        val now = System.currentTimeMillis()
        prefs.edit {
            val live = prefs.all.filter { (key, value) ->
                if (value is Long && value <= now) remove(key)
                key.startsWith("seen:") && value is Long && value > now
            }
            if (live.size > 1500) live.entries.sortedBy { it.value as Long }.take(live.size - 1500).forEach { remove(it.key) }
            keys.forEach { putLong("seen:$prefix$it", now + if (prefix == "song") day else 2 * day) }
        }
    }

    fun hide(prefix: String, key: String) {
        prefs.edit { putLong("hide:$prefix$key", System.currentTimeMillis() + 90 * day) }
    }

    fun restoreHidden() {
        prefs.edit { prefs.all.keys.filter { it.startsWith("hide:") }.forEach { remove(it) } }
    }

    fun signal(kind: String, track: SongTrack, days: Int = 30) {
        prefs.edit { putLong(kind + ":" + songKey(track.name, track.artist), System.currentTimeMillis() + days * day) }
    }

    // Called on the same serial dispatcher as playback statistics.
    fun completed(track: SongTrack, repeat: Boolean) {
        val key = songKey(track.name, track.artist)
        prefs.edit {
            remove("skip:$key")
            remove("early:$key")
            putLong("played:$key", System.currentTimeMillis() + 3 * day)
        }
        if (repeat) signal("loop", track)
    }

    fun skipped(track: SongTrack) {
        val key = songKey(track.name, track.artist)
        val now = System.currentTimeMillis()
        if (prefs.getLong("early:$key", 0L) > now) signal("skip", track, 14)
        signal("early", track, 14)
    }
}
