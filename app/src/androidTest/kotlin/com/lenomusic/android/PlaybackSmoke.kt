package com.lenomusic.android

import com.lenomusic.android.data.AppStyle
import android.app.Activity
import androidx.compose.foundation.lazy.rememberLazyListState
import com.lenomusic.android.data.ListeningStore
import com.lenomusic.android.playback.PlayerWidget
import com.lenomusic.android.ui.screens.LenoMusicRoot
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import android.app.Instrumentation
import android.content.ComponentName
import android.content.Intent
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModelProvider
import com.lenomusic.android.playback.PlaybackQueue
import com.lenomusic.android.ui.screens.PlaybackQueueSheet
import com.lenomusic.android.ui.state.AppViewModel
import com.lenomusic.android.ui.theme.LenoMusicTheme
import androidx.media3.exoplayer.ExoPlayer
import com.lenomusic.android.playback.TrackFader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import android.os.Bundle
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.lenomusic.android.playback.LenoPlaybackService
import com.lenomusic.engine.model.LoopMode
import com.lenomusic.engine.model.LyricMode
import com.lenomusic.engine.model.SongTrack
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit

/** Run with adb shell am instrument -w com.lenomusic.android.test/com.lenomusic.android.PlaybackSmoke */
class PlaybackSmoke : Instrumentation() {
    private var settingsPreview = false
    private var assistantCheck = false
    private var qqCatalog = false
    private var sourceSync = false
    private var albumName = ""
    private var albumCheck = false
    private var discover = false
    private var tablet = false
    private var cd = false
    private var tape = false
    private var usbPreview = false
    private var scroll = false
    private var flip = false
    private var motion = false
    private var jade = false
    private var preview = false
    private var library = false
    private var deck = false
    private var mediaPages = false

    override fun onCreate(arguments: Bundle?) {
        settingsPreview = arguments?.getString("preview") == "settings"
        assistantCheck = arguments?.getString("preview") == "assistant"
        qqCatalog = arguments?.getString("preview") == "qqcatalog"
        sourceSync = arguments?.getString("preview") == "sources"
        albumName = arguments?.getString("album").orEmpty()
        albumCheck = arguments?.getString("preview") == "albumcheck"
        discover = arguments?.getString("preview") == "discover"
        tablet = arguments?.getString("preview") == "tablet"
        cd = arguments?.getString("preview") == "cd"
        tape = arguments?.getString("preview") == "tape"
        usbPreview = arguments?.getString("preview") == "usb"
        scroll = arguments?.getString("preview") == "scroll"
        flip = arguments?.getString("preview") == "flip"
        motion = arguments?.getString("preview") == "motion"
        jade = arguments?.getString("preview") == "jade"
        mediaPages = arguments?.getString("preview") == "pages"
        deck = arguments?.getString("preview") == "deck"
        library = arguments?.getString("preview") == "library"
        preview = arguments?.getString("preview") == "true"
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        waitForIdleSync()
        val app = targetContext.applicationContext as LenoMusicApp
        runBlocking { app.playbackReady.await() }
        if (settingsPreview) {
            val result = runCatching { previewSettings(app, portraitActivity(app)) }
            finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply {
                putString("settings", result.exceptionOrNull()?.stackTraceToString()?.take(1200) ?: "OK")
            })
            return
        }
        if (assistantCheck) {
            val result = runCatching { AssistantSmoke.verify(app) }
            finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply {
                putString("assistant", result.getOrElse { it.stackTraceToString().take(750) })
            })
            return
        }
        if (qqCatalog) {
            // Read only album metadata. No playback, download, or saved search history.
            val qq = com.lenomusic.engine.sources.QqSource
            val report = listOf("魔杰座", "十一月的萧邦").map { title ->
                runCatching {
                    val id = qq.findAlbumId(app.httpClient, title, "周杰伦")
                    check(id.isNotBlank()) { "no matching album ID" }
                    val rows = qq.fetchAlbumTracks(app.httpClient, id, title, "周杰伦")
                    check(rows.isNotEmpty() && rows.all { it.album == title }) { "catalog mismatch" }
                    val url = "https://c.y.qq.com/v8/fcg-bin/fcg_v8_album_info_cp.fcg?albummid=" +
                        com.lenomusic.engine.net.EngineHttpClient.urlEncode(id) + "&format=json&inCharset=utf8&outCharset=utf-8"
                    val raw = app.httpClient.get(url, qq.downloadHeaders())
                    val list = org.json.JSONObject(raw.bodyText).getJSONObject("data").getJSONArray("list")
                    val flags = (0 until list.length()).map { list.getJSONObject(it).optJSONObject("pay") }
                    // Simulate all links unavailable on the real catalogue without requesting audio.
                    val adapter = object : com.lenomusic.engine.sources.MusicSourceAdapter by qq {
                        override fun probeTrack(http: com.lenomusic.engine.net.EngineHttpClient, track: SongTrack) =
                            track.copy(probeState = com.lenomusic.engine.model.ProbeState.NO_LINK)
                    }
                    val states = runBlocking {
                        com.lenomusic.engine.search.AlbumCompletionEngine(app.httpClient) { adapter }
                            .completeAlbum(title, title, "周杰伦", rows.take(3), setOf(qq.sourceId)).toList()
                    }
                    val done = states.last()
                    check(done.hasOfficialList && done.completed && done.catalog.size == rows.size && done.tracks.isEmpty())
                    check(states.any { it.probedCount == 0 && it.catalog.size == rows.size })
                    title + " tracks=" + rows.size + " paydownload=" + flags.groupingBy { it?.optInt("paydownload", -1) }.eachCount() +
                        " payplay=" + flags.groupingBy { it?.optInt("payplay", -1) }.eachCount() + " preserved=" + done.catalog.size
                }
            }
            finish(if (report.all { it.isSuccess }) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply {
                putString("catalog", report.joinToString { result -> result.getOrElse { it.toString() } })
            })
            return
        }
        if (sourceSync) {
            val result = runCatching {
                val activity = portraitActivity(app)
                runOnMainSync { ViewModelProvider(activity)[AppViewModel::class.java].openSettings() }
                waitForIdleSync()
                // Exercise the real network and persistence without overwriting user configuration.
                val sandbox = object : android.content.ContextWrapper(app) {
                    override fun getSharedPreferences(name: String, mode: Int) =
                        app.getSharedPreferences("smoke_sources_only", mode)
                }
                runBlocking {
                    val updates = com.lenomusic.android.data.SourceUpdates(sandbox, app.httpClient.okHttp, this)
                    updates.checkNow()
                    val status = kotlinx.coroutines.withTimeout(45000) { updates.state.first { !it.busy } }
                    check(status.label.startsWith("上游同步")) { status.message }
                    val reloaded = com.lenomusic.android.data.SourceUpdates(sandbox, app.httpClient.okHttp, this)
                    check(reloaded.state.value.label == status.label)
                    reloaded.restore()
                    check(reloaded.state.first { !it.busy }.label.startsWith("内置"))
                    status.label + " / " + status.message + " / reload + restore OK"
                }
            }
            app.deleteSharedPreferences("smoke_sources_only")
            finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply {
                putString("sources", result.getOrElse { it.toString() })
            })
            return
        }
        if (albumName.isNotBlank()) {
            val result = runCatching {
                val activity = portraitActivity(app)
                val flow = app.repository.localTracksFlow
                fun album() = com.lenomusic.engine.model.TrackClassifier.groupByAlbum(flow.value)
                    .firstOrNull { it.title == albumName }
                runBlocking { kotlinx.coroutines.withTimeout(15000) { flow.first { album() != null } } }
                val target = checkNotNull(album())
                runOnMainSync {
                    ViewModelProvider(activity)[AppViewModel::class.java].navigateLibrary(
                        com.lenomusic.android.ui.state.LibraryRoute.AlbumDetail(target.key))
                }
                runBlocking {
                    kotlinx.coroutines.withTimeoutOrNull(20000) {
                        flow.first { album()?.tracks?.all { it.trackNumber > 0 || it.albumPosition > 0 } == true }
                    }
                }
                Thread.sleep(4500)
                checkNotNull(album()).tracks.joinToString { t ->
                    com.lenomusic.engine.model.AlbumOrder.label(t) + " " + t.name
                }
            }
            finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply {
                putString("order", result.getOrElse { it.stackTraceToString() })
            })
            return
        }
        if (motion || flip || scroll || usbPreview || cd || tape || tablet || discover || albumCheck) {
            val result = runCatching {
                val activity = portraitActivity(app)
                try {
                    if (albumCheck) previewAlbumCheck(app, activity)
                    else if (discover) previewDiscovery(activity)
                    else if (tablet) previewTablet(app, activity) { lastActivity ?: activity }
                    else if (cd) previewDaylight(app, activity) { lastActivity ?: activity }
                    else if (tape) previewTape(app, activity) { lastActivity ?: activity }
                    else if (usbPreview) previewUsb(activity)
                    else if (scroll) measureScroll(app, activity) { lastActivity ?: activity }
                    else if (flip) previewFlip(app, activity) { lastActivity ?: activity }
                    else previewMotion(app, activity) { lastActivity ?: activity }
                } finally {
                    runOnMainSync { lastActivity?.finish() }
                }
            }
            finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply {
                putString("motion", result.exceptionOrNull()?.stackTraceToString() ?: "ok")
            })
            return
        }
        if (jade) {
            previewJade(app)
            finish(Activity.RESULT_OK, Bundle())
            return
        }
        if (mediaPages) {
            previewMediaPages(app)
            finish(Activity.RESULT_OK, Bundle())
            return
        }
        if (deck) {
            previewDeck(app)
            finish(Activity.RESULT_OK, Bundle())
            return
        }
        if (library) {
            previewLibrary(app)
            finish(Activity.RESULT_OK, Bundle())
            return
        }
        if (preview) {
            previewLayouts(app)
            finish(Activity.RESULT_OK, Bundle())
            return
        }
        val controller = app.playbackController
        val entries = mutableListOf<String>()
        val dir = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "playbackSmoke").toFile()
        val result = runCatching {
            val items = listOf("A", "B", "C").map { silence(dir, it) }
            val point = verifyStore(app, items)
            val token = SessionToken(app, ComponentName(app, LenoPlaybackService::class.java))
            val observer = MediaController.Builder(app, token).setApplicationLooper(app.mainLooper)
                .buildAsync().get(8, TimeUnit.SECONDS)
            var automatic = 0
            var buffers = 0
            runOnMainSync {
                // Keep other apps' audio focus while running the silent fixture.
                if (observer.isCommandAvailable(Player.COMMAND_SET_AUDIO_ATTRIBUTES)) {
                    observer.setAudioAttributes(observer.audioAttributes, false)
                }
                observer.addListener(object : Player.Listener {
                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) automatic++
                    }
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_BUFFERING) buffers++
                    }
                })
                controller.onCheckpoint = null
                controller.onTrackPlayed = { entries.add("start-" + it.id) }
                controller.onTrackCompleted = { entries.add("end-" + it.id) }
                controller.onTrackSkipped = null
                controller.configure(LoopMode.OFF, LyricMode.BOTH, false)
                controller.playTracks(items, 0)
            }
            fun await(label: String, condition: () -> Boolean) {
                val stop = SystemClock.elapsedRealtime() + 10000L
                while (SystemClock.elapsedRealtime() < stop) {
                    var done = false
                    runOnMainSync { done = condition() }
                    if (done) return
                    Thread.sleep(35)
                }
                error("$label events=$entries error=" + controller.state.value.errorMessage)
            }
            await("first prepared") { observer.mediaItemCount == 2 && controller.state.value.isPlaying }
            runOnMainSync { controller.playNext(2) }
            await("sequential end") { observer.playbackState == Player.STATE_ENDED && entries.size >= 6 }
            check(entries == listOf("start-A", "end-A", "start-C", "end-C", "start-B", "end-B")) { entries }
            check(automatic == 2 && buffers == 1) { "automatic=$automatic buffers=$buffers" }
            val stats = "automatic=$automatic buffers=$buffers events=$entries"
            runOnMainSync {
                controller.configure(LoopMode.ONE, LyricMode.BOTH, false)
                controller.playTracks(items, 0)
            }
            await("repeat") { automatic == 3 && controller.state.value.currentIndex == 0 }
            runOnMainSync {
                controller.togglePlayPause()
                controller.remove(1)
                controller.insert(items[1], playNext = true)
            }
            await("edited while paused") { observer.mediaItemCount == 2 && !controller.state.value.isPlaying }
            fun widgetButton(id: Int) {
                runOnMainSync {
                    val widget = PlayerWidget.render(app, controller.state.value, AppStyle.JADE)
                    val view = widget.apply(app, android.widget.FrameLayout(app))
                    check(view.findViewById<android.view.View>(id).performClick())
                }
            }
            widgetButton(R.id.widget_next)
            await("manual next") { controller.state.value.currentTrack?.id == "B" && controller.state.value.isPlaying }
            widgetButton(R.id.widget_play)
            await("widget pause") { !controller.state.value.isPlaying }
            widgetButton(R.id.widget_play)
            await("widget play") { controller.state.value.isPlaying }
            widgetButton(R.id.widget_prev)
            await("widget previous") { controller.state.value.currentTrack?.id == "A" && controller.state.value.isPlaying }
            runOnMainSync {
                controller.keepCurrent()
                observer.stop()
                observer.clearMediaItems()
                observer.release()
            }
            val restored = com.lenomusic.android.playback.PlaybackController(app, app.httpClient, app.repository.lyricFetcher)
            runOnMainSync {
                controller.release()
                restored.restore(point)
                check(!restored.state.value.isPlaying && restored.state.value.positionMs == 800L)
                restored.togglePlayPause()
            }
            await("resume") { restored.state.value.isPlaying && restored.state.value.positionMs >= 800L }
            runOnMainSync { restored.togglePlayPause(); restored.release() }
            // A separate paused player exercises gain changes without changing stored preferences.
            val scope = CoroutineScope(Dispatchers.Main.immediate)
            lateinit var testPlayer: ExoPlayer
            lateinit var fader: TrackFader
            runOnMainSync {
                testPlayer = ExoPlayer.Builder(app).build()
                fader = TrackFader(testPlayer, scope)
                testPlayer.addListener(fader)
                fader.configure(1, false)
                testPlayer.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(File(items[0].localPath))))
                testPlayer.prepare()
            }
            try {
                await("fade start") { testPlayer.playbackState == Player.STATE_READY && testPlayer.volume == 0f }
                for ((position, gain) in listOf(500L to 0.5f, 1000L to 1f, 1750L to 0.25f)) {
                    runOnMainSync { testPlayer.seekTo(position) }
                    await("gain at $position") { kotlin.math.abs(testPlayer.volume - gain) < 0.02f }
                }
                runOnMainSync { fader.configure(1, true) }
                await("bypass") { testPlayer.volume == 1f }
            } finally {
                runOnMainSync { scope.cancel(); testPlayer.release() }
            }
            "$stats repeat=ok manual=ok fades=ok bypass=ok store=ok resume=ok widget=ok"
        }
        runOnMainSync { controller.release() }
        dir.deleteRecursively()
        finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply {
            putString("report", result.getOrElse { it.stackTraceToString() })
        })
    }

    private fun verifyStore(app: LenoMusicApp, tracks: List<SongTrack>): com.lenomusic.android.data.ResumePoint {
        val name = "smoke-" + java.util.UUID.randomUUID() + ".db"
        try {
            val first = ListeningStore(app, name)
            val list = first.nameList(null, "Test", tracks.take(1))
            check(!first.update(list.id) { it + tracks.first() })
            first.update(list.id) { it + tracks.drop(1) }
            first.nameList(list.id, "Renamed")
            first.played(tracks[0])
            first.played(tracks[1])
            first.played(tracks[0])
            first.save(PlaybackQueue(tracks, 1, LoopMode.ALL), 800L)
            first.close()
            val second = ListeningStore(app, name)
            second.load()
            check(second.playlists.value.single().name == "Renamed")
            check(second.playlists.value.single().tracks == tracks)
            check(second.history.value.map { it.track } == tracks.take(2))
            second.forget(tracks[0])
            check(second.history.value.single().track == tracks[1])
            second.forget(null)
            second.deleteList(list.id)
            check(second.history.value.isEmpty() && second.playlists.value.isEmpty())
            val saved = checkNotNull(second.restore(LoopMode.ALL))
            check(saved.order.current == 1 && saved.order.tracks == tracks && saved.positionMs == 800L)
            second.close()
            return saved
        } finally {
            app.deleteDatabase(name)
        }
    }

    @Volatile private var lastActivity: MainActivity? = null

    override fun callActivityOnResume(activity: Activity) {
        super.callActivityOnResume(activity)
        if (activity is MainActivity) lastActivity = activity
    }

    private fun portraitActivity(app: LenoMusicApp): MainActivity {
        val first = startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            as MainActivity
        runOnMainSync { first.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        Thread.sleep(950)
        return lastActivity ?: first
    }

    // A transient Compose root lets us inspect the skin without changing the user's saved theme.
    private fun previewJade(app: LenoMusicApp) {
        val activity = portraitActivity(app)
        val cfg = runBlocking { app.settingsRepository.settingsFlow.first() }.copy(style = AppStyle.JADE)
        val tracks = runBlocking { kotlinx.coroutines.withTimeout(7000) { app.repository.localTracksFlow.first { it.isNotEmpty() } } }
        val album = com.lenomusic.engine.model.TrackClassifier.groupByAlbum(tracks.filter { it.playlistName.isBlank() })
            .firstOrNull { it.tracks.size >= 3 && it.coverUrl.isNotEmpty() }
        val sample = album?.tracks ?: tracks
        val order = PlaybackQueue(sample, minOf(2, sample.lastIndex))
        val previewStyle = androidx.compose.runtime.mutableStateOf(AppStyle.JADE)
        lateinit var vm: AppViewModel
        fun show(host: MainActivity) {
            vm = ViewModelProvider(host)[AppViewModel::class.java]
            host.setContent {
                val style = previewStyle.value
                LenoMusicTheme(style = style) { LenoMusicRoot(vm, cfg.copy(style = style)) }
            }
        }
        fun page(name: String, action: () -> Unit) {
            runOnMainSync { action() }
            Thread.sleep(1450)
            sendStatus(1, Bundle().apply { putString("jadePage", name) })
            Thread.sleep(1350)
        }
        page("library") {
            app.playbackController.onCheckpoint = null
            app.playbackController.restore(com.lenomusic.android.data.ResumePoint(order, sample[order.current].durationSec * 370L))
            show(activity)
            vm.closeNowPlaying()
            vm.selectTab(com.lenomusic.android.ui.state.RootTab.LIBRARY)
        }
        if (album != null) page("album") { vm.navigateLibrary(com.lenomusic.android.ui.state.LibraryRoute.AlbumDetail(album.key)) }
        page("modern") { previewStyle.value = AppStyle.MODERN; vm.openSettings() }
        page("classic") { previewStyle.value = AppStyle.CLASSIC }
        page("settings") { previewStyle.value = AppStyle.JADE }
        page("discover") { vm.closeSettings(); vm.selectTab(com.lenomusic.android.ui.state.RootTab.DISCOVER) }
        page("search") { vm.selectTab(com.lenomusic.android.ui.state.RootTab.SEARCH) }
        page("downloads") { vm.selectTab(com.lenomusic.android.ui.state.RootTab.DOWNLOADS) }
        page("deck") { vm.openNowPlaying() }
        page("queue") {
            val current = app.playbackController.state.value
            activity.setContent {
                LenoMusicTheme(style = cfg.style) {
                    androidx.compose.material3.Surface(Modifier.fillMaxSize()) {
                        LenoMusicRoot(vm, cfg)
                        PlaybackQueueSheet(current.order, current.isPlaying, {}, {}, {}, { _, _ -> }, {}, {})
                    }
                }
            }
        }
        val lines = listOf("山窗半掩着清晨", "檐下听见第一声", "一只白鹭穿过薄雾", "青山把雨写成了信",
            "小舟沿着旧时的岸", "捎来一江新绿", "落在我掌心").mapIndexed { i, text ->
            com.lenomusic.engine.model.LyricLine(i * 3000L, text, words = text.mapIndexed { j, ch ->
                com.lenomusic.engine.model.LyricWord(i * 3000L + j * 250L, 250, ch.toString())
            })
        }
        val audio = app.usbHiResAudioManager.snapshot.value
        page("lyrics") {
            activity.setContent {
                LenoMusicTheme(style = cfg.style) {
                    val state = com.lenomusic.android.playback.PlaybackUiState(
                        order = PlaybackQueue(listOf(SongTrack("test", "青山听雨", "喵喵音乐", album = "歌词预览")), 0),
                        durationMs = 180000, positionMs = 10200,
                        lyricDocument = com.lenomusic.engine.model.LyricDocument(lines))
                    com.lenomusic.android.ui.screens.DeckPlayer(
                        state, audio, LyricMode.ORIG, true, {}, {},
                        {}, {}, {}, {}, {}, true, {}, {}, {}, {}, {}, {}, {}, {}, Modifier)
                }
            }
        }
        runOnMainSync { activity.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        Thread.sleep(1300)
        page("wall") { show(lastActivity ?: activity); vm.openNowPlaying() }
        runOnMainSync { lastActivity?.finish() }
    }

    private fun previewMediaPages(app: LenoMusicApp) {
        val activity = portraitActivity(app)
        runOnMainSync {
            ViewModelProvider(activity)[AppViewModel::class.java]
                .navigateLibrary(com.lenomusic.android.ui.state.LibraryRoute.Songs)
        }
        Thread.sleep(4800)
        val phrases = listOf("第一行用于测试滚动", "这是第二行", "当前句会居中显示", "逐字高亮会沿文字移动",
            "轻点任意一句跳转", "手动滚动时暂停跟随", "稍后自动回到当前句", "本段仅用于测试")
        val lines = phrases.mapIndexed { i, text ->
            com.lenomusic.engine.model.LyricLine(i * 3000L, text, words = text.mapIndexed { j, ch ->
                com.lenomusic.engine.model.LyricWord(i * 3000L + j * 250L, 250, ch.toString())
            })
        }
        val audio = app.usbHiResAudioManager.snapshot.value
        val sample = app.repository.localTracksFlow.value.take(5)
        runOnMainSync {
            activity.setContent {
                LenoMusicTheme(style = AppStyle.CLASSIC) {
                    val state = com.lenomusic.android.playback.PlaybackUiState(
                        order = PlaybackQueue(sample, 0), durationMs = 180000, positionMs = 10200,
                        lyricDocument = com.lenomusic.engine.model.LyricDocument(lines))
                    com.lenomusic.android.ui.screens.DeckPlayer(
                        state, audio, LyricMode.ORIG, true, {}, {},
                        {}, {}, {}, {}, {}, true, {}, {}, {}, {}, {}, {}, {}, {}, Modifier)
                }
            }
        }
        Thread.sleep(5000)
        runOnMainSync { activity.finish() }
    }

    private fun previewDeck(app: LenoMusicApp) {
        val activity = portraitActivity(app)
        val tracks = runBlocking { kotlinx.coroutines.withTimeout(7000) { app.repository.localTracksFlow.first { it.isNotEmpty() } } }
        val albums = com.lenomusic.engine.model.TrackClassifier.groupByAlbum(tracks.filter { it.playlistName.isBlank() })
        val sample = albums.firstOrNull { it.tracks.size > 5 && it.coverUrl.isNotEmpty() }?.tracks ?: tracks
        val controller = app.playbackController
        runOnMainSync {
            controller.onCheckpoint = null
            val index = minOf(2, sample.lastIndex)
            controller.restore(com.lenomusic.android.data.ResumePoint(PlaybackQueue(sample, index), sample[index].durationSec * 370L))
            ViewModelProvider(activity)[AppViewModel::class.java].openNowPlaying()
        }
        Thread.sleep(5400)
        runOnMainSync {
            activity.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        }
        Thread.sleep(6300)
        runOnMainSync { lastActivity?.finish() }
    }

    private fun previewLibrary(app: LenoMusicApp) {
        val activity = portraitActivity(app)
        Thread.sleep(1300)
        val cfg = runBlocking { app.settingsRepository.settingsFlow.first() }
        runOnMainSync {
            val vm = ViewModelProvider(activity)[AppViewModel::class.java]
            activity.setContent {
                LenoMusicTheme(style = AppStyle.CLASSIC) {
                    val scroll = rememberLazyListState()
                    LenoMusicRoot(vm, cfg.copy(style = AppStyle.CLASSIC), libraryScroll = scroll)
                    androidx.compose.runtime.LaunchedEffect(scroll) {
                        kotlinx.coroutines.delay(400)
                        scroll.animateScrollToItem(6)
                    }
                }
            }
        }
        Thread.sleep(4800)
        runOnMainSync { activity.finish() }
    }

    // Optional visual checks with -e preview true. No settings or library files are changed.
    private fun previewLayouts(app: LenoMusicApp) {
        val activity = portraitActivity(app)
        runOnMainSync { ViewModelProvider(activity)[AppViewModel::class.java].openSettings() }
        Thread.sleep(5000)
        val tracks = listOf("山间的风", "北方来信", "小夜曲", "星河漫游 · 现场录音特别版", "归途").map {
            SongTrack(it, it, "播放器测试")
        }
        for (style in AppStyle.entries) {
            runOnMainSync {
                activity.setContent {
                    LenoMusicTheme(style = style) {
                        androidx.compose.material3.Surface(Modifier.fillMaxSize()) {
                            PlaybackQueueSheet(PlaybackQueue(tracks, 1), true, {}, {}, {}, { _, _ -> }, {}, {})
                        }
                    }
                }
            }
            Thread.sleep(5000)
        }
        runOnMainSync { activity.finish() }
    }

    private fun silence(dir: File, id: String): SongTrack {
        val pcmBytes = 44100 * 2 * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + pcmBytes).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(44100).putInt(88200).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(pcmBytes)
        val file = File(dir, "$id.wav")
        file.outputStream().use { it.write(header.array()); it.write(ByteArray(pcmBytes)) }
        File(dir, "$id.lrc").writeText("[00:00.00]$id")
        return SongTrack(id, id, "Test", durationSec = 2, ext = "wav", localPath = file.absolutePath)
    }
}
