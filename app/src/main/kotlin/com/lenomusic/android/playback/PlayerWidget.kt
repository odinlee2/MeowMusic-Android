package com.lenomusic.android.playback

import com.lenomusic.android.data.AppStyle
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.RemoteViews
import androidx.core.net.toUri
import com.lenomusic.android.LenoMusicApp
import com.lenomusic.android.MainActivity
import com.lenomusic.android.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PlayerWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action !in listOf(PREVIOUS, TOGGLE, NEXT, AppWidgetManager.ACTION_APPWIDGET_UPDATE)) {
            super.onReceive(context, intent)
            return
        }
        val app = context.applicationContext as LenoMusicApp
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                app.playbackReady.await()
                withContext(Dispatchers.Main.immediate) {
                    val player = app.playbackController
                    when (action) {
                        PREVIOUS -> player.previousTrack()
                        TOGGLE -> player.togglePlayPause()
                        NEXT -> player.nextTrack()
                    }
                }
                refresh(app)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val PREVIOUS = "com.lenomusic.android.widget.PREVIOUS"
        private const val TOGGLE = "com.lenomusic.android.widget.TOGGLE"
        private const val NEXT = "com.lenomusic.android.widget.NEXT"

        suspend fun refresh(app: LenoMusicApp) {
            val manager = AppWidgetManager.getInstance(app)
            val ids = manager.getAppWidgetIds(ComponentName(app, PlayerWidget::class.java))
            if (ids.isEmpty()) return
            val style = app.settingsRepository.settingsFlow.first().style
            manager.updateAppWidget(ids, render(app, app.playbackController.state.value, style))
        }

        internal fun render(context: Context, state: PlaybackUiState, style: AppStyle): RemoteViews {
            val track = state.currentTrack
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), flags)
            fun command(action: String): PendingIntent = if (track == null) open else
                PendingIntent.getBroadcast(context, 0, Intent(context, PlayerWidget::class.java).setAction(action), flags)
            return RemoteViews(context.packageName, R.layout.player_widget).apply {
                setInt(R.id.widget_root, "setBackgroundResource", when (style) {
                    AppStyle.CLASSIC -> R.drawable.widget_steel
                    AppStyle.WALKMAN -> R.drawable.widget_tape
                    AppStyle.DAYLIGHT -> R.drawable.widget_daylight
                    AppStyle.JADE -> R.drawable.widget_jade
                    AppStyle.MODERN -> R.drawable.widget_ink
                })
                setTextViewText(R.id.widget_title, track?.name ?: context.getString(R.string.app_name))
                setTextViewText(R.id.widget_artist, track?.artist ?: context.getString(R.string.widget_empty))
                val art = track?.coverUrl?.let(::thumbnail)
                if (art == null) setImageViewResource(R.id.widget_art, R.mipmap.ic_launcher)
                else setImageViewBitmap(R.id.widget_art, art)
                setImageViewResource(R.id.widget_play, if (state.isPlaying) R.drawable.widget_pause else R.drawable.widget_play)
                setContentDescription(R.id.widget_play, context.getString(if (state.isPlaying) R.string.widget_pause else R.string.widget_play))
                setOnClickPendingIntent(R.id.widget_root, open)
                setOnClickPendingIntent(R.id.widget_prev, command(PREVIOUS))
                setOnClickPendingIntent(R.id.widget_play, command(TOGGLE))
                setOnClickPendingIntent(R.id.widget_next, command(NEXT))
            }
        }

        private fun thumbnail(url: String): Bitmap? {
            if (!url.startsWith("file:")) return null
            val path = url.toUri().path ?: return null
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, options)
            if (options.outWidth <= 0 || options.outHeight <= 0) return null
            options.inJustDecodeBounds = false
            while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize.coerceAtLeast(1) > 160) {
                options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
            }
            return BitmapFactory.decodeFile(path, options)
        }
    }
}
