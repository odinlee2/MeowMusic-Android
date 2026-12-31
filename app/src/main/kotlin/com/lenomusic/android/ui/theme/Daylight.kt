package com.lenomusic.android.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal fun daylightColors(dark: Boolean) = if (dark) DarkExtendedColors.copy(
    surfaceCanvas = Color(0xFF211D19), surfaceCard = Color(0xFF302A24), surfaceElevated = Color(0xFF413832),
    glassFill = Color(0xF0312B26), glassBorder = Color(0x48EAD6BA), hairline = Color(0x35E4D4C4),
    textPrimary = Color(0xFFFFF4DE), textSecondary = Color(0xFFD2C1AB), chipContainer = Color(0xFF4B3B32),
    accentText = Color(0xFFFFAB99), accentFill = Color(0xFFA33637), isDaylight = true
) else LightExtendedColors.copy(
    surfaceCanvas = Color(0xFFF1EDE6), surfaceCard = Color(0xFFFCFAF6), surfaceElevated = Color(0xFFF7F3EC),
    glassFill = Color(0xF0FFFDF9), glassBorder = Color(0x48685339), hairline = Color(0x33594B40),
    textPrimary = Color(0xFF363431), textSecondary = Color(0xFF69625A), chipContainer = Color(0xFFE8E0D6),
    accentText = Color(0xFF8B252D), accentFill = Color(0xFF922532), isDaylight = true
)

internal fun DrawScope.cdSilver() {
    val r = size.minDimension / 2
    drawCircle(Brush.sweepGradient(listOf(
        Color(0xFF958E8B), Color(0xFFC3BFC0), Color(0xFFF8F4F1), Color(0xFFA19891),
        Color(0xFFDAD7D4), Color(0xFFFAF8F3), Color(0xFFC3BAB2), Color(0xFF938F8B),
        Color(0xFFD9D5D2), Color(0xFFFFFDF7), Color(0xFFA19C98), Color(0xFF958E8B)
    )))
    for (angle in listOf(0f, 180f)) rotate(angle) {
        drawCircle(Brush.sweepGradient(
            0f to Color.Transparent, .049f to Color(0x55CFB5FF), .066f to Color(0x7A9FCFFF),
            .08f to Color(0x6294FFED), .096f to Color(0x76FFE68D), .109f to Color(0x63FFA6B9),
            .144f to Color.Transparent, .36f to Color.Transparent, .39f to Color(0x4AE58FFC),
            .406f to Color(0x55A8CAFE), .424f to Color(0x50A8FAD0), .44f to Color(0x60FFDC90),
            .463f to Color.Transparent, 1f to Color.Transparent
        ))
    }
    if (r > 100) for (i in 1..128) {
        drawCircle(if (i % 3 == 0) Color(0x13FFFFFF) else Color(0x08000000),
            r * (.31f + i * .0052f), style = Stroke(r * .0019f))
    }
    drawCircle(Color(0xA0FFFFFF), .99f * r, style = Stroke(.009f * r))
    drawCircle(Color(0x90433832), .978f * r, style = Stroke(.004f * r))
    drawCircle(Color(0x55FFFFFF), .32f * r, style = Stroke(.008f * r))
}

internal fun DrawScope.cdHub() {
    val r = size.minDimension / 2
    drawCircle(Brush.linearGradient(listOf(Color(0xFF776F66), Color.White, Color(0xFF84776C))), r * .303f)
    drawCircle(Brush.linearGradient(listOf(Color(0xFFBCB1A7), Color(0xFFF8F4EA))), r * .292f)
    drawCircle(Color(0x90FFFFFF), r * .252f, style = Stroke(r * .005f))
    drawCircle(Color(0x60504639), r * .142f, center + Offset(.006f*r, .011f*r))
    drawCircle(Brush.linearGradient(listOf(Color.White, Color(0xFFD2C6B9))), r * .135f)
    drawCircle(Color(0xAFFFFFFF), r * .13f, style = Stroke(r * .008f))
}

internal fun DrawScope.cdCase() {
    val d = size.width
    val round = CornerRadius(.105f * d)
    drawRoundRect(Brush.linearGradient(listOf(Color.White, Color(0xFFBDAF9D), Color(0xFF998C7F))), cornerRadius = round)
    drawRoundRect(Brush.linearGradient(listOf(Color(0xFFFFFDF6), Color(0xFFE4DACD))),
        size = Size(.987f*d, .983f*d), cornerRadius = round)
    drawRoundRect(Color(0xBAFFFFFF), Offset(d*.004f,d*.004f), Size(d*.977f,d*.973f), round, Stroke(d*.004f))
    val pitch = d / (if (d > 250) 48 else 24)
    val hole = pitch * .173f
    val n = (d / pitch).toInt()
    for (i in 1 until n-1) for (j in 1 until n-1) {
        val p = Offset((i+.17f)*pitch, (j+.1f)*pitch)
        if ((p-center).getDistanceSquared() < d*d*.162f ||
            (p.x > d*.845f && p.y > d*.845f)) continue
        val corner = Offset((kotlin.math.abs(p.x - d*.493f) - .385f*d).coerceAtLeast(0f),
            (kotlin.math.abs(p.y - d*.491f) - .385f*d).coerceAtLeast(0f))
        if (corner.getDistance() > .083f*d) continue
        drawCircle(Color.White, hole*1.12f, p+Offset(0f,hole*.44f))
        drawCircle(Color(0xFF8D8376), hole, p)
        drawCircle(Color(0xFF504740), hole*.70f, p-Offset(0f,hole*.14f))
    }
    drawCircle(Brush.linearGradient(listOf(Color(0xFF736860), Color(0xFFFFFCF6))), .398f*d)
    drawCircle(Brush.radialGradient(.85f to Color(0xFFDDCFC1), 1f to Color(0xFF332C27), radius = .39f*d), .39f*d)
    drawCircle(Color(0xFF67312B), .011f*d, Offset(d*.9f, d*.9f))
}

@Composable
internal fun DaylightPreview(modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) { cdCase() }
        Canvas(Modifier.fillMaxSize(.756f)) { cdSilver(); cdHub() }
    }
}

@Composable
internal fun DaylightRadio(summary: String, loading: Boolean, hasQueue: Boolean, play: () -> Unit, refresh: () -> Unit) {
    val c = LenoTheme.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).background(c.surfaceCard, RoundedCornerShape(10.dp))
        .musicGroup(c).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("私人漫游 FM", style = MaterialTheme.typography.titleLarge, color = c.textPrimary)
            Text(summary, Modifier.padding(vertical = 9.dp), color = c.textSecondary,
                style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(play, enabled = hasQueue || !loading, shape = RoundedCornerShape(5.dp)) {
                    Text(if (hasQueue) "开始漫游" else if (loading) "匹配中" else "生成电台")
                }
                IconButton(refresh, enabled = !loading) { Icon(Icons.Rounded.Refresh, "换一批", tint = c.accentText) }
            }
        }
        DaylightPreview(Modifier.fillMaxWidth(.29f).aspectRatio(1f))
    }
}
