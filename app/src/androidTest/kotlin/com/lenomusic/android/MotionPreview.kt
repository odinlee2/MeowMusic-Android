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
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.core.view.descendants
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
    val sample = albums.firstOrNull { it.title.equals("BOOTLEG", true) && it.tracks.size >= 8 }
        ?: albums.first { it.tracks.size >= 4 && it.coverUrl.isNotEmpty() }
    runOnMainSync { portrait.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
    Thread.sleep(1200)
    val wide = current()
    for (style in AppStyle.entries) {
        var selected by mutableIntStateOf(1)
        var picks = 0
        val opened = java.util.concurrent.atomic.AtomicBoolean()
        runOnMainSync {
            wide.setContent {
                LenoMusicTheme(style = style) {
                    AlbumWall(albums, sample.tracks[selected], true, {}, { list, index ->
                        check(list == sample.tracks)
                        selected = index
                        picks++
                    }, {}, {}, {}, {}, resolveOrder = { opened.set(true) })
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
        if (style == AppStyle.WALKMAN && sample.tracks.size >= 8) {
            val start = SystemClock.uptimeMillis()
            send(wide, start, .5f, .85f, MotionEvent.ACTION_DOWN)
            repeat(9) {
                Thread.sleep(12)
                send(wide, start, .5f, .85f - (it + 1) * .061f, MotionEvent.ACTION_MOVE)
            }
            send(wide, start, .5f, .30f, MotionEvent.ACTION_UP)
            Thread.sleep(1350)
            touch(wide, .5f, .78f)
            Thread.sleep(420)
            check(picks == 3 && selected >= AlbumTape(sample.tracks).sides.last().start) {
                "Last side did not select its original queue index: $selected"
            }
            capture(wide, "walkman-last-side", 1)
        }
        val beforeDismiss = picks
        touch(wide, 0.12f, 0.5f)
        Thread.sleep(660)
        capture(wide, style.key + "-dismiss", 1)
        check(picks == beforeDismiss) { "Outside tap changed track for " + style.key }
        if (albums.size > 2) {
            opened.set(false)
            swipe(wide)
            Thread.sleep(55)
            val start = SystemClock.uptimeMillis()
            send(wide, start, .32f, .45f, MotionEvent.ACTION_DOWN)
            repeat(8) {
                Thread.sleep(16)
                send(wide, start, .32f + (it + 1) * .041f, .45f, MotionEvent.ACTION_MOVE)
            }
            send(wide, start, .648f, .45f, MotionEvent.ACTION_UP)
            Thread.sleep(810)
            check(!opened.get() && picks == beforeDismiss) { "Drag flipped or played a track for $style" }
            touch(wide, .50f, .45f)
            Thread.sleep(650)
            check(opened.get()) { "Centre did not reopen after reversing $style" }
            touch(wide, .12f, .5f)
            Thread.sleep(600)
        }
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
        for (style in AppStyle.entries) {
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
    val state = PlaybackUiState(PlaybackQueue(sample, sample.lastIndex), isPlaying = true, durationMs = 200000, positionMs = 46000)
    val audio = app.usbHiResAudioManager.snapshot.value
    val cfg = runBlocking { app.settingsRepository.settingsFlow.first() }.copy(style = AppStyle.WALKMAN)
    var skip = 0
    var lyrics = 0
    var visible by mutableStateOf(true)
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
                    false, { lyrics++ }, {}, {}, {}, {}, {}, {}, {}, Modifier, motionVisible = visible, tapeTracks = sample)
            }
        }
    }
    Thread.sleep(950)
    capture(host, "tape", 2, interval = 350)
    runOnMainSync { visible = false }
    Thread.sleep(300)
    capture(host, "tapestill", 2, interval = 350)
    runOnMainSync { visible = true }
    Thread.sleep(300)
    capture(host, "taperesume", 2, interval = 350)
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

internal fun Instrumentation.previewTablet(app: LenoMusicApp, portrait: MainActivity, current: () -> MainActivity) {
    val cfg = runBlocking { app.settingsRepository.settingsFlow.first() }
    val albums = listOf("暮色航线", "蓝调时刻", "城市散步", "海风日记", "山间来信", "四月晴")
    val tracks = albums.mapIndexed { i, title ->
        com.lenomusic.engine.model.SongTrack("preview" + i, title, "喵喵音乐", album = title,
            durationSec = 230, ext = "flac", localPath = "/preview/" + i + ".flac")
    }
    val sample = PlaybackUiState(PlaybackQueue(tracks, 0), isPlaying = true, durationMs = 230000, positionMs = 90000)
    var style by mutableStateOf(AppStyle.MODERN)
    var loaded by mutableStateOf(false)
    fun show(host: MainActivity) = runOnMainSync {
        val vm = androidx.lifecycle.ViewModelProvider(host)[AppViewModel::class.java]
        host.setContent {
            LenoMusicTheme(style = style) {
                LenoMusicRoot(vm, cfg.copy(style = style), playback = if (loaded) sample else PlaybackUiState(),
                    localTracks = if (loaded) tracks else emptyList())
            }
        }
    }
    show(portrait)
    Thread.sleep(1000)
    capture(portrait, "padempty", 1)
    runOnMainSync { loaded = true }
    Thread.sleep(800)
    capture(portrait, "padportrait", 1)
    runOnMainSync { portrait.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
    Thread.sleep(1500)
    val wide = current()
    show(wide)
    for (skin in AppStyle.entries) {
        runOnMainSync { style = skin }
        Thread.sleep(800)
        capture(wide, "pad" + skin.key, 1)
    }
    if (wide.window.decorView.width > wide.window.decorView.height) {
        touch(wide, .04f, .70f)
        Thread.sleep(500)
        capture(wide, "padfold", 1)
        touch(wide, .04f, .70f)
        Thread.sleep(450)
        capture(wide, "padrestore", 1)
    }
}

internal fun Instrumentation.previewDiscovery(host: MainActivity) {
    val scratch = host.getSharedPreferences("discovery_smoke_test", android.content.Context.MODE_PRIVATE)
    try {
        val memory = com.lenomusic.android.data.DiscoveryMemory(scratch)
        val track = com.lenomusic.engine.model.SongTrack("test", "新歌", "示例")
        val key = com.lenomusic.engine.discovery.songKey(track.name, track.artist)
        memory.hide("song", key)
        memory.hide("list", "42")
        check(key in memory.plan("song").blocked && "42" in memory.plan("list").blocked)
        memory.restoreHidden()
        check(memory.plan("song").blocked.isEmpty() && memory.plan("list").blocked.isEmpty())
        memory.skipped(track)
        check(key !in memory.plan("song").blocked)
        memory.skipped(track)
        check(key in memory.plan("song").blocked)
        memory.completed(track, false)
        check(key !in memory.plan("song").blocked && key in memory.plan("song").recent)
        memory.mode = com.lenomusic.engine.discovery.Exploration.BOLD
        check(com.lenomusic.android.data.DiscoveryMemory(scratch).mode == memory.mode)
    } finally {
        host.deleteSharedPreferences("discovery_smoke_test")
    }
    lateinit var vm: AppViewModel
    runOnMainSync {
        vm = androidx.lifecycle.ViewModelProvider(host)[AppViewModel::class.java]
        vm.selectTab(com.lenomusic.android.ui.state.RootTab.DISCOVER)
    }
    var previous = List(3) { emptySet<String>() }
    repeat(4) { round ->
        if (round > 0) runOnMainSync { vm.refreshDiscoverAll() }
        Thread.sleep(900)
        val state = runBlocking {
            withTimeout(75000) {
                vm.discoverState.first { it.initialized && !it.loadingCategory && !it.loadingRadio && !it.loadingForYou }
            }
        }
        val keys = listOf(
            state.radioTracks.map { com.lenomusic.engine.discovery.songKey(it.track.name, it.track.artist) },
            state.forYouPlaylists.map { it.id },
            state.categoryPlaylists.map { it.id }
        )
        check(keys.all { it.size == it.distinct().size })
        check(keys[1].intersect(keys[2].toSet()).isEmpty())
        sendStatus(1, Bundle().apply {
            putString("round", round.toString() + " sizes=" + keys.map { it.size } +
                " repeats=" + keys.mapIndexed { i, ids -> ids.intersect(previous[i]).size })
        })
        previous = keys.map { it.toSet() }
        Thread.sleep(700)
        capture(host, "discovery" + round, 1)
    }
}

internal fun Instrumentation.previewAlbumCheck(app: LenoMusicApp, host: MainActivity) {
    val cfg = runBlocking { app.settingsRepository.settingsFlow.first() }
    val fixture = listOf("双刀", "晴天", "以父之名").mapIndexed { i, title ->
        com.lenomusic.engine.model.SongTrack("demo$i", title, "周杰伦", album = "叶惠美",
            localPath = "/preview/$i.flac", trackNumber = i + 1, ext = "flac")
    }
    val key = TrackClassifier.albumKey(fixture.first())
    val scratch = host.getSharedPreferences("album_smoke", android.content.Context.MODE_PRIVATE)
    try {
        fun shelf() = com.lenomusic.android.data.AlbumShelf(scratch, app.repository.http)
        val report = runBlocking { shelf().lookup(fixture, cfg.enabledSources) }.first()
        check(report.found == 3 && report.catalog.size == 11)
        shelf().save(key, report)
        fun order() = TrackClassifier.groupByAlbum(shelf().project(fixture)).single().tracks
        check(order().map { it.trackNumber } == listOf(1, 3, 11))
        shelf().pin(key, fixture.take(2))
        check(order().map { it.name } == fixture.map { it.name })
        shelf().pin(key, null)
        check(order().first().name == "以父之名")
        sendStatus(1, Bundle().apply { putString("catalog", report.catalog.first().source.name + " 3/11 lock OK") })
        val actual = app.repository.localTracksFlow.value.filter { TrackClassifier.albumKey(it) == key }
        val tracks = actual.ifEmpty { order() }
        val checked = runBlocking { app.repository.checkAlbum(tracks, true) }
        check(checked != null)
        sendStatus(1, Bundle().apply { putString("local", "files=" + actual.size + " matched=" + checked.found) })
        runOnMainSync {
            val vm = androidx.lifecycle.ViewModelProvider(host)[AppViewModel::class.java]
            vm.navigateLibrary(com.lenomusic.android.ui.state.LibraryRoute.AlbumDetail(key))
            host.setContent {
                LenoMusicTheme(style = cfg.style) {
                    LenoMusicRoot(vm, cfg, playback = PlaybackUiState(),
                        localTracks = if (actual.isEmpty()) tracks else app.repository.localTracksFlow.collectAsState().value)
                }
            }
        }
        Thread.sleep(1800)
        capture(host, "albumcheck", 1)
        // Xiaomi 14 portrait fixture. Only send events to this activity's window.
        if (android.os.Build.VERSION.SDK_INT >= 29 && host.window.decorView.width == 1200 && host.window.decorView.height == 2670) {
            fun windows() = android.view.inspector.WindowInspector.getGlobalWindowViews().size
            val before = windows()
            for (x in listOf(.23f, .79f)) {
                touch(host, x, .49f)
                Thread.sleep(750)
                check(windows() > before)
                runOnMainSync {
                    val dialog = android.view.inspector.WindowInspector.getGlobalWindowViews().last { it.hasWindowFocus() }
                    check(dialog !== host.window.decorView)
                    val callback = (dialog.layoutParams as android.view.WindowManager.LayoutParams)
                    check(callback.type == android.view.WindowManager.LayoutParams.TYPE_APPLICATION)
                    val content = dialog.findViewById<android.view.ViewGroup>(android.R.id.content)
                    val provider = content.getChildAt(0) as androidx.compose.ui.window.DialogWindowProvider
                    (provider.window.callback as android.app.Dialog).onBackPressed()
                }
                Thread.sleep(700)
                check(windows() == before)
            }
            sendStatus(1, Bundle().apply { putString("dialogs", "ok") })
        }
        verifyDiscoveryQueue(app)
    } finally {
        host.deleteSharedPreferences("album_smoke")
    }
}

internal fun Instrumentation.previewDaylight(app: LenoMusicApp, host: MainActivity, current: () -> MainActivity) {
    val tracks = runBlocking { withTimeout(7000) { app.repository.localTracksFlow.first { it.isNotEmpty() } } }
    val albums = TrackClassifier.groupByAlbum(tracks.filter { it.playlistName.isBlank() })
    val sample = albums.firstOrNull { it.title == "叶惠美" } ?: albums.first()
    val i = sample.tracks.indexOfFirst { it.name == "晴天" }.coerceAtLeast(0)
    val state = PlaybackUiState(PlaybackQueue(sample.tracks, i), isPlaying = true, durationMs = 269000, positionMs = 89000)
    val audio = app.usbHiResAudioManager.snapshot.value
    var playing by mutableStateOf(true)
    var night by mutableStateOf(false)
    var skip = 0
    var lyrics by mutableStateOf(false)
    val cfg = runBlocking { app.settingsRepository.settingsFlow.first() }.copy(style = AppStyle.DAYLIGHT)
    runOnMainSync {
        val vm = androidx.lifecycle.ViewModelProvider(host)[AppViewModel::class.java]
        host.setContent { LenoMusicTheme(false, cfg.style) { LenoMusicRoot(vm, cfg) } }
    }
    Thread.sleep(1200)
    capture(host, "cdlib", 1)
    runOnMainSync { androidx.lifecycle.ViewModelProvider(host)[AppViewModel::class.java].openSettings() }
    Thread.sleep(850)
    capture(host, "cdsettings", 1)
    runOnMainSync {
        host.setContent {
            LenoMusicTheme(night, cfg.style) {
                DeckPlayer(state.copy(isPlaying = playing), audio, LyricMode.ORIG, false, {}, {}, { playing = !playing },
                    { skip++ }, { skip-- }, {}, {}, lyrics, { lyrics = !lyrics }, {}, {}, {}, {}, {}, {}, {}, Modifier)
            }
        }
    }
    Thread.sleep(1100)
    capture(host, "cd", 2, interval = 400)
    touch(host, .50f, .34f)
    Thread.sleep(700)
    capture(host, "cdprint", 1)
    touch(host, .50f, .34f)
    swipe(host)
    runOnMainSync { night = true }
    Thread.sleep(600)
    capture(host, "cdnight", 1)
    val start = SystemClock.uptimeMillis()
    send(host, start, .5f, .62f, MotionEvent.ACTION_DOWN)
    repeat(10) {
        Thread.sleep(16)
        send(host, start, .5f, .62f + it * .009f, MotionEvent.ACTION_MOVE)
    }
    send(host, start, .5f, .71f, MotionEvent.ACTION_UP)
    Thread.sleep(1400)
    capture(host, "cdpause", 2, interval = 300)
    touch(host, .50f, .75f)
    Thread.sleep(300)
    capture(host, "cdlyrics", 1)
    check(!playing && skip == 1 && lyrics) { "playing=$playing skip=$skip lyrics=$lyrics" }
    sendStatus(1, Bundle().apply { putString("gestures", "cord, swipe and lyrics OK") })
    runOnMainSync { host.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
    Thread.sleep(1500)
    val wide = current()
    runOnMainSync {
        wide.setContent {
            LenoMusicTheme(false, cfg.style) {
                AlbumWall(albums, state.currentTrack, false, {}, { _, _ -> }, {}, {}, {}, {})
            }
        }
    }
    Thread.sleep(1100)
    capture(wide, "cdwall", 1)
    touch(wide, .5f, .48f)
    Thread.sleep(900)
    capture(wide, "cdwallback", 1)
    runOnMainSync {
        wide.setContent {
            LenoMusicTheme(false, cfg.style) {
                DeckPlayer(state, audio, LyricMode.ORIG, false, {}, {}, {}, {}, {}, {}, {}, false, {},
                    {}, {}, {}, {}, {}, {}, {}, Modifier)
            }
        }
    }
    Thread.sleep(600)
    capture(wide, "cdwide", 1)
}

// Exercise the production overlay with a transient skin and without writing any preferences.
internal fun Instrumentation.previewSettings(app: LenoMusicApp, host: MainActivity) {
    val saved = runBlocking { app.settingsRepository.settingsFlow.first() }
    var style by mutableStateOf(AppStyle.MODERN)
    runOnMainSync {
        val vm = androidx.lifecycle.ViewModelProvider(host)[AppViewModel::class.java]
        vm.openSettings()
        host.setContent {
            LenoMusicTheme(false, style) { LenoMusicRoot(vm, saved.copy(style = style)) }
        }
    }
    fun nodes(): List<SemanticsNode> {
        val root = (host.window.decorView as android.view.ViewGroup).descendants
            .filterIsInstance<RootForTest>().first().semanticsOwner.rootSemanticsNode
        fun flatten(n: SemanticsNode): List<SemanticsNode> = listOf(n) + n.children.flatMap { flatten(it) }
        return flatten(root)
    }
    fun SemanticsNode.has(text: String) =
        config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true
    fun checkUi(block: () -> Unit) {
        Thread.sleep(420)
        var failure: Throwable? = null
        runOnMainSync { failure = runCatching(block).exceptionOrNull() }
        failure?.let { throw it }
    }
    fun click(text: String) = checkUi {
        val item = nodes().lastOrNull { it.has(text) && it.config.contains(SemanticsActions.OnClick) }
        check(item?.config?.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true) { "Cannot open $text" }
    }
    fun back() = checkUi { host.onBackPressedDispatcher.onBackPressed() }
    Thread.sleep(1100)
    for (skin in AppStyle.entries) {
        runOnMainSync { style = skin }
        checkUi { check(nodes().any { it.has(skin.label) }) { "Missing $skin" } }
        capture(host, "settings-" + skin.key, 1)
    }
    runOnMainSync { style = AppStyle.JADE }
    click("播放与音质")
    checkUi { check(nodes().any { it.has("连续播放") }) }
    capture(host, "settings-audio", 1)
    click("高级音频设置")
    checkUi { check(nodes().any { it.has("USB 兼容性与诊断") }) }
    back()
    back()
    checkUi {
        val field = nodes().last { it.config.contains(SemanticsActions.SetText) }
        check(field.config[SemanticsActions.SetText].action?.invoke(AnnotatedString("缓存")) == true)
    }
    click("试听缓存")
    checkUi { check(nodes().any { it.has("试听缓存上限") }) }
    capture(host, "settings-cache", 1)
    back()
    checkUi { check(nodes().any { it.has("搜索结果") }) }
    back()
    click("歌词与显示")
    checkUi { check(nodes().any { it.has("歌词显示模式") }) }
    back()
    click("音源与搜索")
    checkUi { check(nodes().any { it.has("多源搜索") }) }
    back()
    click("下载与存储")
    checkUi { check(nodes().any { it.has("下载目录") }) }
    back()
    click("关于喵喵音乐")
    checkUi { check(nodes().any { it.has("MeowMusic") }) }
    back()
    click("外观与动效")
    checkUi { check(nodes().any { it.has("界面风格") }) }
    capture(host, "settings-themes", 1)
    back()
    checkUi { check(nodes().any { it.has("播放与音质") }) }
    check(runBlocking { app.settingsRepository.settingsFlow.first() }.style == saved.style)
}
