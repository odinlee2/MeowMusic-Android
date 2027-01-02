package com.lenomusic.android.ui.screens

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import com.lenomusic.android.playback.AudioPathSnapshot
import com.lenomusic.android.playback.PlaybackUiState
import com.lenomusic.android.ui.theme.*
import com.lenomusic.engine.model.FormatUtils
import com.lenomusic.engine.model.LoopMode
import com.lenomusic.engine.model.LyricMode
import com.lenomusic.engine.model.SongTrack
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

private val ice = Color(0xFF8DD4FF)
private val ink = Color(0xFF202731)
private val graphite = Brush.verticalGradient(
    0f to Color(0xFF656B75), 0.48f to Color(0xFF373D46), 0.5f to Color(0xFF22272E), 1f to Color(0xFF111317)
)
private val steel = Brush.verticalGradient(
    0f to Color(0xFFF2F4F6), 0.08f to Color(0xFFD3D8DD),
    0.54f to Color(0xFFB5BCC4), 0.93f to Color(0xFFD6DADF), 1f to Color(0xFFA2A9B3)
)
private val rim = Brush.sweepGradient(listOf(
    Color(0xFF878B92), Color.White, Color(0xFF787F86), Color(0xFFDEE4EB),
    Color(0xFF747A82), Color.White, Color(0xFF878B92)
))
private val pearl = Brush.verticalGradient(listOf(Color.White, Color(0xFFE9ECEF), Color(0xFFBAC1C9), Color(0xFFDADFE4)))
private val engraved = TextStyle(shadow = Shadow(Color(0xDD000000), Offset(0f, -1f), 1f))

/** A single, stable grain pattern independent of playback progress. */
private fun Modifier.brushedSteel() = background(steel).drawWithCache {
    val random = Random(27)
    val lines = List(size.height.toInt()) {
        val alpha = random.nextFloat() * 0.060f
        (if (random.nextBoolean()) Color.White else Color.Black).copy(alpha = alpha)
    }
    val shine = Brush.horizontalGradient(listOf(Color(0x14000000), Color(0x12FFFFFF),
        Color.Transparent, Color(0x20FFFFFF), Color(0x14000000)))
    onDrawBehind {
        lines.forEachIndexed { y, color -> drawRect(color, Offset(0f, y.toFloat()), Size(size.width, 1f)) }
        drawRect(shine)
        drawRect(Color.White, size = Size(size.width, 2f))
        drawRect(Color(0x8854575C), Offset(0f, size.height - 2f), Size(size.width, 2f))
    }
}

@Composable
internal fun DeckPlayer(
    playback: PlaybackUiState, audio: AudioPathSnapshot, lyricMode: LyricMode,
    favorite: Boolean, dismiss: (() -> Unit)?, wall: (() -> Unit)?,
    play: () -> Unit, next: () -> Unit, previous: () -> Unit, seek: (Long) -> Unit,
    loop: () -> Unit, lyrics: Boolean, switchFace: () -> Unit, cycleLyrics: () -> Unit,
    like: () -> Unit, save: () -> Unit, inspect: () -> Unit, queue: () -> Unit,
    signal: () -> Unit, volume: (Int) -> Unit, modifier: Modifier, motionVisible: Boolean = true,
    tapeTracks: List<SongTrack> = emptyList()
) {
    val track = playback.currentTrack ?: return
    if (LenoTheme.colors.isDaylight) return DaylightPlayer(playback, audio, lyricMode, favorite, dismiss,
        wall, play, next, previous, seek, loop, lyrics, switchFace, cycleLyrics, like, save, inspect, queue,
        signal, volume, modifier, motionVisible)
    val classic = LenoTheme.colors.isClassic
    val jade = LenoTheme.colors.isJade
    val tape = LenoTheme.colors.isTape
    val weather = rememberJadeMotion(JadeScene.Player, jade && motionVisible)
    LaunchedEffect(weather, track.uniqueKey) { weather?.touch(0.47f) }
    val headerText = if (jade) MaterialTheme.typography.bodyLarge else engraved
    val inset = if (dismiss != null) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier
    BoxWithConstraints(modifier.fillMaxSize().background(if (jade) paper else Color(0xFF101115)).then(inset)) {
        val wide = maxWidth > maxHeight && maxWidth >= 470.dp
        val compact = maxHeight < 560.dp
        val headerHeight = if (compact) 54.dp else 68.dp
        val controls: @Composable () -> Unit = {
            DeckActions(track, audio, favorite, lyrics, lyricMode, wall, switchFace, cycleLyrics,
                like, save, signal)
            Transport(playback, audio, compact, classic, play, next, previous, seek, loop, queue, volume)
        }
        val face: @Composable (Modifier) -> Unit = { area ->
            Box(area.lakeTouch(weather).then(if (tape) Modifier.tapeMetal() else if (jade) Modifier else Modifier.background(Brush.verticalGradient(listOf(Color(0xFF16191E), Color.Black, Color(0xFF090B0E))))),
                contentAlignment = Alignment.Center) {
                if (jade) {
                    Landscape(Modifier.matchParentSize(), portrait = true)
                    Mist(weather, Modifier.matchParentSize())
                    Water(weather, Modifier.matchParentSize())
                    CatSeal(Modifier.align(Alignment.BottomEnd).padding(14.dp).size(23.dp))
                }
                Crossfade(targetState = lyrics, animationSpec = tween(260), label = "cover and lyrics") { show ->
                    if (show) {
                        SynchronizedLyricStage(playback.lyricDocument.lines, playback.positionMs, lyricMode,
                            playback.lyricLoading, seek, Modifier.fillMaxSize()
                                .then(if (jade) Modifier.background(Brush.verticalGradient(
                                    0f to paper, 0.55f to paper.copy(alpha = 0.93f),
                                    0.78f to paper.copy(alpha = 0.84f), 1f to Color.Transparent
                                )).padding(bottom = 48.dp) else Modifier)
                                .padding(horizontal = 24.dp))
                    } else Jacket(track, playback, motionVisible && !lyrics, previous, next, switchFace, tapeTracks)
                }
                if (playback.errorMessage.isNotBlank()) {
                    Text(playback.errorMessage, Modifier.align(Alignment.BottomCenter).background(Color(0xD0000000))
                        .padding(10.dp), color = Color(0xFFFFB4AF), fontSize = 13.sp)
                }
            }
        }
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().height(headerHeight)
                .then(if (tape) Modifier.tapeMetal(dark = true) else if (jade) Modifier.silk(true) else if (classic) Modifier.background(graphite) else Modifier)
                .drawBehind {
                    if (jade) return@drawBehind
                    drawRect(Color(0x60FFFFFF), size = Size(size.width, 1f))
                    drawRect(Color.Black, Offset(0f, size.height - 2f), Size(size.width, 2f))
                }.padding(horizontal = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                if (dismiss != null) GlassKey(Icons.Rounded.KeyboardArrowDown, "收起播放页", dismiss)
                else Spacer(Modifier.width(48.dp))
                Column(Modifier.weight(1f).padding(horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(track.artist, style = headerText, color = if (jade) pine else Color(0xFFDFE3E9), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, fontSize = 13.sp, lineHeight = 16.sp)
                    Text(track.name, style = headerText, color = if (jade) pine else Color.White, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold)
                    if (!compact) Text(track.album.ifBlank { track.ext.uppercase() }, style = headerText,
                        color = if (jade) pine else Color(0xFFCED4DD), fontSize = 12.sp, lineHeight = 15.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                GlassKey(Icons.Rounded.MoreHoriz, "歌曲详情", inspect)
            }
            if (wide) {
                Row(Modifier.fillMaxSize()) {
                    face(Modifier.weight(0.46f).fillMaxHeight())
                    Column(Modifier.weight(0.54f).fillMaxHeight().verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(track.album.ifBlank { track.artist }, style = headerText, color = if (jade) pine else Color.White,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        controls()
                    }
                }
            } else {
                face(Modifier.fillMaxWidth().weight(1f))
                controls()
            }
        }
    }
}

@Composable
private fun GlassKey(icon: ImageVector, label: String, click: () -> Unit) {
    if (LenoTheme.colors.isTape) return TapeKey(label, click, icon)
    if (LenoTheme.colors.isJade) return JadeKey(label, click, icon)
    val shape = RoundedCornerShape(7.dp)
    Box(Modifier.size(48.dp).clickable(role = Role.Button, onClick = click), contentAlignment = Alignment.Center) {
        Box(Modifier.size(42.dp, 32.dp).shadow(2.dp, shape).background(graphite, shape)
            .border(1.dp, Color(0xFF161B22), shape).padding(1.dp)
            .border(Dp.Hairline, Color(0x88FFFFFF), shape), contentAlignment = Alignment.Center) {
            Icon(icon, label, tint = Color.White)
        }
    }
}

@Composable
private fun Jacket(track: SongTrack, playback: PlaybackUiState, motionVisible: Boolean,
                   previous: () -> Unit, next: () -> Unit, lyrics: () -> Unit, tapeTracks: List<SongTrack>) {
    val jade = LenoTheme.colors.isJade
    val openLyrics = Modifier.clickable(onClickLabel = "查看歌词", onClick = lyrics)
    val latestPrev by rememberUpdatedState(previous)
    val latestNext by rememberUpdatedState(next)
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()
        .pointerInput(track.localPath, track.uniqueKey) {
            var distance = 0f
            detectHorizontalDragGestures(
                onDragStart = { distance = 0f },
                onDragEnd = {
                    if (abs(distance) > size.width * 0.20f) {
                        if (distance < 0) latestNext() else latestPrev()
                    }
                }
            ) { change, x -> change.consume(); distance += x }
        }.then(if (jade) Modifier else openLyrics), contentAlignment = Alignment.Center) {
        if (LenoTheme.colors.isTape) {
            val tape = remember(tapeTracks) { AlbumTape(tapeTracks) }
            val index = remember(tapeTracks, track) { tapeTracks.indexOfFirst { it.matchesRecording(track) } }
            val progress = if (index < 0) playback.progressFraction else tape.progress(index, playback.progressFraction)
            TapeDeckFace(track, progress, playback.isPlaying && !playback.isBuffering, motionVisible,
                tape.stock, tape.sideAt(index)?.label ?: "–")
            return@BoxWithConstraints
        }
        if (jade) {
            val width = minOf(maxWidth * 0.80f, maxHeight * 0.70f)
            Crossfade(track.coverUrl, animationSpec = tween(300), label = "silk album") { url ->
                Box(Modifier.offset(y = -maxHeight * 0.072f).size(width).then(openLyrics).mount(6.dp),
                    contentAlignment = Alignment.Center) {
                    RecordPlaceholder(track)
                    if (url.isNotBlank()) AsyncImage(url, "${track.album} 专辑封面",
                        Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
            }
            return@BoxWithConstraints
        }
        val side = minOf(maxWidth - 16.dp, maxHeight - 14.dp).coerceAtLeast(1.dp)
        val space = (maxHeight - side).coerceAtLeast(0.dp)
        val lift = minOf(space * 0.23f, side * 0.08f)
        Crossfade(track.coverUrl, animationSpec = tween(320), label = "album artwork") { url ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (url.isNotBlank() && space > 30.dp) {
                    Box(Modifier.offset(y = side / 2 + (space / 2 + lift) / 2 - lift)
                        .size(side, space / 2 + lift).clipToBounds()) {
                        AsyncImage(url, null, Modifier.wrapContentHeight(Alignment.Top, unbounded = true)
                            .size(side).graphicsLayer { scaleY = -1f }, contentScale = ContentScale.Crop)
                        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xB0000000), Color.Black))))
                    }
                }
                Box(Modifier.offset(y = -lift).size(side).shadow(8.dp).background(rim).padding(1.dp)
                    .background(Color(0xFF08090A)).padding(2.dp).drawWithContent {
                        drawContent()
                        drawRect(Brush.linearGradient(0f to Color(0x28FFFFFF), 0.40f to Color(0x07FFFFFF),
                            0.403f to Color.Transparent, 1f to Color(0x09000000)))
                        drawRect(Color(0x88FFFFFF), size = Size(size.width, 1f))
                    }, contentAlignment = Alignment.Center) {
                    RecordPlaceholder(track)
                    if (url.isNotBlank()) AsyncImage(url, "${track.album} 专辑封面", Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop)
                }
            }
        }
    }
}

@Composable
private fun RecordPlaceholder(track: SongTrack) {
    Box(Modifier.fillMaxSize().background(Color(0xFF23272D)), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize(0.92f)) {
            val radius = size.minDimension / 2
            drawCircle(Brush.sweepGradient(listOf(Color.Black, Color(0xFF454950), Color.Black,
                Color(0xFF171717), Color(0xFF494D54), Color.Black)))
            for (i in 32..88) drawCircle(Color(0x40000000), radius * i / 90f,
                style = androidx.compose.ui.graphics.drawscope.Stroke(1f))
            drawCircle(Color(0xFF98402E), radius * 0.34f)
            drawCircle(Color(0xFFFFEAC1), radius * 0.31f, style = androidx.compose.ui.graphics.drawscope.Stroke(2f))
            drawCircle(Color.Black, radius * 0.03f)
        }
        Text(track.ext.uppercase().ifBlank { "MEOW" }, Modifier.offset(y = (-20).dp),
            color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp)
    }
}

@Composable
private fun DeckActions(
    track: SongTrack, audio: AudioPathSnapshot, favorite: Boolean, lyrics: Boolean, mode: LyricMode,
    wall: (() -> Unit)?, switchFace: () -> Unit, cycleLyrics: () -> Unit, like: () -> Unit, save: () -> Unit, signal: () -> Unit
) {
    val jade = LenoTheme.colors.isJade
    val action = if (jade) pine else Color.White
    val accent = if (LenoTheme.colors.isTape) tapeOrange else if (jade) cinnabar else ice
    Row(Modifier.fillMaxWidth().background(if (LenoTheme.colors.isTape) TapeColors.surfaceCanvas else if (jade) paper else Color(0xFF16191E)).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = like) {
            Icon(if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                if (favorite) "取消收藏" else "收藏", tint = if (favorite) (if (jade) cinnabar else Color(0xFFFF5961)) else action)
        }
        if (lyrics) TextButton(onClick = cycleLyrics, modifier = Modifier.weight(1f)) {
            Text(mode.label, color = if (jade) pine else accent)
        } else Row(
            Modifier.weight(1f).height(48.dp).clickable(onClickLabel = "信号链路", onClick = signal),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center
        ) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(if (audio.usbConnected) (if (jade) pine else Color(0xFF77FAAC)) else accent))
            Spacer(Modifier.width(6.dp))
            val label = if (audio.sourceSampleRateHz > 0) audio.sourceSpecLabel
                else listOf(track.ext.uppercase(), track.sizeText).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "音频链路" }
            Text(label, color = if (jade) pine else Color(0xFFE2E7EF), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (track.localPath.isBlank()) IconButton(onClick = save) { Icon(Icons.Rounded.Download, "下载", tint = action) }
        IconButton(onClick = switchFace) {
            Icon(if (lyrics) Icons.Rounded.Album else Icons.Rounded.Lyrics,
                if (lyrics) "返回封面" else "同步歌词", tint = if (lyrics) accent else action)
        }
        if (wall != null) IconButton(onClick = wall) { Icon(Icons.Rounded.ViewCarousel, "专辑封面墙", tint = action) }
    }
}

@Composable
private fun Transport(
    playback: PlaybackUiState, audio: AudioPathSnapshot, compact: Boolean, classic: Boolean,
    play: () -> Unit, next: () -> Unit, previous: () -> Unit, seek: (Long) -> Unit,
    loop: () -> Unit, queue: () -> Unit, volume: (Int) -> Unit
) {
    val jade = LenoTheme.colors.isJade
    val tape = LenoTheme.colors.isTape
    val metal = if (tape) Modifier.tapeMetal() else if (jade) Modifier.silk(true) else if (classic) Modifier.brushedSteel() else Modifier.background(Color(0xFF232328))
    val tint = if (jade) pine else if (classic) ink else Color.White
    var dragging by remember(playback.currentIndex, playback.currentTrack) { mutableStateOf<Float?>(null) }
    val pos = dragging?.let { (it * playback.durationMs).toLong() } ?: playback.positionMs
    val digits = TextStyle(color = tint, fontSize = 12.sp, fontWeight = FontWeight.Bold,
        fontFamily = if (jade) FontFamily.Serif else FontFamily.Monospace).letterpress(classic)
    Column(Modifier.fillMaxWidth().then(metal).padding(horizontal = if (compact) 7.dp else 14.dp)
        .padding(vertical = if (compact) 1.dp else 7.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(FormatUtils.formatDurationMs(pos), style = digits)
            DeckSlider(Modifier.weight(1f).padding(horizontal = 10.dp), "播放进度", dragging ?: playback.progressFraction,
                playback.bufferedFraction, { dragging = it }, {
                    dragging?.let { seek((it * playback.durationMs).toLong()) }
                    dragging = null
                })
            Text("−" + FormatUtils.formatDurationMs((playback.durationMs - pos).coerceAtLeast(0L)), style = digits)
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val small = compact || maxWidth < 320.dp
            if (tape) TapeTransport(playback, small, previous, play, next, loop, queue)
            else Row(Modifier.fillMaxWidth().padding(vertical = if (small) 0.dp else 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = loop) {
                    Icon(when (playback.loopMode) {
                        LoopMode.SHUFFLE -> Icons.Rounded.Shuffle
                        LoopMode.ONE -> Icons.Rounded.RepeatOne
                        else -> Icons.Rounded.Repeat
                    }, playback.loopMode.label,
                        tint = if (playback.loopMode == LoopMode.OFF) tint.copy(alpha = 0.55f)
                            else if (jade) pine else if (classic) Color(0xFF12568D) else ice)
                }
                val side = if (small) 48.dp else 59.dp
                Dial(side, Icons.Rounded.SkipPrevious, "上一首", previous)
                Dial(if (small) 60.dp else 78.dp, if (playback.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    if (playback.isPlaying) "暂停" else "播放", play, playback.isBuffering, main = true)
                Dial(side, Icons.Rounded.SkipNext, "下一首", next)
                IconButton(onClick = queue) {
                    Icon(Icons.AutoMirrored.Rounded.QueueMusic, "播放队列", tint = tint)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.AutoMirrored.Rounded.VolumeDown, null, tint = tint, modifier = Modifier.size(19.dp))
            var desired by remember(audio.activeRouteKey) { mutableStateOf<Float?>(null) }
            DeckSlider(Modifier.weight(1f).padding(horizontal = 9.dp), "设备音量",
                desired ?: audio.currentVolumePercent / 100f, 0f, { desired = it },
                { desired?.let { volume((it * 100f).roundToInt()) }; desired = null })
            Icon(Icons.AutoMirrored.Rounded.VolumeUp, null, tint = tint, modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
private fun Dial(size: Dp, icon: ImageVector, label: String, click: () -> Unit, loading: Boolean = false, main: Boolean = false) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.94f else 1f, tween(80), label = "depress")
    if (LenoTheme.colors.isJade) {
        val tint = if (main) paper else pine
        Box(Modifier.size(size).clickable(source, indication = null, role = Role.Button, onClick = click)
            .padding(2.dp).scale(scale).jadeStone(pale = !main), contentAlignment = Alignment.Center) {
            if (loading) CircularProgressIndicator(Modifier.size(23.dp).semantics { contentDescription = label },
                color = tint, strokeWidth = 2.dp)
            else Icon(icon, label, Modifier.size(size * 0.54f), tint = tint)
        }
        return
    }
    Box(Modifier.size(size).background(Brush.verticalGradient(listOf(Color(0xFF555B63), Color.White)), CircleShape)
        .clip(CircleShape).clickable(source, indication = null, role = Role.Button, onClick = click)
        .padding(2.dp).scale(scale).shadow(if (pressed) 0.dp else 3.dp, CircleShape)
        .background(rim, CircleShape).border(1.dp, Color(0xFF61666C), CircleShape).padding(3.dp)
        .background(pearl, CircleShape).border(1.dp, Color.White.copy(alpha = 0.68f), CircleShape),
        contentAlignment = Alignment.Center) {
        if (loading) CircularProgressIndicator(Modifier.size(23.dp), color = ink, strokeWidth = 2.dp)
        else {
            Icon(icon, null, Modifier.size(size * 0.55f).offset(y = 1.dp), tint = Color.White)
            Icon(icon, label, Modifier.size(size * 0.55f), tint = ink)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeckSlider(modifier: Modifier, label: String, value: Float, buffer: Float,
                       update: (Float) -> Unit, finish: () -> Unit) {
    val jade = LenoTheme.colors.isJade
    Slider(value.coerceIn(0f, 1f), update, modifier.semantics { contentDescription = label },
        onValueChangeFinished = finish, thumb = {
            if (LenoTheme.colors.isTape) TapeThumb()
            else if (jade) Box(Modifier.size(21.dp).jadeStone(pale = true))
            else Box(Modifier.size(20.dp).shadow(3.dp, CircleShape).background(rim, CircleShape)
                .border(1.dp, Color(0xFF51565B), CircleShape).padding(2.dp).background(pearl, CircleShape))
        }, track = {
            Box(Modifier.fillMaxWidth().height(9.dp).background(
                Brush.verticalGradient(listOf(if (jade) gold else Color(0xFF373E44), Color.White)), CircleShape
            ).padding(1.dp).clip(CircleShape).background(if (jade) Color(0xFFE2D5BA) else Color(0xFF323942))) {
                Box(Modifier.fillMaxWidth(buffer.coerceIn(0f, 1f)).fillMaxHeight().background(if (jade) Color(0xFFACB89D) else Color(0xFF747B83)))
                Box(Modifier.fillMaxWidth(value.coerceIn(0f, 1f)).fillMaxHeight().background(
                    if (LenoTheme.colors.isTape) tapeAmber else if (jade) jadeFill else Brush.verticalGradient(listOf(Color(0xFF135895), Color(0xFF35A2FD), Color(0xFF76C2FF)))))
            }
        })
}
