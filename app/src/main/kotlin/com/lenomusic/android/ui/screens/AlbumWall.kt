package com.lenomusic.android.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import coil.compose.AsyncImage
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import com.lenomusic.android.ui.theme.*
import com.lenomusic.engine.model.AlbumOrder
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

// Nearest occurrence of a reusable slot on the unbounded carousel.
internal fun wallSlot(slot: Int, mid: Int, period: Int): Int =
    if (period <= 2) slot else mid + wallIndex(slot - mid + period / 2, period) - period / 2

private val wallLight = Color(0xFFA1D7FF)
private val wallChrome = Brush.verticalGradient(
    0f to Color(0xFF53575F), 0.48f to Color(0xFF32363E),
    0.5f to Color(0xFF202227), 1f to Color(0xFF101115)
)

@Composable
internal fun AlbumWall(
    albums: List<AlbumGroup>, current: SongTrack?, playing: Boolean, close: () -> Unit,
    onPlay: (List<SongTrack>, Int) -> Unit, toggle: () -> Unit, previous: () -> Unit, next: () -> Unit,
    showPlayer: () -> Unit, resolveOrder: (List<SongTrack>) -> Unit = {}
) {
    if (albums.isEmpty()) return
    val cd = LenoTheme.colors.takeIf { it.isDaylight }
    val tape = LenoTheme.colors.isTape
    val jade = LenoTheme.colors.isJade
    val count = albums.size
    val initial = remember(albums) {
        albums.indexOfFirst { album -> current != null && album.tracks.any { it.localPath == current.localPath } }
            .coerceAtLeast(0)
    }
    var selected by rememberSaveable(count) { mutableIntStateOf(initial) }
    var details by rememberSaveable(count) { mutableStateOf(false) }
    val position = remember(count) { mutableFloatStateOf(selected.toFloat()) }
    var cursor by position
    var motion by remember(count) { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    // Compose only when the nearest album changes. Sub-slot movement stays in the render layers.
    val nearest = remember(count) { derivedStateOf { cursor.roundToInt() } }
    val mid by nearest
    val index = wallIndex(mid, count)
    val album = albums[index]
    val flip = animateFloatAsState(if (details) 1f else 0f,
        animationSpec = tween(520, easing = FastOutSlowInEasing), label = "sleeve flip")
    val lifted by remember { derivedStateOf { flip.value > 0f } }
    val locked = details || lifted
    val weather = rememberJadeMotion(JadeScene.Wall, jade)
    LaunchedEffect(details, album.key, album.tracks.size) {
        if (details) resolveOrder(album.tracks)
    }
    LaunchedEffect(weather, index) { weather?.touch(0.50f) }
    fun glide(target: Int) {
        motion?.cancel()
        selected = wallIndex(target, count)
        motion = scope.launch {
            animate(cursor, target.toFloat(), animationSpec = spring(dampingRatio = 0.91f, stiffness = 200f)) {
                value, _ -> cursor = value
            }
            cursor = target.toFloat()
        }
    }
    fun showTracks() {
        motion?.cancel()
        selected = index
        cursor = mid.toFloat()
        details = true
    }
    fun back() { if (details) details = false else if (!lifted) close() }
    BackHandler { back() }

    val cutout = WindowInsets.safeDrawing.asPaddingValues()
    val edge = maxOf(cutout.calculateLeftPadding(LayoutDirection.Ltr),
        cutout.calculateRightPadding(LayoutDirection.Ltr), 6.dp)
    Column(Modifier.fillMaxSize().background(cd?.surfaceCanvas ?: if (jade) paper else if (tape) TapeColors.surfaceCanvas else Color.Black)
        .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))) {
        Row(Modifier.fillMaxWidth().height(48.dp).then(if (cd != null) Modifier.background(cd.surfaceCard) else if (jade) Modifier.silk(true) else if (tape) Modifier.tapeMetal() else Modifier.background(wallChrome)).drawBehind {
            if (jade || cd != null) return@drawBehind
            drawRect(Color(0x55FFFFFF), size = Size(size.width, 1f))
            drawRect(Color.Black, Offset(0f, size.height - 1f), Size(size.width, 1f))
        }.padding(horizontal = edge), verticalAlignment = Alignment.CenterVertically) {
            WallButton(if (details) Icons.Rounded.ArrowBackIosNew else Icons.Rounded.Close,
                if (details) "返回封面墙" else "退出封面墙", ::back)
            Column(Modifier.weight(1f).clickable(enabled = current != null, onClick = showPlayer)
                .padding(horizontal = 6.dp)) {
                Text(current?.name ?: "专辑封面墙", color = cd?.textPrimary ?: if (jade) pine else Color.White, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                if (current != null) Text(current.artist, color = cd?.textSecondary ?: if (jade) pine else Color(0xFFBEC4CF),
                    fontSize = 11.sp, lineHeight = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (current != null) {
                WallButton(Icons.Rounded.SkipPrevious, "上一首", previous)
                WallButton(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    if (playing) "暂停" else "播放", toggle)
                WallButton(Icons.Rounded.SkipNext, "下一首", next)
            } else {
                Text("${index + 1}  /  $count", color = cd?.textSecondary ?: if (jade) pine else Color(0xFFCCD3DE), fontSize = 13.sp,
                    modifier = Modifier.padding(end = 14.dp))
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
            val wide = maxWidth > maxHeight
            val footer = if (maxHeight < 265.dp) 54.dp else 68.dp
            val height = (maxHeight - footer).coerceAtLeast(60.dp)
            val size = minOf(maxWidth * (if (wide) 0.33f else 0.67f), height * if (jade) 0.79f else 0.87f)
            val density = LocalDensity.current
            val viewportWidth = maxWidth
            val viewportHeight = maxHeight
            val stride = with(density) { (size * 0.54f).toPx() }
            val center = if (jade) height * 0.53f else if (wide) height * 0.50f else height * 0.46f
            val floor = center + size * 0.45f
            if (cd != null) {
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                    listOf(cd.surfaceCard, cd.surfaceCanvas, cd.chipContainer))).drawBehind {
                    val y = floor.toPx()
                    drawRect(cd.glassBorder, Offset(0f, y), Size(this.size.width, 1.dp.toPx()))
                    drawRect(cd.surfaceCard, Offset(0f, y + 1.dp.toPx()), Size(this.size.width, 3.dp.toPx()))
                })
            } else if (jade) {
                Landscape(Modifier.matchParentSize().graphicsLayer(), portrait = !wide)
                Mist(weather, Modifier.matchParentSize())
            } else Box(Modifier.fillMaxSize().graphicsLayer().background(
                Brush.radialGradient(listOf(Color(0xFF353942), Color(0xFF111216), Color.Black),
                    radius = with(density) { (size * 1.9f).toPx() })
            ).drawBehind {
                val y = floor.toPx()
                drawRect(Brush.verticalGradient(listOf(Color(0xFF17181C), Color.Black), y, y + size.toPx() * 0.4f),
                    Offset(0f, y), Size(this.size.width, this.size.height - y))
            })
            val onSlot = rememberUpdatedState<(Int) -> Unit> { slot ->
                if (slot == mid) showTracks() else glide(slot)
            }
            val step: (Int) -> Unit = { delta ->
                val target = cursor.roundToInt() + delta
                glide(if (count == 2) wallIndex(target, count) else target)
            }
            Box(
                Modifier.fillMaxWidth().height(height).lakeTouch(weather)
                    .then(if (locked) Modifier.clearAndSetSemantics { } else Modifier)
                    .semantics {
                        stateDescription = "第 ${index + 1} 张，共 $count 张"
                        if (count > 1) customActions = listOf(
                            CustomAccessibilityAction("上一张专辑") { step(-1); true },
                            CustomAccessibilityAction("下一张专辑") { step(1); true }
                        )
                    }
                    .draggable(
                        orientation = Orientation.Horizontal, enabled = count > 1 && !locked,
                        state = rememberDraggableState { delta ->
                            val raw = cursor - delta / stride
                            cursor = if (count == 2) raw.coerceIn(0f, 1f) else raw
                        },
                        onDragStarted = { motion?.cancel() },
                        onDragStopped = { velocity -> glide(wallTarget(cursor, -velocity / stride, count)) }
                    ),
                contentAlignment = Alignment.TopCenter
            ) {
                val radius = (with(density) { viewportWidth.toPx() } / stride).toInt().coerceIn(3, 8)
                // Recycle only the farthest slot. Keep both ends for small looping collections.
                val pool = when {
                    count <= 2 -> count
                    count <= radius -> count * 2
                    count <= radius * 2 -> count + 2
                    count <= radius * 2 + 3 -> count
                    else -> radius * 2 + 3
                }
                for (id in 0 until pool) {
                    val slot = wallSlot(id, mid, pool)
                    val entry = albums[wallIndex(slot, count)]
                    WallSlot(entry, id, pool, count, position, nearest, size, center, viewportHeight,
                        locked, flip, onSlot)
                }
            }
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(footer + size * 0.12f)
                .background(Brush.verticalGradient(0f to Color.Transparent, 0.66f to (cd?.surfaceCanvas ?: if (jade) paper else Color.Black))))
            val waterline = if (wide) ((center + size * 0.58f) / maxHeight).coerceIn(0.74f, 0.84f) else 0.86f
            Water(weather, Modifier.matchParentSize(), level = waterline)
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .height(footer)
                .graphicsLayer { alpha = (1f - flip.value * 2f).coerceAtLeast(0f) }
                .then(if (locked) Modifier.clearAndSetSemantics { } else Modifier)
                .padding(horizontal = maxOf(edge, if (wide) 24.dp else 5.dp)),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                if (count > 1) WallButton(Icons.Rounded.ChevronLeft, "上一张专辑") { step(-1) }
                Column(Modifier.weight(1f).clickable(enabled = !locked) { showTracks() }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(album.title, color = cd?.textPrimary ?: if (jade) pine else Color.White, fontWeight = FontWeight.Bold,
                        fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${album.artist}  ·  ${album.tracks.size} 首", color = cd?.textSecondary ?: if (jade) pine else Color(0xFFBABDC6),
                        fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (count > 1) WallButton(Icons.Rounded.ChevronRight, "下一张专辑") { step(1) }
            }
            if (locked) {
                Box(Modifier.matchParentSize().clickable(
                    interactionSource = null, indication = null, onClickLabel = "翻回封面"
                ) { details = false })
                val cardWidth = minOf(maxWidth - edge * 2f, if (wide) maxHeight * 1.22f else maxWidth * 0.91f, 480.dp)
                val cardHeight = minOf(maxHeight - 16.dp, if (wide) cardWidth else cardWidth * 1.24f)
                Box(Modifier.align(Alignment.Center).size(cardWidth, cardHeight)
                    .graphicsLayer {
                        // Draw the reverse face only after the sleeve crosses edge-on.
                        val f = flip.value
                        val remaining = (1f - f).coerceAtMost(0.5f)
                        alpha = if (f >= 0.5f) 1f else 0f
                        rotationY = 180f * remaining
                        cameraDistance = cardWidth.toPx() * 3.4f
                        translationY = (center.toPx() - viewportHeight.toPx() / 2f) * remaining
                        scaleY = 1f + (size.toPx() * 1.18f / cardHeight.toPx() - 1f) * remaining * 2f
                        scaleX = 1f + (size.toPx() * 1.18f / cardWidth.toPx() - 1f) * remaining * 2f
                    }
                    .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
                ) {
                    WallTrackList(album, current, playing, { details = false }) { item ->
                        if (flip.value == 1f && details) {
                            onPlay(album.tracks, item)
                        }
                    }
                }
            }
        }
    }
}

// Keep adjacent sleeves composed while the centre changes. Only the two changing
// roles need new styling. Z order is a placement concern, not a new measurement.
@Composable
private fun WallSlot(
    entry: AlbumGroup, id: Int, pool: Int, count: Int, position: FloatState, nearest: State<Int>,
    size: Dp, center: Dp, viewportHeight: Dp, locked: Boolean, flip: State<Float>,
    onSlot: State<(Int) -> Unit>
) {
    val jade = LenoTheme.colors.isJade
    val art = wallArtwork(entry.coverUrl, size)
    val slot by remember(id, pool, nearest) { derivedStateOf { wallSlot(id, nearest.value, pool) } }
    val role by remember(id, pool, nearest) { derivedStateOf { (slot - nearest.value).coerceIn(-1, 1) } }
    Box(Modifier.layout { measurable, constraints ->
        val child = measurable.measure(constraints)
        layout(child.width, child.height) {
            child.place(0, 0, zIndex = 10f - abs(slot - nearest.value))
        }
    }
        .offset(y = center - size * 0.5f)
        .width(size).wrapContentHeight(Alignment.Top, unbounded = true).height(size * 1.36f)
        .graphicsLayer {
            val delta = slot - position.floatValue
            val distance = abs(delta)
            val turn = distance.coerceAtMost(1f)
            val beyond = distance - turn
            val scale = 1f - 0.19f * turn - beyond * 0.023f
            val visibility = if (count <= 2) 1f else (count / 2f + 0.5f - distance).coerceIn(0f, 1f)
            translationX = size.toPx() * delta.sign * (turn * 0.742f + beyond * 0.29f)
            transformOrigin = TransformOrigin(0.5f, 0.5f / 1.36f)
            cameraDistance = (size.value * scale / 8.5f).coerceAtLeast(7f)
            scaleX = scale
            scaleY = scale
            translationY = 0f
            if (locked && slot == nearest.value) {
                val f = flip.value
                cameraDistance = size.toPx() * 3.4f
                rotationY = -180f * f.coerceAtMost(0.5f)
                alpha = if (f < 0.5f) 1f else 0f
                translationY = (viewportHeight.toPx() / 2f - center.toPx()) * f
                scaleX = 1f + f * 0.36f
                scaleY = scaleX
            } else {
                rotationY = -delta.sign * turn * 56f
                alpha = visibility * (1f - flip.value * 0.68f)
                translationX *= 1f + 0.26f * flip.value
            }
        }) {
        Sleeve(entry, art, Modifier.fillMaxWidth().aspectRatio(1f).clickable(
            enabled = !locked,
            onClickLabel = if (role == 0) "翻转封面选歌" else "居中专辑"
        ) { onSlot.value(slot) }, role)
        if (!LenoTheme.colors.isDaylight) Box(Modifier.fillMaxWidth().offset(y = size + 1.dp).height(size * 0.36f).clipToBounds()
            .then(if (jade) Modifier.waterReflection() else Modifier)) {
            Box(Modifier.requiredSize(size).align(Alignment.Center).offset(y = size * 0.32f)
                .graphicsLayer { scaleY = -1f }.clearAndSetSemantics { }) {
                AlbumPicture(entry, Modifier.fillMaxSize(), art)
            }
            if (!jade) Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                listOf(Color(0xB0000000), Color(0xFA000000), Color.Black))))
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
    if (LenoTheme.colors.isDaylight) return IconButton(onClick = click) { Icon(icon, label, tint = LenoTheme.colors.textPrimary) }
    if (LenoTheme.colors.isTape) return TapeKey(label, click, icon)
    if (LenoTheme.colors.isJade) return JadeKey(label, click, icon, pale =
        icon == Icons.Rounded.ChevronLeft || icon == Icons.Rounded.ChevronRight)
    IconButton(onClick = click) { Icon(icon, label, tint = Color.White, modifier = Modifier.size(26.dp)) }
}

@Composable
private fun wallArtwork(url: String, side: Dp): Painter? {
    if (url.isBlank()) return null
    val context = LocalContext.current
    val pixels = with(LocalDensity.current) { side.roundToPx().coerceAtLeast(1) }
    val request = remember(context, url, pixels) {
        ImageRequest.Builder(context).data(url).size(pixels, pixels).crossfade(false).build()
    }
    return rememberAsyncImagePainter(request, contentScale = ContentScale.Crop)
}

@Composable
private fun AlbumPicture(album: AlbumGroup, modifier: Modifier, art: Painter? = null) {
    Box(modifier.background(Color(0xFF222830)), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.Album, null, tint = Color(0xFF8393A8), modifier = Modifier.fillMaxSize(0.56f))
        if (art != null) Image(art, album.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else if (album.coverUrl.isNotBlank()) AsyncImage(album.coverUrl, album.title,
            Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
private fun Sleeve(album: AlbumGroup, art: Painter?, modifier: Modifier, offset: Int) {
    if (LenoTheme.colors.isJade) {
        AlbumPicture(album, modifier.mount(2.5.dp), art)
        return
    }
    AlbumPicture(album, modifier.border(1.dp, Color(0x66FFFFFF)).drawWithCache {
        val gloss = Brush.linearGradient(0f to Color(0x30FFFFFF), 0.44f to Color(0x09FFFFFF),
            0.445f to Color.Transparent, 1f to Color(0x10000000))
        val shadows = listOf(Color.Black.copy(alpha = 0.44f), Color.Black.copy(alpha = 0.09f))
        val shade = Brush.horizontalGradient(if (offset > 0) shadows else shadows.reversed())
        onDrawWithContent {
            drawContent()
            drawRect(gloss)
            if (offset != 0) drawRect(shade)
        }
    }, art)
}

@Composable
private fun WallTrackList(album: AlbumGroup, current: SongTrack?, playing: Boolean, flipBack: () -> Unit, select: (Int) -> Unit) {
    val jade = LenoTheme.colors.isJade
    val classic = LenoTheme.colors.isClassic
    val cd = LenoTheme.colors.takeIf { it.isDaylight }
    val primary = cd?.textPrimary ?: if (jade) pine else Color.White
    val secondary = cd?.textSecondary ?: if (jade) JadeColors.textSecondary else Color(0xFFBEC4CF)
    val highlight = cd?.accentText ?: if (LenoTheme.colors.isTape) tapeOrange else if (jade) cinnabar else wallLight
    val shape = RoundedCornerShape(if (jade) 2.dp else if (classic) 9.dp else 18.dp)
    val frame = when {
        cd != null -> Modifier.background(cd.surfaceCard).border(1.dp, cd.hairline, shape)
        LenoTheme.colors.isTape -> Modifier.background(TapeColors.surfaceCanvas).border(1.dp, tapeOrange, shape)
        jade -> Modifier.mount(4.dp).silk()
        classic -> Modifier.background(Color(0xFF141519))
            .border(1.dp, Brush.verticalGradient(listOf(Color(0xFFADB2BB), Color(0xFF51545A))), shape)
            .padding(1.dp)
        else -> Modifier.background(Color(0xFF1C1E25)).border(1.dp, Color(0x33FFFFFF), shape)
    }
    Column(Modifier.fillMaxSize().shadow(12.dp, shape).clip(shape).then(frame)) {
        val header = when {
            cd != null -> Modifier.background(cd.surfaceElevated)
            LenoTheme.colors.isTape -> Modifier.tapeMetal()
            classic -> Modifier.background(wallChrome)
            jade -> Modifier.silk(true)
            else -> Modifier.background(Color(0xFF292C36))
        }
        Row(Modifier.fillMaxWidth().then(header).padding(start = 8.dp, end = 4.dp)
            .heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            AlbumPicture(album, Modifier.size(40.dp).clip(RoundedCornerShape(3.dp))
                .clickable(onClickLabel = "翻回封面", onClick = flipBack))
            Column(Modifier.weight(1f).padding(start = 10.dp, end = 4.dp)) {
                Text(album.title, color = primary, fontSize = 16.sp, lineHeight = 20.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(album.artist + "  ·  " + album.tracks.size + " 首", color = secondary, fontSize = 12.sp,
                    lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            WallButton(Icons.Rounded.PlayCircle, "播放整张专辑") { select(0) }
            IconButton(onClick = flipBack) {
                Icon(Icons.Rounded.FlipToFront, "翻回封面", tint = primary)
            }
        }
        HorizontalDivider(color = cd?.hairline ?: if (jade) gold else Color(0xFF41444B))
        LazyColumn(Modifier.weight(1f)) {
            itemsIndexed(album.tracks, key = { _, t -> t.localPath }) { i, track ->
                val active = track.localPath == current?.localPath
                val fill = when {
                    active -> highlight.copy(alpha = 0.12f)
                    classic && i % 2 == 0 -> Color(0xFF212226)
                    else -> Color.Transparent
                }
                Row(Modifier.fillMaxWidth().background(fill).clickable { select(i) }
                    .heightIn(min = 48.dp).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(40.dp)) {
                        if (active && playing) Icon(Icons.Rounded.Equalizer, "正在播放", tint = highlight)
                        else Text(AlbumOrder.label(track).ifBlank { "–" }, fontSize = 12.sp, maxLines = 1, color = if (active) highlight else secondary)
                    }
                    Text(track.name, Modifier.weight(1f).padding(end = 8.dp), fontSize = 15.sp, color = if (active) highlight else primary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track.durationText, color = secondary, fontSize = 13.sp)
                }
                HorizontalDivider(color = cd?.hairline ?: if (jade) JadeColors.hairline else Color(0xFF2A2D34))
            }
        }
    }
}
