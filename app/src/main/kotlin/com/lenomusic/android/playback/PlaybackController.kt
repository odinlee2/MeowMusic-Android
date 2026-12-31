package com.lenomusic.android.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.lenomusic.android.data.ResumePoint
import com.lenomusic.engine.lyric.LyricFetcher
import com.lenomusic.engine.lyric.LyricParser
import com.lenomusic.engine.model.LoopMode
import com.lenomusic.engine.model.LyricDocument
import com.lenomusic.engine.model.LyricMode
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.net.EngineHttpClient
import com.lenomusic.engine.sources.SourceRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong

data class PlaybackUiState(
    val order: PlaybackQueue = PlaybackQueue(),
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedFraction: Float = 0f,
    val lyricDocument: LyricDocument = LyricDocument(),
    val lyricLoading: Boolean = false,
    val errorMessage: String = ""
) {
    val currentTrack get() = order.currentTrack
    val queue get() = order.tracks
    val currentIndex get() = order.current
    val loopMode get() = order.mode
    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
}

/**
 * Coordinates Media3 MediaController, stream-while-downloading resolution,
 * playback queue, dual-rail progress (playback + buffer), and synchronized lyrics.
 */
class PlaybackController(
    private val context: Context,
    private val http: EngineHttpClient,
    private val lyricFetcher: LyricFetcher,
    private val resolveDiscovery: suspend (com.lenomusic.engine.playlist.ImportTrackItem) -> SongTrack? = { null }
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var tickerJob: Job? = null
    private var resolveJob: Job? = null
    private var lyricJob: Job? = null
    private val playSessionSeq = AtomicLong(0L)

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    var onStreamTrackStarted: ((SongTrack) -> Unit)? = null
    var onCheckpoint: ((PlaybackQueue, Long) -> Unit)? = null
    private var lastSaved = 0L
    private var pendingPlay: Prepared? = null

    fun restore(point: ResumePoint) {
        if (state.value.queue.isNotEmpty()) return
        publish(point.order, buffering = false)
        _state.update { it.copy(positionMs = point.positionMs) }
    }

    fun checkpoint() {
        val st = state.value
        if (st.currentTrack == null || st.errorMessage.isNotBlank()) return
        lastSaved = if (activeId != null && !st.isBuffering) {
            controller?.currentPosition?.coerceAtLeast(0L) ?: st.positionMs
        } else st.positionMs
        onCheckpoint?.invoke(st.order, if (completed) 0L else lastSaved)
    }

    var onTrackPlayed: ((SongTrack) -> Unit)? = null
    private var halfwaySession = -1L
    var onTrackHalfway: ((SongTrack) -> Unit)? = null
    var onTrackCompleted: ((SongTrack) -> Unit)? = null
    var onTrackSkipped: ((SongTrack) -> Unit)? = null

    private var nextJob: Job? = null
    private var lyricMode = LyricMode.BOTH
    private var prebufferOnline = false
    private var serial = 0L
    private var activeId: String? = null
    private var upcoming: Prepared? = null
    private var waitingForConnection = false
    private var completed = false

    private data class Prepared(val item: MediaItem, val track: SongTrack, val online: Boolean)

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(isPlaying = isPlaying) }
            if (isPlaying) markPlaying() else if (activeId != null) checkpoint()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val ready = upcoming ?: return
            if (mediaItem?.mediaId != ready.item.mediaId) return
            val previous = state.value.order
            if (previous.next !in previous.tracks.indices) return
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                previous.currentTrack?.let { onTrackCompleted?.invoke(it) }
            } else {
                recordSkip()
            }
            upcoming = null
            activeId = ready.item.mediaId
            completed = false
            val session = playSessionSeq.incrementAndGet()
            val order = previous.select(previous.next).resolved(ready.track)
            publish(order, buffering = controller?.playbackState == Player.STATE_BUFFERING)
            loadLyricsFor(ready.track, lyricMode, session)
            started(ready)
            // The player is already rendering the new item. Never prepare or seek here.
            scope.launch {
                kotlinx.coroutines.yield()
                if (session != playSessionSeq.get()) return@launch
                val player = controller ?: return@launch
                if (player.currentMediaItemIndex > 0) player.removeMediaItems(0, player.currentMediaItemIndex)
                scheduleNext()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (activeId == null) return
            _state.update { it.copy(isBuffering = playbackState == Player.STATE_BUFFERING) }
            if (playbackState == Player.STATE_ENDED && !completed) {
                completed = true
                val order = state.value.order
                order.currentTrack?.let { onTrackCompleted?.invoke(it) }
                if (order.next >= 0) start(order.select(order.next)) else checkpoint()
            }
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            if (activeId != null) fail("播放中断，点播放重试或切换下一首")
        }
    }

    fun connect() {
        if (controllerFuture != null) return
        val token = SessionToken(context, ComponentName(context, LenoPlaybackService::class.java))
        val future = MediaController.Builder(context, token)
            .setListener(object : MediaController.Listener {
                override fun onDisconnected(disconnected: MediaController) {
                    if (controller !== disconnected) return
                    release()
                    _state.update { it.copy(isPlaying = false, isBuffering = false) }
                }
            }).buildAsync()
        controllerFuture = future
        future.addListener({
            if (controllerFuture !== future) return@addListener
            val player = runCatching { future.get() }.getOrElse {
                controllerFuture = null
                fail("播放服务连接失败，请重试")
                return@addListener
            }
            controller = player
            player.addListener(playerListener)
            startProgressTicker()
            if (waitingForConnection) start(state.value.order, state.value.positionMs)
        }, ContextCompat.getMainExecutor(context))
    }

    private fun startProgressTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive) {
                val player = controller
                if (player != null && activeId != null) {
                    val dur = player.duration.takeIf { it > 0L }
                        ?: ((state.value.currentTrack?.durationSec ?: 0) * 1000L)
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    val pct = player.bufferedPercentage.coerceIn(0, 100) / 100f
                    _state.update {
                        it.copy(positionMs = pos, durationMs = dur, bufferedFraction = maxOf(pct, it.progressFraction))
                    }
                    if (player.isPlaying && dur > 0 && pos >= dur / 2 && halfwaySession != playSessionSeq.get()) {
                        halfwaySession = playSessionSeq.get()
                        state.value.currentTrack?.let { onTrackHalfway?.invoke(it) }
                    }
                    if (player.isPlaying && kotlin.math.abs(pos - lastSaved) >= 5000L) checkpoint()
                    if (nextJob == null && !completed && player.isPlaying && dur > 0 && dur - pos <= 20_000L) {
                        prepareNext(allowOnline = prebufferOnline)
                    }
                }
                delay(120L)
            }
        }
    }

    fun playTracks(tracks: List<SongTrack>, startIndex: Int, lyricMode: LyricMode = LyricMode.BOTH) {
        if (tracks.isEmpty()) return
        this.lyricMode = lyricMode
        start(PlaybackQueue(tracks.toList(), startIndex.coerceIn(tracks.indices), state.value.loopMode))
    }

    private fun publish(order: PlaybackQueue, buffering: Boolean) {
        val target = order.currentTrack ?: return
        _state.update {
            it.copy(order = order, isBuffering = buffering, errorMessage = "", positionMs = 0L,
                durationMs = target.durationSec * 1000L, bufferedFraction = if (target.localPath.isNotBlank()) 1f else 0f)
        }
    }

    private fun started(ready: Prepared) {
        pendingPlay = ready
        if (controller?.isPlaying == true) markPlaying()
    }

    private fun markPlaying() {
        val ready = pendingPlay ?: return
        pendingPlay = null
        checkpoint()
        onTrackPlayed?.invoke(ready.track)
        if (ready.online) onStreamTrackStarted?.invoke(ready.track)
    }

    private fun fail(message: String) {
        pendingPlay = null
        activeId = null
        waitingForConnection = false
        upcoming = null
        nextJob?.cancel()
        controller?.stop()
        controller?.clearMediaItems()
        _state.update { it.copy(isBuffering = false, isPlaying = false, errorMessage = message) }
    }

    private fun start(order: PlaybackQueue, resumeAt: Long = 0L) {
        val track = order.currentTrack ?: return
        val session = playSessionSeq.incrementAndGet()
        resolveJob?.cancel()
        nextJob?.cancel()
        nextJob = null
        upcoming = null
        activeId = null
        completed = false
        pendingPlay = null
        controller?.pause()
        publish(order, buffering = true)
        _state.update { it.copy(positionMs = resumeAt) }
        waitingForConnection = controller == null
        if (waitingForConnection) {
            connect()
            return
        }
        if (track.discoveryItem == null) loadLyricsFor(track, lyricMode, session)
        else {
            lyricJob?.cancel()
            _state.update { it.copy(lyricLoading = false, lyricDocument = LyricDocument()) }
        }
        resolveJob = scope.launch {
            val ready = prepareItem(track, allowOnline = true)
            if (session != playSessionSeq.get()) return@launch
            if (ready == null) {
                fail("当前曲目无法播放，请检查文件或音源")
                return@launch
            }
            val player = controller ?: return@launch
            _state.update { it.copy(order = it.order.resolved(ready.track)) }
            if (track.discoveryItem != null) loadLyricsFor(ready.track, lyricMode, session)
            activeId = ready.item.mediaId
            player.setMediaItem(ready.item, state.value.positionMs)
            player.prepare()
            player.play()
            started(ready)
            scheduleNext()
        }
    }

    private fun scheduleNext() {
        nextJob?.cancel()
        nextJob = null
        upcoming = null
        val player = controller ?: return
        if (activeId == null || completed) return
        val tail = player.currentMediaItemIndex + 1
        if (tail < player.mediaItemCount) player.removeMediaItems(tail, player.mediaItemCount)
        prepareNext(allowOnline = false)
    }

    private fun prepareNext(allowOnline: Boolean) {
        val order = state.value.order
        val track = order.tracks.getOrNull(order.next) ?: return
        if (!allowOnline && track.localPath.isBlank()) return
        val session = playSessionSeq.get()
        nextJob = scope.launch {
            val ready = prepareItem(track, allowOnline) ?: return@launch
            val player = controller ?: return@launch
            if (!isActive || session != playSessionSeq.get() || completed || activeId == null) return@launch
            upcoming = ready
            player.addMediaItem(ready.item)
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private suspend fun prepareItem(entry: SongTrack, allowOnline: Boolean): Prepared? {
        val id = "meow-${++serial}"
        return withContext(Dispatchers.IO) {
            try {
                val pending = entry.discoveryItem
                val track = when {
                    pending == null -> entry
                    !allowOnline -> return@withContext null
                    else -> resolveDiscovery(pending) ?: return@withContext null
                }
                val local = track.localPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile }
                val effective = when {
                    local != null -> track
                    track.localPath.isNotEmpty() || !allowOnline -> return@withContext null
                    else -> SourceRegistry.get(track.source).resolveDirectUrl(http, track)
                }
                val uri = local?.let(Uri::fromFile)
                    ?: effective.directUrl.takeIf { it.startsWith("http") }?.let(Uri::parse)
                    ?: return@withContext null
                val metadata = MediaMetadata.Builder()
                    .setTitle(effective.name)
                    .setArtist(effective.artist)
                    .setAlbumTitle(effective.album)
                    .apply {
                        val artwork = effective.coverUrl
                        if (artwork.startsWith("file://")) {
                            val bytes = runCatching {
                                artwork.toUri().path?.let(::File)?.takeIf { it.length() in 1..500_000L }?.readBytes()
                            }.getOrNull()
                            if (bytes != null) setArtworkData(bytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                        } else if (artwork.startsWith("http")) setArtworkUri(artwork.toUri())
                    }.build()
                val item = MediaItem.Builder().setMediaId(id).setUri(uri)
                    .apply {
                        if (local == null) setCustomCacheKey(StreamCacheBridge.computePreviewKey(effective))
                    }.setMediaMetadata(metadata).build()
                Prepared(item, effective, local == null)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
        }
    }

    fun loadLyricsFor(track: SongTrack, mode: LyricMode = LyricMode.BOTH, sessionId: Long = playSessionSeq.get()) {
        lyricJob?.cancel()
        _state.update { it.copy(lyricLoading = true, lyricDocument = LyricDocument()) }
        lyricJob = scope.launch {
            val doc = withContext(Dispatchers.IO) {
                // 1. Prefer local .lrcx sidecar or .lrc alongside audio file
                if (track.localPath.isNotBlank()) {
                    val audio = File(track.localPath)
                    val lrcxFile = File(audio.parentFile, "${audio.nameWithoutExtension}.lrcx")
                    val lrcFile = File(audio.parentFile, "${audio.nameWithoutExtension}.lrc")
                    val rawLrcx = if (lrcxFile.exists()) runCatching { lrcxFile.readText(Charsets.UTF_8) }.getOrDefault("") else ""
                    val rawLrc = if (lrcFile.exists()) runCatching { lrcFile.readText(Charsets.UTF_8) }.getOrDefault("") else ""
                    if (rawLrcx.isNotBlank() || rawLrc.isNotBlank()) {
                        return@withContext LyricParser.parse(rawLrc, rawLrcx)
                    }
                }
                // 2. Online fetch from source
                val fetched = runCatching { lyricFetcher.fetch(track, mode) }.getOrNull()
                fetched?.toDocument() ?: LyricDocument()
            }
            if (playSessionSeq.get() == sessionId) {
                _state.update { it.copy(lyricDocument = doc, lyricLoading = false) }
            }
        }
    }

    fun togglePlayPause() {
        val player = controller
        if (state.value.isBuffering && activeId == null) return
        if (player == null || activeId == null || completed || state.value.errorMessage.isNotBlank()) {
            start(state.value.order, if (completed) 0L else state.value.positionMs)
        } else if (player.playWhenReady) player.pause() else {
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.play()
        }
    }

    fun seekTo(positionMs: Long) {
        if (state.value.currentTrack == null) return
        completed = false
        if (activeId != null) controller?.seekTo(positionMs.coerceAtLeast(0L))
        _state.update { it.copy(positionMs = positionMs.coerceAtLeast(0L)) }
        checkpoint()
    }

    private fun recordSkip() {
        val st = state.value
        if (activeId != null && st.positionMs < 15_000L && st.durationMs > 30_000L) {
            st.currentTrack?.let { onTrackSkipped?.invoke(it) }
        }
    }

    fun nextTrack(lyricMode: LyricMode = this.lyricMode) {
        this.lyricMode = lyricMode
        val order = state.value.order
        select(order.skipIndex())
    }

    fun select(index: Int) {
        val order = state.value.order
        if (index !in order.tracks.indices) return
        val player = controller
        if (index == order.next && upcoming != null && player != null && player.hasNextMediaItem()) {
            player.seekToNextMediaItem()
            player.play()
        } else {
            if (index != order.current) recordSkip()
            start(order.select(index))
        }
    }

    fun previousTrack(lyricMode: LyricMode = this.lyricMode) {
        this.lyricMode = lyricMode
        val st = state.value
        if (st.queue.isEmpty()) return
        if (st.positionMs > 4_000L && !completed) {
            seekTo(0L)
            return
        }
        start(st.order.select(if (st.currentIndex <= 0) st.queue.lastIndex else st.currentIndex - 1))
    }

    fun configure(mode: LoopMode, lyrics: LyricMode, online: Boolean) {
        lyricMode = lyrics
        val changed = prebufferOnline != online
        prebufferOnline = online
        val order = state.value.order.withMode(mode)
        if (changed || order !== state.value.order) edit(order)
    }

    private fun edit(order: PlaybackQueue) {
        _state.update { it.copy(order = order) }
        checkpoint()
        scheduleNext()
    }

    fun insert(track: SongTrack, playNext: Boolean) {
        val order = state.value.order.insert(track, playNext)
        if (state.value.queue.isEmpty()) start(order) else edit(order)
    }

    fun playNext(index: Int) = edit(state.value.order.playNext(index))
    fun move(index: Int, offset: Int) = edit(state.value.order.move(index, index + offset))
    fun remove(index: Int) = edit(state.value.order.remove(index))
    fun keepCurrent() = edit(state.value.order.keepCurrent())

    fun release() {
        playSessionSeq.incrementAndGet()
        activeId = null
        upcoming = null
        nextJob?.cancel()
        controller?.removeListener(playerListener)
        tickerJob?.cancel()
        resolveJob?.cancel()
        lyricJob?.cancel()
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
    }
}
