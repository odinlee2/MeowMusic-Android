package com.lenomusic.android.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.lenomusic.android.LenoMusicApp
import com.lenomusic.android.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Android Media3 MediaSessionService with HiBy-style Scheme B USB Exclusive DAC + 64-bit DSP pipeline:
 * - HybridUsbAudioSink routes raw decoded PCM directly into libmeow_usb_audio.so (UAC 2.0/1.0 USBFS Isochronous)
 *   bypassing Android AudioFlinger / HyperOS SRC completely, with zero-pop buffer tuning (DefaultLoadControl)
 * - Automatic fallback to 32-bit Float zero-resampling DefaultAudioSink when USB DAC isn't claimed
 * - Automatic seamless rebind when USB DAC exclusive permission is granted or unplugged
 */
class LenoPlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private var exoPlayer: ExoPlayer? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        val app = application as LenoMusicApp
        val usbAudioManager = app.usbHiResAudioManager
        val exclusiveController = usbAudioManager.exclusiveController

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        // Scheme B Hybrid AudioSink: direct C++ USBFS UAC 2.0/1.0 exclusive DAC + 64-bit DSP,
        // with zero-resampling 32-bit Float DefaultAudioSink fallback.
        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                val fallback = DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(true)
                    .setEnableAudioTrackPlaybackParams(false)
                    .setAudioProcessors(emptyArray())
                    .build()
                return HybridUsbAudioSink(
                    fallbackSink = fallback,
                    usbController = exclusiveController
                )
            }
        }

        // Anti-underrun / anti-pop pre-buffering for Hi-Res FLAC & USB exclusive streaming
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 15_000,
                /* maxBufferMs = */ 50_000,
                /* bufferForPlaybackMs = */ 1_200,
                /* bufferForPlaybackAfterRebufferMs = */ 2_000
            )
            .build()

        val player = ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(DefaultMediaSourceFactory(app.streamCacheBridge.playbackFactory()))
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .build()
        exoPlayer = player

        // Seamlessly rebind AudioSink when USB exclusive mode becomes ready, released, or unplugged
        var rebindJob: Job? = null
        usbAudioManager.onUsbCallStarted = {
            rebindJob?.cancel()
            player.pause()
            if (exclusiveController.state.value.isClaimed) player.stop()
        }
        exclusiveController.onExclusiveAvailabilityChanged = { change ->
            rebindJob?.cancel()
            rebindJob = serviceScope.launch {
                val p = exoPlayer ?: return@launch
                if (p.mediaItemCount <= 0 || exclusiveController.callActive) return@launch
                // The route snapshot may still describe the old DAC.
                if (change == UsbRouteChange.DETACHED) p.pause()
                val item = p.currentMediaItem
                p.stop()
                if (change == UsbRouteChange.FALLBACK) {
                    // Respect player changes while the kernel driver reattaches.
                    delay(220L)
                    if (exclusiveController.state.value.phase == UsbExclusivePhase.ERROR ||
                        exclusiveController.systemProfile) {
                        var retries = 8
                        while (usbAudioManager.currentUsbDevice() == null && retries-- > 0) delay(100L)
                        if (exclusiveController.callActive || p.currentMediaItem != item) return@launch
                        // Avoid starting on the speaker when the kernel has not restored the DAC.
                        if (usbAudioManager.currentUsbDevice() == null) p.pause()
                    }
                }
                if (p.currentMediaItem == item && p.playbackState == Player.STATE_IDLE) {
                    p.prepare()
                }
            }
        }

        // Bind preferred USB DAC route for fallback AudioTrack mode (only when exclusive isn't claimed)
        usbAudioManager.onPreferredDeviceChanged = { usbDevice ->
            serviceScope.launch {
                exoPlayer?.setPreferredAudioDevice(usbDevice)
            }
        }
        val initialSnap = usbAudioManager.snapshot.value
        player.setPreferredAudioDevice(
            if (!exclusiveController.callActive && !exclusiveController.systemProfile && initialSnap.bypassEnabled && !initialSnap.usbExclusiveReady) {
                usbAudioManager.currentUsbDevice()
            } else null
        )

        // Observe real decoded track audio format (sample rate / bit depth / codec)
        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // A buffered track or headset play command must not restart music over a call.
                if (playWhenReady && usbAudioManager.usbCallActive) player.pause()
            }

            override fun onTracksChanged(tracks: Tracks) {
                val audioFormat = tracks.groups
                    .firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
                    ?.let { group ->
                        (0 until group.length).firstNotNullOfOrNull { idx ->
                            if (group.isTrackSelected(idx)) group.getTrackFormat(idx) else null
                        }
                    } ?: return

                val codec = mimeToCodecLabel(audioFormat.sampleMimeType)
                val rate = audioFormat.sampleRate.takeIf { it > 0 } ?: 0
                val bits = exoPcmEncodingToBits(audioFormat.pcmEncoding)
                val channels = audioFormat.channelCount.takeIf { it > 0 } ?: 2
                usbAudioManager.onTrackFormatDetected(
                    codecLabel = codec,
                    sampleRateHz = rate,
                    bitDepth = bits,
                    channelCount = channels
                )
            }
        })

        val fader = TrackFader(player, serviceScope)
        player.addListener(fader)
        serviceScope.launch {
            combine(
                app.settingsRepository.settingsFlow.map { it.fadeSeconds }.distinctUntilChanged(),
                usbAudioManager.snapshot.map { it.bypassFades }.distinctUntilChanged()
            ) { seconds, direct -> seconds to direct }.collect { (seconds, direct) ->
                fader.configure(seconds, direct)
            }
        }

        // Observe USB audio routing settings in real time
        serviceScope.launch {
            app.settingsRepository.settingsFlow
                .map { it.usbDirectBypass to it.fixedDigitalVolume }
                .distinctUntilChanged()
                .collect { (bypass, _) ->
                    player.setPreferredAudioDevice(
                        if (!exclusiveController.callActive && !exclusiveController.systemProfile && bypass && !usbAudioManager.snapshot.value.usbExclusiveReady) {
                            usbAudioManager.currentUsbDevice()
                        } else null
                    )
                }
        }

        val sessionIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(sessionIntent)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        val app = application as? LenoMusicApp
        app?.usbHiResAudioManager?.onUsbCallStarted = null
        app?.usbHiResAudioManager?.onPreferredDeviceChanged = null
        app?.usbHiResAudioManager?.exclusiveController?.onExclusiveAvailabilityChanged = null
        serviceScope.cancel()
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        exoPlayer = null
        super.onDestroy()
    }

    companion object {
        private fun mimeToCodecLabel(mime: String?): String = when (mime?.lowercase()) {
            "audio/flac" -> "FLAC"
            "audio/mpeg" -> "MP3"
            "audio/mp4a-latm", "audio/mp4" -> "AAC / ALAC"
            "audio/vorbis", "audio/opus", "audio/ogg" -> "OGG"
            "audio/raw" -> "PCM / WAV"
            else -> mime?.substringAfter('/')?.uppercase().orEmpty()
        }

        @OptIn(UnstableApi::class)
        private fun exoPcmEncodingToBits(pcmEncoding: Int): Int = when (pcmEncoding) {
            C.ENCODING_PCM_8BIT -> 8
            C.ENCODING_PCM_16BIT -> 16
            C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 24
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN, C.ENCODING_PCM_FLOAT -> 32
            else -> 16
        }
    }
}
