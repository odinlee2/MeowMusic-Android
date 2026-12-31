package com.lenomusic.android.ui.screens

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import com.lenomusic.android.playback.AudioPathSnapshot
import com.lenomusic.android.playback.PlaybackUiState
import com.lenomusic.android.ui.theme.*
import com.lenomusic.engine.model.*
import kotlin.math.abs
import kotlin.random.Random

@Composable
internal fun DaylightPlayer(
    playback: PlaybackUiState, audio: AudioPathSnapshot, lyricMode: LyricMode,
    favorite: Boolean, dismiss: (() -> Unit)?, wall: (() -> Unit)?,
    play: () -> Unit, next: () -> Unit, previous: () -> Unit, seek: (Long) -> Unit,
    loop: () -> Unit, lyrics: Boolean, switchFace: () -> Unit, cycleLyrics: () -> Unit,
    like: () -> Unit, save: () -> Unit, inspect: () -> Unit, queue: () -> Unit,
    signal: () -> Unit, volume: (Int) -> Unit, modifier: Modifier, motionVisible: Boolean
) {
    val song = playback.currentTrack ?: return
    val c = LenoTheme.colors
    var menu by remember { mutableStateOf(false) }
    var printed by rememberSaveable { mutableStateOf(false) }
    val motion = motionAllowed() && motionVisible && !menu
    val inset = if (dismiss == null) Modifier else Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
    CompositionLocalProvider(LocalContentColor provides c.textPrimary) {
        BoxWithConstraints(modifier.fillMaxSize().daylightWall(c.isDark)
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .then(inset)) {
            val wide = maxWidth > maxHeight && maxWidth >= 470.dp
            val compact = maxHeight < 595.dp
            val face: @Composable (Modifier) -> Unit = { space ->
                Box(space, contentAlignment = Alignment.Center) {
                    if (lyrics) SynchronizedLyricStage(playback.lyricDocument.lines, playback.positionMs,
                        lyricMode, playback.lyricLoading, seek, Modifier.fillMaxSize().padding(horizontal = 24.dp))
                    else CdMachine(song, playback.currentIndex, playback.isPlaying && !playback.isBuffering,
                        printed, { printed = !printed }, previous, next, play, motion,
                        { volume((audio.currentVolumePercent + it).coerceIn(0, 100)) })
                }
            }
            val controls: @Composable () -> Unit = {
                CdControls(playback, favorite, compact, lyrics, switchFace, like, signal, play, next,
                    previous, seek, loop, queue)
            }
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 9.dp).height(if (compact) 48.dp else 56.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (dismiss != null) IconButton(dismiss) { Icon(Icons.Rounded.KeyboardArrowDown, "收起播放页") }
                    else Spacer(Modifier.width(48.dp))
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Text(if (lyrics) "返回唱片" else "正在播放", Modifier.clickable(onClick = switchFace).padding(10.dp),
                            fontSize = 16.sp, letterSpacing = 3.sp)
                    }
                    Box {
                        IconButton({ menu = true }) { Icon(Icons.Rounded.MoreHoriz, "播放选项") }
                        DropdownMenu(menu, { menu = false }) {
                            @Composable fun option(label: String, action: () -> Unit) {
                                DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; action() })
                            }
                            option(if (lyrics) "返回唱片" else "查看歌词", switchFace)
                            option("歌词 · " + lyricMode.label, cycleLyrics)
                            if (wall != null) option("专辑封面墙", wall)
                            option("音频链路", signal)
                            option("歌曲详情", inspect)
                            if (song.localPath.isBlank()) option("下载歌曲", save)
                        }
                    }
                }
                if (wide) Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    face(Modifier.weight(1f).fillMaxHeight())
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { controls() }
                } else {
                    face(Modifier.fillMaxWidth().weight(1f))
                    controls()
                }
            }
        }
    }
}

private fun Modifier.daylightWall(dark: Boolean) = drawWithCache {
    val light = if (dark) Brush.radialGradient(listOf(Color(0xFF745641), Color(0xFF382B24), Color(0xFF211C18)),
        Offset(size.width * .18f, 0f), size.height * .84f)
    else Brush.linearGradient(
        0f to Color(0xFFFFFBF2), .22f to Color(0xFFE9E1D7), .26f to Color(0xFFF9F2E7),
        .46f to Color(0xFFFAF3E8), .51f to Color(0xFFE6DED4), .57f to Color(0xFFF4EDE3),
        1f to Color(0xFFE1D8CC), end = Offset(size.width, size.height * .86f))
    val random = Random(24)
    val grain = FloatArray(12000) { random.nextFloat() * if (it % 2 == 0) size.width else size.height }
    val pigment = android.graphics.Paint().apply { color = 0x0C675849; strokeWidth = .7.dp.toPx() }
    onDrawBehind {
        drawRect(light)
        drawContext.canvas.nativeCanvas.drawPoints(grain, pigment)
    }
}

@Composable
private fun CdMachine(song: SongTrack, index: Int, playing: Boolean, printed: Boolean, toggle: () -> Unit,
                      previous: () -> Unit, next: () -> Unit, play: () -> Unit, motion: Boolean, volume: (Int) -> Unit) {
    val night = LenoTheme.colors.isDark
    val prev by rememberUpdatedState(previous)
    val forward by rememberUpdatedState(next)
    BoxWithConstraints(Modifier.fillMaxSize().pointerInput(Unit) {
        var dx = 0f
        detectHorizontalDragGestures(onDragStart = { dx = 0f }, onDragEnd = {
            if (abs(dx) > size.width * .17f) { if (dx < 0) forward() else prev() }
        }) { change, x -> change.consume(); dx += x }
    }, contentAlignment = Alignment.Center) {
        val side = minOf(maxWidth * .78f, (maxHeight - 72.dp).coerceAtLeast(1.dp), maxHeight * .75f, 450.dp)
        val cord = (maxHeight - side - 17.dp).coerceIn(48.dp, side * .38f + 48.dp)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(side, side + 16.dp)) {
                // Keep the cast shadow on the wall while the disc spins.
                Canvas(Modifier.align(Alignment.BottomCenter).size(side).graphicsLayer()) {
                    val d = size.width
                    for (i in 0..23) {
                        val spread = d * (i - 10) * .0023f
                        drawRoundRect(Color(0x04503B25), Offset(.033f*d-spread, .044f*d-spread),
                            Size(d+2*spread, d+2*spread), CornerRadius(.106f*d + spread))
                    }
                }
                Row(Modifier.align(Alignment.TopEnd).padding(end = side * .14f)) {
                    for (step in listOf(-5, 5)) {
                        Box(Modifier.width(side * .14f).height(19.dp).padding(horizontal = 2.dp)
                            .shadow(3.dp, RoundedCornerShape(5.dp))
                            .background(if (night) Color(0xFFDAC1A7) else Color(0xFFF6EEE3), RoundedCornerShape(5.dp)), contentAlignment = Alignment.TopCenter) {
                            Text(if (step < 0) "−" else "+", fontSize = 12.sp, lineHeight = 14.sp, color = Color.DarkGray)
                        }
                    }
                }
                Box(Modifier.align(Alignment.BottomCenter).size(side).shadow(17.dp, RoundedCornerShape(11), clip = false),
                    contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize().graphicsLayer()) { cdCase() }
                    SpinningDisc(song, index, playing, printed, toggle, motion)
                    Canvas(Modifier.fillMaxSize()) {
                        val led = Offset(size.width*.9f, size.height*.9f)
                        if (night) drawRoundRect(Color(0x55A85E22), size = size, cornerRadius = CornerRadius(size.width*.106f))
                        if (playing) {
                            drawCircle(Brush.radialGradient(listOf(Color(0xFBFF2525), Color.Transparent), led,
                                size.width*.04f), size.width*.04f, led)
                            drawCircle(Color(0xFFDC1217), size.width*.009f, led)
                            drawCircle(Color(0xFFFFE3D7), size.width*.004f, led)
                        }
                    }
                }
                Row(Modifier.align(Alignment.TopEnd).padding(end = side * .14f)) {
                    for (step in listOf(-5, 5)) Box(Modifier.width(side * .14f).height(44.dp)
                        .semantics { contentDescription = if (step < 0) "减小音量" else "增大音量" }
                        .clickable(role = Role.Button) { volume(step) })
                }
            }
            PullCord(cord, playing, play)
        }
    }
}

@Composable
private fun PullCord(length: Dp, playing: Boolean, play: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val action by rememberUpdatedState(play)
    var pull by remember { mutableFloatStateOf(0f) }
    val extension = animateFloatAsState(pull, spring(.49f, 480f), label = "cord")
    Box(Modifier.width(90.dp).height(length).pointerInput(Unit) {
        detectVerticalDragGestures(onDragCancel = { pull = 0f }, onDragEnd = {
            if (pull >= 17.dp.toPx()) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                action()
            }
            pull = 0f
        }) { change, dy -> change.consume(); pull = (pull + dy).coerceIn(0f, 34.dp.toPx()) }
    }.semantics { contentDescription = if (playing) "拉绳暂停" else "拉绳播放" }
        .clickable(role = Role.Button) { action() }) {
        Canvas(Modifier.fillMaxSize()) {
            val w = 4.dp.toPx()
            val end = size.height - 12*w + extension.value
            val x = center.x
            val ivory = listOf(Color.White, Color(0xFFF5EBDD), Color(0xFFAE9982))
            drawLine(Color(0x32534133), Offset(x+w,0f), Offset(x+w,end+w), w*1.2f)
            drawLine(Brush.horizontalGradient(ivory,x-w/2,x+w/2), Offset(x,0f), Offset(x,end+w), w)
            var y = 0f
            while (y < end) {
                drawLine(Color(0x487D6B55), Offset(x-w/2,y+w*.55f), Offset(x+w/2,y), w*.19f)
                y += w*.8f
            }
            val grip = Size(w*3.15f,w*9f)
            drawRoundRect(Color(0x40503C2B), Offset(x-.5f*w,end+w), grip, CornerRadius(w*1.48f))
            drawRoundRect(Brush.horizontalGradient(ivory,x-1.6f*w,x+1.6f*w), Offset(x-1.6f*w,end), grip, CornerRadius(w*1.48f))
        }
    }
}


@Composable
private fun SpinningDisc(song: SongTrack, index: Int, playing: Boolean, printed: Boolean, toggle: () -> Unit, motion: Boolean) {
    val angle = remember { mutableFloatStateOf(0f) }
    val speed = remember { mutableFloatStateOf(0f) }
    val swap = remember { Animatable(1f) }
    val discKey = song.localPath.ifBlank { song.name + song.artist } to index
    var last by remember { mutableStateOf(discKey) }
    LaunchedEffect(discKey, motion) {
        if (last != discKey && motion) {
            last = discKey
            swap.snapTo(0f)
            swap.animateTo(1f, tween(470, easing = FastOutSlowInEasing))
        } else {
            last = discKey
            swap.snapTo(1f)
        }
    }
    LaunchedEffect(playing, motion) {
        if (!motion) { speed.floatValue = 0f; return@LaunchedEffect }
        var before = withFrameNanos { it }
        while (playing || speed.floatValue > 0f) {
            withFrameNanos { now ->
                val dt = ((now - before) / 1e9f).coerceIn(0f, .05f)
                before = now
                speed.floatValue = (speed.floatValue + dt * if (playing) 1.3f else -1.05f).coerceIn(0f, 1f)
                angle.floatValue = (angle.floatValue + dt * 68f * speed.floatValue) % 360f
            }
        }
    }
    Box(Modifier.fillMaxSize(.752f).graphicsLayer {
        translationY = -(1f - swap.value) * size.height * .16f
        rotationX = (1f - swap.value) * 38f
        alpha = swap.value
    }.clip(CircleShape).clickable(onClickLabel = if (printed) "显示银色光盘" else "显示专辑封面", onClick = toggle),
        contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().graphicsLayer()) { cdSilver() }
        Box(Modifier.fillMaxSize().graphicsLayer { rotationZ = angle.floatValue }, contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                drawCircle(Brush.sweepGradient(0f to Color.Transparent, .15f to Color(0x42FFFFFF),
                    .27f to Color.Transparent, .65f to Color(0x42FFFFFF), 1f to Color.Transparent))
            }
            Row(Modifier.align(Alignment.CenterEnd).fillMaxWidth(.34f), verticalAlignment = Alignment.CenterVertically) {
                Text("STEREO  " + (song.trackNumber.takeIf { it > 0 } ?: index + 1).toString().padStart(2,'0'),
                    fontSize = 8.sp, letterSpacing = .5.sp, color = Color(0xFF3A3531), maxLines = 1,
                    modifier = Modifier.weight(1f, fill = false))
                Box(Modifier.padding(start = 4.dp).size(12.dp, 4.dp).background(Color(0xFF812833)))
            }
            Crossfade(printed, label = "disc print") { show ->
                if (show) Box(Modifier.fillMaxSize(.94f).clip(CircleShape).background(Color(0xFF7B2B31)),
                    contentAlignment = Alignment.Center) {
                    Text(song.album.ifBlank { song.name }, Modifier.align(Alignment.TopCenter).padding(top = 30.dp),
                        color = Color.White, maxLines = 1, fontSize = 14.sp)
                    if (song.coverUrl.isNotBlank()) AsyncImage(song.coverUrl, "专辑封面",
                        Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
            }
        }
        Canvas(Modifier.fillMaxSize()) { cdHub() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CdControls(
    playback: PlaybackUiState, favorite: Boolean, compact: Boolean, lyrics: Boolean, switchFace: () -> Unit,
    like: () -> Unit, signal: () -> Unit, play: () -> Unit, next: () -> Unit, previous: () -> Unit,
    seek: (Long) -> Unit, loop: () -> Unit, queue: () -> Unit
) {
    val c = LenoTheme.colors
    val song = playback.currentTrack ?: return
    val duration = playback.durationMs
    var drag by remember(song.uniqueKey, playback.currentIndex) { mutableStateOf<Float?>(null) }
    val value = (drag ?: playback.progressFraction).coerceIn(0f, 1f)
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = if (compact) 6.dp else 19.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        if (playback.errorMessage.isNotBlank()) Text(playback.errorMessage, color = c.signalDanger,
            maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clickable(onClickLabel = "音频链路", onClick = signal), contentAlignment = Alignment.Center) {
                Text(song.ext.uppercase().ifBlank { "CD" }, Modifier.border(1.dp, c.textSecondary,
                    RoundedCornerShape(3.dp)).padding(horizontal = 4.dp), fontSize = 10.sp,
                    lineHeight = 15.sp, maxLines = 1, color = c.textPrimary)
            }
            Column(Modifier.weight(1f).clickable(onClickLabel = if (lyrics) "返回唱片" else "查看歌词", onClick = switchFace)
                .padding(horizontal = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(song.name, fontSize = if (compact) 21.sp else 26.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, lineHeight = if (compact) 26.sp else 35.sp, overflow = TextOverflow.Ellipsis)
                Text(listOf(song.artist, song.album).filter { it.isNotBlank() }.joinToString("  ·  "),
                    color = c.textSecondary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(like) { Icon(if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                if (favorite) "取消收藏" else "收藏", tint = if (favorite) c.accentText else c.textPrimary) }
        }
        Slider(value, { drag = it }, Modifier.fillMaxWidth().padding(horizontal = 9.dp)
            .semantics { contentDescription = "播放进度" }, enabled = duration > 0,
            onValueChangeFinished = { drag?.let { seek((duration * it).toLong()) }; drag = null },
            thumb = { Box(Modifier.size(12.dp).background(c.accentText, CircleShape)) },
            track = {
                Box(Modifier.fillMaxWidth().height(3.dp).background(c.textSecondary.copy(.35f), CircleShape)) {
                    Box(Modifier.fillMaxWidth(value).fillMaxHeight().background(c.accentText, CircleShape))
                }
            })
        Row(Modifier.fillMaxWidth().offset(y = (-10).dp).padding(horizontal = 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween) {
            Text(FormatUtils.formatDurationMs((duration * value).toLong()), fontSize = 12.sp, color = c.textSecondary)
            Text(FormatUtils.formatDurationMs(duration), fontSize = 12.sp, color = c.textSecondary)
        }
        Row(Modifier.fillMaxWidth().padding(vertical = if (compact) 0.dp else 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            IconButton(loop) { Icon(when (playback.loopMode) {
                LoopMode.SHUFFLE -> Icons.Rounded.Shuffle
                LoopMode.ONE -> Icons.Rounded.RepeatOne
                LoopMode.ALL -> Icons.Rounded.Repeat
                LoopMode.OFF -> Icons.AutoMirrored.Rounded.ArrowForward
            }, playback.loopMode.label) }
            IconButton(previous) { Icon(Icons.Rounded.SkipPrevious, "上一首", Modifier.size(32.dp)) }
            val interaction = remember { MutableInteractionSource() }
            val down by interaction.collectIsPressedAsState()
            Box(Modifier.size(if (compact) 52.dp else 64.dp).offset { IntOffset(0, if (down) 2.dp.roundToPx() else 0) }
                .shadow(if (down) 1.dp else 7.dp, CircleShape)
                .background(Brush.linearGradient(listOf(Color(0xFFFFFDF7), Color(0xFFDBCEBC))), CircleShape)
                .border(1.dp, Color(0xBFFFFFFF), CircleShape)
                .clickable(interaction, null, role = Role.Button, onClick = play), contentAlignment = Alignment.Center) {
                if (playback.isBuffering) CircularProgressIndicator(Modifier.size(24.dp), color = Color(0xFF912531), strokeWidth = 2.dp)
                else Icon(if (playback.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    if (playback.isPlaying) "暂停" else "播放", Modifier.size(31.dp), tint = Color(0xFF353331))
            }
            IconButton(next) { Icon(Icons.Rounded.SkipNext, "下一首", Modifier.size(32.dp)) }
            IconButton(queue) { Icon(Icons.AutoMirrored.Rounded.QueueMusic, "播放队列", Modifier.size(28.dp)) }
        }
    }
}
