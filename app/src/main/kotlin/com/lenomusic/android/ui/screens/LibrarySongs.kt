package com.lenomusic.android.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lenomusic.android.data.listKey
import com.lenomusic.android.ui.components.SongRowItem
import com.lenomusic.android.ui.state.AppViewModel
import com.lenomusic.android.ui.theme.*
import com.lenomusic.engine.model.SongTrack
import java.text.Collator
import java.util.Locale

internal enum class LibrarySort(val label: String) {
    RECENT("最近添加"), TITLE("歌曲名"), ARTIST("艺人"), ALBUM("专辑"), LENGTH("时长"), SIZE("文件大小")
}

internal fun libraryResults(
    library: List<SongTrack>, query: String, order: LibrarySort, lossless: Boolean
): List<SongTrack> {
    val terms = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val matches = library.filter { track ->
        (!lossless || track.isLossless) && terms.all { term ->
            track.name.contains(term, true) || track.artist.contains(term, true) ||
                track.album.contains(term, true) || track.ext.equals(term, true)
        }
    }
    val collator = Collator.getInstance(Locale.SIMPLIFIED_CHINESE)
    return when (order) {
        LibrarySort.RECENT -> matches
        LibrarySort.LENGTH -> matches.sortedByDescending { it.durationSec }
        LibrarySort.SIZE -> matches.sortedByDescending { it.sizeBytes }
        else -> matches.sortedWith(compareBy(collator) { track: SongTrack ->
            when (order) {
                LibrarySort.ARTIST -> track.artist
                LibrarySort.ALBUM -> track.album
                else -> track.name
            }
        })
    }
}

@Composable
internal fun LibrarySongs(
    vm: AppViewModel, library: List<SongTrack>, current: String?, back: () -> Unit,
    play: (List<SongTrack>, Int) -> Unit, inspect: (SongTrack) -> Unit,
    padding: PaddingValues, modifier: Modifier = Modifier
) {
    val colors = LenoTheme.colors
    var query by rememberSaveable { mutableStateOf("") }
    var order by rememberSaveable { mutableStateOf(LibrarySort.RECENT) }
    var lossless by rememberSaveable { mutableStateOf(false) }
    var sorting by remember { mutableStateOf(false) }
    var selecting by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    val selected = remember { mutableStateMapOf<String, Unit>() }
    fun leaveSelection() {
        selecting = false
        selected.clear()
    }
    fun toggle(track: SongTrack) {
        if (selected.remove(track.listKey) == null) selected[track.listKey] = Unit
    }
    BackHandler(enabled = selecting) { leaveSelection() }
    val results = remember(library, query, order, lossless) { libraryResults(library, query, order, lossless) }
    val list = rememberLazyListState()
    LaunchedEffect(query, order, lossless) { list.scrollToItem(0) }
    Column(modifier.fillMaxSize().musicCanvas(colors).imePadding()) {
        SubPageTopBar(if (selecting) "已选 ${selected.size} 首" else "歌曲（${results.size}）") {
            if (selecting) leaveSelection() else back()
        }
        LazyColumn(state = list, contentPadding = padding) {
            item {
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = colors.surfaceCard, unfocusedContainerColor = colors.surfaceCard
                    ),
                    placeholder = { Text("搜索歌曲、艺人或专辑") },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    trailingIcon = if (query.isNotEmpty()) {
                        { IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, "清空搜索") } }
                    } else null
                )
            }
            stickyHeader {
                Row(Modifier.fillMaxWidth().musicCanvas(colors).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    if (selecting) {
                        val all = results.isNotEmpty() && results.all { it.listKey in selected }
                        TextButton(enabled = results.isNotEmpty(), onClick = {
                            results.forEach { if (all) selected.remove(it.listKey) else selected[it.listKey] = Unit }
                        }) { Text(if (all) "取消全选" else "全选结果") }
                        TextButton(onClick = { choosing = true }, enabled = selected.isNotEmpty()) { Text("加入歌单") }
                        TextButton(onClick = ::leaveSelection) { Text("取消") }
                    } else {
                        Box {
                            TextButton(onClick = { sorting = true }) {
                                Icon(Icons.AutoMirrored.Rounded.Sort, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(order.label)
                            }
                            DropdownMenu(expanded = sorting, onDismissRequest = { sorting = false }) {
                                LibrarySort.entries.forEach { item ->
                                    DropdownMenuItem(text = { Text(item.label) },
                                        trailingIcon = { if (order == item) Icon(Icons.Rounded.Check, null) },
                                        onClick = { sorting = false; order = item })
                                }
                            }
                        }
                        FilterChip(lossless, { lossless = !lossless }, label = { Text("仅无损") })
                        TextButton(onClick = { selecting = true }) { Text("多选") }
                    }
                }
                if (!selecting && results.isNotEmpty()) {
                    // Only the query controls stay pinned on short screens.
                    HorizontalDivider(color = colors.hairline)
                }
            }
            if (!selecting && results.isNotEmpty()) item {
                PlayShuffleActionRow(results, { tracks, shuffle -> play(if (shuffle) tracks.shuffled() else tracks, 0) })
            }
            if (results.isEmpty()) item {
                Text(if (library.isEmpty()) "本地曲库暂无歌曲" else "没有匹配的歌曲，试试更换关键词或筛选条件。",
                    modifier = Modifier.padding(20.dp), color = colors.textSecondary)
            }
            itemsIndexed(results, key = { _, track -> track.listKey }) { index, track ->
                Column(Modifier.background(colors.surfaceCard)) {
                    SongRowItem(
                        track = track, isPlayingCurrent = current == track.uniqueKey, isDownloaded = true,
                        showSourceBadge = false, multiSelectMode = selecting, isSelected = track.listKey in selected,
                        onClick = { if (selecting) toggle(track) else play(results, index) },
                        onLongClick = { selecting = true; toggle(track) },
                        onMoreClick = if (selecting) null else ({ inspect(track) })
                    )
                    if (index < results.lastIndex) HorizontalDivider(Modifier.padding(start = 76.dp), color = colors.hairline)
                }
            }
        }
    }
    if (choosing) {
        val tracks = remember(library, order) { libraryResults(library.filter { it.listKey in selected }, "", order, false) }
        ChoosePersonalList(vm, tracks) { choosing = false }
    }
}
