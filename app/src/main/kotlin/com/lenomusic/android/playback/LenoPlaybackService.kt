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
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.lenomusic.android.LenoMusicApp
import com.lenomusic.android.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Android Media3 MediaSessionService with Hi-Res zero-resampling audio pipeline:
 * - DefaultAudioSink configured with 32-bit float output & empty AudioProcessor chain (no software resampling/DSP)
 * - Dynamic Android 14+ Bit-Perfect USB Audio negotiation on every track format change
 * - Optional fixed 100% digital volume for hardware-volume USB DACs (e.g. iBasso Jr. Macaron)
 * - Native AudioFocus + pause on headphone/DAC unplug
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

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        // High-precision zero-resampling RenderersFactory
        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(true)
                    .setEnableAudioTrackPlaybackParams(false)
                    .setAudioProcessors(emptyArray())
                    .build()
            }
        }

        val player = ExoPlayer.Builder(this, renderersFactory)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .build()
        exoPlayer = player

        // Bind preferred USB DAC route whenever connected & bypass enabled (always on ExoPlayer main thread)
        usbAudioManager.onPreferredDeviceChanged = { usbDevice ->
            serviceScope.launch {
                exoPlayer?.setPreferredAudioDevice(usbDevice)
            }
        }
        player.setPreferredAudioDevice(
            if (usbAudioManager.snapshot.value.bypassEnabled) usbAudioManager.currentUsbDevice() else null
        )

        // Observe real decoded track audio format (sample rate / bit depth / codec) for dynamic Bit-Perfect negotiation
        player.addListener(object : Player.Listener {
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

        // Observe USB audio routing settings in real time (only when bypass/fixed-volume changes)
        serviceScope.launch {
            app.settingsRepository.settingsFlow
                .map { it.usbDirectBypass to it.fixedDigitalVolume }
                .distinctUntilChanged()
                .collect { (bypass, _) ->
                    player.volume = 1.0f
                    player.setPreferredAudioDevice(
                        if (bypass) usbAudioManager.currentUsbDevice() else null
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
        app?.usbHiResAudioManager?.onPreferredDeviceChanged = null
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

        private fun exoPcmEncodingToBits(pcmEncoding: Int): Int = when (pcmEncoding) {
            C.ENCODING_PCM_8BIT -> 8
            C.ENCODING_PCM_16BIT -> 16
            C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 24
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN, C.ENCODING_PCM_FLOAT -> 32
            else -> 16
        }
    }
}
