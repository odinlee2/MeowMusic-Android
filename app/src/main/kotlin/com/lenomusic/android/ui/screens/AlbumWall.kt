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
import androidx.compose.ui.composed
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

// Carry the release velocity into the spring, but never fling past a clamped target.
internal fun wallReleaseSpeed(distance: Float, velocity: Float): Float {
    if (distance * velocity <= 0f || !velocity.isFinite()) return 0f
    return sign(distance) * min(abs(velocity), abs(distance) * 11f)
}

// Give the incoming and outgoing jackets room to change depth without a visible overlap jump.
// The curve joins the outer row with the same slope and keeps the exact resting positions.
internal fun wallTravel(distance: Float, spacing: Float, step: Float): Float {
    if (distance >= 1f) return spacing + (distance - 1f) * step
    return distance * (spacing + (spacing - step) * (1f - distance))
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
    showPlayer: () -> Unit, resolveOrder: (List<SongTrack>) -> Unit = {},
    trackProgress: Float = 0f
) {
    if (albums.isEmpty()) return
    val cd = LenoTheme.colors.takeIf { it.isDaylight }
    val tape = LenoTheme.colors.isTape
    val jade = LenoTheme.colors.isJade
    val colors = LenoTheme.colors
    val modern = !colors.usesBar && !colors.isDaylight
    val primary = if (colors.isClassic) Color.White else colors.textPrimary
    val secondary = if (colors.isClassic) Color(0xFFBEC4CF) else colors.textSecondary
    val base = if (colors.isClassic) Color.Black else colors.surfaceCanvas
    val progress = rememberUpdatedState(trackProgress)
    val count = albums.size
    val initial = remember(albums) {
        albums.indexOfFirst { album -> current != null && album.tracks.any { it.matchesRecording(current) } }
            .coerceAtLeast(0)
    }
    var selected by rememberSaveable(count) { mutableIntStateOf(initial) }
    var details by rememberSaveable(count) { mutableStateOf(false) }
    val position = remember(count) { mutableFloatStateOf(selected.toFloat()) }
    var cursor by position
    var motion by remember(count) { mutableStateOf<Job?>(null) }
    DisposableEffect(count) { onDispose { motion?.cancel() } }
    val scope = rememberCoroutineScope()
    // Read the centre from the counter, caption and recycled slot only. A change in
    // selection must not invalidate the rest of the wall during a fast drag.
    val nearest = remember(count) { derivedStateOf(structuralEqualityPolicy()) { cursor.roundToInt() } }
    val centerIndex = remember(nearest, count) { derivedStateOf { wallIndex(nearest.value, count) } }
    val flip = animateFloatAsState(if (details) 1f else 0f,
        animationSpec = tween(520, easing = FastOutSlowInEasing), label = "sleeve flip")
    val lifted by remember { derivedStateOf { flip.value > 0f } }
    val locked = details || lifted
    val weather = rememberJadeMotion(JadeScene.Wall, jade)
    if (details) {
        val selectedAlbum = albums[centerIndex.value]
        LaunchedEffect(selectedAlbum.key, selectedAlbum.tracks.size) { resolveOrder(selectedAlbum.tracks) }
    }
    fun glide(target: Int, velocity: Float = 0f) {
        motion?.cancel()
        selected = wallIndex(target, count)
        motion = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val start = cursor
            animate(start, target.toFloat(), initialVelocity = wallReleaseSpeed(target - start, velocity),
                animationSpec = spring(dampingRatio = if (modern) .86f else .96f, stiffness = 310f,
                    visibilityThreshold = .0015f)) { value, _ ->
                cursor = if (count == 2) value.coerceIn(0f, 1f) else value
            }
            cursor = target.toFloat()
            if (start != cursor) weather?.touch(.50f)
            motion = null
        }
        motion?.start()
    }
    fun showTracks() {
        motion?.cancel()
        motion = null
        selected = centerIndex.value
        cursor = nearest.value.toFloat()
        details = true
    }
    fun back() { if (details) details = false else if (!lifted) close() }
    BackHandler { back() }

    val cutout = WindowInsets.safeDrawing.asPaddingValues()
    val edge = maxOf(cutout.calculateLeftPadding(LayoutDirection.Ltr),
        cutout.calculateRightPadding(LayoutDirection.Ltr), 6.dp)
    Column(Modifier.fillMaxSize().background(base)
        .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))) {
        Row(Modifier.fillMaxWidth().height(48.dp).then(if (modern) Modifier.background(base) else if (cd != null) Modifier.background(cd.surfaceCard) else if (jade) Modifier.silk(true) else if (tape) Modifier.tapeMetal() else Modifier.background(wallChrome)).drawBehind {
            if (jade || cd != null || modern) return@drawBehind
            drawRect(Color(0x55FFFFFF), size = Size(size.width, 1f))
            drawRect(Color.Black, Offset(0f, size.height - 1f), Size(size.width, 1f))
        }.padding(horizontal = edge), verticalAlignment = Alignment.CenterVertically) {
            WallButton(if (details) Icons.Rounded.ArrowBackIosNew else Icons.Rounded.Close,
                if (details) "返回封面墙" else "退出封面墙", ::back)
            Column(Modifier.weight(1f).clickable(enabled = current != null, onClick = showPlayer)
                .padding(horizontal = 6.dp)) {
                Text(current?.name ?: "专辑封面墙", color = primary, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                if (current != null) Text(current.artist, color = secondary,
                    fontSize = 11.sp, lineHeight = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (current != null) {
                WallButton(Icons.Rounded.SkipPrevious, "上一首", previous)
                WallButton(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    if (playing) "暂停" else "播放", toggle)
                WallButton(Icons.Rounded.SkipNext, "下一首", next)
            } else {
                WallCounter(centerIndex, count, secondary)
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
            val wide = maxWidth > maxHeight
            val footer = if (maxHeight < 265.dp) 54.dp else 68.dp
            val height = (maxHeight - footer).coerceAtLeast(60.dp)
            val size = minOf(maxWidth * (if (wide) 0.33f else 0.67f), height * when { jade -> .81f; tape -> .94f; else -> .87f })
            val disc = if (cd != null) rememberWallDisc(size) else null
            val density = LocalDensity.current
            val viewportWidth = maxWidth
            val viewportHeight = maxHeight
            val stride = with(density) { (size * 0.54f).toPx() }
            val center = if (jade) height * 0.53f else if (wide) height * 0.50f else height * 0.46f
            val floor = center + size * if (tape) .5f else .45f
            if (cd != null) {
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                    listOf(cd.surfaceCard, cd.surfaceCanvas, cd.chipContainer))).drawBehind {
                    val y = floor.toPx()
                    drawRect(cd.glassBorder, Offset(0f, y), Size(this.size.width, 1.dp.toPx()))
                    drawRect(cd.surfaceCard, Offset(0f, y + 1.dp.toPx()), Size(this.size.width, 3.dp.toPx()))
                })
            } else if (tape) {
                Box(Modifier.matchParentSize().graphicsLayer().tapeMetal(dark = true)) {
                    Spacer(Modifier.fillMaxWidth().offset(y = floor).height(5.dp)
                        .shadow(3.dp).background(classicMetal))
                }
            } else if (modern) {
                Box(Modifier.matchParentSize().graphicsLayer().flowLight(colors))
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
                if (slot == nearest.value) showTracks() else glide(slot)
            }
            val step: (Int) -> Unit = { delta ->
                val target = cursor.roundToInt() + delta
                glide(if (count == 2) wallIndex(target, count) else target)
            }
            Box(
                Modifier.fillMaxWidth().height(height).lakeTouch(weather)
                    .then(if (locked) Modifier.clearAndSetSemantics { } else Modifier)
                    .semantics {
                        stateDescription = "第 ${centerIndex.value + 1} 张，共 $count 张"
                        if (count > 1) customActions = listOf(
                            CustomAccessibilityAction("上一张专辑") { step(-1); true },
                            CustomAccessibilityAction("下一张专辑") { step(1); true }
                        )
                    }
                    .composed {
                        Modifier.draggable(
                            orientation = Orientation.Horizontal, enabled = count > 1 && !locked,
                            state = rememberDraggableState { delta ->
                                val raw = cursor - delta / stride
                                cursor = if (count == 2) raw.coerceIn(0f, 1f) else raw
                            },
                            startDragImmediately = motion != null,
                            onDragStarted = { motion?.cancel() },
                            onDragStopped = { velocity ->
                                val speed = -velocity / stride
                                glide(wallTarget(cursor, speed, count), speed)
                            }
                        )
                    },
                contentAlignment = Alignment.TopCenter
            ) {
                // Keep one spare slot on each side. The classic fan has much tighter spacing.
                val radius = if (colors.isClassic) (with(density) { viewportWidth.toPx() } / stride).toInt().coerceIn(3, 8)
                    else ceil(viewportWidth / size).toInt().coerceIn(2, 8)
                // Recycle only the farthest slot. Keep both ends for small looping collections.
                val pool = when {
                    count <= 2 -> count
                    count <= radius -> count * 2
                    count <= radius * 2 -> count + 2
                    count <= radius * 2 + 3 -> count
                    else -> radius * 2 + 3
                }
                for (id in 0 until pool) {
                    WallSlot(albums, id, pool, count, position, nearest, size, center, viewportHeight,
                        locked, flip, onSlot, if (tape) current else null, progress, disc)
                }
            }
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(footer + size * 0.12f)
                .background(Brush.verticalGradient(0f to Color.Transparent, 0.66f to base)))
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
                    WallCaption(albums, centerIndex, primary, secondary)
                }
                if (count > 1) WallButton(Icons.Rounded.ChevronRight, "下一张专辑") { step(1) }
            }
            if (locked) {
                val album = albums[centerIndex.value]
                val insert = if (tape) remember(album) { AlbumTape(album.tracks) } else null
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
                    WallTrackList(album, current, playing, insert, { details = false }) { item ->
                        if (flip.value == 1f && details) {
                            onPlay(album.tracks, item)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WallCounter(index: State<Int>, count: Int, secondary: Color) {
    Text("${index.value + 1}  /  $count", color = secondary, fontSize = 13.sp,
        modifier = Modifier.padding(end = 14.dp))
}

@Composable
private fun WallCaption(albums: List<AlbumGroup>, index: State<Int>, primary: Color, secondary: Color) {
    val album = albums[index.value]
    Text(album.title, color = primary, fontWeight = FontWeight.Bold,
        fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text("${album.artist}  ·  ${album.tracks.size} 首", color = secondary,
        fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

// Keep adjacent sleeves composed while the centre changes. Only the two changing
// roles need new styling. Z order is a placement concern, not a new measurement.
@Composable
private fun WallSlot(
    albums: List<AlbumGroup>, id: Int, pool: Int, count: Int, position: FloatState, nearest: State<Int>,
    size: Dp, center: Dp, viewportHeight: Dp, locked: Boolean, flip: State<Float>,
    onSlot: State<(Int) -> Unit>, current: SongTrack?, progress: State<Float>, disc: ImageBitmap?
) {
    val colors = LenoTheme.colors
    val jade = colors.isJade
    val tape = colors.isTape
    val slot by remember(id, pool, nearest) { derivedStateOf(structuralEqualityPolicy()) { wallSlot(id, nearest.value, pool) } }
    val entry = albums[wallIndex(slot, count)]
    val width = size * when {
        tape -> .72f
        jade -> .83f
        else -> 1f
    }
    val insert = if (tape) remember(entry) { AlbumTape(entry.tracks) } else null
    val playingIndex = remember(current, entry) {
        if (current == null) -1 else entry.tracks.indexOfFirst { it.matchesRecording(current) }
    }
    val spacing = when {
        tape -> .64f
        jade -> .73f
        colors.isDaylight -> .91f
        else -> .742f
    }
    val step = when {
        tape -> .49f
        jade -> .51f
        colors.isClassic -> .29f
        else -> .52f
    }
    val art = wallArtwork(entry.coverUrl, size)
    val role = remember(id, pool, nearest) { derivedStateOf { (slot - nearest.value).coerceIn(-1, 1) } }
    Box(Modifier.layout { measurable, constraints ->
        val child = measurable.measure(constraints)
        layout(child.width, child.height) {
            child.place(0, 0, zIndex = 10f - abs(slot - nearest.value))
        }
    }
        .offset(y = center - size * 0.5f)
        .width(width).wrapContentHeight(Alignment.Top, unbounded = true).height(size * 1.36f)
        .graphicsLayer {
            val delta = slot - position.floatValue
            val distance = abs(delta)
            val turn = distance.coerceAtMost(1f)
            val beyond = distance - turn
            val scale = 1f - 0.19f * turn - beyond * 0.023f
            val visibility = if (count <= 2) 1f else (count / 2f + 0.5f - distance).coerceIn(0f, 1f)
            translationX = size.toPx() * delta.sign * wallTravel(distance, spacing, step)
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
                rotationY = -delta.sign * turn * when {
                    colors.isClassic -> 56f
                    jade || tape -> 32f
                    else -> 42f
                }
                alpha = visibility * (1f - flip.value * 0.68f)
                if (tape) translationY = size.toPx() * .5f * (1f - scale)
                translationX *= 1f + 0.26f * flip.value
            }
        }) {
        val face = Modifier.fillMaxWidth().height(size)
            .semantics { onClick(label = if (role.value == 0) "翻转封面选歌" else "居中专辑", action = null) }
            .clickable(enabled = !locked) { onSlot.value(slot) }
        when {
            insert != null -> TapeCase(entry, art, face, size, insert) {
                if (playingIndex < 0) 0f else insert.progress(playingIndex, progress.value)
            }
            jade -> AlbumScroll(entry, art, face, size)
            disc != null -> {
                val extension = remember(id, pool, nearest, position, flip) {
                    derivedStateOf(structuralEqualityPolicy()) {
                        (1f - abs(slot - position.floatValue)).coerceIn(0f, 1f) * (1f - flip.value)
                    }
                }
                DiscCase(entry, art, face, disc) { extension.value }
            }
            colors.isClassic -> Sleeve(entry, art, face, role)
            else -> {
                val shape = RoundedCornerShape(8)
                AlbumPicture(entry, face.sleeveShade(round = true).clip(shape).border(.8.dp, Color(0xA0FFFFFF), shape), art)
            }
        }
        if (colors.isClassic || jade) Box(Modifier.fillMaxWidth().offset(y = size + 1.dp).height(size * 0.36f).clipToBounds()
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
    val c = LenoTheme.colors
    if (!c.usesBar) {
        val pause = icon == Icons.Rounded.Pause
        val shape = androidx.compose.foundation.shape.CircleShape
        return IconButton(onClick = click) {
            val bg = if (pause && !c.isDaylight) c.accentFill else c.surfaceCard
            val fg = if (pause && !c.isDaylight) Color.White else if (pause || !c.isDaylight) c.accentText else c.textPrimary
            Icon(icon, label, Modifier.size(36.dp).shadow(2.dp, shape).background(bg)
                .border(.65.dp, c.glassBorder, shape).padding(7.dp), tint = fg)
        }
    }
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

// Warm paper whites, lifted ink shadows and subdued pigments. Keep the source bitmap intact.
private val agedInk = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
    .64f, .25f, .05f, 0f, 15f,
    .11f, .73f, .06f, 0f, 16f,
    .09f, .26f, .47f, 0f, 17f,
    0f,   0f,   0f,   1f,  0f
)))

@Composable
internal fun AlbumPicture(album: AlbumGroup, modifier: Modifier, art: Painter? = null) {
    val filter = if (LenoTheme.colors.isJade) agedInk else null
    Box(modifier.background(Color(0xFF222830)), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.Album, null, tint = Color(0xFF8393A8), modifier = Modifier.fillMaxSize(0.56f))
        if (art != null) Image(art, album.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, colorFilter = filter)
        else if (album.coverUrl.isNotBlank()) AsyncImage(album.coverUrl, album.title,
            Modifier.fillMaxSize(), contentScale = ContentScale.Crop, colorFilter = filter)
    }
}

@Composable
private fun Sleeve(album: AlbumGroup, art: Painter?, modifier: Modifier, offset: State<Int>) {
    AlbumPicture(album, modifier.border(1.dp, Color(0x66FFFFFF)).drawWithCache {
        val gloss = Brush.linearGradient(0f to Color(0x30FFFFFF), 0.44f to Color(0x09FFFFFF),
            0.445f to Color.Transparent, 1f to Color(0x10000000))
        val shadows = listOf(Color.Black.copy(alpha = 0.44f), Color.Black.copy(alpha = 0.09f))
        val right = Brush.horizontalGradient(shadows)
        val left = Brush.horizontalGradient(shadows.reversed())
        onDrawWithContent {
            drawContent()
            drawRect(gloss)
            when (offset.value) {
                -1 -> drawRect(left)
                1 -> drawRect(right)
            }
        }
    }, art)
}

@Composable
private fun WallTrackList(
    album: AlbumGroup, current: SongTrack?, playing: Boolean, tape: AlbumTape?,
    flipBack: () -> Unit, select: (Int) -> Unit
) {
    val c = LenoTheme.colors
    val jade = c.isJade
    val classic = c.isClassic
    val primary = when { tape != null -> insertInk; classic -> Color.White; else -> c.textPrimary }
    val secondary = when { tape != null -> Color(0xFF625446); classic -> Color(0xFFBEC4CF); else -> c.textSecondary }
    val highlight = when { classic -> wallLight; tape != null -> Color(0xFFA0350B); jade -> cinnabar; else -> c.accentText }
    val divider = when { classic -> Color(0xFF343943); tape != null -> Color(0x409E6541); else -> c.hairline }
    val shape = RoundedCornerShape(when { jade -> 2.dp; classic || tape != null -> 8.dp; else -> 18.dp })
    val frame = when {
        tape != null -> Modifier.background(insertPaper).border(2.dp, Color(tape.stock.ink), shape).padding(2.dp)
        jade -> Modifier.mount(4.dp).silk()
        classic -> Modifier.background(Color(0xFF141519))
            .border(1.dp, Brush.verticalGradient(listOf(Color(0xFFADB2BB), Color(0xFF51545A))), shape)
            .padding(1.dp)
        else -> Modifier.background(c.surfaceCard).border(1.dp, c.glassBorder, shape)
    }
    Column(Modifier.fillMaxSize().shadow(12.dp, shape).clip(shape).then(frame)) {
        val header = when {
            tape != null -> Modifier.background(Color(tape.stock.ink).copy(alpha = .12f))
            jade -> Modifier.silk(true)
            classic -> Modifier.background(wallChrome)
            else -> Modifier.background(c.surfaceElevated)
        }
        Row(Modifier.fillMaxWidth().then(header).padding(start = 8.dp, end = 4.dp)
            .heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            AlbumPicture(album, Modifier.size(40.dp).clip(RoundedCornerShape(3.dp))
                .clickable(onClickLabel = "翻回封面", onClick = flipBack))
            Column(Modifier.weight(1f).padding(start = 10.dp, end = 4.dp)) {
                Text(album.title, color = primary, fontSize = 16.sp, lineHeight = 20.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val summary = if (tape == null) album.artist else {
                    val model = if (tape.stock == TapeStock.DOUBLE) "双带" else tape.stock.label
                    model + " · " + (tape.totalSeconds?.let { tapeTime(it) } ?: "时长待补")
                }
                Text(summary + "  ·  " + album.tracks.size + " 首", color = secondary, fontSize = 12.sp,
                    lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            WallButton(Icons.Rounded.PlayCircle, "播放整张专辑") { select(0) }
            IconButton(onClick = flipBack) {
                Icon(Icons.Rounded.FlipToFront, "翻回封面", tint = primary)
            }
        }
        HorizontalDivider(color = divider)
        LazyColumn(Modifier.weight(1f)) {
            val groups = tape?.sides ?: listOf(TapeSide("", 0, album.tracks.size, null))
            for (side in groups) {
                if (tape != null) stickyHeader(key = "face-${side.label}") {
                    Row(Modifier.fillMaxWidth().background(Color(0xFFF1DFC6))
                        .padding(horizontal = 12.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(side.label + " 面", color = primary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Spacer(Modifier.weight(1f))
                        Text("${side.endExclusive - side.start} 首  ·  " + (side.seconds?.let { tapeTime(it) } ?: "--:--"),
                            color = secondary, fontSize = 12.sp)
                    }
                }
                itemsIndexed(album.tracks.subList(side.start, side.endExclusive),
                    key = { _, t -> t.localPath.ifBlank { t.uniqueKey } }) { offset, track ->
                    val i = side.start + offset
                    val active = track.matchesRecording(current)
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
                            else Text(AlbumOrder.label(track).ifBlank { (i + 1).toString() }, fontSize = 12.sp, maxLines = 1, color = if (active) highlight else secondary)
                        }
                        Text(track.name, Modifier.weight(1f).padding(end = 8.dp), fontSize = 15.sp, color = if (active) highlight else primary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(track.durationText, color = secondary, fontSize = 13.sp)
                    }
                    HorizontalDivider(color = divider)
                }
            }
        }
    }
}

private fun tapeTime(seconds: Long) = "${seconds / 60}:" + (seconds % 60).toString().padStart(2, '0')
