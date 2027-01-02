package com.lenomusic.android.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lenomusic.android.ui.theme.*
import com.lenomusic.engine.model.AlbumGroup
import kotlin.math.sqrt

internal val insertPaper = Color(0xFFFFF0D5)
internal val insertInk = Color(0xFF272320)
private val acrylic = Brush.linearGradient(
    0f to Color.White, .16f to Color(0xFF716F6E), .36f to Color(0xFFF0DCC7),
    .55f to Color(0xFF535458), .81f to Color.White, 1f to Color(0xFF827568)
)
private val sheen = Brush.linearGradient(
    0f to Color(0x3AFFFFFF), .36f to Color(0x08FFFFFF), .361f to Color.Transparent,
    .8f to Color(0x0AFFFFFF), 1f to Color(0x26FFFFFF)
)

// A small, shared, pre-blurred mask avoids tessellating perspective shadows every frame.
private fun shadowStamp(round: Boolean): ImageBitmap {
    val bitmap = android.graphics.Bitmap.createBitmap(192, 192, android.graphics.Bitmap.Config.ARGB_8888)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x39000000
        maskFilter = android.graphics.BlurMaskFilter(if (round) 10f else 6f, android.graphics.BlurMaskFilter.Blur.NORMAL)
    }
    val radius = if (round) 13f else 3f
    android.graphics.Canvas(bitmap).drawRoundRect(16f, 20f, 176f, 180f, radius, radius, paint)
    bitmap.prepareToDraw()
    return bitmap.asImageBitmap()
}

private val squareShade by lazy { shadowStamp(false) }
private val roundShade by lazy { shadowStamp(true) }

internal fun Modifier.sleeveShade(round: Boolean = false) = drawWithCache {
    val stamp = if (round) roundShade else squareShade
    val x = (size.width * .10f).toInt()
    val y = (size.height * .10f).toInt()
    val offset = IntOffset(-x, -y)
    val bounds = IntSize(size.width.toInt() + x * 2, size.height.toInt() + y * 2)
    onDrawBehind { drawImage(stamp, dstOffset = offset, dstSize = bounds) }
}

private fun Modifier.caseEdge(radius: Dp) = sleeveShade().clip(RoundedCornerShape(radius))
    .background(acrylic).padding(1.dp).border(.65.dp, Color(0x90000000), RoundedCornerShape(radius))
    .padding(1.5.dp).drawWithContent {
        drawContent()
        drawRect(sheen)
        drawRect(Color(0xAAFFFFFF), style = Stroke(1.dp.toPx()))
    }

@Composable
internal fun TapeCase(
    album: AlbumGroup, art: Painter?, modifier: Modifier, height: Dp,
    tape: AlbumTape, progress: () -> Float
) {
    val stock = tape.stock
    val color = Color(stock.ink)
    val year = tape.year?.toString().orEmpty()
    val spine = listOf(year, "${album.tracks.size} TR").filter { it.isNotBlank() }.joinToString("  •  ")
    val double = stock == TapeStock.DOUBLE
    val label = if (double) "双带" else stock.label
    Box(modifier.semantics { contentDescription = "${album.title}，$label，$year，${album.tracks.size} 首" }) {
        if (double) Box(Modifier.matchParentSize().offset(x = 5.dp, y = (-3).dp)
            .caseEdge(4.dp).background(color))
        Row(Modifier.fillMaxSize().caseEdge(4.dp).background(Color(0xFF241F20)).padding(2.dp)) {
            Canvas(Modifier.fillMaxHeight().width(height * .063f).background(insertPaper)) {
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = insertInk.toArgb()
                    typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
                    textSize = size.width * .78f
                    textAlign = android.graphics.Paint.Align.CENTER
                }
                rotate(-90f) {
                    drawContext.canvas.nativeCanvas.drawText(spine, center.x, center.y + size.width * .26f, paint)
                }
                drawRect(color, size = Size(size.width, size.height * .12f))
                drawRect(color, Offset(0f, size.height * .88f), Size(size.width, size.height * .12f))
            }
            Column(Modifier.weight(1f).padding(start = 1.dp)) {
                AlbumPicture(album, Modifier.fillMaxWidth().weight(1f), art)
                Row(Modifier.fillMaxWidth().height(height * .118f).background(insertPaper)
                    .padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace, color = insertInk,
                        maxLines = 1, fontSize = (height.value * .07f).coerceIn(9f, 20f).sp, lineHeight = 13.sp)
                    Spacer(Modifier.weight(1f))
                    Canvas(Modifier.fillMaxHeight(.7f).fillMaxWidth(.42f)) {
                        val w = size.width / 5f
                        repeat(4) { i ->
                            val left = w * i
                            drawLine(color, Offset(left + w * .42f, size.height), Offset(left + w * 1.32f, 0f),
                                strokeWidth = w * .66f)
                        }
                    }
                }
                TapeWindow(Modifier.fillMaxWidth().height(height * .185f), color, progress)
            }
        }
    }
}

// Only the playing album changes its reel fill. The other cases use six small, reusable windows.
private val idleWindows by lazy {
    TapeStock.entries.associate { stock ->
        val color = Color(stock.ink)
        val image = ImageBitmap(360, 108)
        CanvasDrawScope().draw(androidx.compose.ui.unit.Density(1f), LayoutDirection.Ltr,
            Canvas(image), Size(360f, 108f)) { drawTapeWindow(color, 0f) }
        image.prepareToDraw()
        color to image
    }
}

@Composable
private fun TapeWindow(modifier: Modifier, color: Color, progress: () -> Float) {
    Canvas(modifier) {
        val p = progress()
        if (p > 0f) drawTapeWindow(color, p)
        else drawImage(idleWindows.getValue(color), dstSize = IntSize(size.width.toInt(), size.height.toInt()))
    }
}

private fun DrawScope.drawTapeWindow(color: Color, p: Float) {
    val r = size.height * .49f
    drawRect(Brush.verticalGradient(listOf(Color.Black, Color(0xFF494043), Color.Black)))
    drawRect(color, Offset(0f, size.height * .69f), Size(size.width, size.height * .21f))
    repeat(2) { i ->
        val fill = if (i == 0) 1f - p else p
        val at = Offset(size.width * (.27f + .46f * i), center.y)
        val rad = r * sqrt(.29f + .71f * fill)
        drawCircle(Color(0xFF171416), rad, at)
        drawCircle(Color(0xFF7B6454), rad, at, style = Stroke(.6.dp.toPx()))
        drawCircle(insertPaper, r * .5f, at)
        drawCircle(insertInk, r * .38f, at)
        repeat(6) { tooth ->
            rotate(tooth * 60f + p * 1440f, at) {
                drawLine(insertPaper, at + Offset(0f, r * .26f), at + Offset(0f, r * .43f), r * .12f)
            }
        }
    }
}

@Composable
internal fun rememberWallDisc(side: Dp): ImageBitmap {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val pixels = with(density) { side.roundToPx().coerceIn(1, 640) }
    // All jewel cases share a single silver surface, including the fine concentric grooves.
    return remember(pixels) {
        val bitmap = ImageBitmap(pixels, pixels)
        CanvasDrawScope().draw(density, androidx.compose.ui.unit.LayoutDirection.Ltr, Canvas(bitmap),
            Size(pixels.toFloat(), pixels.toFloat())) {
            cdSilver()
            cdHub()
        }
        bitmap
    }
}

@Composable
internal fun DiscCase(album: AlbumGroup, art: Painter?, modifier: Modifier, disc: ImageBitmap, extension: () -> Float) {
    Box(modifier) {
        Image(disc, null, Modifier.fillMaxSize(.95f).align(Alignment.Center).graphicsLayer {
            val amount = extension()
            alpha = if (amount == 0f) 0f else 1f
            translationX = size.width * .34f * amount
        })
        Row(Modifier.fillMaxSize().graphicsLayer { translationX = -size.width * .10f * extension() }
            .caseEdge(2.dp).background(Color(0xFFE8E4DE)).padding(1.dp)) {
            Canvas(Modifier.fillMaxHeight().fillMaxWidth(.047f)) {
                repeat(5) {
                    val x = size.width * it / 5f
                    drawLine(Color(0xFF6F6C67), Offset(x, 0f), Offset(x, size.height), size.width * .1f)
                }
            }
            AlbumPicture(album, Modifier.weight(1f).fillMaxHeight(), art)
        }
    }
}

private val rod = Brush.verticalGradient(listOf(Color(0xFF402119), Color(0xFFBC8453), Color(0xFF46241C)))

@Composable
internal fun AlbumScroll(album: AlbumGroup, art: Painter?, modifier: Modifier, height: Dp) {
    Box(modifier) {
        Column(Modifier.fillMaxSize().padding(horizontal = height * .044f).sleeveShade().silk()
            .border(.6.dp, gold).padding(horizontal = height * .038f).padding(top = height * .088f),
            horizontalAlignment = Alignment.CenterHorizontally) {
            AlbumPicture(album, Modifier.fillMaxWidth().weight(1f).border(1.dp, gold), art)
            Box(Modifier.height(height * .145f), contentAlignment = Alignment.Center) {
                CatSeal(Modifier.size(height * .076f))
            }
        }
        for (edge in listOf(Alignment.TopCenter, Alignment.BottomCenter)) {
            Row(Modifier.align(edge).fillMaxWidth().height(height * .043f).clip(RoundedCornerShape(25))
                .background(rod)) {
                Spacer(Modifier.fillMaxWidth(.06f).fillMaxHeight().background(classicMetal))
                Spacer(Modifier.weight(1f))
                Spacer(Modifier.width(height * .049f).fillMaxHeight().background(classicMetal))
            }
        }
    }
}

internal fun Modifier.flowLight(c: LenoExtendedColors) = background(c.surfaceCanvas).drawWithCache {
    val w = size.width.coerceAtMost(1200f).coerceAtLeast(1f)
    val h = (size.height * w / size.width.coerceAtLeast(1f)).coerceIn(1f, 1600f)
    val waves = Path()
    repeat(24) { i ->
        val t = i / 23f
        waves.moveTo(0f, h * (.65f + .25f * t))
        waves.cubicTo(.26f*w, (.95f-.6f*t)*h, .63f*w, (.22f+t)*h, w, (.47f+.38f*t)*h)
        waves.moveTo(.04f*w, 0f)
        waves.cubicTo(.34f*w, (.65f-.45f*t)*h, .49f*w, -.2f*h, .95f*w, .2f*h)
    }
    val glow = Brush.radialGradient(listOf(c.accentText.copy(alpha = .21f), Color.Transparent),
        center = Offset(w * .57f, h * .66f), radius = w * .54f)
    val image = ImageBitmap(w.toInt(), h.toInt())
    val line = Stroke((.9.dp.toPx() * w / size.width.coerceAtLeast(1f)).coerceAtLeast(1f))
    CanvasDrawScope().draw(this, layoutDirection, Canvas(image), Size(w, h)) {
        drawRect(glow)
        drawPath(waves, c.accentText.copy(alpha = .085f), style = line)
    }
    val bounds = IntSize(size.width.toInt(), size.height.toInt())
    onDrawBehind { drawImage(image, dstSize = bounds) }
}