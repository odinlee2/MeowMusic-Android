package com.lenomusic.android

import android.app.Application
import com.lenomusic.android.data.ListeningStore
import com.lenomusic.android.playback.PlayerWidget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.map
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.lenomusic.android.data.LocalMusicDatabase
import com.lenomusic.android.data.MusicRepository
import com.lenomusic.android.data.SettingsRepository
import com.lenomusic.android.dsp.DspRepository
import com.lenomusic.android.playback.PlaybackController
import com.lenomusic.android.playback.StreamCacheBridge
import com.lenomusic.android.playback.UsbHiResAudioManager
import com.lenomusic.engine.net.EngineHttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

class LenoMusicApp : Application(), ImageLoaderFactory {
    lateinit var httpClient: EngineHttpClient
        private set
    lateinit var assistant: com.lenomusic.android.data.AssistantSession
        private set
    lateinit var sourceUpdates: com.lenomusic.android.data.SourceUpdates
        private set
    lateinit var database: LocalMusicDatabase
        private set
    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var dspRepository: DspRepository
        private set
    lateinit var streamCacheBridge: StreamCacheBridge
        private set
    lateinit var repository: MusicRepository
        private set
    lateinit var playbackController: PlaybackController
        private set
    lateinit var usbHiResAudioManager: UsbHiResAudioManager
        private set

    internal val discoveryMemory by lazy { com.lenomusic.android.data.DiscoveryMemory(getSharedPreferences("discovery_v1", MODE_PRIVATE)) }
    val listening by lazy { ListeningStore(this) }
    val listeningIO = Dispatchers.IO.limitedParallelism(1)
    val playbackReady = CompletableDeferred<Unit>()
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun recordListeningEvent(action: () -> Unit) {
        appScope.launch(listeningIO) {
            try {
                action()
            } catch (error: android.database.SQLException) {
                android.util.Log.w("MeowMusic", "无法保存播放记录", error)
            }
        }
    }

    override fun newImageLoader(): ImageLoader {
        val coilClient = httpClient.okHttp.newBuilder()
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("User-Agent", EngineHttpClient.DEFAULT_UA)
                    .build()
                chain.proceed(req)
            }
            .build()
        return ImageLoader.Builder(this)
            .okHttpClient(coilClient)
            .crossfade(true)
            .build()
    }

    override fun onCreate() {
        super.onCreate()
        httpClient = EngineHttpClient()
        assistant = com.lenomusic.android.data.AssistantSession(this, httpClient.okHttp, appScope)
        sourceUpdates = com.lenomusic.android.data.SourceUpdates(this, httpClient.okHttp, appScope)
        database = LocalMusicDatabase(this)
        settingsRepository = SettingsRepository(this)
        dspRepository = DspRepository(this)
        streamCacheBridge = StreamCacheBridge(this)
        appScope.launch {
            settingsRepository.settingsFlow.distinctUntilChangedBy { it.previewCacheMb }.collect {
                runCatching { streamCacheBridge.setLimit(it.previewCacheMb) }
            }
        }
        usbHiResAudioManager = UsbHiResAudioManager(this).apply {
            onSaveDeviceVolume = { routeKey, pct ->
                appScope.launch { settingsRepository.saveDeviceVolume(routeKey, pct) }
            }
        }
        // Sync 64-bit DSP settings & impulse responses into native USB audio engine
        appScope.launch(Dispatchers.Default) {
            dspRepository.storeFlow.collect { dspSnap ->
                usbHiResAudioManager.exclusiveController.applyDspStoreSnapshot(dspSnap, dspRepository)
            }
        }
        // Sync settings into UsbHiResAudioManager immediately on app launch (on Main dispatcher for audio callbacks)
        appScope.launch(Dispatchers.Main.immediate) {
            settingsRepository.settingsFlow.distinctUntilChanged { old, new ->
                old.usbDirectBypass == new.usbDirectBypass &&
                    old.fixedDigitalVolume == new.fixedDigitalVolume &&
                    old.rememberDeviceVolume == new.rememberDeviceVolume &&
                    old.deviceVolumes == new.deviceVolumes
            }.collect { cfg ->
                usbHiResAudioManager.updatePreferences(
                    bypass = cfg.usbDirectBypass,
                    fixedVolume = cfg.fixedDigitalVolume,
                    rememberVolume = cfg.rememberDeviceVolume,
                    deviceVolumes = cfg.deviceVolumes
                )
            }
        }
        repository = MusicRepository(
            context = this,
            http = httpClient,
            database = database,
            settings = settingsRepository,
            streamCache = streamCacheBridge
        )
        playbackController = PlaybackController(
            context = this,
            http = httpClient,
            lyricFetcher = repository.lyricFetcher,
            resolveDiscovery = { item ->
                repository.resolveDiscoverTrack(item, settingsRepository.settingsFlow.first().enabledSources)
            }
        ).apply {
            connect()
            onCheckpoint = { order, position ->
                appScope.launch(listeningIO) {
                    runCatching { listening.save(order, position) }.onFailure {
                        android.util.Log.w("MeowMusic", "保存播放进度失败", it)
                    }
                }
            }
            onTrackPlayed = { track ->
                recordListeningEvent {
                    listening.played(track)
                    database.recordTrackPlayEvent(track, incrementPlay = true)
                }
            }
            onTrackHalfway = { track -> recordListeningEvent { discoveryMemory.signal("half", track) } }
            onTrackCompleted = { track ->
                val repeat = state.value.loopMode == com.lenomusic.engine.model.LoopMode.ONE
                recordListeningEvent {
                    discoveryMemory.completed(track, repeat)
                    database.recordTrackPlayEvent(track, incrementCompleted = true)
                }
            }
            onTrackSkipped = { track ->
                recordListeningEvent {
                    discoveryMemory.skipped(track)
                    database.recordTrackPlayEvent(track, incrementSkip = true)
                }
            }
            onStreamTrackStarted = { track ->
                appScope.launch {
                    val cfg = settingsRepository.settingsFlow.first()
                    if (cfg.keepStreamCacheAsDownload) {
                        streamCacheBridge.awaitFirstFragment(track)
                        if (!settingsRepository.settingsFlow.first().keepStreamCacheAsDownload) return@launch
                        val alreadyLocal = repository.localTracksFlow.value.any {
                            it.name.equals(track.name, ignoreCase = true) &&
                                it.artist.equals(track.artist, ignoreCase = true)
                        }
                        if (!alreadyLocal) {
                            repository.enqueueDownload(track)
                        }
                    }
                }
            }
        }
        appScope.launch(listeningIO) {
            try {
                val cfg = settingsRepository.settingsFlow.first()
                val point = listening.restore(cfg.loopMode)
                withContext(Dispatchers.Main.immediate) {
                    playbackController.configure(cfg.loopMode, cfg.lyricMode, cfg.prebufferOnline)
                    if (point != null) playbackController.restore(point)
                }
                listening.load()
            } catch (error: Exception) {
                android.util.Log.w("MeowMusic", "无法恢复上次播放", error)
            } finally {
                playbackReady.complete(Unit)
            }
        }
        appScope.launch(Dispatchers.Main.immediate) {
            playbackReady.await()
            settingsRepository.settingsFlow.distinctUntilChangedBy {
                Triple(it.loopMode, it.lyricMode, it.prebufferOnline)
            }.collect { playbackController.configure(it.loopMode, it.lyricMode, it.prebufferOnline) }
        }
        appScope.launch {
            playbackReady.await()
            kotlinx.coroutines.flow.combine(
                playbackController.state.map { it.currentTrack to it.isPlaying }.distinctUntilChanged(),
                settingsRepository.settingsFlow.map { it.style }.distinctUntilChanged()
            ) { _, _ -> Unit }.collect {
                PlayerWidget.refresh(this@LenoMusicApp)
            }
        }
    }
}
