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
import com.lenomusic.android.playback.PlaybackUiState
import com.lenomusic.engine.model.LoopMode

internal val tapeOrange = Color(0xFFFFA24D)
internal val TapeColors = DarkExtendedColors.copy(
    surfaceCanvas = Color(0xFF0C1928), surfaceCard = Color(0xFF162B42),
    surfaceElevated = Color(0xFF223F60), glassFill = Color(0xF01B334D),
    glassBorder = Color(0x666E97BC), textPrimary = Color(0xFFF8F6EE),
    textSecondary = Color(0xFFB8CADD), accentText = tapeOrange, accentFill = Color(0xFFB3440A),
    hairline = Color(0x405E91C1), chipContainer = Color(0xFF264563), isTape = true
)
private val panel = Brush.horizontalGradient(listOf(Color(0xFF1C3B5F), Color(0xFF32567C), Color(0xFF204269), Color(0xFF142E4B)))
private val navy = Brush.horizontalGradient(listOf(Color(0xFF091522), Color(0xFF11253B), Color(0xFF0A1725)))
private val alloy = Brush.verticalGradient(0f to Color.White, .09f to Color(0xFFE0E4E5),
    .56f to Color(0xFFA4B0BD), .94f to Color(0xFFE2E6E7), 1f to Color(0xFF8091A5))
internal val tapeAmber = Brush.verticalGradient(listOf(Color(0xFFFFC176), Color(0xFFFF791E), Color(0xFFFFA83F)))
private val recess = Color(0xFF070F19)

internal fun Modifier.tapeMetal(dark: Boolean = false) = background(if (dark) navy else panel).drawWithCache {
    val grain = Path()
    var y = 1f
    while (y < size.height) {
        grain.moveTo(0f, y)
        grain.lineTo(size.width, y)
        y += 1.4.dp.toPx()
    }
    onDrawBehind {
        drawPath(grain, Color(0x07FFFFFF), style = Stroke(1f))
        drawLine(Color(0x559FD1FC), Offset.Zero, Offset(size.width, 0f), 2f)
        drawLine(recess, Offset(0f, size.height), Offset(size.width, size.height), 4f)
    }
}

@Composable
internal fun TapeBar(title: String, back: (() -> Unit)?, pinned: Boolean,
                     leading: @Composable () -> Unit, trailing: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().zIndex(if (pinned) 1f else 0f)
        .padding(bottom = if (pinned) 0.dp else 12.dp).shadow(3.dp).tapeMetal()
        .heightIn(min = 54.dp).padding(horizontal = 7.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.align(Alignment.CenterStart)) {
            if (back != null) TapeKey("返回", back, Icons.AutoMirrored.Rounded.ArrowBack) else leading()
        }
        Text(title, Modifier.padding(horizontal = 68.dp), color = Color.White, fontWeight = FontWeight.Bold,
            fontSize = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(Modifier.align(Alignment.CenterEnd)) { trailing() }
        Spacer(Modifier.align(Alignment.BottomCenter).size(26.dp, 2.dp).background(tapeOrange))
    }
}

@Composable
internal fun TapeKey(label: String, click: () -> Unit, icon: ImageVector?,
                     modifier: Modifier = Modifier, enabled: Boolean = true, orange: Boolean = false, loading: Boolean = false) {
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val shape = RoundedCornerShape(4.dp)
    val tint = recess.copy(alpha = if (enabled) 1f else .54f)
    Box(modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
        .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = click)
        .padding(horizontal = 2.dp, vertical = 5.dp).background(recess, shape).padding(2.dp)
        .background(if (orange) Color(0xFF973C09) else Color(0xFF586779), shape)
        .padding(top = if (down) 3.dp else 0.dp, bottom = if (down) 1.dp else 4.dp)
        .background(if (orange) tapeAmber else alloy, shape).border(.6.dp, Color(0x9AFFFFFF), shape)
        .padding(horizontal = 7.dp), contentAlignment = Alignment.Center) {
        if (loading) CircularProgressIndicator(Modifier.size(20.dp), color = tint, strokeWidth = 2.dp)
        else if (icon != null) Icon(icon, label, Modifier.size(if (orange) 32.dp else 21.dp), tint)
        else Text(label, color = tint, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
    }
}

@Composable
internal fun TapeTransport(state: PlaybackUiState, small: Boolean, previous: () -> Unit, play: () -> Unit,
                           next: () -> Unit, loop: () -> Unit, queue: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(if (small) 60.dp else 82.dp).padding(vertical = if (small) 0.dp else 6.dp)
        .background(recess, RoundedCornerShape(7.dp)), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = loop) {
            Icon(when (state.loopMode) {
                LoopMode.SHUFFLE -> Icons.Rounded.Shuffle
                LoopMode.ONE -> Icons.Rounded.RepeatOne
                else -> Icons.Rounded.Repeat
            }, state.loopMode.label, tint = if (state.loopMode == LoopMode.OFF) Color.LightGray else tapeOrange)
        }
        TapeKey("上一首", previous, Icons.Rounded.SkipPrevious, modifier = Modifier.weight(1f).fillMaxHeight())
        TapeKey(if (state.isPlaying) "暂停" else "播放", play,
            if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            modifier = Modifier.weight(1.4f).fillMaxHeight(), orange = true, loading = state.isBuffering)
        TapeKey("下一首", next, Icons.Rounded.SkipNext, modifier = Modifier.weight(1f).fillMaxHeight())
        IconButton(onClick = queue) { Icon(Icons.AutoMirrored.Rounded.QueueMusic, "播放队列", tint = Color.White) }
    }
}

@Composable
internal fun TapeThumb() {
    Box(Modifier.size(20.dp, 24.dp).shadow(3.dp, RoundedCornerShape(3.dp)).background(alloy)
        .drawBehind {
            for (i in -1..1) {
                val x = center.x + i * 4.dp.toPx()
                drawLine(Color(0xFF5C646C), Offset(x, size.height * .25f), Offset(x, size.height * .75f), 1.dp.toPx())
            }
        })
}

@Composable
internal fun TapeBanner() {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("MEOW", color = Color.White, fontWeight = FontWeight.Black, fontSize = 20.sp, letterSpacing = 1.sp)
        Text("  STEREO", color = tapeOrange, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        Canvas(Modifier.weight(1f).padding(horizontal = 14.dp).height(14.dp)) {
            val pitch = 5.dp.toPx()
            for (i in 0 until (size.width / pitch).toInt()) {
                val x = i * pitch
                drawLine(Color(0x665D85A9), Offset(x, 1f), Offset(x, size.height), pitch / 2)
                drawLine(Color.Black, Offset(x, 0f), Offset(x, size.height - 2f), pitch / 2)
            }
        }
        Text("MM-01", color = Color.LightGray, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
    }
}

@Composable
internal fun TapeRadio(summary: String, loading: Boolean, hasQueue: Boolean, play: () -> Unit, refresh: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).shadow(4.dp, RoundedCornerShape(9.dp))
        .tapeMetal().padding(16.dp)) {
        Text("私人漫游  FM", fontSize = 21.sp, color = Color.White, fontWeight = FontWeight.Bold)
        Canvas(Modifier.fillMaxWidth().padding(vertical = 10.dp).height(34.dp).background(recess)
            .border(1.dp, Color(0xFF617791)).padding(horizontal = 10.dp)) {
            for (i in 0..60) {
                val x = size.width * i / 60
                drawLine(Color(0xFFF6E6C2), Offset(x, size.height * .2f),
                    Offset(x, size.height * (if (i % 5 == 0) .8f else .48f)), 1.dp.toPx())
            }
            val x = size.width * .632f
            drawLine(tapeOrange, Offset(x, 0f), Offset(x, size.height), 3.dp.toPx())
        }
        Text(summary, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TapeKey(if (loading && !hasQueue) "加载中" else "开始播放", play, null, enabled = hasQueue || !loading, orange = true)
            TapeKey("换一批", refresh, null, enabled = !loading)
        }
    }
}
