package com.lenomusic.android.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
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
    val currentTrack: SongTrack? = null,
    val queue: List<SongTrack> = emptyList(),
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedFraction: Float = 0f,
    val loopMode: LoopMode = LoopMode.ALL,
    val lyricDocument: LyricDocument = LyricDocument(),
    val lyricLoading: Boolean = false,
    val errorMessage: String = ""
) {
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
    private val lyricFetcher: LyricFetcher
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
    var onTrackPlayed: ((SongTrack) -> Unit)? = null
    var onTrackCompleted: ((SongTrack) -> Unit)? = null
    var onTrackSkipped: ((SongTrack) -> Unit)? = null

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(isPlaying = isPlaying) }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val buffering = playbackState == Player.STATE_BUFFERING
            _state.update { it.copy(isBuffering = buffering) }
            if (playbackState == Player.STATE_ENDED) {
                handleTrackEnded()
            }
        }
    }

    fun connect() {
        if (controllerFuture != null) return
        val token = SessionToken(context, ComponentName(context, LenoPlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        controllerFuture = future
        future.addListener({
            runCatching {
                controller = future.get().also {
                    it.addListener(playerListener)
                    startProgressTicker()
                }
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun startProgressTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive) {
                val p = controller
                if (p != null) {
                    val dur = p.duration.takeIf { it > 0L }
                        ?: ((_state.value.currentTrack?.durationSec ?: 0) * 1000L)
                    val pos = p.currentPosition.coerceAtLeast(0L)
                    val bufPct = (p.bufferedPercentage.coerceIn(0, 100)) / 100f
                    _state.update {
                        it.copy(
                            positionMs = pos,
                            durationMs = dur,
                            bufferedFraction = maxOf(bufPct, it.progressFraction)
                        )
                    }
                }
                delay(120L)
            }
        }
    }

    fun playTracks(tracks: List<SongTrack>, startIndex: Int, lyricMode: LyricMode = LyricMode.BOTH) {
        if (tracks.isEmpty()) return
        val safeIdx = startIndex.coerceIn(0, tracks.lastIndex)
        val target = tracks[safeIdx]
        onTrackPlayed?.invoke(target)
        _state.update {
            it.copy(
                queue = tracks,
                currentIndex = safeIdx,
                currentTrack = target,
                isBuffering = true,
                errorMessage = "",
                positionMs = 0L,
                durationMs = target.durationSec * 1000L,
                bufferedFraction = if (target.localPath.isNotBlank()) 1f else 0f
            )
        }
        startTrackInternal(target, lyricMode)
    }

    private fun startTrackInternal(track: SongTrack, lyricMode: LyricMode) {
        val sessionId = playSessionSeq.incrementAndGet()
        resolveJob?.cancel()
        loadLyricsFor(track, lyricMode, sessionId)

        resolveJob = scope.launch {
            val playableUri: Uri?
            var effectiveTrack = track

            val localFile = track.localPath.takeIf { it.isNotBlank() }?.let(::File)
            if (localFile != null && localFile.exists()) {
                playableUri = Uri.fromFile(localFile)
            } else {
                val resolved = withContext(Dispatchers.IO) {
                    val adapter = SourceRegistry.get(track.source)
                    adapter.resolveDirectUrl(http, track)
                }
                if (playSessionSeq.get() != sessionId) return@launch
                effectiveTrack = resolved
                playableUri = resolved.directUrl.takeIf { it.startsWith("http") }?.let(Uri::parse)
                if (playableUri != null) {
                    onStreamTrackStarted?.invoke(resolved)
                }
            }

            if (playSessionSeq.get() != sessionId) return@launch

            if (playableUri == null) {
                // Stop & clear previous audio immediately so pressing Play never resumes stale track (PR #42)
                controller?.apply {
                    stop()
                    clearMediaItems()
                }
                _state.update {
                    it.copy(
                        currentTrack = effectiveTrack,
                        isBuffering = false,
                        isPlaying = false,
                        errorMessage = "当前曲目无法获取可播放直链"
                    )
                }
                return@launch
            }

            _state.update { state ->
                val updatedQueue = state.queue.mapIndexed { idx, item ->
                    if (idx == state.currentIndex && item.uniqueKey == effectiveTrack.uniqueKey) effectiveTrack else item
                }
                state.copy(currentTrack = effectiveTrack, queue = updatedQueue, errorMessage = "")
            }

            val localArtworkBytes = withContext(Dispatchers.IO) {
                if (effectiveTrack.coverUrl.startsWith("file://")) {
                    runCatching {
                        val path = Uri.parse(effectiveTrack.coverUrl).path
                        if (!path.isNullOrBlank()) File(path).takeIf { it.exists() && it.length() < 2_000_000L }?.readBytes() else null
                    }.getOrNull()
                } else null
            }

            if (playSessionSeq.get() != sessionId) return@launch

            val metadata = MediaMetadata.Builder()
                .setTitle(effectiveTrack.name)
                .setArtist(effectiveTrack.artist)
                .setAlbumTitle(effectiveTrack.album)
                .apply {
                    if (localArtworkBytes != null) {
                        setArtworkData(localArtworkBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                    } else if (effectiveTrack.coverUrl.startsWith("http")) {
                        setArtworkUri(Uri.parse(effectiveTrack.coverUrl))
                    }
                }
                .build()

            val mediaItem = MediaItem.Builder()
                .setMediaId(effectiveTrack.uniqueKey)
                .setUri(playableUri)
                .setMediaMetadata(metadata)
                .build()

            controller?.apply {
                setMediaItem(mediaItem)
                prepare()
                play()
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
        val p = controller ?: return
        if (p.isPlaying) p.pause() else p.play()
    }

    fun seekTo(positionMs: Long) {
        controller?.seekTo(positionMs.coerceAtLeast(0L))
        _state.update { it.copy(positionMs = positionMs.coerceAtLeast(0L)) }
    }

    fun nextTrack(lyricMode: LyricMode = LyricMode.BOTH, userInitiated: Boolean = true) {
        val st = _state.value
        if (st.queue.isEmpty()) return
        if (userInitiated && st.currentTrack != null && st.positionMs < 20_000L && st.durationMs > 30_000L) {
            onTrackSkipped?.invoke(st.currentTrack)
        }
        val nextIdx = when (st.loopMode) {
            LoopMode.SHUFFLE -> if (st.queue.size > 1) (st.queue.indices - st.currentIndex).random() else 0
            else -> (st.currentIndex + 1) % st.queue.size
        }
        playTracks(st.queue, nextIdx, lyricMode)
    }

    fun previousTrack(lyricMode: LyricMode = LyricMode.BOTH) {
        val st = _state.value
        if (st.queue.isEmpty()) return
        if (st.positionMs > 4_000L) {
            seekTo(0L)
            return
        }
        val prevIdx = if (st.currentIndex <= 0) st.queue.lastIndex else st.currentIndex - 1
        playTracks(st.queue, prevIdx, lyricMode)
    }

    fun setLoopMode(mode: LoopMode) {
        _state.update { it.copy(loopMode = mode) }
    }

    private fun handleTrackEnded() {
        val st = _state.value
        st.currentTrack?.let { onTrackCompleted?.invoke(it) }
        if (st.queue.isEmpty()) return
        when (st.loopMode) {
            LoopMode.ONE -> {
                controller?.seekTo(0L)
                controller?.play()
            }
            LoopMode.OFF -> {
                if (st.currentIndex + 1 < st.queue.size) {
                    playTracks(st.queue, st.currentIndex + 1)
                }
            }
            LoopMode.ALL, LoopMode.SHUFFLE -> nextTrack(userInitiated = false)
        }
    }

    fun release() {
        tickerJob?.cancel()
        resolveJob?.cancel()
        lyricJob?.cancel()
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
    }
}
