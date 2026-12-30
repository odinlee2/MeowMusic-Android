package com.lenomusic.android

import android.media.AudioManager
import com.lenomusic.android.playback.CallHandoff
import org.junit.Assert.*
import org.junit.Test

class CallHandoffTest {
    private var mode = AudioManager.MODE_NORMAL
    private val events = mutableListOf<Boolean>()
    private val pending = mutableListOf<Runnable>()
    private fun guard() = CallHandoff(mode, { pending.add(it) }, { pending.remove(it) },
        { mode }, { events.add(it) })
    private fun CallHandoff.change(value: Int) {
        mode = value
        update(value)
    }

    @Test fun ringingAndAnswerReleaseOnceAndWaitForStableNormal() {
        val g = guard()
        g.change(AudioManager.MODE_RINGTONE)
        g.change(AudioManager.MODE_IN_CALL)
        g.change(AudioManager.MODE_NORMAL)
        g.change(AudioManager.MODE_NORMAL)
        assertTrue(g.active)
        assertEquals(listOf(true), events)
        pending.single().run()
        assertEquals(listOf(true, false), events)
        assertFalse(g.active)
    }

    @Test fun answeringOrSecondCallCancelsReclaim() {
        val g = guard()
        g.change(AudioManager.MODE_RINGTONE)
        g.change(AudioManager.MODE_NORMAL)
        g.change(AudioManager.MODE_IN_CALL)
        assertTrue(pending.isEmpty())
        assertTrue(g.active)
        assertEquals(listOf(true), events)
    }

    @Test fun launchInCallAndModeChangesBeforeDelayedRecheck() {
        mode = AudioManager.MODE_IN_CALL
        val g = guard()
        assertTrue(g.active)
        g.change(AudioManager.MODE_NORMAL)
        mode = AudioManager.MODE_IN_COMMUNICATION
        pending.removeAt(0).run()
        assertTrue(g.active)
        assertTrue(events.isEmpty())
        g.change(AudioManager.MODE_NORMAL)
        pending.single().run()
        assertEquals(listOf(false), events)
    }

    @Test fun rejectCallAndShutdownDoNotReclaimEarly() {
        val g = guard()
        g.change(AudioManager.MODE_NORMAL)
        assertTrue(pending.isEmpty())
        g.change(AudioManager.MODE_RINGTONE)
        g.change(AudioManager.MODE_NORMAL)
        g.close()
        assertTrue(pending.isEmpty())
        assertEquals(listOf(true), events)
    }
}
