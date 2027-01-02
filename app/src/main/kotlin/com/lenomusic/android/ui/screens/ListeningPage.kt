package com.lenomusic.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.lenomusic.android.data.PersonalList
import com.lenomusic.android.data.RecentPlay
import com.lenomusic.android.data.listKey
import com.lenomusic.android.ui.state.AppViewModel
import com.lenomusic.android.ui.state.LibraryRoute
import com.lenomusic.android.ui.theme.*
import com.lenomusic.engine.model.SongTrack
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
private fun NameDialog(lists: List<PersonalList>, editing: PersonalList?, dismiss: () -> Unit, save: (String) -> Unit) {
    var name by remember { mutableStateOf(editing?.name.orEmpty()) }
    val duplicate = lists.any { it.id != editing?.id && it.name.equals(name.trim(), true) }
    AlertDialog(onDismissRequest = dismiss, title = { Text(if (editing == null) "新建歌单" else "重命名歌单") },
        text = {
            OutlinedTextField(name, { if (it.length <= 48) name = it }, label = { Text("歌单名称") },
                singleLine = true, isError = duplicate, supportingText = {
                    Text(if (duplicate) "已有同名歌单" else "${name.length} / 48")
                })
        },
        confirmButton = {
            TextButton(onClick = { save(name.trim()); dismiss() }, enabled = name.isNotBlank() && !duplicate) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } })
}

@Composable
internal fun ChoosePersonalList(vm: AppViewModel, tracks: List<SongTrack>, dismiss: () -> Unit) {
    val lists by vm.personalLists.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    if (creating || lists.isEmpty()) {
        NameDialog(lists, null, dismiss) { vm.namePersonalList(null, it, tracks) }
        return
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text("添加到歌单") },
        text = {
            LazyColumn(Modifier.heightIn(max = 340.dp)) {
                items(lists, key = { it.id }) { list ->
                    val keys = remember(list) { list.tracks.mapTo(hashSetOf()) { it.listKey } }
                    val exists = tracks.all { it.listKey in keys }
                    ListItem(
                        headlineContent = { Text(list.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        trailingContent = { Text(if (exists) "已添加" else "${list.tracks.size} 首") },
                        modifier = Modifier.clickable(enabled = !exists) {
                            vm.addToPersonalList(list.id, tracks)
                            dismiss()
                        }
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { creating = true }) { Text("新建歌单") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } })
}

@Composable
internal fun OfflineLabel(count: Int, all: Boolean) {
    if (count > 0) Text(if (all) "可离线" else "$count 首可离线",
        color = LenoTheme.colors.signalSuccess, style = MaterialTheme.typography.labelSmall)
}

internal fun LazyListScope.personalListRows(vm: AppViewModel, lists: List<PersonalList>, local: List<SongTrack>) {
    val paths = local.mapTo(hashSetOf()) { it.localPath }
    item {
        val colors = LenoTheme.colors
        var creating by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("我的歌单", modifier = Modifier.weight(1f), color = colors.textPrimary,
                style = MaterialTheme.typography.titleLarge.letterpress(colors.isClassic))
            TextButton(onClick = { creating = true }) {
                Icon(Icons.Rounded.Add, null)
                Text("新建歌单")
            }
        }
        if (creating) NameDialog(lists, null, { creating = false }) { vm.namePersonalList(null, it) }
    }
    items(lists, key = { "personal/" + it.id }) { list ->
        val colors = LenoTheme.colors
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).musicGroup(colors)
            .clip(RoundedCornerShape(11.dp)).background(colors.surfaceCard)
            .clickable { vm.navigateLibrary(LibraryRoute.Personal(list.id)) }.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            PlaylistArtwork(list.tracks.firstOrNull()?.coverUrl.orEmpty())
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(list.name, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val count = list.tracks.count { it.localPath.isNotBlank() && it.localPath in paths }
                    Text(list.tracks.size.toString() + " 首", color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
                    OfflineLabel(count, count == list.tracks.size)
                }
            }
            Icon(Icons.Rounded.ChevronRight, null, tint = colors.textSecondary)
        }
    }
}

@Composable
internal fun PlaylistArtwork(url: String) {
    val colors = LenoTheme.colors
    Box(Modifier.size(46.dp).musicCover(colors).clip(RoundedCornerShape(5.dp))
        .background(colors.chipContainer), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.MusicNote, null, tint = colors.accentText)
        if (url.isNotBlank()) AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
private fun AddSongs(list: PersonalList, library: List<SongTrack>, dismiss: () -> Unit, add: (List<SongTrack>) -> Unit) {
    var search by remember { mutableStateOf("") }
    val keys = remember(list) { list.tracks.mapTo(hashSetOf()) { it.listKey } }
    val chosen = remember { mutableStateMapOf<String, SongTrack>() }
    val options = remember(search, keys, library) {
        library.filter { it.listKey !in keys && (it.name.contains(search, true) || it.artist.contains(search, true)) }
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text("从曲库添加") }, text = {
        Column {
            OutlinedTextField(search, { search = it }, singleLine = true, label = { Text("歌曲或艺人") })
            LazyColumn(Modifier.heightIn(max = 340.dp)) {
                if (options.isEmpty()) item {
                    Text("没有可添加的歌曲", modifier = Modifier.padding(vertical = 20.dp))
                }
                items(options, key = { it.listKey }) { track ->
                    val checked = track.listKey in chosen
                    Row(Modifier.fillMaxWidth().clickable {
                        if (checked) chosen.remove(track.listKey) else chosen[track.listKey] = track
                    }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked, onCheckedChange = null)
                        Column(Modifier.weight(1f).padding(start = 10.dp)) {
                            Text(track.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(track.artist, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }, confirmButton = {
        TextButton(enabled = chosen.isNotEmpty(), onClick = { add(library.filter { it.listKey in chosen }); dismiss() }) {
            Text("添加（${chosen.size}）")
        }
    }, dismissButton = { TextButton(onClick = dismiss) { Text("取消") } })
}

@Composable
internal fun ListeningPage(
    vm: AppViewModel, list: PersonalList?, history: List<RecentPlay>, library: List<SongTrack>,
    currentKey: String?, back: () -> Unit, padding: PaddingValues
) {
    val colors = LenoTheme.colors
    val tracks = remember(list, history, library) {
        val local = library.associateBy { it.listKey }
        (list?.tracks ?: history.map { it.track }).map { local[it.listKey] ?: it }
    }
    val dates = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
    var rename by remember { mutableStateOf(false) }
    var add by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().musicCanvas(colors)) {
        SubPageTopBar(list?.name ?: "播放历史", back)
        LazyColumn(contentPadding = padding) {
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (list != null) {
                        TextButton(onClick = { add = true }) { Icon(Icons.Rounded.Add, null); Text("添加歌曲") }
                        TextButton(onClick = { rename = true }) { Text("重命名") }
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = { confirm = true }) {
                            Icon(Icons.Rounded.DeleteOutline, "删除歌单", tint = colors.signalDanger)
                        }
                    } else {
                        Text("最近播放 · ${tracks.size} 首", Modifier.weight(1f).padding(start = 4.dp),
                            color = colors.textSecondary, style = MaterialTheme.typography.labelLarge.letterpress(colors.isClassic))
                        if (tracks.isNotEmpty()) TextButton(onClick = { confirm = true }) { Text("清空历史") }
                    }
                }
                if (tracks.isEmpty()) {
                    Text(if (list == null) "听过的歌曲会按最近播放时间排列，最多保留 300 首。"
                        else "从曲库添加歌曲，或在歌曲详情中选择「添加到歌单」。",
                        modifier = Modifier.padding(20.dp), color = colors.textSecondary)
                } else PlayShuffleActionRow(tracks, { songs, shuffle ->
                    vm.playFromList(if (shuffle) songs.shuffled() else songs, 0)
                })
            }
            itemsIndexed(tracks, key = { _, track -> track.listKey }) { index, track ->
                Row(Modifier.fillMaxWidth().background(colors.surfaceCard)
                    .clickable { vm.playFromList(tracks, index) }.padding(start = 16.dp, end = 4.dp, top = 9.dp, bottom = 9.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    PlaylistArtwork(track.coverUrl)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(track.name, color = if (track.uniqueKey == currentKey) colors.accentText else colors.textPrimary,
                            style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val time = history.getOrNull(index)?.let { dates.format(Date(it.time)) + "  ·  " }.orEmpty()
                        Text(time + track.artist, color = colors.textSecondary, style = MaterialTheme.typography.bodySmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Box {
                        IconButton(onClick = { menu = track.listKey }) {
                            Icon(Icons.Rounded.MoreHoriz, "管理《${track.name}》", tint = colors.textSecondary)
                        }
                        DropdownMenu(expanded = menu == track.listKey, onDismissRequest = { menu = null }) {
                            DropdownMenuItem(text = { Text("歌曲详情") }, onClick = { menu = null; vm.openTrackDetails(track) })
                            if (list != null) {
                                if (index > 0) DropdownMenuItem(text = { Text("上移") }, onClick = {
                                    menu = null
                                    vm.editListTrack(list.id, list.tracks[index], -1)
                                })
                                if (index < tracks.lastIndex) DropdownMenuItem(text = { Text("下移") }, onClick = {
                                    menu = null
                                    vm.editListTrack(list.id, list.tracks[index], 1)
                                })
                            }
                            DropdownMenuItem(text = { Text(if (list == null) "删除这条记录" else "移出歌单", color = colors.signalDanger) },
                                onClick = {
                                    menu = null
                                    if (list == null) vm.forgetPlays(track) else vm.editListTrack(list.id, list.tracks[index], 0)
                                })
                        }
                    }
                }
                if (index != tracks.lastIndex) HorizontalDivider(color = colors.hairline)
            }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text(if (list == null) "清空播放历史？" else "删除歌单《${list.name}》？") },
        text = { Text(if (list == null) "这会清空最近播放列表，保留推荐统计和播放进度。" else "曲库里的音频文件会保留。") },
        confirmButton = { TextButton(onClick = {
            confirm = false
            if (list == null) vm.forgetPlays(null) else {
                vm.deletePersonalList(list.id)
                back()
            }
        }) { Text("确认", color = colors.signalDanger) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } })
    if (list != null && rename) NameDialog(vm.personalLists.collectAsStateWithLifecycle().value, list,
        { rename = false }) { vm.namePersonalList(list.id, it) }
    if (list != null && add) AddSongs(list, library, { add = false }) { vm.addToPersonalList(list.id, it) }
}
