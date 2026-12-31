package com.lenomusic.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.FolderCopy
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.lenomusic.android.data.AppSettings
import com.lenomusic.android.data.DownloadHistoryEntry
import com.lenomusic.android.ui.components.MetaBadge
import com.lenomusic.android.ui.components.SongRowItem
import com.lenomusic.android.ui.state.DownloadsCategory
import com.lenomusic.android.ui.state.DownloadsSegment
import com.lenomusic.android.ui.state.HistoryFilter
import com.lenomusic.android.ui.state.LibraryRoute
import com.lenomusic.android.ui.theme.*
import com.lenomusic.engine.model.DownloadFolderMode
import com.lenomusic.engine.model.DownloadStatus
import com.lenomusic.engine.model.DownloadTaskItem
import com.lenomusic.engine.model.FormatUtils
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.TrackClassifier
import com.lenomusic.engine.model.TrackLanguage

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(
    segment: DownloadsSegment,
    category: DownloadsCategory,
    historyFilter: HistoryFilter,
    tasks: List<DownloadTaskItem>,
    history: List<DownloadHistoryEntry>,
    localTracks: List<SongTrack>,
    trackLanguages: Map<String, TrackLanguage>,
    settings: AppSettings,
    currentPlayingKey: String?,
    onSelectSegment: (DownloadsSegment) -> Unit,
    onSelectCategory: (DownloadsCategory) -> Unit,
    onSelectHistoryFilter: (HistoryFilter) -> Unit,
    onSetFolderMode: (DownloadFolderMode) -> Unit,
    onOrganizeFolders: (DownloadFolderMode?) -> Unit,
    onOpenLibraryRoute: (LibraryRoute) -> Unit,
    onOpenPlaylistImport: () -> Unit,
    onOpenLibraryTools: () -> Unit,
    onPauseTask: (String) -> Unit,
    onResumeTask: (String) -> Unit,
    onCancelTask: (String, Boolean) -> Unit,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onRedownloadHistory: (DownloadHistoryEntry) -> Unit,
    onRetryHistoryOtherSource: (DownloadHistoryEntry) -> Unit,
    onClearHistory: () -> Unit,
    onBatchRename: () -> Unit,
    onOrganizeLyrics: () -> Unit,
    onPlayLocal: (List<SongTrack>, Int) -> Unit,
    onInspectTrack: (SongTrack) -> Unit,
    bottomContentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    val colors = LenoTheme.colors
    var showFolderModeSheet by remember { mutableStateOf(false) }

    val activeTasks = tasks.filter {
        it.status in setOf(DownloadStatus.QUEUED, DownloadStatus.RESOLVING, DownloadStatus.DOWNLOADING, DownloadStatus.TAGGING)
    }
    val totalSpeed = activeTasks.sumOf { it.speedBytesPerSec }

    val albums = remember(localTracks) { TrackClassifier.groupByAlbum(localTracks) }
    val downloads = remember(localTracks) { TrackClassifier.downloadedOrder(localTracks, albums) }
    val artists = remember(localTracks) { TrackClassifier.groupByArtist(localTracks) }
    val languages = remember(localTracks, trackLanguages) { TrackClassifier.groupByLanguage(localTracks, trackLanguages) }
    val losslessTracks = remember(localTracks) { localTracks.filter { it.isLossless } }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .musicCanvas(colors),
        contentPadding = bottomContentPadding
    ) {
        // Header
        item {
            if (colors.usesBar) ClassicBar("下载",
                leading = { ClassicKey("导入歌单", onOpenPlaylistImport, Icons.AutoMirrored.Rounded.PlaylistAdd) },
                trailing = {
                    if (segment == DownloadsSegment.TASKS && tasks.isNotEmpty()) {
                        if (activeTasks.isNotEmpty()) ClassicKey("全部暂停", onPauseAll)
                        else ClassicKey("全部继续", onResumeAll)
                    } else if (segment == DownloadsSegment.HISTORY && history.isNotEmpty()) {
                        ClassicKey("清空历史", onClearHistory)
                    }
                }
            ) else Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp, top = 16.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "下载",
                    style = MaterialTheme.typography.displaySmall,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onOpenPlaylistImport, modifier = Modifier.height(48.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = null, tint = colors.accentText, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("导入歌单", color = colors.accentText)
                }
                if (segment == DownloadsSegment.TASKS && tasks.isNotEmpty()) {
                    if (activeTasks.isNotEmpty()) {
                        TextButton(onClick = onPauseAll, modifier = Modifier.height(48.dp)) {
                            Text("全部暂停", color = colors.accentText)
                        }
                    } else {
                        TextButton(onClick = onResumeAll, modifier = Modifier.height(48.dp)) {
                            Text("全部继续", color = colors.accentText)
                        }
                    }
                } else if (segment == DownloadsSegment.HISTORY && history.isNotEmpty()) {
                    TextButton(onClick = onClearHistory, modifier = Modifier.height(48.dp)) {
                        Text("清空历史", color = colors.signalDanger)
                    }
                }
            }
        }

        // Three-way SegmentedControl (Tasks / History / Downloaded)
        item {
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                DownloadsSegment.entries.forEachIndexed { index, seg ->
                    val label = when (seg) {
                        DownloadsSegment.TASKS -> if (tasks.isNotEmpty()) "任务 (${tasks.size})" else "任务"
                        DownloadsSegment.HISTORY -> "历史"
                        DownloadsSegment.DOWNLOADED -> "已下载 (${localTracks.size})"
                    }
                    SegmentedButton(
                        selected = segment == seg,
                        onClick = { onSelectSegment(seg) },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = DownloadsSegment.entries.size),
                        label = { Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                    )
                }
            }
        }

        // Compact "分类整理下载" Folder Organization Card (visible on Tasks & Downloaded)
        if (segment != DownloadsSegment.HISTORY) {
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { showFolderModeSheet = true },
                    shape = RoundedCornerShape(14.dp),
                    color = colors.surfaceCard
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FolderCopy,
                            contentDescription = null,
                            tint = colors.accentText,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "分类整理下载：${settings.folderMode.label}",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.textPrimary
                            )
                            Text(
                                text = settings.folderMode.example,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = "切换",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.accentText
                        )
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = colors.accentText,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        when (segment) {
            DownloadsSegment.TASKS -> {
                if (tasks.isNotEmpty()) {
                    item {
                        Text(
                            text = "并行上限 ${settings.downloadWorkers} 路 · 等待 ${tasks.count { it.status == DownloadStatus.QUEUED }} 首 · ${FormatUtils.formatSpeed(totalSpeed)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.textSecondary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                        )
                    }
                    items(tasks, key = { it.taskId }) { task ->
                        DownloadTaskRow(
                            task = task,
                            onPause = { onPauseTask(task.taskId) },
                            onResume = { onResumeTask(task.taskId) },
                            onCancel = { onCancelTask(task.taskId, true) }
                        )
                        HorizontalDivider(color = colors.hairline)
                    }
                } else {
                    item {
                        EmptySectionCard(
                            title = "暂无进行中的下载任务",
                            subtitle = "在搜索页除了单曲下载，还可切换「按专辑 / 按艺人」整组一键下载，新下载曲目会自动按上方规则分类归档。"
                        )
                    }
                }
            }

            DownloadsSegment.HISTORY -> {
                if (history.isNotEmpty()) {
                    val filteredHistory = when (historyFilter) {
                        HistoryFilter.ALL -> history
                        HistoryFilter.COMPLETED -> history.filter { it.status == DownloadStatus.COMPLETED }
                        HistoryFilter.FAILED -> history.filter { it.status == DownloadStatus.FAILED }
                    }
                    item {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(HistoryFilter.entries) { f ->
                                val cnt = when (f) {
                                    HistoryFilter.ALL -> history.size
                                    HistoryFilter.COMPLETED -> history.count { it.status == DownloadStatus.COMPLETED }
                                    HistoryFilter.FAILED -> history.count { it.status == DownloadStatus.FAILED }
                                }
                                FilterChip(
                                    selected = historyFilter == f,
                                    onClick = { onSelectHistoryFilter(f) },
                                    label = { Text("${f.label} ($cnt)", style = MaterialTheme.typography.labelSmall) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = colors.accentText.copy(alpha = 0.14f),
                                        selectedLabelColor = colors.accentText
                                    )
                                )
                            }
                        }
                    }
                    items(filteredHistory, key = { "${it.uniqueKey}_${it.timestampMs}" }) { entry ->
                        Surface(color = colors.surfaceCard, modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = entry.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "${entry.artist} · ${entry.source.displayName}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = colors.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (entry.ext.isNotBlank()) {
                                            MetaBadge(text = entry.ext.uppercase(), highlighted = entry.ext == "flac")
                                        }
                                        if (entry.status == DownloadStatus.FAILED) {
                                            MetaBadge(text = "失败", highlighted = false)
                                        }
                                    }
                                }
                                IconButton(
                                    onClick = { onRetryHistoryOtherSource(entry) },
                                    modifier = Modifier.size(44.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.SwapHoriz,
                                        contentDescription = "换平台重试 ${entry.title}",
                                        tint = colors.textSecondary
                                    )
                                }
                                IconButton(
                                    onClick = { onRedownloadHistory(entry) },
                                    modifier = Modifier.size(44.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Download,
                                        contentDescription = "重新下载 ${entry.title}",
                                        tint = colors.accentText
                                    )
                                }
                            }
                        }
                        HorizontalDivider(color = colors.hairline)
                    }
                } else {
                    item {
                        EmptySectionCard(
                            title = "暂无下载历史",
                            subtitle = "已完成的下载会记录在这里用于自动去重与快速重下。"
                        )
                    }
                }
            }

            DownloadsSegment.DOWNLOADED -> {
                if (localTracks.isEmpty()) {
                    item {
                        EmptySectionCard(
                            title = "还没有已下载歌曲",
                            subtitle = "下载完成的音频、歌词与封面会自动按专辑、艺人、语言分类呈现在这里。"
                        )
                    }
                } else {
                    // Apple Music Category Filter Strip for Downloaded Library
                    item {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(DownloadsCategory.entries) { cat ->
                                val count = when (cat) {
                                    DownloadsCategory.ALL -> localTracks.size
                                    DownloadsCategory.ALBUMS -> albums.size
                                    DownloadsCategory.ARTISTS -> artists.size
                                    DownloadsCategory.LANGUAGES -> languages.size
                                    DownloadsCategory.LOSSLESS -> losslessTracks.size
                                }
                                FilterChip(
                                    selected = category == cat,
                                    onClick = { onSelectCategory(cat) },
                                    label = { Text("${cat.label} ($count)", style = MaterialTheme.typography.labelSmall) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = colors.accentText.copy(alpha = 0.14f),
                                        selectedLabelColor = colors.accentText
                                    )
                                )
                            }
                        }
                    }

                    // Batch Organizer Toolbar (Rename + Organize Lyrics/Tags + Organize Folders)
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onBatchRename,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f).height(42.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) {
                                Icon(Icons.Rounded.DriveFileRenameOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("改名:${settings.nameOrder.label}", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = onOrganizeLyrics,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f).height(42.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) {
                                Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("整理内嵌歌词", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = onOpenLibraryTools,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .height(42.dp)
                        ) {
                            Icon(Icons.Rounded.HealthAndSafety, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("曲库体检 / 查重回收 / 无损升级", style = MaterialTheme.typography.labelMedium)
                        }
                        Spacer(Modifier.height(6.dp))
                    }

                    when (category) {
                        DownloadsCategory.ALL -> {
                            itemsIndexed(downloads, key = { _, t -> "dl_all_${t.localPath}" }) { idx, track ->
                                Surface(color = colors.surfaceCard, modifier = Modifier.fillMaxWidth()) {
                                    Column {
                                        SongRowItem(
                                            track = track,
                                            isPlayingCurrent = currentPlayingKey == track.uniqueKey,
                                            isDownloaded = true,
                                            showSourceBadge = false,
                                            onClick = { onPlayLocal(downloads, idx) },
                                            onMoreClick = { onInspectTrack(track) }
                                        )
                                        if (idx < downloads.lastIndex) {
                                            HorizontalDivider(modifier = Modifier.padding(start = 76.dp), color = colors.hairline)
                                        }
                                    }
                                }
                            }
                        }

                        DownloadsCategory.ALBUMS -> {
                            val pairs = albums.chunked(2)
                            items(pairs) { pair ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    pair.forEach { album ->
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(14.dp))
                                                .clickable { onOpenLibraryRoute(LibraryRoute.AlbumDetail(album.key)) }
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .aspectRatio(1f)
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .background(colors.surfaceCard),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                if (album.coverUrl.isNotBlank()) {
                                                    AsyncImage(
                                                        model = album.coverUrl,
                                                        contentDescription = album.title,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                } else {
                                                    Icon(Icons.Rounded.Album, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(40.dp))
                                                }
                                            }
                                            Spacer(Modifier.height(6.dp))
                                            Text(album.title, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(
                                                text = "${album.artist} · ${album.tracks.size} 首 · ${FormatUtils.formatSize(album.totalSizeBytes)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.textSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }

                        DownloadsCategory.ARTISTS -> {
                            itemsIndexed(artists, key = { _, a -> "dl_art_${a.name}" }) { idx, artist ->
                                Surface(color = colors.surfaceCard, modifier = Modifier.fillMaxWidth()) {
                                    Column {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { onOpenLibraryRoute(LibraryRoute.ArtistDetail(artist.name)) }
                                                .padding(horizontal = 16.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(48.dp)
                                                    .clip(CircleShape)
                                                    .background(colors.chipContainer),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                if (artist.coverUrl.isNotBlank()) {
                                                    AsyncImage(model = artist.coverUrl, contentDescription = artist.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                                } else {
                                                    Icon(Icons.Rounded.Person, contentDescription = null, tint = colors.textSecondary)
                                                }
                                            }
                                            Spacer(Modifier.width(12.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(artist.name, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                                                val totalSz = artist.tracks.sumOf { it.sizeBytes }
                                                Text(
                                                    text = "${artist.albums.size} 张专辑 · ${artist.tracks.size} 首 · ${FormatUtils.formatSize(totalSz)}",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = colors.textSecondary
                                                )
                                            }
                                            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = colors.textSecondary.copy(alpha = 0.6f))
                                        }
                                        if (idx < artists.lastIndex) {
                                            HorizontalDivider(modifier = Modifier.padding(start = 76.dp), color = colors.hairline)
                                        }
                                    }
                                }
                            }
                        }

                        DownloadsCategory.LANGUAGES -> {
                            itemsIndexed(languages, key = { _, g -> "dl_lang_${g.language.id}" }) { idx, group ->
                                Surface(color = colors.surfaceCard, modifier = Modifier.fillMaxWidth()) {
                                    Column {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { onOpenLibraryRoute(LibraryRoute.LanguageDetail(group.language)) }
                                                .padding(horizontal = 16.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(46.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(colors.accentText.copy(alpha = 0.14f)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(Icons.Rounded.Language, contentDescription = null, tint = colors.accentText)
                                            }
                                            Spacer(Modifier.width(12.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(group.language.label, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                                                val totalSz = group.tracks.sumOf { it.sizeBytes }
                                                Text(
                                                    text = "${group.language.subtitle} · ${group.tracks.size} 首 · ${FormatUtils.formatSize(totalSz)}",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = colors.textSecondary
                                                )
                                            }
                                            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = colors.textSecondary.copy(alpha = 0.6f))
                                        }
                                        if (idx < languages.lastIndex) {
                                            HorizontalDivider(modifier = Modifier.padding(start = 74.dp), color = colors.hairline)
                                        }
                                    }
                                }
                            }
                        }

                        DownloadsCategory.LOSSLESS -> {
                            itemsIndexed(losslessTracks, key = { _, t -> "dl_hi_${t.localPath}" }) { idx, track ->
                                Surface(color = colors.surfaceCard, modifier = Modifier.fillMaxWidth()) {
                                    Column {
                                        SongRowItem(
                                            track = track,
                                            isPlayingCurrent = currentPlayingKey == track.uniqueKey,
                                            isDownloaded = true,
                                            showSourceBadge = false,
                                            onClick = { onPlayLocal(losslessTracks, idx) },
                                            onMoreClick = { onInspectTrack(track) }
                                        )
                                        if (idx < losslessTracks.lastIndex) {
                                            HorizontalDivider(modifier = Modifier.padding(start = 76.dp), color = colors.hairline)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Folder Organization Mode Sheet (分类整理下载选择器 + 一键整理已有文件)
    if (showFolderModeSheet) {
        ModalBottomSheet(onDismissRequest = { showFolderModeSheet = false }, containerColor = colors.surfaceCard) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
            ) {
                Text("分类整理下载规则", style = MaterialTheme.typography.headlineSmall, color = colors.textPrimary)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "新下载的歌曲与歌词/封面会自动按所选目录结构归档；也可一键整理已有曲库。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary
                )
                Spacer(Modifier.height(14.dp))

                DownloadFolderMode.entries.forEach { mode ->
                    val selected = settings.folderMode == mode
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) colors.accentText.copy(alpha = 0.12f) else colors.surfaceCard,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onSetFolderMode(mode) }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = if (selected) colors.accentText else colors.textPrimary
                                )
                                Text(
                                    text = mode.example,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textSecondary
                                )
                            }
                            if (selected) {
                                Icon(Icons.Rounded.Check, contentDescription = "已选中", tint = colors.accentText)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = {
                        onOrganizeFolders(settings.folderMode)
                        showFolderModeSheet = false
                    },
                    enabled = localTracks.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accentFill, contentColor = Color.White),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text("立即按「${settings.folderMode.label}」整理现有曲库 (${localTracks.size} 首)")
                }
            }
        }
    }
}

@Composable
private fun DownloadTaskRow(
    task: DownloadTaskItem,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit
) {
    val colors = LenoTheme.colors
    val isActive = task.status in setOf(DownloadStatus.QUEUED, DownloadStatus.RESOLVING, DownloadStatus.DOWNLOADING, DownloadStatus.TAGGING)
    val subFolder = task.track.buildSubFolderPath(task.options.folderMode)

    Surface(color = colors.surfaceCard, modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${task.track.name} - ${task.track.artist}",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (subFolder.isNotBlank()) {
                        Text(
                            text = "归档：$subFolder",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.accentText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    val statusLine = when (task.status) {
                        DownloadStatus.QUEUED -> "排队中，按加入顺序下载"
                        DownloadStatus.RESOLVING -> "正在解析音频直链…"
                        DownloadStatus.DOWNLOADING -> {
                            val pct = (task.progressFraction * 100).toInt()
                            val bytesStr = if (task.totalBytes > 0L) {
                                "${FormatUtils.formatSize(task.downloadedBytes)} / ${FormatUtils.formatSize(task.totalBytes)}"
                            } else FormatUtils.formatSize(task.downloadedBytes)
                            "$pct% · $bytesStr · ${FormatUtils.formatSpeed(task.speedBytesPerSec)}"
                        }
                        DownloadStatus.TAGGING -> "正在写入封面与歌词标签…"
                        DownloadStatus.PAUSED -> "已暂停（保留 ${FormatUtils.formatSize(task.downloadedBytes)} 断点）"
                        DownloadStatus.FAILED -> task.errorMessage.ifBlank { "下载失败，可点击继续重试" }
                        DownloadStatus.COMPLETED -> "已完成"
                        DownloadStatus.CANCELLED -> "已取消"
                    }
                    Text(
                        text = statusLine,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (task.status == DownloadStatus.FAILED) colors.signalDanger else colors.textSecondary,
                        maxLines = 2
                    )
                }

                IconButton(
                    enabled = task.status != DownloadStatus.TAGGING,
                    onClick = if (isActive) onPause else onResume,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = if (isActive) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isActive) "暂停下载" else "继续下载",
                        tint = colors.accentText
                    )
                }

                IconButton(
                    enabled = task.status != DownloadStatus.TAGGING,
                    onClick = onCancel,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "取消下载任务",
                        tint = colors.textSecondary
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            if (task.status == DownloadStatus.RESOLVING || task.status == DownloadStatus.TAGGING) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                    color = colors.accentText,
                    trackColor = colors.hairline
                )
            } else {
                LinearProgressIndicator(
                    progress = { task.progressFraction },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                    color = if (task.status == DownloadStatus.FAILED) colors.signalDanger else colors.accentText,
                    trackColor = colors.hairline
                )
            }
        }
    }
}

@Composable
private fun EmptySectionCard(
    title: String,
    subtitle: String
) {
    val colors = LenoTheme.colors
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 20.dp),
        shape = RoundedCornerShape(LenoRadii.card),
        color = colors.surfaceCard
    ) {
        Column(modifier = Modifier.padding(24.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            Spacer(Modifier.height(6.dp))
            Text(text = subtitle, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
        }
    }
    if (colors.isJade) JadeFootnote(Modifier.fillMaxWidth().padding(top = 20.dp).height(172.dp))
}
