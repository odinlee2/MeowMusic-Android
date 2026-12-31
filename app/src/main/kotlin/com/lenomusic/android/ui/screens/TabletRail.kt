package com.lenomusic.android.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lenomusic.android.ui.state.RootTab
import com.lenomusic.android.ui.theme.*

internal enum class Workspace { Phone, Rail, Dual }

// Reserve room for the navigation rail, a useful browser and at least 360dp of player controls.
internal fun workspaceFor(width: Int, height: Int) = when {
    width < 600 || height < 560 -> Workspace.Phone
    width >= 920 && width > height -> Workspace.Dual
    else -> Workspace.Rail
}

internal fun albumColumns(width: Int) = ((width - 20) / 172).coerceIn(2, 6)
internal val LocalAlbumColumns = compositionLocalOf { 2 }

@Composable
internal fun TabletRail(
    active: RootTab, downloads: Int, select: (RootTab) -> Unit,
    wall: (() -> Unit)?, togglePane: (() -> Unit)?, expanded: Boolean, settings: () -> Unit
) {
    val colors = LenoTheme.colors
    val background = when {
        colors.isTape -> Modifier.tapeMetal(dark = true)
        colors.isJade -> Modifier.silk()
        colors.isClassic -> Modifier.background(classicMetal)
        else -> Modifier.background(colors.surfaceCard)
    }
    Column(Modifier.width(88.dp).fillMaxHeight().then(background).verticalScroll(rememberScrollState())
        .padding(horizontal = 8.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        if (colors.isJade) CatSeal(Modifier.size(36.dp))
        else Row(Modifier.height(36.dp), horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically) {
            for (height in listOf(10, 19, 30, 16, 23, 9)) {
                Spacer(Modifier.size(4.dp, height.dp).background(colors.accentText, RoundedCornerShape(2.dp)))
            }
        }
        Spacer(Modifier.height(16.dp))
        Column(Modifier.selectableGroup()) {
            RootTab.entries.forEach { tab ->
                RailKey(tab.label, { select(tab) }, active == tab) { TabIconWithBadge(tab, downloads) }
            }
        }
        if (wall != null || togglePane != null) HorizontalDivider(Modifier.padding(12.dp), color = colors.hairline)
        if (wall != null) RailKey("封面墙", wall) { Icon(Icons.Rounded.ViewCarousel, null) }
        if (togglePane != null) RailKey(if (expanded) "收起播放" else "展开播放", togglePane) {
            Icon(if (expanded) Icons.Rounded.ChevronRight else Icons.Rounded.ChevronLeft, null)
        }
        RailKey("设置", settings) { Icon(Icons.Rounded.Settings, null) }
    }
}

@Composable
private fun RailKey(label: String, click: () -> Unit, selected: Boolean? = null, icon: @Composable () -> Unit) {
    val colors = LenoTheme.colors
    val active = selected == true
    val tint = if (active) colors.accentText else colors.textSecondary
    val shape = RoundedCornerShape(if (colors.isTape) 5.dp else 14.dp)
    val action = if (selected == null) Modifier.clickable(role = Role.Button, onClick = click)
        else Modifier.selectable(selected, role = Role.Tab, onClick = click)
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(shape)
        .background(if (active) tint.copy(alpha = .13f) else Color.Transparent)
        .then(action).heightIn(min = 60.dp).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        CompositionLocalProvider(LocalContentColor provides tint) { icon() }
        Spacer(Modifier.height(4.dp))
        Text(label, color = tint, style = MaterialTheme.typography.labelMedium,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
    }
}

// Keep albums without embedded artwork visually distinct in the larger grid.
@Composable
internal fun TabletSleeve(title: String) {
    val seed = title.hashCode()
    val tones = remember(seed) {
        val hue = Math.floorMod(seed, 360).toFloat()
        listOf(Color.hsv(hue, .46f, .34f), Color.hsv((hue + 35) % 360, .56f, .85f))
    }
    Canvas(Modifier.fillMaxSize()) {
        val side = size.minDimension
        drawRect(Brush.linearGradient(tones))
        rotate((seed % 45).toFloat()) {
            for (i in -12..12) {
                val y = center.y + side * .042f * i
                drawLine(Color.White.copy(alpha = .17f), Offset(-side, y), Offset(side * 2, y), side * .006f)
            }
        }
        drawCircle(Color(0xEE101117), side * .36f)
        for (i in 0..11) drawCircle(Color(0x24FFFFFF), side * (.155f + i * .017f), style = Stroke(side * .002f))
        drawCircle(tones.last(), side * .13f)
        drawCircle(Color(0xFFFCEBCC), side * .08f, style = Stroke(side * .006f))
        drawCircle(Color(0xFF101117), side * .02f)
    }
}
