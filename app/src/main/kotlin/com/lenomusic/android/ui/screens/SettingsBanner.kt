package com.lenomusic.android.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lenomusic.android.ui.theme.*

@Composable
internal fun SettingsBanner(value: String, openTheme: (() -> Unit)? = null) {
    val c = LenoTheme.colors
    val shape = settingsShape()
    val theme = openTheme != null
    val background = when {
        c.isClassic -> Brush.verticalGradient(listOf(Color.White, Color(0xFFCDD3DB), Color(0xFFEEF0F3)))
        c.isDaylight -> Brush.linearGradient(listOf(c.surfaceCard, c.chipContainer))
        c.isTape || c.isJade -> Brush.horizontalGradient(listOf(c.surfaceCard, c.surfaceCanvas))
        else -> Brush.linearGradient(listOf(c.surfaceCard, c.accentText.copy(alpha = .13f)))
    }
    Box(Modifier.padding(horizontal = 16.dp).fillMaxWidth().musicGroup(c).clip(shape)
        .background(background)
        .then(if (openTheme != null) Modifier.clickable(role = Role.Button, onClick = openTheme) else Modifier)
        .heightIn(min = if (theme) 108.dp else 94.dp), contentAlignment = Alignment.CenterStart) {
        when {
            c.isJade -> {
                RiverPanel(Modifier.matchParentSize(), JadeScene.Preview)
                Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                    0f to paper, .35f to paper.copy(alpha = .91f), .75f to Color.Transparent)))
                CatSeal(Modifier.align(Alignment.BottomEnd).padding(12.dp).size(17.dp))
            }
            c.isTape -> {
                Box(Modifier.matchParentSize().tapeMetal(dark = true))
                Box(Modifier.align(Alignment.CenterEnd).fillMaxWidth(.45f).padding(end = 15.dp),
                    contentAlignment = Alignment.CenterEnd) {
                    TapePreview(Modifier.widthIn(max = 128.dp).fillMaxWidth().shadow(4.dp, RoundedCornerShape(5.dp)))
                }
            }
            c.isDaylight -> {
                Box(Modifier.align(Alignment.CenterEnd).padding(end = 27.dp)) {
                    Spacer(Modifier.align(Alignment.TopCenter).width(2.dp).height(98.dp).background(Color(0xFFDAD1C5)))
                    DaylightPreview(Modifier.size(81.dp).shadow(5.dp, RoundedCornerShape(9.dp)))
                }
            }
            c.isClassic -> Vinyl(Modifier.align(Alignment.CenterEnd).padding(end = 16.dp))
            else -> {
                Canvas(Modifier.matchParentSize()) {
                    val w = size.width
                    val h = size.height
                    repeat(24) { index ->
                        val t = index / 23f
                        val ribbon = Path().apply {
                            moveTo(.26f*w, h)
                            cubicTo(.57f*w, (.75f-.96f*t)*h, .69f*w, (1.35f-.43f*t)*h, w, (.23f+.46f*t)*h)
                        }
                        drawPath(ribbon, c.accentText.copy(alpha = .085f), style = Stroke(1.15.dp.toPx()))
                    }
                }
                Icon(Icons.Rounded.MusicNote, null, Modifier.align(Alignment.CenterEnd)
                    .padding(end = 36.dp, bottom = 20.dp).size(44.dp), tint = c.accentText)
            }
        }
        Row(Modifier.fillMaxWidth(if (theme) .55f else .64f).padding(start = 18.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (theme) "当前主题" else "当前输出", color = c.textSecondary, style = MaterialTheme.typography.bodyMedium)
                Text(value, color = c.textPrimary, style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (theme) Icon(Icons.Rounded.ChevronRight, null, Modifier.padding(start = 4.dp), tint = c.textPrimary)
        }
    }
}

@Composable
private fun Vinyl(modifier: Modifier) {
    Box(modifier.size(124.dp, 84.dp), contentAlignment = Alignment.CenterStart) {
        Canvas(Modifier.size(80.dp)) {
            val r = size.minDimension / 2
            val black = Color(0xFF121214)
            val shine = Color(0xFF636368)
            drawCircle(Brush.sweepGradient(listOf(black, shine, black, black, shine, black)))
            repeat(14) { drawCircle(Color(0x38FFFFFF), r*(.39f + it*.043f), style = Stroke(.5f)) }
            drawCircle(Color(0xFFE9692E), r * .35f)
            drawCircle(Color.White, r * .045f)
        }
        val sleeve = RoundedCornerShape(5.dp)
        Box(Modifier.align(Alignment.CenterEnd).size(73.dp).shadow(5.dp, sleeve)
            .background(Brush.linearGradient(listOf(Color(0xFFFFB35D), Color(0xFFDA481D))))
            .border(2.dp, Color(0xFFFFECD6), sleeve), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.MusicNote, null, Modifier.size(46.dp), Color.White)
        }
    }
}
