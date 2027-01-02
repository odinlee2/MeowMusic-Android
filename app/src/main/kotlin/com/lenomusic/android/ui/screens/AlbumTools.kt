package com.lenomusic.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lenomusic.android.ui.state.AppViewModel
import com.lenomusic.android.ui.theme.*
import com.lenomusic.engine.model.*
import kotlinx.coroutines.launch

@Composable
internal fun AlbumTools(album: AlbumGroup, vm: AppViewModel) {
    val colors = LenoTheme.colors
    val locked = album.tracks.any { it.manualRank > 0 }
    var rows by remember(album.key) { mutableStateOf(emptyList<SongTrack>()) }
    var checking by remember(album.key) { mutableStateOf(false) }
    var failure by remember(album.key) { mutableStateOf("") }
    var reference by remember(album.key) { mutableStateOf<SourceId?>(null) }
    var choosing by remember { mutableStateOf(false) }
    var revision by remember(album.key) { mutableIntStateOf(0) }
    var dialog by rememberSaveable(album.key) { mutableStateOf("") }
    val filling = album.key in vm.fillingAlbums.collectAsStateWithLifecycle().value
    LaunchedEffect(album.key, album.tracks.size, revision) {
        checking = true
        try {
            val result = vm.inspectAlbum(album.tracks, revision > 0, reference)
            failure = if (result != null) "" else if (reference == SourceId.ASSISTANT) "未找到匹配专辑，请检查聚合曲库连接及账号" else "未取得可靠曲目表，保留原有顺序"
            if (result != null) rows = result.catalog
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (e: com.lenomusic.engine.sources.CatalogFailure) {
            failure = if (e.status == 503 || e.status == 429) "目录服务繁忙，请稍后重试或更换目录" else "目录请求失败 · HTTP " + e.status
        } catch (e: com.lenomusic.engine.sources.AssistantFailure) {
            failure = "聚合曲库请求失败 · HTTP " + e.status
        } catch (_: Exception) {
            failure = "核对失败，请检查网络或更换目录"
        } finally {
            checking = false
        }
    }
    val report = remember(album.tracks, rows) { AlbumCatalog.trusted(album.tracks, rows) }
    val year = album.tracks.firstOrNull { it.releaseYear in 1900..2100 }?.releaseYear ?: report?.year ?: 0
    val discs = album.tracks.maxOf { it.discNumber }.coerceAtLeast(report?.catalog?.maxOfOrNull { it.discNumber } ?: 0)
    Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).musicGroup(colors),
        shape = RoundedCornerShape(12.dp), color = colors.surfaceCard) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(when {
                        report != null -> "已收录 ${report.found} / ${report.catalog.size} 首  ·  ${report.percent}%"
                        checking -> "正在核对曲目表…"
                        else -> "暂无可靠曲目表"
                    }, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                    Text(buildList {
                        if (year > 0) add("${year} 年")
                        if (discs > 1) add("${discs} 碟")
                        report?.catalog?.firstOrNull()?.let { add(it.source.displayName) }
                        add(if (locked) "曲序已锁定" else "自动曲序")
                    }.joinToString("  ·  "), color = colors.textSecondary, style = MaterialTheme.typography.labelMedium)
                }
                if (checking) CircularProgressIndicator(Modifier.padding(12.dp).size(22.dp),
                    color = colors.accentText, strokeWidth = 2.dp)
                else Box {
                    IconButton(onClick = { choosing = true }) { Icon(Icons.Rounded.MoreVert, "选择专辑核对目录") }
                    DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                        SourceId.catalogs.forEach { source ->
                            DropdownMenuItem(text = { Text("用" + source.displayName + "核对") }, onClick = {
                                choosing = false
                                reference = source
                                revision++
                            })
                        }
                    }
                }
                if (!checking) IconButton(onClick = { reference = null; revision++ }) {
                    Icon(Icons.Rounded.Refresh, "重新核对曲目表", tint = colors.accentText)
                }
            }
            if (report != null) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = { report.found.toFloat() / report.catalog.size },
                    modifier = Modifier.fillMaxWidth(), color = colors.accentText, trackColor = colors.chipContainer)
                if (report.uncertain.isNotEmpty()) Text("另有 ${report.uncertain.size} 首待核对，已排除在补全之外",
                    Modifier.padding(top = 6.dp), color = colors.textSecondary, style = MaterialTheme.typography.labelSmall)
            }
            if (!checking && failure.isNotEmpty() && revision > 0) Text(failure, color = colors.textSecondary)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (album.tracks.size > 1 || locked) TextButton(onClick = { dialog = "edit" }) {
                    Icon(if (locked) Icons.Rounded.Lock else Icons.Rounded.Reorder, null,
                        Modifier.size(17.dp), tint = colors.accentText)
                    Text("  调整曲序", color = colors.accentText)
                }
                Spacer(Modifier.weight(1f))
                if (report != null) TextButton(enabled = !filling && !checking, onClick = { dialog = "check" }) {
                    Text(when {
                        filling -> "匹配中…"
                        report.catalog.first().source.catalogOnly -> "查看曲目表"
                        report.missing.isNotEmpty() -> "补全 ${report.missing.size} 首"
                        else -> "查看曲目表"
                    }, color = colors.accentText)
                }
            }
        }
    }
    if (dialog == "edit") OrderEditor(album, locked, { dialog = "" }) { order ->
        dialog = ""
        vm.lockAlbum(album.key, order)
    }
    if (dialog == "check" && report != null) CatalogDialog(report, { dialog = "" }) { selection ->
        dialog = ""
        vm.fillAlbum(album.key, selection)
    }
}

@Composable
private fun CatalogDialog(report: AlbumReport, close: () -> Unit, download: (List<SongTrack>) -> Unit) {
    val colors = LenoTheme.colors
    val reference = report.catalog.first().source.catalogOnly
    var selection by remember(report) { mutableStateOf(report.missing.toSet()) }
    AlertDialog(onDismissRequest = close, containerColor = colors.surfaceCard,
        title = { Text("核对专辑曲目") },
        text = {
            Column {
                Text(if (reference) "此目录仅用于核对曲序及缺曲。" else "只下载勾选的缺曲。待核对的曲目不会下载。", style = MaterialTheme.typography.bodyMedium)
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    itemsIndexed(report.catalog) { _, row ->
                        val missing = row in report.missing
                        val checked = row in selection
                        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                            .clickable(enabled = missing && !reference, role = Role.Checkbox) {
                                selection = if (checked) selection - row else selection + row
                            }, verticalAlignment = Alignment.CenterVertically) {
                            Text(AlbumOrder.label(row), style = MaterialTheme.typography.labelMedium,
                                color = colors.textSecondary)
                            Text(row.name, Modifier.weight(1f).padding(horizontal = 8.dp), maxLines = 2,
                                overflow = TextOverflow.Ellipsis)
                            when {
                                missing && reference -> Text("缺曲", style = MaterialTheme.typography.labelSmall)
                                missing -> Checkbox(checked, onCheckedChange = null)
                                row in report.uncertain -> Text("待核对", style = MaterialTheme.typography.labelSmall)
                                else -> Icon(Icons.Rounded.Check, "已收录", tint = colors.signalSuccess)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (!reference && report.missing.isNotEmpty()) Button(enabled = selection.isNotEmpty(),
                onClick = { download(report.missing.filter { it in selection }) }) { Text("下载 ${selection.size} 首") }
            else TextButton(onClick = close) { Text("完成", color = colors.accentText) }
        },
        dismissButton = { if (!reference && report.missing.isNotEmpty()) TextButton(onClick = close) { Text("取消", color = colors.accentText) } })
}

@Composable
private fun OrderEditor(album: AlbumGroup, locked: Boolean, close: () -> Unit, save: (List<SongTrack>?) -> Unit) {
    val colors = LenoTheme.colors
    val tracks = remember(album.key, album.tracks.map { it.localPath }.toSet()) {
        album.tracks.toMutableStateList()
    }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var moving by remember { mutableStateOf<String?>(null) }
    fun move(track: SongTrack, delta: Int) {
        val from = tracks.indexOf(track)
        val to = from + delta
        if (from < 0 || to !in tracks.indices) return
        tracks.add(to, tracks.removeAt(from))
        val visible = list.layoutInfo.visibleItemsInfo
        if (visible.isNotEmpty() && (to <= visible.first().index || to >= visible.last().index)) {
            scope.launch { list.scrollToItem((to - 2).coerceAtLeast(0)) }
        }
    }
    AlertDialog(onDismissRequest = close, containerColor = colors.surfaceCard,
        title = { Text("调整曲序") },
        text = {
            Column {
                Text("拖动左侧手柄或点箭头微调。锁定后新歌排在末尾，不改动音频文件。",
                    style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                if (locked) TextButton(onClick = { save(null) }) { Text("恢复自动曲序", color = colors.accentText) }
                LazyColumn(Modifier.weight(1f, fill = false), state = list) {
                    itemsIndexed(tracks, key = { _, t -> t.localPath }) { index, track ->
                        Row(Modifier.fillMaxWidth().height(56.dp)
                            .background(if (moving == track.localPath) colors.chipContainer else colors.surfaceCard),
                            verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(40.dp, 52.dp).pointerInput(track.localPath) {
                                var offset = 0f
                                detectDragGestures(
                                    onDragStart = { offset = 0f; moving = track.localPath },
                                    onDragEnd = { moving = null }, onDragCancel = { moving = null }
                                ) { change, amount ->
                                    change.consume()
                                    offset += amount.y
                                    val steps = (offset / 56.dp.toPx()).toInt()
                                    if (steps != 0) {
                                        offset -= steps * 56.dp.toPx()
                                        move(track, steps)
                                    }
                                }
                            }, contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.DragHandle, "拖动排序", tint = colors.textSecondary)
                            }
                            Text("${index + 1}  ${track.name}", Modifier.weight(1f), maxLines = 2,
                                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                            IconButton(onClick = { move(track, -1) }, enabled = index > 0) {
                                Icon(Icons.Rounded.KeyboardArrowUp, "上移")
                            }
                            IconButton(onClick = { move(track, 1) }, enabled = index < tracks.lastIndex) {
                                Icon(Icons.Rounded.KeyboardArrowDown, "下移")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { Button(onClick = { save(tracks.toList()) }) { Text("保存并锁定") } },
        dismissButton = { TextButton(onClick = close) { Text("取消", color = colors.accentText) } })
}
