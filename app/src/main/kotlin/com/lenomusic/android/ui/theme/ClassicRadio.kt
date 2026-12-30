package com.lenomusic.android.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.sin

private val walnut = Brush.verticalGradient(
    listOf(Color(0xFFAC6843), Color(0xFF753B20), Color(0xFF965532), Color(0xFF582D1E))
)

@Composable
fun ClassicRadio(summary: String, loading: Boolean, hasQueue: Boolean, onPlay: () -> Unit, onRefresh: () -> Unit) {
    val frame = RoundedCornerShape(13.dp)
    val inset = RoundedCornerShape(6.dp)
    val amber = Color(0xFFFFDD88)
    val ink = Color(0xFF262A30)
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)
        .shadow(5.dp, frame).background(walnut).border(1.dp, Color(0xFF512C1C), frame)
        .drawWithCache {
            val grain = Path()
            for (i in 1..74) {
                val y = size.height * i / 75
                grain.moveTo(0f, y)
                val bend = 10.dp.toPx() * sin(i * 0.32f)
                grain.cubicTo(size.width * 0.45f, y + bend, size.width * 0.72f, y - bend, size.width, y)
            }
            onDrawBehind { drawPath(grain, Color(0x21FFCA87), style = Stroke(0.6.dp.toPx())) }
        }.padding(13.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Column(Modifier.fillMaxWidth().border(1.dp, Color(0xFFDC9861), inset).padding(1.dp)
                .clip(inset).background(Brush.verticalGradient(listOf(
                    Color(0xFF140F0B), Color(0xFF49341F), Color(0xFF201A15)
                ))).padding(horizontal = 12.dp, vertical = 10.dp)) {
                Text("私人漫游 FM", color = amber, style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Canvas(Modifier.fillMaxWidth().height(20.dp)) {
                    for (i in 0..40) {
                        val x = i * size.width / 40f
                        val height = if (i % 5 == 0) 0.76f else 0.37f
                        drawLine(amber, Offset(x, size.height), Offset(x, size.height * (1f - height)), 0.85.dp.toPx())
                    }
                    drawRect(Color(0xFFFF653D), Offset(size.width * 0.64f, 0f), Size(2.dp.toPx(), size.height))
                }
                Spacer(Modifier.height(6.dp))
                Text(summary, color = Color(0xFFFCE5BC), style = MaterialTheme.typography.labelSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(onClick = onPlay, enabled = hasQueue || !loading, shape = inset,
                    color = Color.Transparent, modifier = Modifier.weight(1f).shadow(3.dp, inset)) {
                    Row(Modifier.background(classicMetal).border(1.dp, Color(0xFF5C5046), inset)
                        .heightIn(min = 46.dp).padding(horizontal = 4.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        if (loading && !hasQueue) CircularProgressIndicator(Modifier.size(16.dp), color = ink, strokeWidth = 2.dp)
                        else Icon(Icons.Rounded.PlayArrow, null, tint = ink, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(3.dp))
                        Text(if (hasQueue) "开始漫游" else if (loading) "匹配中" else "生成电台",
                            color = ink, style = MaterialTheme.typography.labelLarge)
                    }
                }
                if (hasQueue) IconButton(onClick = onRefresh, enabled = !loading,
                    modifier = Modifier.size(48.dp).classicChrome(true)) {
                    if (loading) CircularProgressIndicator(Modifier.size(18.dp), color = ink, strokeWidth = 2.dp)
                    else Icon(Icons.Rounded.Refresh, "换一批", tint = ink)
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Canvas(Modifier.widthIn(max = 350.dp).fillMaxWidth(0.32f).aspectRatio(1f)
            .shadow(3.dp, CircleShape).background(classicMetal).padding(4.dp)
            .clip(CircleShape).background(Color(0xFF343538)).border(2.dp, Color(0xFF171719), CircleShape)) {
            val pitch = 4.dp.toPx()
            val count = (size.width / pitch).toInt()
            for (row in 0..count) {
                for (col in 0..count) {
                    val pt = Offset((col + (row % 2) * 0.5f) * pitch, row * pitch)
                    drawCircle(Color(0xFF636160), pitch * 0.34f, pt + Offset(0f, 0.55.dp.toPx()))
                    drawCircle(Color(0xFF101114), pitch * 0.34f, pt)
                }
            }
            drawCircle(Brush.radialGradient(listOf(Color.Transparent, Color(0x66000000)), radius = size.width / 2))
        }
    }
}
