package com.lenomusic.android.playback

import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal val AudioPathSnapshot.bypassFades: Boolean
    get() = fixedDigitalVolume || usbExclusiveReady || (usbConnected && bypassEnabled)

/** Change player gain only. The position clock also handles seeks, pauses and automatic transitions. */
internal class TrackFader(private val player: Player, private val scope: CoroutineScope) : Player.Listener {
    private var rampMs = 0L
    private var ticker: Job? = null

    fun configure(seconds: Int, bypass: Boolean) {
        val duration = if (bypass) 0L else seconds * 1000L
        if (duration == rampMs) return
        rampMs = duration
        refresh()
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (rampMs > 0 && events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_TIMELINE_CHANGED)) refresh()
    }

    private fun refresh() {
        ticker?.cancel()
        if (rampMs == 0L || player.currentMediaItem == null) {
            player.volume = 1f
            return
        }
        ticker = scope.launch {
            do {
                val position = player.currentPosition
                val duration = player.duration
                val gain = fadeGain(position, duration, rampMs, false)
                if (player.volume != gain) player.volume = gain
                if (!player.isPlaying) break
                val nearEdge = position <= rampMs || (duration > 0 && duration - position <= rampMs + 300L)
                delay(if (nearEdge) 20L else 250L)
            } while (player.isPlaying)
        }
    }
}
