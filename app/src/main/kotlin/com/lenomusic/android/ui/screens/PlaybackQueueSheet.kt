package com.lenomusic.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import com.lenomusic.android.playback.PlaybackQueue
import com.lenomusic.android.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlaybackQueueSheet(
    order: PlaybackQueue,
    playing: Boolean,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Unit,
    onNext: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    onRemove: (Int) -> Unit,
    onKeepCurrent: () -> Unit
) {
    val colors = LenoTheme.colors
    val list = rememberLazyListState((order.current - 1).coerceAtLeast(0))
    val scope = rememberCoroutineScope()
    var confirmClear by remember { mutableStateOf(false) }
    var menu by remember(order) { mutableIntStateOf(-1) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surfaceCanvas
    ) {
        Column(Modifier.fillMaxWidth().musicCanvas(colors).padding(bottom = 16.dp)) {
            if (colors.usesBar) {
                ClassicBar("播放队列", pinned = true, leading = {
                    ClassicKey("收起队列", onDismiss, Icons.Rounded.Close)
                }, trailing = {
                    if (order.tracks.size > 1) ClassicKey("清空其余", { confirmClear = true }, Icons.Rounded.PlaylistRemove)
                })
            } else Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("播放队列", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall,
                    color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (order.tracks.size > 1) TextButton(onClick = { confirmClear = true }) {
                    Text("清空其余", color = colors.accentText)
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, "收起队列", tint = colors.textSecondary)
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${order.current + 1} / ${order.tracks.size}  ·  ${order.mode.label}",
                    Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton(enabled = order.currentTrack != null, onClick = {
                    scope.launch { list.scrollToItem(order.current.coerceAtLeast(0)) }
                }) {
                    Icon(Icons.Rounded.MyLocation, null, Modifier.size(16.dp), tint = colors.accentText)
                    Text("  定位当前", color = colors.accentText, maxLines = 1)
                }
            }
            LazyColumn(
                state = list,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(max = 460.dp).musicGroup(colors)
                    .clip(RoundedCornerShape(12.dp)).background(colors.surfaceCard)
            ) {
                itemsIndexed(order.tracks) { index, track ->
                    val current = index == order.current
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .background(if (current) colors.accentText.copy(alpha = 0.12f) else colors.surfaceCard)
                            .clickable { onSelect(index) }
                            .padding(start = 12.dp, end = 4.dp, top = 9.dp, bottom = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.size(44.dp).musicCover(colors)
                            .clip(RoundedCornerShape(5.dp)).background(colors.chipContainer),
                            contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.MusicNote, null, tint = colors.textSecondary)
                            if (track.coverUrl.isNotBlank()) AsyncImage(
                                model = track.coverUrl, contentDescription = null,
                                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop
                            )
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                            Text(track.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleMedium,
                                color = if (current) colors.accentText else colors.textPrimary)
                            Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                        }
                        if (current) {
                            Icon(if (playing) Icons.Rounded.Equalizer else Icons.Rounded.Pause,
                                if (playing) "正在播放" else "当前曲目",
                                modifier = Modifier.padding(horizontal = 12.dp), tint = colors.accentText)
                        } else {
                            if (index == order.next) Text("下一首", style = MaterialTheme.typography.labelSmall,
                                color = colors.accentText)
                            Box {
                                IconButton(onClick = { menu = index }) {
                                    Icon(Icons.Rounded.MoreHoriz, "管理《${track.name}》", tint = colors.textSecondary)
                                }
                                DropdownMenu(expanded = menu == index, onDismissRequest = { menu = -1 }) {
                                    if (order.next != index) DropdownMenuItem(
                                        text = { Text("下一首播放") },
                                        leadingIcon = { Icon(Icons.Rounded.SkipNext, null) },
                                        onClick = { menu = -1; onNext(index) })
                                    if (index > 0) DropdownMenuItem(
                                        text = { Text("上移") },
                                        leadingIcon = { Icon(Icons.Rounded.KeyboardArrowUp, null) },
                                        onClick = { menu = -1; onMove(index, -1) })
                                    if (index < order.tracks.lastIndex) DropdownMenuItem(
                                        text = { Text("下移") },
                                        leadingIcon = { Icon(Icons.Rounded.KeyboardArrowDown, null) },
                                        onClick = { menu = -1; onMove(index, 1) })
                                    DropdownMenuItem(
                                        text = { Text("移出队列", color = colors.signalDanger) },
                                        leadingIcon = { Icon(Icons.Rounded.RemoveCircleOutline, null, tint = colors.signalDanger) },
                                        onClick = { menu = -1; onRemove(index) })
                                }
                            }
                        }
                    }
                    if (index < order.tracks.lastIndex) HorizontalDivider(
                        Modifier.padding(start = 66.dp), color = colors.hairline)
                }
            }
            if (colors.isJade) JadeFootnote(Modifier.fillMaxWidth().height(104.dp))
        }
    }
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        containerColor = colors.surfaceCard,
        title = { Text("只保留当前歌曲？") },
        text = { Text("其余歌曲将移出播放队列，曲库文件会保留。") },
        confirmButton = { TextButton(onClick = { confirmClear = false; onKeepCurrent() }) { Text("只保留当前", color = colors.signalDanger) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消", color = colors.accentText) } }
    )
}
