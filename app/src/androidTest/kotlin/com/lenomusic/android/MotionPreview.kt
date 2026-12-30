package com.lenomusic.android

import android.app.Instrumentation
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.view.MotionEvent
import android.view.PixelCopy
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.lenomusic.android.data.AppStyle
import com.lenomusic.android.playback.PlaybackQueue
import com.lenomusic.android.playback.PlaybackUiState
import com.lenomusic.android.ui.screens.*
import com.lenomusic.android.ui.state.AppViewModel
import com.lenomusic.android.ui.theme.*
import com.lenomusic.engine.model.LyricMode
import com.lenomusic.engine.model.TrackClassifier
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

// Opt-in only (-e preview motion). Send frames from our own window over instrumentation.
// Controls below are isolated from the audio engine and the user's stored preferences.
internal fun Instrumentation.previewMotion(app: LenoMusicApp, portrait: MainActivity, current: () -> MainActivity) {
    val tracks = runBlocking { withTimeout(7000) { app.repository.localTracksFlow.first { it.isNotEmpty() } } }
    val albums = TrackClassifier.groupByAlbum(tracks.filter { it.playlistName.isBlank() })
    val sample = (albums.firstOrNull { it.coverUrl.isNotEmpty() } ?: albums.first()).tracks
    val i = minOf(2, sample.lastIndex)
    val duration = sample[i].durationSec * 1000L
    val state = PlaybackUiState(PlaybackQueue(sample, i), durationMs = duration, positionMs = duration * 37 / 100)
    val audio = app.usbHiResAudioManager.snapshot.value
    val cfg = runBlocking { app.settingsRepository.settingsFlow.first() }.copy(
        style = AppStyle.JADE, jadeMist = true, jadeRipples = true)
    var mist by mutableStateOf(true)
    var water by mutableStateOf(true)
    var skip = 0
    var lyrics = 0
    runOnMainSync {
        val vm = androidx.lifecycle.ViewModelProvider(portrait)[AppViewModel::class.java]
        vm.openSettings()
        portrait.setContent { LenoMusicTheme(style = cfg.style) { LenoMusicRoot(vm, cfg) } }
    }
    Thread.sleep(1100)
    capture(portrait, "settings", 1)
    runOnMainSync {
        portrait.setContent {
            LenoMusicTheme(style = cfg.style) {
                JadeSurface(Modifier.fillMaxSize(), JadeScene.Player, mist, water) {
                    DeckPlayer(state, audio, LyricMode.ORIG, false, {}, {}, {}, { skip++ }, { skip-- }, {}, {},
                        false, { lyrics++ }, {}, {}, {}, {}, {}, {}, {}, Modifier)
                }
            }
        }
    }
    Thread.sleep(950)
    capture(portrait, "player", 120) { frame ->
        when (frame) {
            16, 83 -> touch(portrait, 0.43f, 0.655f)
            53 -> touch(portrait, 0.73f, 0.658f)
        }
    }
    check(lyrics == 0 && skip == 0) { "Water tap triggered a player action" }
    touch(portrait, 0.5f, 0.36f)
    swipe(portrait)
    check(lyrics == 1 && skip == 1) { "Cover gestures: lyrics=$lyrics skip=$skip" }
    for ((name, flags) in listOf("still" to (false to false), "cloud" to (true to false), "rain" to (false to true))) {
        runOnMainSync { mist = flags.first; water = flags.second }
        // Let the standard press indication from the preceding cover swipe settle first.
        Thread.sleep(if (name == "still") 1100 else 410)
        capture(portrait, name, 2, interval = 980)
    }
    runOnMainSync { portrait.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
    Thread.sleep(1400)
    val wide = current()
    runOnMainSync {
        wide.setContent {
            LenoMusicTheme(style = cfg.style) {
                JadeSurface(Modifier.fillMaxSize(), JadeScene.Wall, mist = true, water = true) {
                    AlbumWall(albums, sample[i], false, {}, { _, _ -> }, {}, {}, {}, {})
                }
            }
        }
    }
    Thread.sleep(1150)
    capture(wide, "wall", 140) { frame ->
        when (frame) {
            36, 92 -> touch(wide, 0.92f, 0.86f)
            12, 64, 119 -> touch(wide, 0.38f, 0.79f)
        }
    }
}

private fun Instrumentation.touch(host: MainActivity, x: Float, y: Float) {
    val start = SystemClock.uptimeMillis()
    send(host, start, x, y, MotionEvent.ACTION_DOWN)
    send(host, start, x, y, MotionEvent.ACTION_UP)
}

private fun Instrumentation.swipe(host: MainActivity) {
    val start = SystemClock.uptimeMillis()
    send(host, start, 0.75f, 0.35f, MotionEvent.ACTION_DOWN)
    repeat(12) {
        Thread.sleep(18)
        send(host, start, 0.75f - (it + 1) * 0.04f, 0.35f, MotionEvent.ACTION_MOVE)
    }
    send(host, start, 0.27f, 0.35f, MotionEvent.ACTION_UP)
}

private fun Instrumentation.send(host: MainActivity, start: Long, x: Float, y: Float, action: Int) {
    runOnMainSync {
        val view = host.window.decorView
        val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, view.width * x, view.height * y, 0)
        try { host.dispatchTouchEvent(event) } finally { event.recycle() }
    }
}

private fun Instrumentation.capture(
    host: MainActivity, name: String, count: Int, interval: Long = 50L, action: (Int) -> Unit = {}
) {
    val decor = host.window.decorView
    val bitmap = Bitmap.createBitmap(decor.width / 2, decor.height / 2, Bitmap.Config.ARGB_8888)
    val output = ByteArrayOutputStream()
    val handler = Handler(Looper.getMainLooper())
    val start = SystemClock.uptimeMillis()
    repeat(count) { frame ->
        Thread.sleep((start + interval * frame - SystemClock.uptimeMillis()).coerceAtLeast(0L))
        action(frame)
        val latch = CountDownLatch(1)
        var result = -1
        PixelCopy.request(host.window, bitmap, { result = it; latch.countDown() }, handler)
        check(latch.await(2, TimeUnit.SECONDS) && result == PixelCopy.SUCCESS)
        output.reset()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 91, output)
        sendStatus(1, Bundle().apply {
            putString("frame", "$name-$frame " + Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP))
        })
    }
    bitmap.recycle()
    sendStatus(1, Bundle().apply { putString("elapsed", "$name " + (SystemClock.uptimeMillis() - start)) })
}

// Exercise the real cover and track hit targets without starting playback or changing the theme.
internal fun Instrumentation.previewFlip(app: LenoMusicApp, portrait: MainActivity, current: () -> MainActivity) {
    val tracks = runBlocking { withTimeout(7000) { app.repository.localTracksFlow.first { it.isNotEmpty() } } }
    val albums = TrackClassifier.groupByAlbum(tracks.filter { it.playlistName.isBlank() })
    val sample = albums.first { it.tracks.size >= 4 && it.coverUrl.isNotEmpty() }
    runOnMainSync { portrait.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
    Thread.sleep(1200)
    val wide = current()
    for (style in AppStyle.entries) {
        var selected by mutableIntStateOf(1)
        var picks = 0
        runOnMainSync {
            wide.setContent {
                LenoMusicTheme(style = style) {
                    AlbumWall(albums, sample.tracks[selected], true, {}, { list, index ->
                        check(list == sample.tracks)
                        selected = index
                        picks++
                    }, {}, {}, {}, {})
                }
            }
        }
        Thread.sleep(850)
        touch(wide, 0.50f, 0.45f)
        Thread.sleep(170)
        capture(wide, style.key + "-turn", 1)
        Thread.sleep(550)
        capture(wide, style.key + "-back", 1)
        touch(wide, 0.50f, 0.55f)
        Thread.sleep(720)
        capture(wide, style.key + "-selected", 1)
        check(picks == 1) { "No track selected for " + style.key }
        val firstPick = selected
        touch(wide, 0.50f, 0.69f)
        Thread.sleep(660)
        check(picks == 2 && selected != firstPick) { "Track list closed after selection for " + style.key }
        capture(wide, style.key + "-second", 1)
        touch(wide, 0.12f, 0.5f)
        Thread.sleep(660)
        capture(wide, style.key + "-dismiss", 1)
        check(picks == 2) { "Outside tap changed track for " + style.key }
    }
}

// Run with -e preview scroll. No screenshots or audio during frame sampling.
internal fun Instrumentation.measureScroll(app: LenoMusicApp, portrait: MainActivity, current: () -> MainActivity) {
    val tracks = runBlocking { withTimeout(7000) { app.repository.localTracksFlow.first { it.isNotEmpty() } } }
    val albums = TrackClassifier.groupByAlbum(tracks.filter { it.playlistName.isBlank() })
    check(albums.size >= 3)
    runOnMainSync { portrait.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
    Thread.sleep(1250)
    val wide = current()
    val worker = android.os.HandlerThread("wall-metrics").apply { start() }
    try {
        for (style in listOf(AppStyle.JADE, AppStyle.CLASSIC)) {
            runOnMainSync {
                wide.setContent {
                    LenoMusicTheme(style = style) {
                        JadeSurface(Modifier.fillMaxSize(), JadeScene.Wall, mist = true, water = true) {
                            AlbumWall(albums, null, false, {}, { _, _ -> }, {}, {}, {}, {})
                        }
                    }
                }
            }
            Thread.sleep(1200)
            swipe(wide)
            Thread.sleep(750)
            val frames = java.util.concurrent.CopyOnWriteArrayList<Long>()
            val samples = java.util.concurrent.CopyOnWriteArrayList<LongArray>()
            val listener = android.view.Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
                samples.add(LongArray(9) { metrics.getMetric(it) })
                frames.add(metrics.getMetric(android.view.FrameMetrics.TOTAL_DURATION))
            }
            runOnMainSync { wide.window.addOnFrameMetricsAvailableListener(listener, Handler(worker.looper)) }
            repeat(6) {
                swipe(wide)
                Thread.sleep(480)
            }
            runOnMainSync { wide.window.removeOnFrameMetricsAvailableListener(listener) }
            val sorted = frames.sorted()
            check(sorted.isNotEmpty())
            sendStatus(1, Bundle().apply {
                val worst = samples.sortedByDescending { it[8] }.take(75)
                putString("phases", (0..8).joinToString { i -> (worst.map { it[i] }.average() / 1e6).toInt().toString() })
                putString("scroll", style.key + " frames=" + sorted.size +
                    " p95ms=" + sorted[sorted.size * 95 / 100] / 1e6 +
                    " over16ms=" + sorted.count { it > 16_666_667L } +
                    " over33ms=" + sorted.count { it > 33_333_333L })
            })
        }
    } finally {
        worker.quitSafely()
    }
}

// Read-only USB settings check, without touching permission, volume or clipboard controls.
internal fun Instrumentation.previewUsb(host: MainActivity) {
    runOnMainSync { androidx.lifecycle.ViewModelProvider(host)[AppViewModel::class.java].openSettings() }
    Thread.sleep(920)
    repeat(2) { page ->
        val start = SystemClock.uptimeMillis()
        send(host, start, 0.48f, 0.81f, MotionEvent.ACTION_DOWN)
        repeat(18) {
            Thread.sleep(20)
            send(host, start, 0.48f, 0.81f - (it + 1) * 0.026f, MotionEvent.ACTION_MOVE)
        }
        Thread.sleep(140)
        send(host, start, 0.48f, 0.342f, MotionEvent.ACTION_UP)
        Thread.sleep(600)
        capture(host, "usbpage$page", 1)
    }
}

internal fun Instrumentation.previewTape(app: LenoMusicApp, host: MainActivity, current: () -> MainActivity) {
    val tracks = runBlocking { withTimeout(7000) { app.repository.localTracksFlow.first { it.isNotEmpty() } } }
    val albums = TrackClassifier.groupByAlbum(tracks.filter { it.playlistName.isBlank() })
    val sample = (albums.firstOrNull { it.coverUrl.isNotEmpty() } ?: albums.first()).tracks
    val state = PlaybackUiState(PlaybackQueue(sample, 0), isPlaying = true, durationMs = 200000, positionMs = 46000)
    val audio = app.usbHiResAudioManager.snapshot.value
    val cfg = runBlocking { app.settingsRepository.settingsFlow.first() }.copy(style = AppStyle.WALKMAN)
    var skip = 0
    var lyrics = 0
    runOnMainSync {
        val vm = androidx.lifecycle.ViewModelProvider(host)[AppViewModel::class.java]
        host.setContent { LenoMusicTheme(style = cfg.style) { LenoMusicRoot(vm, cfg) } }
    }
    Thread.sleep(1300)
    capture(host, "tapelib", 1)
    runOnMainSync {
        androidx.lifecycle.ViewModelProvider(host)[AppViewModel::class.java].openSettings()
    }
    Thread.sleep(900)
    capture(host, "tapesettings", 1)
    runOnMainSync {
        host.setContent {
            LenoMusicTheme(style = cfg.style) {
                DeckPlayer(state, audio, LyricMode.ORIG, false, {}, {}, {}, { skip++ }, { skip-- }, {}, {},
                    false, { lyrics++ }, {}, {}, {}, {}, {}, {}, {}, Modifier)
            }
        }
    }
    Thread.sleep(950)
    capture(host, "tape", 2, interval = 350)
    touch(host, .50f, .36f)
    swipe(host)
    check(lyrics == 1 && skip == 1) { "lyrics=$lyrics skip=$skip" }
    runOnMainSync { host.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
    Thread.sleep(1400)
    val wide = current()
    runOnMainSync {
        wide.setContent {
            LenoMusicTheme(style = cfg.style) {
                AlbumWall(albums, sample.first(), false, {}, { _, _ -> }, {}, {}, {}, {})
            }
        }
    }
    Thread.sleep(1000)
    capture(wide, "tapewall", 1)
}
