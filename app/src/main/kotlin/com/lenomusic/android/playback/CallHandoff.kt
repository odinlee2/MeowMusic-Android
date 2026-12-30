package com.lenomusic.android.playback

import android.media.AudioManager
import android.os.Build
import android.os.Handler
import androidx.annotation.RequiresApi
import java.util.concurrent.Executor

/** Only a stable return to normal mode permits reclaiming the DAC. */
internal class CallHandoff(
    initialMode: Int,
    private val schedule: (Runnable) -> Unit,
    private val cancel: (Runnable) -> Unit,
    private val readMode: () -> Int,
    private val changed: (Boolean) -> Unit
) {
    var active = initialMode != AudioManager.MODE_NORMAL
        private set
    private var pending = false
    private val restore = Runnable {
        pending = false
        if (active && readMode() == AudioManager.MODE_NORMAL) {
            active = false
            changed(false)
        }
    }

    fun update(mode: Int) {
        if (mode != AudioManager.MODE_NORMAL) {
            close()
            if (!active) {
                active = true
                changed(true)
            }
        } else if (active && !pending) {
            pending = true
            schedule(restore)
        }
    }

    fun close() {
        if (pending) cancel(restore)
        pending = false
    }
}

/** Observe the system mode without requesting phone state, call log or microphone access. */
internal class CallModeMonitor(
    private val audio: AudioManager,
    private val handler: Handler,
    private val handoff: CallHandoff
) {
    private var unregister: (() -> Unit)? = null
    private var scheduled = false
    private var connected = false
    private val poll = object : Runnable {
        override fun run() {
            scheduled = false
            handoff.update(audio.mode)
            usbPresent(connected)
        }
    }

    @RequiresApi(31)
    private fun listen(): () -> Unit {
        val listener = AudioManager.OnModeChangedListener { handoff.update(it) }
        audio.addOnModeChangedListener(Executor { handler.post(it) }, listener)
        return { audio.removeOnModeChangedListener(listener) }
    }

    fun start() {
        if (Build.VERSION.SDK_INT >= 31) unregister = runCatching { listen() }.getOrNull()
        handoff.update(audio.mode)
    }

    fun usbPresent(present: Boolean) {
        if (unregister != null) return
        connected = present
        if ((present || handoff.active) && !scheduled) {
            scheduled = true
            handler.postDelayed(poll, 350L)
        }
    }

    fun close() {
        unregister?.invoke()
        handler.removeCallbacks(poll)
        handoff.close()
    }
}
