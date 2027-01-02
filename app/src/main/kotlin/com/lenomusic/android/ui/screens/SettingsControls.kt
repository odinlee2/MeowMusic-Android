package com.lenomusic.android.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lenomusic.android.ui.theme.*

@Composable
internal fun settingsShape() = RoundedCornerShape(with(LenoTheme.colors) {
    when {
        isTape -> 9.dp
        isJade || isDaylight -> 10.dp
        isClassic -> 11.dp
        else -> 16.dp
    }
})

@Composable
internal fun SettingsBar(title: String, back: () -> Unit) {
    val c = LenoTheme.colors
    if (c.usesBar) return ClassicBar(title, back, pinned = true)
    Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        IconButton(back, Modifier.align(Alignment.CenterStart)) {
            val key = if (c.isDaylight) Modifier.shadow(2.dp, CircleShape).background(c.surfaceCard)
                .border(.7.dp, c.glassBorder, CircleShape) else Modifier.background(c.accentText.copy(alpha = .09f), CircleShape)
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回", key.size(36.dp).padding(7.dp), c.accentText)
        }
        Text(title, Modifier.padding(horizontal = 52.dp), color = c.textPrimary, fontSize = 21.sp,
            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun SettingsSearch(query: String, change: (String) -> Unit) {
    val c = LenoTheme.colors
    val focus = LocalFocusManager.current
    val shape = if (c.isClassic || c.isJade) CircleShape else settingsShape()
    val bg = when {
        c.isJade -> c.surfaceCard.copy(alpha = .65f)
        c.isTape -> Color(0xFF081727)
        c.isClassic -> Color.White
        else -> c.chipContainer
    }
    BasicTextField(
        value = query, onValueChange = change, singleLine = true,
        modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().background(bg, shape)
            .border(.8.dp, if (c.isJade) gold else c.glassBorder, shape).heightIn(min = 48.dp),
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.textPrimary),
        cursorBrush = SolidColor(c.accentText),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() })
    ) { input ->
        Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Search, null, tint = c.accentText)
            Box(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 8.dp)) {
                if (query.isEmpty()) Text("搜索设置", color = c.textSecondary, style = MaterialTheme.typography.bodyLarge)
                input()
            }
            if (query.isNotEmpty()) IconButton({ change("") }) {
                Icon(Icons.Rounded.Close, "清除搜索", tint = c.textSecondary)
            }
        }
    }
}

@Composable
internal fun SettingsGroup(title: String, inset: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    val c = LenoTheme.colors
    val shape = settingsShape()
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        if (title.isNotEmpty()) Text(title,
            Modifier.padding(start = 4.dp, bottom = 7.dp).semantics { heading() },
            style = MaterialTheme.typography.titleMedium.letterpress(c.isClassic),
            fontWeight = FontWeight.Bold, color = if (c.isClassic) c.textSecondary else c.textPrimary)
        val layer = when {
            c.isClassic -> Modifier.background(Brush.verticalGradient(listOf(Color.White, Color(0xFFF1F3F6))))
            c.isDaylight -> Modifier.shadow(2.dp, shape).background(c.surfaceCard)
            c.isTape -> Modifier.background(Brush.verticalGradient(listOf(c.surfaceCard, Color(0xFF102237))))
            else -> Modifier.background(c.surfaceCard)
        }
        Column(Modifier.fillMaxWidth().musicGroup(c).clip(shape).then(layer)
            .padding(if (inset) 14.dp else 0.dp), content = content)
    }
}

@Composable
internal fun SettingsLink(
    title: String, icon: ImageVector, value: String = "", tile: Color = Color(0xFF427BCC),
    divider: Boolean = true, open: () -> Unit
) {
    val c = LenoTheme.colors
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = open)) {
        if (divider) HorizontalDivider(Modifier.padding(start = 56.dp), color = c.hairline)
        Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                if (c.isClassic) ClassicTile(icon, tile)
                else Icon(icon, null, Modifier.size(23.dp), tint = c.accentText)
            }
            Text(title, Modifier.weight(1f), color = c.textPrimary, style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold)
            if (value.isNotEmpty()) Text(value, Modifier.widthIn(max = 108.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = c.textSecondary, style = MaterialTheme.typography.bodyMedium)
            Icon(Icons.Rounded.ChevronRight, null, Modifier.size(18.dp), tint = c.textSecondary)
        }
    }
}

@Composable
internal fun SwitchRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val c = LenoTheme.colors
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onCheckedChange)
        .heightIn(min = 52.dp).padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = c.textPrimary)
            if (subtitle.isNotEmpty()) Text(subtitle, Modifier.padding(top = 3.dp),
                style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        }
        if (c.isClassic) ClassicSwitch(checked)
        else if (c.isJade || c.isTape || c.isDaylight) {
            val pos by animateFloatAsState(if (checked) 1f else 0f, label = "toggle")
            val shape = if (c.isTape) RoundedCornerShape(4.dp) else CircleShape
            val track = when {
                !checked -> SolidColor(if (c.isTape) c.surfaceCanvas else c.textSecondary.copy(alpha = .36f))
                c.isJade -> jadeFill
                c.isTape -> tapeAmber
                else -> SolidColor(c.accentFill)
            }
            Box(Modifier.size(50.dp, 28.dp).background(track, shape).border(.7.dp, c.glassBorder, shape).padding(2.dp)) {
                Box(Modifier.offset(x = 22.dp * pos).size(24.dp).shadow(2.dp, shape)
                    .background(if (c.isTape) classicMetal else Brush.verticalGradient(listOf(Color.White, Color(0xFFE9E0CF)))))
            }
        } else Switch(checked, null, colors = SwitchDefaults.colors(checkedTrackColor = c.accentFill))
    }
}
