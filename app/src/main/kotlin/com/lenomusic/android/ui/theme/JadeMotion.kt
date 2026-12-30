package com.lenomusic.android.ui.theme

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.os.PowerManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

internal enum class JadeScene { Player, Wall, Banner, Preview }
private data class Weather(val scene: JadeScene, val mist: Boolean, val water: Boolean, val split: Boolean)
private val LocalWeather = compositionLocalOf<Weather?> { null }

@Composable
internal fun JadeSurface(
    modifier: Modifier, scene: JadeScene?, mist: Boolean, water: Boolean,
    content: @Composable BoxWithConstraintsScope.() -> Unit
) {
    val allowed = scene != null && (mist || water) && motionAllowed()
    BoxWithConstraints(modifier) {
        // A tablet can show the library and its player simultaneously.
        val split = maxWidth >= 600.dp && maxHeight >= 560.dp
        val weather = if (allowed) Weather(scene, mist, water, split) else null
        CompositionLocalProvider(LocalWeather provides weather) { content() }
    }
}

@Composable
private fun motionAllowed(): Boolean {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(false) }
    LifecycleResumeEffect(context) {
        val power = context.getSystemService(PowerManager::class.java)
        fun refresh() {
            enabled = power?.isPowerSaveMode != true && ValueAnimator.areAnimatorsEnabled()
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh()
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        refresh()
        onPauseOrDispose {
            context.unregisterReceiver(receiver)
            enabled = false
        }
    }
    return enabled && LocalWindowInfo.current.isWindowFocused
}

private val clouds by lazy {
    val field = MistField(1022)
    val width = 512
    val height = 96
    val pixels = IntArray(width * height) { i ->
        val opacity = field.alpha((i % width).toFloat() / width, (i / width).toFloat() / (height - 1))
        (opacity.times(255f).roundToInt() shl 24) or 0xFFFBF0
    }
    Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888).asImageBitmap()
}

/** Read elapsed only in draw lambdas. Album images, text and controls never recompose per frame. */
internal class JadeMotion(val scene: JadeScene, val mist: Boolean, val water: Boolean) {
    var elapsed by mutableLongStateOf(0L)
    val lake = Lake()
    private val random = Random(89)
    private var rainAt = 260L

    fun advance(ms: Long) {
        if (water) {
            lake.advance(ms)
            if (ms >= rainAt) {
                lake.disturb(ms, 0.08f + 0.84f * random.nextFloat(), random.nextFloat(), 0.62f)
                rainAt = ms + random.nextLong(1050, 1850)
            }
        }
        elapsed = ms
    }

    fun touch(x: Float, depth: Float = 0.5f) {
        if (water) lake.disturb(elapsed, x, depth)
    }
}

@Composable
internal fun rememberJadeMotion(scene: JadeScene, visible: Boolean = true): JadeMotion? {
    val weather = LocalWeather.current ?: return null
    val besideLibrary = weather.split && (weather.scene == JadeScene.Banner || weather.scene == JadeScene.Player) &&
        (scene == JadeScene.Banner || scene == JadeScene.Player)
    if (!visible || (weather.scene != scene && !besideLibrary)) return null
    val motion = remember(weather) { JadeMotion(scene, weather.mist, weather.water) }
    LaunchedEffect(motion) {
        val start = withFrameMillis { it }
        while (isActive) {
            delay(if (scene == JadeScene.Banner) 48L else 26L)
            withFrameMillis { motion.advance(it - start) }
        }
    }
    return motion
}

// Observe the initial pass without consuming any event. Swipes, song selection and scrolling still own input.
internal fun Modifier.lakeTouch(motion: JadeMotion?): Modifier {
    if (motion?.water != true) return this
    return pointerInput(motion) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val x = down.position.x / size.width.coerceAtLeast(1)
            val y = down.position.y / size.height.coerceAtLeast(1)
            motion.touch(x, if (motion.scene == JadeScene.Player) (y - 0.87f) * 11f else (y - 0.74f) * 5f)
        }
    }
}

@Composable
internal fun Mist(motion: JadeMotion?, modifier: Modifier) {
    if (motion?.mist != true) return
    val mist by produceState<ImageBitmap?>(null) {
        value = withContext(Dispatchers.Default) { clouds }
    }
    val texture = mist ?: return
    Canvas(modifier.clipToBounds().graphicsLayer()) {
        val ms = motion.elapsed
        when (motion.scene) {
            JadeScene.Player -> {
                drift(texture, ms, 0.15f, 0.23f, 32000, 0.65f)
                drift(texture, ms, 0.68f, 0.21f, 23000, 0.72f, reverse = true)
                drift(texture, ms, 0.753f, 0.104f, 17000, 0.62f)
            }
            JadeScene.Wall -> {
                drift(texture, ms, 0.112f, 0.24f, 37500, 0.80f)
                drift(texture, ms, 0.16f, 0.20f, 26500, 0.62f, reverse = true)
            }
            else -> {
                drift(texture, ms, 0.34f, 0.46f, 32000, 0.62f)
                drift(texture, ms, 0.56f, 0.31f, 20000, 0.56f, reverse = true)
            }
        }
    }
}

private fun DrawScope.drift(
    field: ImageBitmap, ms: Long, level: Float, height: Float, period: Long, opacity: Float,
    reverse: Boolean = false
) {
    val phase = (ms % period).toFloat() / period
    val w = size.width.roundToInt()
    val h = (size.height * height).roundToInt()
    if (w < 1 || h < 1) return
    val first = ((if (reverse) -phase else phase - 1f) * w).roundToInt()
    val y = ((level - height / 2f + 0.012f * sin(phase * 12.56637f)) * size.height).roundToInt()
    drawImage(field, dstOffset = IntOffset(first, y), dstSize = IntSize(w, h), alpha = opacity)
    drawImage(field, dstOffset = IntOffset(first + w, y), dstSize = IntSize(w, h), alpha = opacity)
}

@Composable
internal fun Water(motion: JadeMotion?, modifier: Modifier, level: Float = 0.915f) {
    if (motion?.water != true) return
    Canvas(modifier.graphicsLayer()) {
        if (size.minDimension < 1f) return@Canvas
        val time = motion.elapsed
        val horizon = level * size.height
        val player = motion.scene == JadeScene.Player
        val depth = minOf(size.height * (if (player) 0.035f else 0.068f), 34.dp.toPx())
        val radius = minOf(size.width * 0.23f, 110.dp.toPx())
        clipRect(top = horizon - depth, bottom = minOf(size.height, horizon + depth)) {
            for (drop in motion.lake.drops) {
                val x = when (motion.scene) {
                    JadeScene.Player -> drop.x.coerceIn(0.39f, 0.90f)
                    JadeScene.Wall -> drop.x.coerceIn(0.18f, 0.97f)
                    else -> drop.x.coerceIn(0.24f, 0.92f)
                }
                val cx = x * size.width
                val cy = horizon + (drop.depth - 0.5f) * depth * 0.85f
                for (crest in 0..2) {
                    val lag = crest * Lake.SPACING
                    val t = (time - drop.start - lag).toFloat() / (Lake.DURATION - lag)
                    val a = waveOpacity(t) * drop.strength * (1f - crest * 0.16f)
                    if (a <= 0f) continue
                    val rx = radius * (0.045f + t * (1.55f - 0.6f * t))
                    val ry = rx * minOf(0.16f, depth * 0.56f / radius.coerceAtLeast(1f))
                    val p = Offset(cx - rx, cy - ry)
                    val extent = Size(rx * 2, ry * 2)
                    val line = Stroke((1.25f - 0.62f * t).dp.toPx())
                    drawOval(Color(0xFF235B55), p + Offset(0f, line.width), extent, alpha = a * 0.67f, style = line)
                    drawOval(Color(0xFFFFFBE6), p, extent, alpha = a, style = line)
                    drawArc(Color.White, 42f, 78f, false, p, extent, alpha = a, style = line)
                }
            }
        }
    }
}

@Composable
internal fun RiverPanel(modifier: Modifier, scene: JadeScene = JadeScene.Banner) {
    val motion = rememberJadeMotion(scene)
    Box(modifier.lakeTouch(motion)) {
        Landscape(Modifier.matchParentSize())
        Mist(motion, Modifier.matchParentSize())
        Water(motion, Modifier.matchParentSize(), level = 0.927f)
    }
}

@Composable
internal fun JadePreview() {
    RiverPanel(Modifier.fillMaxWidth().height(118.dp).clip(RoundedCornerShape(8.dp)), JadeScene.Preview)
}
