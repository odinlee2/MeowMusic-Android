package com.lenomusic.android.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import com.lenomusic.android.ui.theme.*
import com.lenomusic.engine.model.AlbumGroup
import com.lenomusic.engine.model.SongTrack
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.*

internal fun wallIndex(slot: Int, size: Int): Int = Math.floorMod(slot, size)

internal fun wallTarget(cursor: Float, velocity: Float, count: Int): Int {
    val travel = (velocity * 0.14f).coerceIn(-3.5f, 3.5f)
    val target = (cursor + travel).roundToInt()
    return if (count <= 2) target.coerceIn(0, count - 1) else target
}

private val wallLight = Color(0xFFA1D7FF)
private val wallChrome = Brush.verticalGradient(
    0f to Color(0xFF53575F), 0.48f to Color(0xFF32363E),
    0.5f to Color(0xFF202227), 1f to Color(0xFF101115)
)

@Composable
internal fun AlbumWall(
    albums: List<AlbumGroup>, current: SongTrack?, playing: Boolean, close: () -> Unit,
    onPlay: (List<SongTrack>, Int) -> Unit, toggle: () -> Unit, previous: () -> Unit, next: () -> Unit,
    showPlayer: () -> Unit
) {
    if (albums.isEmpty()) return
    val jade = LenoTheme.colors.isJade
    val count = albums.size
    val initial = remember(albums) {
        albums.indexOfFirst { album -> current != null && album.tracks.any { it.localPath == current.localPath } }
            .coerceAtLeast(0)
    }
    var selected by rememberSaveable(count) { mutableIntStateOf(initial) }
    var details by rememberSaveable(count) { mutableStateOf(false) }
    var cursor by remember(count) { mutableFloatStateOf(selected.toFloat()) }
    var motion by remember(count) { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val index = wallIndex(cursor.roundToInt(), count)
    val album = albums[index]
    fun glide(target: Int) {
        motion?.cancel()
        selected = wallIndex(target, count)
        motion = scope.launch {
            animate(cursor, target.toFloat(), animationSpec = spring(dampingRatio = 0.91f, stiffness = 200f)) {
                value, _ -> cursor = value
            }
            cursor = selected.toFloat()
        }
    }
    fun showTracks() {
        motion?.cancel()
        selected = index
        cursor = index.toFloat()
        details = true
    }
    fun back() { if (details) details = false else close() }
    BackHandler { back() }

    val cutout = WindowInsets.safeDrawing.asPaddingValues()
    val edge = maxOf(cutout.calculateLeftPadding(LayoutDirection.Ltr),
        cutout.calculateRightPadding(LayoutDirection.Ltr), 6.dp)
    Column(Modifier.fillMaxSize().background(if (jade) paper else Color.Black)
        .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))) {
        Row(Modifier.fillMaxWidth().height(48.dp).then(if (jade) Modifier.silk(true) else Modifier.background(wallChrome)).drawBehind {
            if (jade) return@drawBehind
            drawRect(Color(0x55FFFFFF), size = Size(size.width, 1f))
            drawRect(Color.Black, Offset(0f, size.height - 1f), Size(size.width, 1f))
        }.padding(horizontal = edge), verticalAlignment = Alignment.CenterVertically) {
            WallButton(if (details) Icons.Rounded.ArrowBackIosNew else Icons.Rounded.Close,
                if (details) "返回封面墙" else "退出封面墙", ::back)
            Column(Modifier.weight(1f).clickable(enabled = current != null, onClick = showPlayer)
                .padding(horizontal = 6.dp)) {
                Text(current?.name ?: "专辑封面墙", color = if (jade) pine else Color.White, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                if (current != null) Text(current.artist, color = if (jade) pine else Color(0xFFBEC4CF),
                    fontSize = 11.sp, lineHeight = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (current != null) {
                WallButton(Icons.Rounded.SkipPrevious, "上一首", previous)
                WallButton(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    if (playing) "暂停" else "播放", toggle)
                WallButton(Icons.Rounded.SkipNext, "下一首", next)
            } else {
                Text("${index + 1}  /  $count", color = if (jade) pine else Color(0xFFCCD3DE), fontSize = 13.sp,
                    modifier = Modifier.padding(end = 14.dp))
            }
        }
        AnimatedContent(targetState = details, transitionSpec = {
            fadeIn(tween(240)) togetherWith fadeOut(tween(160))
        }, modifier = Modifier.fillMaxSize(), label = "album tracks") { showing ->
            if (showing) {
                Box(Modifier.padding(horizontal = edge)) {
                    WallTrackList(album, current, playing) { item ->
                        onPlay(album.tracks, item)
                        details = false
                    }
                }
            } else BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
                val wide = maxWidth > maxHeight
                val footer = if (maxHeight < 265.dp) 54.dp else 68.dp
                val height = (maxHeight - footer).coerceAtLeast(60.dp)
                val size = minOf(maxWidth * (if (wide) 0.33f else 0.67f), height * if (jade) 0.79f else 0.87f)
                val density = LocalDensity.current
                val viewportWidth = maxWidth
                val stride = with(density) { (size * 0.54f).toPx() }
                val center = if (jade) height * 0.53f else if (wide) height * 0.50f else height * 0.46f
                val floor = center + size * 0.45f
                if (jade) {
                    Landscape(Modifier.matchParentSize(), portrait = !wide)
                } else Box(Modifier.fillMaxSize().background(
                    Brush.radialGradient(listOf(Color(0xFF353942), Color(0xFF111216), Color.Black),
                        radius = with(density) { (size * 1.9f).toPx() })
                ).drawBehind {
                    val y = floor.toPx()
                    drawRect(Brush.verticalGradient(listOf(Color(0xFF17181C), Color.Black), y, y + size.toPx() * 0.4f),
                        Offset(0f, y), Size(this.size.width, this.size.height - y))
                })
                val step: (Int) -> Unit = { delta ->
                    val target = cursor.roundToInt() + delta
                    glide(if (count == 2) wallIndex(target, count) else target)
                }
                Box(
                    Modifier.fillMaxWidth().height(height)
                        .semantics {
                            stateDescription = "第 ${index + 1} 张，共 $count 张"
                            if (count > 1) customActions = listOf(
                                CustomAccessibilityAction("上一张专辑") { step(-1); true },
                                CustomAccessibilityAction("下一张专辑") { step(1); true }
                            )
                        }
                        .draggable(
                            orientation = Orientation.Horizontal, enabled = count > 1,
                            state = rememberDraggableState { delta ->
                                val raw = cursor - delta / stride
                                cursor = if (count == 2) raw.coerceIn(0f, 1f) else raw
                            },
                            onDragStarted = { motion?.cancel() },
                            onDragStopped = { velocity -> glide(wallTarget(cursor, -velocity / stride, count)) }
                        ),
                    contentAlignment = Alignment.TopCenter
                ) {
                    val mid = cursor.roundToInt()
                    val radius = (with(density) { viewportWidth.toPx() } / stride).toInt().coerceIn(3, 8)
                    val slots = if (count <= 2) 0 until count else (mid - radius)..(mid + radius)
                    for (slot in slots) {
                        val delta = slot - cursor
                        val distance = abs(delta)
                        if (distance > count / 2f + 0.5f && count > 2) continue
                        val entry = albums[wallIndex(slot, count)]
                        key(slot, entry.key) {
                            val turn = distance.coerceAtMost(1f)
                            val dx = delta.sign * (turn * 0.742f + (distance - turn) * 0.29f)
                            val scale = 1f - 0.19f * turn - (distance - turn) * 0.023f
                            val visibility = if (count <= 2) 1f else (count / 2f + 0.5f - distance).coerceIn(0f, 1f)
                            val side = size * scale
                            Box(Modifier.zIndex(10f - distance)
                                .offset(y = center - side * 0.5f)
                                .width(side).wrapContentHeight(Alignment.Top, unbounded = true).height(side * 1.36f)
                                .graphicsLayer {
                                    translationX = size.toPx() * dx
                                    transformOrigin = TransformOrigin(0.5f, 0.5f / 1.36f)
                                    cameraDistance = (side.value / 8.5f).coerceAtLeast(7f)
                                    rotationY = -delta.sign * turn * 56f
                                    alpha = visibility
                                }) {
                                Sleeve(entry, Modifier.fillMaxWidth().aspectRatio(1f).clickable(
                                    onClickLabel = if (slot == mid) "查看曲目" else "居中专辑"
                                ) { if (slot == mid) showTracks() else glide(slot) }, turn, delta.sign)
                                Box(Modifier.fillMaxWidth().offset(y = side + 1.dp).height(side * 0.36f).clipToBounds()
                                    .then(if (jade) Modifier.waterReflection() else Modifier)) {
                                    Box(Modifier.requiredSize(side).align(Alignment.Center).offset(y = side * 0.32f)
                                        .graphicsLayer { scaleY = -1f }.clearAndSetSemantics { }) {
                                        AlbumPicture(entry, Modifier.fillMaxSize())
                                    }
                                    if (!jade) Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                                        listOf(Color(0xB0000000), Color(0xFA000000), Color.Black))))
                                }
                            }
                        }
                    }
                }
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(footer + size * 0.12f)
                    .background(Brush.verticalGradient(0f to Color.Transparent, 0.66f to if (jade) paper else Color.Black)))
                Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .height(footer)
                    .padding(horizontal = maxOf(edge, if (wide) 24.dp else 5.dp)),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    if (count > 1) WallButton(Icons.Rounded.ChevronLeft, "上一张专辑") { step(-1) }
                    Column(Modifier.weight(1f).clickable { showTracks() }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(album.title, color = if (jade) pine else Color.White, fontWeight = FontWeight.Bold,
                            fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${album.artist}  ·  ${album.tracks.size} 首", color = if (jade) pine else Color(0xFFBABDC6),
                            fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (count > 1) WallButton(Icons.Rounded.ChevronRight, "下一张专辑") { step(1) }
                }
            }
        }
    }
}

// Fade each reflected sleeve independently, revealing the painted lake behind it.
private fun Modifier.waterReflection() = graphicsLayer {
    compositingStrategy = CompositingStrategy.Offscreen
}.drawWithCache {
    val fade = Brush.verticalGradient(listOf(Color(0x88000000), Color.Transparent))
    onDrawWithContent {
        drawContent()
        drawRect(fade, blendMode = BlendMode.DstIn)
    }
}

@Composable
private fun WallButton(icon: ImageVector, label: String, click: () -> Unit) {
    if (LenoTheme.colors.isJade) return JadeKey(label, click, icon, pale =
        icon == Icons.Rounded.ChevronLeft || icon == Icons.Rounded.ChevronRight)
    IconButton(onClick = click) { Icon(icon, label, tint = Color.White, modifier = Modifier.size(26.dp)) }
}

@Composable
private fun AlbumPicture(album: AlbumGroup, modifier: Modifier) {
    Box(modifier.background(Color(0xFF222830)), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.Album, null, tint = Color(0xFF8393A8), modifier = Modifier.fillMaxSize(0.56f))
        if (album.coverUrl.isNotBlank()) AsyncImage(album.coverUrl, album.title,
            Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
private fun Sleeve(album: AlbumGroup, modifier: Modifier, turn: Float, direction: Float) {
    if (LenoTheme.colors.isJade) {
        AlbumPicture(album, modifier.mount((3.5f - turn * 2f).dp))
        return
    }
    AlbumPicture(album, modifier.border(1.dp, Color(0x66FFFFFF)).drawWithContent {
        drawContent()
        drawRect(Brush.linearGradient(0f to Color(0x30FFFFFF), 0.44f to Color(0x09FFFFFF),
            0.445f to Color.Transparent, 1f to Color(0x10000000)))
        if (turn > 0) {
            val shadows = listOf(Color.Black.copy(alpha = 0.44f * turn), Color.Black.copy(alpha = 0.09f * turn))
            drawRect(Brush.horizontalGradient(if (direction > 0) shadows else shadows.reversed()))
        }
    })
}

@Composable
private fun WallTrackList(album: AlbumGroup, current: SongTrack?, playing: Boolean, select: (Int) -> Unit) {
    val jade = LenoTheme.colors.isJade
    val secondary = if (jade) JadeColors.textSecondary else Color.LightGray
    val highlight = if (jade) cinnabar else wallLight
    Column(Modifier.fillMaxSize().background(if (jade) paper else Color(0xFF14161A))) {
        Row(Modifier.fillMaxWidth().background(if (jade) JadeColors.surfaceElevated else Color(0xFF25282F)).padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            AlbumPicture(album, Modifier.size(54.dp))
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(album.title, color = if (jade) pine else Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(album.artist, color = secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            WallButton(Icons.Rounded.PlayCircle, "播放整张专辑") { select(0) }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            itemsIndexed(album.tracks) { i, track ->
                val active = track.localPath == current?.localPath
                Row(Modifier.fillMaxWidth().clickable { select(i) }.padding(horizontal = 16.dp).heightIn(min = 50.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(40.dp)) {
                        if (active && playing) Icon(Icons.Rounded.Equalizer, "正在播放", tint = highlight)
                        else Text((i + 1).toString(), color = if (jade) secondary else Color.Gray)
                    }
                    Text(track.name, Modifier.weight(1f), color = if (active) highlight else if (jade) pine else Color.White,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track.durationText, color = secondary, fontSize = 13.sp)
                }
                HorizontalDivider(color = if (jade) JadeColors.hairline else Color(0xFF2A2D34))
            }
        }
    }
}
