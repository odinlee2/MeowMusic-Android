package com.lenomusic.android.ui.theme

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.lenomusic.android.R

internal val paper = Color(0xFFFAEEDC)
internal val pine = Color(0xFF133B30)
internal val cinnabar = Color(0xFFB0351D)
internal val gold = Color(0xFFAE813C)
internal val JadeColors = LightExtendedColors.copy(
    surfaceCanvas = paper, surfaceCard = Color(0xFFFCF3E5), surfaceElevated = Color(0xFFF1E4CE),
    glassFill = paper, glassBorder = gold, textPrimary = Color(0xFF172F26),
    textSecondary = Color(0xFF47584B), accentText = Color(0xFF0C5945), accentFill = Color(0xFF125340),
    signalSuccess = Color(0xFF25603E), signalDanger = cinnabar, hairline = Color(0x889D7133),
    chipContainer = Color(0xFFE3E8D7), isJade = true
)

internal fun jadeScheme(base: ColorScheme) = base.copy(
    primaryContainer = JadeColors.chipContainer, onPrimaryContainer = pine,
    secondaryContainer = pine, onSecondaryContainer = paper,
    tertiary = cinnabar, surfaceTint = Color.Transparent, outline = Color(0xFF967342),
    outlineVariant = JadeColors.hairline, surfaceContainer = paper, surfaceContainerLow = paper,
    surfaceContainerHigh = JadeColors.surfaceCard, surfaceContainerHighest = Color(0xFFEAE0C9),
    surfaceContainerLowest = JadeColors.surfaceCard, inverseSurface = pine, inversePrimary = paper
)
internal val JadeTypography = with(LenoTypography) {
    copy(
        displaySmall = displaySmall.copy(fontFamily = FontFamily.Serif),
        headlineSmall = headlineSmall.copy(fontFamily = FontFamily.Serif),
        titleLarge = titleLarge.copy(fontFamily = FontFamily.Serif),
        titleMedium = titleMedium.copy(fontFamily = FontFamily.Serif),
        bodyLarge = bodyLarge.copy(fontFamily = FontFamily.Serif),
        bodyMedium = bodyMedium.copy(fontFamily = FontFamily.Serif),
        labelMedium = labelMedium.copy(fontFamily = FontFamily.Serif),
        labelLarge = labelLarge.copy(fontFamily = FontFamily.Serif)
    )
}

private val brass = Brush.linearGradient(listOf(gold, Color(0xFFFFE6A1), gold, Color(0xFFFFDF90), gold))
internal val jadeFill = Brush.verticalGradient(listOf(Color(0xFF357760), pine, Color(0xFF105742)))

/** A small repeating silk weave. No per-frame noise or full-screen bitmap generation. */
internal fun Modifier.silk(ruled: Boolean = false) = background(paper).drawWithCache {
    val tile = ImageBitmap(64, 64)
    val canvas = Canvas(tile)
    val thread = Paint()
    val rng = kotlin.random.Random(42)
    repeat(64) { n ->
        val i = n.toFloat()
        thread.color = Color(0xFF714319).copy(alpha = rng.nextFloat() * 0.042f)
        canvas.drawLine(Offset(0f, i), Offset(64f, i), thread)
        thread.color = Color.White.copy(alpha = rng.nextFloat() * 0.13f)
        canvas.drawLine(Offset(i, 0f), Offset(i, 64f), thread)
    }
    val weave = ShaderBrush(ImageShader(tile, TileMode.Repeated, TileMode.Repeated))
    onDrawBehind {
        drawRect(weave)
        if (ruled) {
            val line = Size(size.width, 0.7.dp.toPx())
            drawRect(brass, size = line)
            drawRect(brass, Offset(0f, size.height - line.height), line)
        }
    }
}

internal fun Modifier.jadeStone(pale: Boolean = false) = shadow(2.dp, CircleShape)
    .background(brass, CircleShape).border(0.7.dp, gold, CircleShape)
    .padding(1.8.dp).clip(CircleShape).drawWithCache {
        val stone = Brush.radialGradient(
            if (pale) listOf(Color(0xFFF3F4DA), Color(0xFFBACEAE), Color(0xFF90AE96))
            else listOf(Color(0xFF428367), Color(0xFF10513F), Color(0xFF082F28)),
            center = Offset(size.width * 0.65f, size.height * 0.81f), radius = size.maxDimension.coerceAtLeast(1f)
        )
        val sheen = Brush.linearGradient(listOf(Color(0x90FFFFFF), Color.Transparent, Color(0x285DDDB3)),
            end = Offset(size.width * 0.5f, size.height))
        onDrawBehind {
            drawRect(stone)
            drawRect(sheen)
            drawCircle(Color(0x8AFFFDEE), style = Stroke(1.dp.toPx()))
            val p = Offset(size.width * 0.24f, size.height * 0.17f)
            rotate(-37f, p) { drawOval(Color(0xBEFFFFFF), p, Size(size.width * 0.14f, size.height * 0.056f)) }
        }
    }

@Composable
internal fun JadeKey(label: String, click: () -> Unit, icon: ImageVector?, enabled: Boolean = true, pale: Boolean = false) {
    Box(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
        .clickable(enabled = enabled, role = Role.Button, onClick = click)
        .alpha(if (enabled) 1f else 0.52f), contentAlignment = Alignment.Center) {
        if (icon != null) Box(Modifier.size(35.dp).jadeStone(pale), contentAlignment = Alignment.Center) {
            Icon(icon, label, Modifier.size(20.dp), tint = if (pale) pine else paper)
        } else Text(label, Modifier.background(jadeFill, CircleShape).border(1.dp, brass, CircleShape)
            .padding(horizontal = 9.dp, vertical = 7.dp), color = paper, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

internal fun Modifier.mount(width: Dp = 4.dp) = shadow(3.dp).background(pine)
    .border(BorderStroke(1.dp, brass)).drawWithContent {
        drawContent()
        val unit = size.minDimension * 0.023f
        val line = Stroke(unit * 0.23f)
        repeat(4) { corner ->
            rotate(90f * corner) {
                drawRect(Color(0xFFFFDB83), Offset(unit * 0.28f, unit * 0.28f), Size(unit, unit), style = line)
                drawRect(Color(0xFFFFDB83), Offset(unit * 0.88f, unit * 0.88f), Size(unit, unit), style = line)
            }
        }
    }.padding(width).border(BorderStroke(0.6.dp, brass)).padding(0.7.dp)

@Composable
internal fun CatSeal(modifier: Modifier) {
    Canvas(modifier) {
        val u = size.minDimension / 24f
        drawRoundRect(cinnabar, cornerRadius = androidx.compose.ui.geometry.CornerRadius(2*u))
        val cat = Path().apply {
            moveTo(7*u, 4*u); lineTo(10*u, 6*u); lineTo(14*u, 6*u); lineTo(17*u, 4*u)
            lineTo(16*u, 10*u); quadraticTo(15*u, 12*u, 13*u, 12*u)
            quadraticTo(19*u, 20*u, 12*u, 20*u); lineTo(6*u, 20*u)
            quadraticTo(5*u, 15*u, 10*u, 12*u); lineTo(8*u, 10*u); close()
        }
        drawPath(cat, paper)
        drawArc(paper, 145f, -235f, false, Offset(13*u, 14*u), Size(7*u, 6*u), style = Stroke(1.2f*u))
    }
}

@Composable
internal fun Landscape(modifier: Modifier, portrait: Boolean = false) {
    AsyncImage(if (portrait) R.drawable.jade_pines else R.drawable.jade_river, null,
        modifier, contentScale = if (portrait) ContentScale.FillBounds else ContentScale.Crop,
        alignment = androidx.compose.ui.BiasAlignment(0f, 0.74f))
}

@Composable
internal fun JadeFootnote(modifier: Modifier) {
    Box(modifier) {
        Landscape(Modifier.matchParentSize())
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            0f to paper, 0.36f to Color.Transparent, 0.78f to Color.Transparent, 1f to paper
        )))
        CatSeal(Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 22.dp).size(21.dp))
    }
}

@Composable
internal fun JadeSection(title: String, loading: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 32.dp).padding(top = 19.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.weight(1f).height(0.7.dp).background(Brush.horizontalGradient(listOf(Color.Transparent, gold))))
        Text(title, style = MaterialTheme.typography.headlineSmall, color = pine, fontSize = 20.sp)
        if (loading) CircularProgressIndicator(Modifier.size(16.dp), color = pine, strokeWidth = 2.dp)
        Box(Modifier.weight(1f).height(0.7.dp).background(Brush.horizontalGradient(listOf(gold, Color.Transparent))))
    }
}

@Composable
internal fun JadeRadio(summary: String, loading: Boolean, hasQueue: Boolean, play: () -> Unit, refresh: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).border(BorderStroke(1.dp, brass))) {
        RiverPanel(Modifier.matchParentSize())
        Column(Modifier.fillMaxWidth().background(Brush.horizontalGradient(
            0f to paper, 0.4f to paper.copy(alpha = 0.86f), 0.84f to Color.Transparent)).padding(16.dp)) {
            Text("私人漫游 FM", style = MaterialTheme.typography.headlineSmall, color = pine)
            Text(summary, Modifier.fillMaxWidth(0.64f).padding(vertical = 6.dp), color = pine,
                style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row {
                if (loading && !hasQueue) CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp))
                else JadeKey(if (hasQueue) "开始漫游" else "生成电台", play, Icons.Rounded.PlayArrow)
                JadeKey("换一批", refresh, Icons.Rounded.Refresh, !loading, pale = true)
            }
        }
    }
}
