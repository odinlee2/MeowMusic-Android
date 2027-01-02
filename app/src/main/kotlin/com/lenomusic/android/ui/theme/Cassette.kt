package com.lenomusic.android.ui.theme

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import com.lenomusic.engine.model.SongTrack
import kotlin.math.sqrt

private val shell = Color(0xFF161B21)
private val ivory = Color(0xFFFFF2D4)
private val print = Color(0xFF182635)
private val bezel = Brush.verticalGradient(listOf(Color(0xFF070B11), Color(0xFF20354C), Color(0xFF7893AD)))

@Composable
internal fun TapeDeckFace(track: SongTrack, progress: Float, playing: Boolean, motionVisible: Boolean,
                          stock: TapeStock, side: String) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val tall = maxHeight >= 335.dp && maxWidth >= 285.dp
        val width = minOf(maxWidth * .92f, (maxHeight - if (tall) 110.dp else 6.dp).coerceAtLeast(1.dp) * 1.51f, 480.dp)
        Column(Modifier.width(width), horizontalAlignment = Alignment.CenterHorizontally) {
            if (tall) {
                Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("MEOW", fontWeight = FontWeight.Black, fontSize = 24.sp, color = Color.White, letterSpacing = 1.sp)
                    Spacer(Modifier.weight(1f))
                    Text("STEREO   /   MM-01", color = Color.White, fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace, maxLines = 1)
                }
            }
            Box(Modifier.fillMaxWidth().aspectRatio(1.51f).background(bezel, RoundedCornerShape(13.dp))
                .padding(3.dp).background(Color(0xFF05090D), RoundedCornerShape(10.dp)).padding(6.dp),
                contentAlignment = Alignment.Center) {
                Cassette(track, progress.coerceIn(0f, 1f), playing && motionVisible && motionAllowed(), stock, side)
            }
            if (tall) Row(Modifier.fillMaxWidth().height(54.dp), verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.size(16.dp)) {
                    drawCircle(Color(0xFF09121C))
                    drawCircle(if (playing) tapeOrange else Color(0xFF723521), size.minDimension * .34f)
                    drawCircle(Color(0xBFFFFFFF), size.minDimension * .08f, center * .81f)
                }
                Text("  PLAY", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Canvas(Modifier.weight(1f).height(14.dp).padding(horizontal = 14.dp)) {
                    for (i in 0..3) {
                        val y = size.height * i / 3
                        drawLine(Color(0xFF7898B8), Offset(0f, y+2), Offset(size.width, y+2), 2f)
                        drawLine(print, Offset(0f, y), Offset(size.width, y), 3f)
                    }
                }
                Text("TAPE   " + (progress * 999).toInt().coerceIn(0, 999).toString().padStart(3, '0'),
                    Modifier.background(Color(0xFF0A111A)).padding(horizontal = 7.dp, vertical = 2.dp),
                    color = tapeOrange, fontSize = 13.sp, fontFamily = FontFamily.Monospace, letterSpacing = 1.sp)
            }
        }
    }
}

@Composable
internal fun TapePreview(modifier: Modifier = Modifier.widthIn(max = 100.dp).fillMaxWidth().padding(bottom = 15.dp).tapeMetal().padding(3.dp)) {
    Box(modifier) {
        Cassette(null, .38f, false)
    }
}

@Composable
private fun Cassette(track: SongTrack?, progress: Float, playing: Boolean,
                     stock: TapeStock = TapeStock.C60, side: String = "A") {
    BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(360f / 230f).clip(RoundedCornerShape(3))) {
        val unit = maxWidth / 360
        Canvas(Modifier.matchParentSize()) {
            scale(size.width / 360f, size.height / 230f, Offset.Zero) {
                drawShell(progress, Color(stock.ink))
            }
        }
        if (track != null && maxWidth > 140.dp) {
            Row(Modifier.offset(unit * 27, unit * 22).size(unit * 306, unit * 46),
                verticalAlignment = Alignment.CenterVertically) {
                Text(side, Modifier.background(print).padding(horizontal = unit * 7),
                    color = ivory, fontWeight = FontWeight.Black, fontSize = (unit.value * 22).sp, maxLines = 1)
                Column(Modifier.weight(1f).padding(horizontal = unit * 9)) {
                    Text(track.name, color = print, fontWeight = FontWeight.Bold, fontSize = (unit.value * 16).sp,
                        lineHeight = (unit.value * 20).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.fillMaxWidth().height(1.dp).background(Color(0x99665D51)))
                    Text(track.artist, color = print, fontSize = (unit.value * 12).sp, lineHeight = (unit.value * 16).sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (track.coverUrl.isNotBlank()) AsyncImage(track.coverUrl, track.album,
                    Modifier.size(unit * 42).border(1.dp, print), contentScale = ContentScale.Crop)
            }
            Row(Modifier.offset(unit * 26, unit * 154).width(unit * 308),
                horizontalArrangement = Arrangement.SpaceBetween) {
                for (label in listOf("TYPE I   •   NORMAL", if (stock == TapeStock.DOUBLE) "DOUBLE" else stock.label)) {
                    Text(label, color = print, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace,
                        fontSize = (unit.value * 12).sp, lineHeight = (unit.value * 15).sp, maxLines = 1)
                }
            }
        }
        // Both layers share one clock. Keep the last angles when the deck is obscured.
        val left = remember { mutableFloatStateOf(0f) }
        val right = remember { mutableFloatStateOf(0f) }
        val position by rememberUpdatedState(progress)
        LaunchedEffect(playing) {
            if (!playing) return@LaunchedEffect
            var last = withFrameMillis { it }
            while (true) {
                delay(26L)
                withFrameMillis { now ->
                    val elapsed = now - last
                    left.floatValue = advanceReel(left.floatValue, elapsed, 1f - position)
                    right.floatValue = advanceReel(right.floatValue, elapsed, position)
                    last = now
                }
            }
        }
        Reel(unit, 105, left)
        Reel(unit, 255, right)
        Canvas(Modifier.matchParentSize()) {
            drawRect(Brush.linearGradient(0f to Color(0x28FFFFFF), .34f to Color(0x08FFFFFF),
                .342f to Color.Transparent, .65f to Color.Transparent, .652f to Color(0x11FFFFFF), 1f to Color.Transparent))
        }
    }
}

// Limit catch-up after a missed frame so a stall cannot send a hub jumping forward.
internal fun advanceReel(angle: Float, elapsedMs: Long, fill: Float): Float =
    (angle + elapsedMs.coerceIn(0L, 80L) * 5.4f / radius(fill)) % 360f

// Tape cross-sectional area follows elapsed time.
private fun radius(fraction: Float) = sqrt(27f * 27f + (66f * 66f - 27f * 27f) * fraction)

private fun DrawScope.drawShell(progress: Float, stripe: Color) {
    fun plate(color: Color, x: Float, y: Float, w: Float, h: Float, r: Float = 0f) =
        drawRoundRect(color, Offset(x,y), Size(w,h), CornerRadius(r))
    plate(Color(0xFF89929A), 0f, 0f, 360f, 230f, 10f)
    plate(shell, 1f, 2f, 358f, 227f, 9f)
    for (i in 1..72) {
        val y = 3f * i
        drawLine(Color(0x26FFFFFF), Offset(4f,y), Offset(356f,y))
    }
    plate(Color.Black, 13f, 12f, 334f, 168f, 10f)
    plate(ivory, 16f, 15f, 328f, 162f, 8f)
    plate(stripe, 16f, 74f, 328f, 76f)
    plate(Color(0xFFFBAB35), 16f, 128f, 328f, 13f)
    plate(print, 16f, 141f, 328f, 9f)
    plate(print, 63f, 77f, 234f, 70f, 35f)
    plate(Color(0xFF66717B), 68f, 82f, 224f, 60f, 30f)
    val window = Path().apply { addRoundRect(RoundRect(Rect(69f,83f,291f,141f), CornerRadius(29f))) }
    clipPath(window) {
        drawRect(Color(0xFF95A3A5))
        for (x in listOf(105f,255f)) {
            val rad = radius(if (x == 105f) 1f - progress else progress)
            drawCircle(Color(0xFF221A18), rad, Offset(x,112f))
            for (i in 0..6) drawCircle(Color(0xFF45362F), rad - i * 2f, Offset(x,112f), style = Stroke(.5f))
        }
        for (i in -4..4) {
            val x = 180f + i * 8
            drawLine(ivory, Offset(x,85f), Offset(x,if (i % 2 == 0) 94f else 89f), 1.2f)
        }
    }
    val lip = Path().apply {
        moveTo(54f,230f); lineTo(70f,186f); lineTo(290f,186f); lineTo(306f,230f); close()
    }
    drawPath(lip, Color(0xFF30363C))
    drawPath(lip, Color(0xFF656D74), style = Stroke(1f))
    for (x in listOf(93f,127f,233f,267f)) {
        drawCircle(Color(0xFF81868A), 7f, Offset(x,211f))
        drawCircle(Color.Black, 6f, Offset(x,210f))
    }
    for (p in listOf(Offset(10f,10f), Offset(350f,10f), Offset(10f,219f), Offset(350f,219f), Offset(180f,196f))) {
        drawCircle(Color.Black, 6f, p)
        drawCircle(Color(0xFFC6CED1), 4.4f, p)
        rotate(p.x, p) {
            drawLine(shell,p - Offset(3f,0f),p + Offset(3f,0f),1.5f)
            drawLine(shell,p - Offset(0f,3f),p + Offset(0f,3f),1.5f)
        }
    }
}

@Composable
private fun Reel(unit: Dp, x: Int, angle: FloatState) {
    Canvas(Modifier.offset(unit * (x - 24), unit * 88).size(unit * 48)
        .graphicsLayer { rotationZ = angle.floatValue }) {
        val r = size.minDimension / 2
        drawCircle(ivory, r)
        drawCircle(Color(0xFF0D1116), r * .74f)
        repeat(6) { i ->
            rotate(i * 60f) {
                drawRect(ivory, Offset(r * .91f, r * .18f), Size(r * .18f, r * .32f))
                drawCircle(Color(0xFF8D8A7D), r * .06f, Offset(r * 1.41f, r * .27f))
            }
        }
        drawCircle(Color(0xFFA6ADB1), r * .34f)
        drawCircle(shell, r * .22f)
    }
}
