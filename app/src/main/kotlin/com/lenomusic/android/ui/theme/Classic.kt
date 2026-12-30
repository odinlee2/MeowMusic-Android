package com.lenomusic.android.ui.theme

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp

// Hard highlight at the midpoint is the reflection on the upper half of the curved glass.
private fun glass(top: Long, middle: Long, lower: Long, bottom: Long) = Brush.verticalGradient(
    0f to Color(top), 0.49f to Color(middle), 0.5f to Color(lower), 1f to Color(bottom)
)

private val blueBar = glass(0xFFA7BBD3, 0xFF7F9ABB, 0xFF6C89AC, 0xFF526F92)
private val blueKey = glass(0xFF91ABCA, 0xFF6888AE, 0xFF4E709B, 0xFF425F84)
private val bluePressed = glass(0xFF274970, 0xFF416794, 0xFF3F6088, 0xFF5B7CA1)
private val blueSwitch = glass(0xFF1754A1, 0xFF2787F8, 0xFF1677ED, 0xFF61B0FF)
val classicTabGlass = glass(0xFF595B61, 0xFF303236, 0xFF111215, 0xFF020203)
val classicMetal = Brush.verticalGradient(
    listOf(Color.White, Color(0xFFE4E8ED), Color(0xFFC4CAD1), Color(0xFFA1ABB7))
)
private val edge = Color(0xFF8994A3)
private val gloss = Brush.verticalGradient(
    0f to Color.White.copy(alpha = 0.32f), 0.49f to Color.White.copy(alpha = 0.12f),
    0.5f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.08f)
)

fun Modifier.musicCanvas(colors: LenoExtendedColors): Modifier {
    if (!colors.isClassic) return background(colors.surfaceCanvas)
    return background(colors.surfaceCanvas).drawBehind {
        val pitch = 5.dp.toPx()
        var x = 0f
        while (x < size.width) {
            drawRect(Color(0x1425354D), Offset(x, 0f), Size(1.dp.toPx(), size.height))
            drawRect(Color(0x26FFFFFF), Offset(x + 1.dp.toPx(), 0f), Size(1.dp.toPx(), size.height))
            x += pitch
        }
    }
}

/** One physical pixel of white light below the ink on the pinstripe canvas. */
fun TextStyle.letterpress(classic: Boolean): TextStyle = if (!classic) this else
    copy(shadow = Shadow(Color(0xC4FFFFFF), Offset(0f, 1f), 0f))

fun Modifier.tableBevel(): Modifier {
    val shape = RoundedCornerShape(11.dp)
    return shadow(1.dp, shape).border(
        androidx.compose.foundation.BorderStroke(
            androidx.compose.ui.unit.Dp.Hairline,
            Brush.verticalGradient(listOf(Color(0xFF68778A), Color(0xFFA0ABBA), Color(0xFF8492A5)))
        ), shape
    ).drawBehind {
        val radius = 11.dp.toPx()
        drawRoundRect(Color(0xDFFFFFFF), topLeft = Offset(0f, 1f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius))
    }
}

fun Modifier.classicGroup(enabled: Boolean): Modifier = if (!enabled) this else
    shadow(1.dp, RoundedCornerShape(11.dp)).border(1.dp, edge, RoundedCornerShape(11.dp))

fun Modifier.classicCover(enabled: Boolean): Modifier {
    if (!enabled) return this
    val shape = RoundedCornerShape(4.dp)
    return shadow(4.dp, shape).background(classicMetal, shape).border(0.75.dp, edge, shape)
        .padding(3.dp).clip(RoundedCornerShape(2.dp)).drawWithContent {
            drawContent()
            drawRect(Brush.linearGradient(
                0f to Color.White.copy(alpha = 0.22f), 0.43f to Color.White.copy(alpha = 0.05f),
                0.432f to Color.Transparent, 1f to Color.Transparent
            ))
        }
}

fun Modifier.classicChrome(enabled: Boolean): Modifier = if (!enabled) this else
    shadow(3.dp, CircleShape).background(classicMetal, CircleShape)
        .border(1.dp, Color(0xFF777F89), CircleShape)

@Composable
fun ClassicBar(
    title: String,
    onBack: (() -> Unit)? = null,
    pinned: Boolean = false,
    leading: @Composable () -> Unit = {},
    trailing: @Composable () -> Unit = {}
) {
    Box(
        Modifier.fillMaxWidth().zIndex(if (pinned) 1f else 0f)
            .padding(bottom = if (pinned) 0.dp else 14.dp).shadow(if (pinned) 5.dp else 2.dp)
            .background(blueBar).drawBehind {
                drawRect(Color.White.copy(alpha = 0.48f), size = Size(size.width, 1.dp.toPx()))
                drawRect(Color(0xFF384D68), Offset(0f, size.height - 1.dp.toPx()), Size(size.width, 1.dp.toPx()))
            }.padding(horizontal = 6.dp).heightIn(min = 52.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.align(Alignment.CenterStart)) {
            if (onBack != null) ClassicKey("返回", onBack, Icons.AutoMirrored.Rounded.ArrowBack)
            else leading()
        }
        Text(title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleMedium.copy(
                fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold,
                shadow = Shadow(Color(0xA622344C), Offset(0f, -2f), 2f)
            ), modifier = Modifier.padding(horizontal = 64.dp, vertical = 8.dp))
        Box(Modifier.align(Alignment.CenterEnd)) { trailing() }
    }
}

@Composable
fun ClassicKey(label: String, onClick: () -> Unit, icon: ImageVector? = null, enabled: Boolean = true) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val shape = RoundedCornerShape(7.dp)
    Box(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
        .clickable(interactionSource = interactions, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(horizontal = 3.dp, vertical = 7.dp)
        .shadow(1.dp, shape).background(if (pressed) bluePressed else blueKey, shape)
        .border(1.dp, Color(0xFF3B5576), shape)
        .padding(horizontal = 9.dp, vertical = 6.dp), contentAlignment = Alignment.Center
    ) {
        val tint = Color.White.copy(alpha = if (enabled) 1f else 0.55f)
        if (icon != null) Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(21.dp))
        else Text(label, color = tint, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

@Composable
fun ClassicTile(icon: ImageVector, color: Color) {
    val shape = RoundedCornerShape(7.dp)
    Box(Modifier.size(32.dp).shadow(1.dp, shape).background(color).background(gloss)
        .border(0.7.dp, Color.Black.copy(alpha = 0.28f), shape), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(23.dp))
    }
}

@Composable
fun ClassicSwitch(checked: Boolean, label: String, onChange: (Boolean) -> Unit) {
    val position by animateFloatAsState(if (checked) 1f else 0f, label = "Switch")
    Box(Modifier.semantics { contentDescription = label }.toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
        .padding(vertical = 9.dp).size(68.dp, 30.dp).clip(CircleShape)
        .background(if (checked) blueSwitch else classicMetal)
        .border(1.dp, if (checked) Color(0xFF235994) else edge, CircleShape),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(if (checked) "开" else "关", fontWeight = FontWeight.Bold, fontSize = 13.sp,
            color = if (checked) Color.White else Color(0xFF40536B),
            modifier = Modifier.offset(x = if (checked) 14.dp else 41.dp))
        Box(Modifier.offset { IntOffset((38.dp * position).roundToPx(), 0) }.size(30.dp).classicChrome(true))
    }
}

@Composable
fun AppearancePicker(classic: Boolean, onChange: (Boolean) -> Unit) {
    val colors = LenoTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Text("界面风格", style = MaterialTheme.typography.labelLarge, color = colors.textSecondary,
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (retro in listOf(false, true)) {
                val active = classic == retro
                val shape = RoundedCornerShape(12.dp)
                Column(Modifier.weight(1f).clip(shape).background(colors.surfaceCard)
                    .border(if (active) 2.dp else 1.dp, if (active) colors.accentText else colors.hairline, shape)
                    .selectable(active, role = Role.RadioButton) { if (!active) onChange(retro) }
                    .padding(10.dp)) {
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                        .musicCanvas(if (retro) ClassicColors else if (androidx.compose.foundation.isSystemInDarkTheme()) DarkExtendedColors else LightExtendedColors)) {
                        Box(Modifier.fillMaxWidth().height(16.dp).then(if (retro) Modifier.background(blueBar) else Modifier),
                            contentAlignment = if (retro) Alignment.Center else Alignment.CenterStart) {
                            Box(Modifier.padding(horizontal = 8.dp).size(28.dp, 5.dp)
                                .background(if (retro) Color.White else Color(0xFF99999F), CircleShape))
                        }
                        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (retro) ClassicTile(Icons.Rounded.MusicNote, Color(0xFFEF7925))
                            else Box(Modifier.size(32.dp).background(Color(0xFFD62254), RoundedCornerShape(9.dp)),
                                contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.MusicNote, null, tint = Color.White)
                            }
                            Column(Modifier.padding(start = 8.dp)) {
                                Box(Modifier.fillMaxWidth(0.9f).height(4.dp).background(Color(0xFF8191A1), CircleShape))
                                Spacer(Modifier.height(5.dp))
                                Box(Modifier.fillMaxWidth(0.6f).height(4.dp).background(Color(0xFF98A7B7), CircleShape))
                            }
                        }
                    }
                    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (retro) "经典拟物" else "现代简约", style = MaterialTheme.typography.labelLarge,
                            color = colors.textPrimary, modifier = Modifier.weight(1f))
                        if (active) Icon(Icons.Rounded.CheckCircle, null, tint = colors.accentText, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}
