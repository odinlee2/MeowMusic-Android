package com.lenomusic.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.lenomusic.android.data.AppSettings
import com.lenomusic.android.ui.components.MetaBadge
import com.lenomusic.android.ui.components.SongRowItem
import com.lenomusic.android.ui.state.SearchUiState
import com.lenomusic.android.ui.state.SearchViewMode
import com.lenomusic.android.ui.theme.*
import com.lenomusic.engine.model.AlbumGroup
import com.lenomusic.engine.model.DownloadFolderMode
import com.lenomusic.engine.model.ProbeState
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.SourceId
import com.lenomusic.engine.model.TrackClassifier
import com.lenomusic.engine.search.SearchResultDeduper

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    searchState: SearchUiState,
    viewMode: SearchViewMode,
    settings: AppSettings,
    recentSearches: List<String>,
    downloadedKeys: Set<String>,
    currentPlayingKey: String?,
    onSelectViewMode: (SearchViewMode) -> Unit,
    onQueryChange: (String) -> Unit,
    onSubmitSearch: (String?) -> Unit,
    onClearSearchHistory: () -> Unit,
    onToggleSource: (SourceId) -> Unit,
    onSetFormatFilter: (String) -> Unit,
    onToggleDedupeSearch: (Boolean) -> Unit,
    onToggleShowHidden: () -> Unit,
    onRetryHidden: () -> Unit,
    onToggleMultiSelect: (String?) -> Unit,
    onToggleSelectTrack: (String) -> Unit,
    onSelectAllVisible: (List<SongTrack>) -> Unit,
    onDownloadSelected: (List<SongTrack>, Boolean) -> Unit,
    onDownloadCategoryGroup: (List<SongTrack>, String, DownloadFolderMode?) -> Unit,
    onCompleteAlbum: (AlbumGroup, List<SongTrack>, Boolean) -> Unit,
    onPlayTrack: (List<SongTrack>, Int) -> Unit,
    onDownloadTrack: (SongTrack) -> Unit,
    onInspectTrack: (SongTrack, List<SongTrack>) -> Unit,
    onOpenPlaylistImport: () -> Unit,
    bottomContentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    val colors = LenoTheme.colors
    val focusManager = LocalFocusManager.current
    val snap = searchState.snapshot

    val baseRows = if (searchState.showHiddenRows) {
        snap.allTracks
    } else {
        snap.allTracks.filter { it.isDownloadable || it.probeState == ProbeState.PROBING }
    }
    val formatFiltered = if (settings.formatFilter.isBlank()) {
        baseRows
    } else {
        baseRows.filter { it.ext.equals(settings.formatFilter, ignoreCase = true) }
    }
    val dedupeResult = remember(formatFiltered, settings.dedupeSearchResults) {
        if (settings.dedupeSearchResults) {
            SearchResultDeduper.dedupe(formatFiltered)
        } else {
            null
        }
    }
    val visibleTracks = dedupeResult?.tracks ?: formatFiltered
    val alternatesByKey = remember(dedupeResult) {
        dedupeResult?.items?.associate { it.primary.uniqueKey to it.alternates }.orEmpty()
    }
    val dedupedRemovedCount = dedupeResult?.removedCount ?: 0

    // Keep the album entry accessible even when the last search hit has no playable link.
    val groupedAlbums = remember(snap.allTracks, settings.formatFilter, settings.dedupeSearchResults) {
        val candidates = snap.allTracks.filter { settings.formatFilter.isBlank() || it.ext.equals(settings.formatFilter, true) }
        TrackClassifier.groupByAlbum(if (settings.dedupeSearchResults) SearchResultDeduper.dedupe(candidates).tracks else candidates)
    }
    val groupedArtists = remember(visibleTracks) { TrackClassifier.groupByArtist(visibleTracks) }
    var expandedGroupKey by remember(snap.keyword) { mutableStateOf<String?>(null) }

    Box(modifier = modifier.fillMaxSize().musicCanvas(colors)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = bottomContentPadding
        ) {
            // Header with multi-select toggle
            item {
                if (colors.usesBar) ClassicBar("搜索",
                    leading = { ClassicKey("导入歌单", onOpenPlaylistImport, Icons.AutoMirrored.Rounded.PlaylistAdd) },
                    trailing = {
                        if (visibleTracks.isNotEmpty() && viewMode == SearchViewMode.TRACKS) {
                            ClassicKey(if (searchState.multiSelectMode) "完成" else "多选", { onToggleMultiSelect(null) })
                        }
                    }
                ) else Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 16.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "搜索",
                        style = MaterialTheme.typography.displaySmall,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = onOpenPlaylistImport,
                        modifier = Modifier.height(48.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = null, tint = colors.accentText, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "导入歌单",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.accentText
                        )
                    }
                    if (visibleTracks.isNotEmpty() && viewMode == SearchViewMode.TRACKS) {
                        TextButton(
                            onClick = { onToggleMultiSelect(null) },
                            modifier = Modifier.height(48.dp)
                        ) {
                            Text(
                                text = if (searchState.multiSelectMode) "完成" else "多选",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.accentText
                            )
                        }
                    }
                }
            }

            // Primary Search Field
            item {
                OutlinedTextField(
                    value = searchState.query,
                    onValueChange = onQueryChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    placeholder = {
                        Text("搜歌名、歌手或专辑（五源聚合）", color = colors.textSecondary)
                    },
                    leadingIcon = {
                        Icon(Icons.Rounded.Search, contentDescription = null, tint = colors.textSecondary)
                    },
                    trailingIcon = {
                        if (searchState.query.isNotEmpty()) {
                            IconButton(onClick = { onQueryChange("") }) {
                                Icon(Icons.Rounded.Clear, contentDescription = "清空搜索词", tint = colors.textSecondary)
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(if (colors.isClassic) 28.dp else 14.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            focusManager.clearFocus()
                            onSubmitSearch(null)
                        }
                    ),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = colors.surfaceCard,
                        unfocusedContainerColor = colors.surfaceCard,
                        focusedBorderColor = colors.accentText,
                        unfocusedBorderColor = colors.hairline
                    )
                )
            }

            item { AssistantEntry(searchState.query) }

            // Scope Bar: Format Filter + 5 Source Chips
            item {
                Spacer(Modifier.height(10.dp))
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item {
                        FilterChip(
                            selected = settings.dedupeSearchResults,
                            onClick = { onToggleDedupeSearch(!settings.dedupeSearchResults) },
                            leadingIcon = if (settings.dedupeSearchResults) {
                                { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                            } else null,
                            label = {
                                Text(
                                    text = if (dedupedRemovedCount > 0) "自动去重 (-$dedupedRemovedCount)" else "自动去重",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = colors.accentText.copy(alpha = 0.14f),
                                selectedLabelColor = colors.accentText,
                                selectedLeadingIconColor = colors.accentText
                            )
                        )
                    }
                    val formats = listOf("" to "全部格式", "flac" to "无损 FLAC", "mp3" to "MP3")
                    items(formats) { (fmt, label) ->
                        val selected = settings.formatFilter == fmt
                        FilterChip(
                            selected = selected,
                            onClick = { onSetFormatFilter(fmt) },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = colors.accentText.copy(alpha = 0.14f),
                                selectedLabelColor = colors.accentText
                            )
                        )
                    }
                    items(SourceId.searchable) { src ->
                        val enabled = src in settings.enabledSources
                        FilterChip(
                            selected = enabled,
                            onClick = { onToggleSource(src) },
                            leadingIcon = if (enabled) {
                                { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                            } else null,
                            label = { Text(src.displayName, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = colors.surfaceCard,
                                selectedLabelColor = colors.textPrimary,
                                selectedLeadingIconColor = colors.accentText
                            )
                        )
                    }
                }
            }

            // View Mode Switcher: 单曲 / 按专辑 / 按艺人 (for category batch download!)
            if (visibleTracks.isNotEmpty() || groupedAlbums.isNotEmpty()) {
                item {
                    SingleChoiceSegmentedButtonRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        SearchViewMode.entries.forEachIndexed { idx, mode ->
                            val label = when (mode) {
                                SearchViewMode.TRACKS -> "单曲 (${visibleTracks.size})"
                                SearchViewMode.ALBUMS -> "按专辑 (${groupedAlbums.size})"
                                SearchViewMode.ARTISTS -> "按艺人 (${groupedArtists.size})"
                            }
                            SegmentedButton(
                                selected = viewMode == mode,
                                onClick = { onSelectViewMode(mode) },
                                shape = SegmentedButtonDefaults.itemShape(idx, SearchViewMode.entries.size),
                                label = { Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                            )
                        }
                    }
                }
            }

            // Two-stage progress feedback
            if (snap.isSearching || snap.sourceCounts.isNotEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        if (snap.stageAInProgress) {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
                                color = colors.accentText,
                                trackColor = colors.hairline
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "阶段 A：正在并发检索 ${settings.enabledSources.size} 个音源…",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textSecondary
                            )
                        } else if (snap.stageBInProgress && snap.probeTotal > 0) {
                            LinearProgressIndicator(
                                progress = { snap.probedCount.toFloat() / snap.probeTotal.toFloat() },
                                modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
                                color = colors.accentText,
                                trackColor = colors.hairline
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "阶段 B：正在探测直链与真实体积 (${snap.probedCount}/${snap.probeTotal})",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textSecondary
                            )
                        } else if (snap.keyword.isNotBlank()) {
                            val summary = snap.sourceCounts.entries.joinToString(" · ") { (k, v) -> "${k.displayName} $v" }
                            val dedupeInfo = if (dedupedRemovedCount > 0) "（已跨源去重 $dedupedRemovedCount 首）" else ""
                            val errInfo = if (snap.sourceErrors.isNotEmpty()) {
                                "（${snap.sourceErrors.keys.joinToString("/") { it.displayName }} 请求异常）"
                            } else ""
                            Text(
                                text = "命中：${visibleTracks.count { it.isDownloadable }} 首可播$dedupeInfo  |  $summary$errInfo",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textSecondary
                            )
                        }
                    }
                }
            }

            // Recent searches when idle
            if (snap.keyword.isBlank() && recentSearches.isNotEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "最近搜索",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.textSecondary,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = onClearSearchHistory, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "清除搜索历史", tint = colors.textSecondary)
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            recentSearches.forEach { kw ->
                                Surface(
                                    shape = RoundedCornerShape(LenoRadii.chip),
                                    color = colors.surfaceCard,
                                    modifier = Modifier.clickable { onSubmitSearch(kw) }
                                ) {
                                    Text(
                                        text = kw,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.textPrimary,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (colors.isJade && snap.keyword.isBlank() && !snap.isSearching && visibleTracks.isEmpty()) {
                item { JadeFootnote(Modifier.fillMaxWidth().padding(top = 36.dp).height(188.dp)) }
            }

            // Results Rendering by View Mode
            if (visibleTracks.isNotEmpty() || viewMode == SearchViewMode.ALBUMS) {
                when (viewMode) {
                    SearchViewMode.TRACKS -> {
                        itemsIndexed(visibleTracks, key = { idx, t -> "${t.uniqueKey}_$idx" }) { index, track ->
                            val isSelected = track.uniqueKey in searchState.selectedKeys
                            val isOffline = track.uniqueKey in downloadedKeys
                            val alts = alternatesByKey[track.uniqueKey].orEmpty()
                            Surface(color = colors.surfaceCard, modifier = Modifier.fillMaxWidth()) {
                                Column {
                                    SongRowItem(
                                        track = track,
                                        isPlayingCurrent = currentPlayingKey == track.uniqueKey,
                                        isDownloaded = isOffline,
                                        showSourceBadge = true,
                                        mergedAlternateCount = alts.size,
                                        multiSelectMode = searchState.multiSelectMode,
                                        isSelected = isSelected,
                                        onClick = {
                                            if (searchState.multiSelectMode) {
                                                onToggleSelectTrack(track.uniqueKey)
                                            } else {
                                                onPlayTrack(visibleTracks, index)
                                            }
                                        },
                                        onLongClick = {
                                            if (!searchState.multiSelectMode) {
                                                onToggleMultiSelect(track.uniqueKey)
                                            }
                                        },
                                        onDownloadClick = { onDownloadTrack(track) },
                                        onMoreClick = { onInspectTrack(track, alts) }
                                    )
                                    if (index < visibleTracks.lastIndex) {
                                        HorizontalDivider(modifier = Modifier.padding(start = 76.dp), color = colors.hairline)
                                    }
                                }
                            }
                        }
                    }

                    SearchViewMode.ALBUMS -> {
                        items(groupedAlbums, key = { "salb_${it.key}" }) { album ->
                            val expanded = expandedGroupKey == "alb_${album.key}"
                            val completion = searchState.completedAlbums[album.key]
                            val completedFiltered = remember(completion, settings.formatFilter) {
                                val raw = completion?.catalog.orEmpty()
                                if (settings.formatFilter.isBlank()) raw
                                else raw.filter { it.ext.equals(settings.formatFilter, ignoreCase = true) }
                            }
                            val displayTracks = if (!completion?.catalog.isNullOrEmpty()) {
                                completedFiltered
                            } else {
                                album.tracks
                            }
                            val mergedAlternates = remember(alternatesByKey, completion) {
                                if (completion == null || completion.alternatesByKey.isEmpty()) alternatesByKey
                                else alternatesByKey + completion.alternatesByKey
                            }
                            val seedTracksForCompletion = remember(album, snap.allTracks, alternatesByKey) {
                                (album.tracks + album.tracks.flatMap { alternatesByKey[it.uniqueKey].orEmpty() } + snap.allTracks)
                                    .filter { TrackClassifier.albumKey(it) == album.key }
                                    .distinctBy { it.uniqueKey }
                            }
                            val playable = displayTracks.filter { it.isDownloadable }
                            val downloadableCount = playable.size
                            val hasLosslessAny = playable.any { it.isLossless }
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                                shape = RoundedCornerShape(14.dp),
                                color = colors.surfaceCard
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                val willExpand = !expanded
                                                expandedGroupKey = if (willExpand) "alb_${album.key}" else null
                                                if (willExpand && album.title != "单曲合集" &&
                                                    (completion == null || (!completion.inProgress && !completion.completed))
                                                ) {
                                                    onCompleteAlbum(album, seedTracksForCompletion, false)
                                                }
                                            }
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(54.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(colors.chipContainer),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (album.coverUrl.isNotBlank()) {
                                                AsyncImage(model = album.coverUrl, contentDescription = album.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                            } else {
                                                Icon(Icons.Rounded.Album, contentDescription = null, tint = colors.textSecondary)
                                            }
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(album.title, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Spacer(Modifier.height(2.dp))
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                                val countText = when {
                                                    completion?.inProgress == true && completion.catalog.isEmpty() -> "${album.artist} · 补全中…"
                                                    else -> "${album.artist} · ${displayTracks.size} 首"
                                                }
                                                Text(
                                                    text = countText,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = colors.textSecondary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                                if (completion?.hasOfficialList == true && completion.completed && completion.unavailableCount == 0 && downloadableCount == completion.catalog.size) {
                                                    MetaBadge(text = "完整", highlighted = true)
                                                }
                                                if (hasLosslessAny) MetaBadge(text = "FLAC", highlighted = true)
                                            }
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        OutlinedButton(
                                            onClick = {
                                                if (completion?.completed == true || album.title == "单曲合集") {
                                                    onDownloadCategoryGroup(displayTracks, "专辑《${album.title}》", DownloadFolderMode.BY_ARTIST_ALBUM)
                                                } else {
                                                    expandedGroupKey = "alb_${album.key}"
                                                    onCompleteAlbum(album, seedTracksForCompletion, true)
                                                }
                                            },
                                            enabled = completion?.inProgress != true && (downloadableCount > 0 || (completion == null && album.title != "单曲合集")),
                                            shape = RoundedCornerShape(10.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier.height(38.dp)
                                        ) {
                                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(15.dp), tint = colors.accentText)
                                            Spacer(Modifier.width(4.dp))
                                            Text(
                                                text = when {
                                                    completion?.inProgress == true -> "检查中"
                                                    completion?.completed == true && downloadableCount == 0 -> "暂无直链"
                                                    completion?.completed == true && (!completion.hasOfficialList || downloadableCount < completion.catalog.size) -> "下载 $downloadableCount 首"
                                                    else -> "整专下"
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.accentText
                                            )
                                        }
                                        Icon(
                                            imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                            contentDescription = if (expanded) "收起" else "展开",
                                            tint = colors.textSecondary,
                                            modifier = Modifier.padding(start = 4.dp)
                                        )
                                    }

                                    if (expanded) {
                                        if (completion?.inProgress == true) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                                            ) {
                                                if (completion.probeTotal > 0) {
                                                    LinearProgressIndicator(
                                                        progress = { completion.probedCount.toFloat() / completion.probeTotal.toFloat() },
                                                        modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
                                                        color = colors.accentText,
                                                        trackColor = colors.hairline
                                                    )
                                                } else {
                                                    LinearProgressIndicator(
                                                        modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
                                                        color = colors.accentText,
                                                        trackColor = colors.hairline
                                                    )
                                                }
                                                Spacer(Modifier.height(4.dp))
                                                Text(
                                                    text = if (completion.probeTotal > 0) {
                                                        "正在检查曲目链接 (${completion.probedCount}/${completion.probeTotal})…"
                                                    } else {
                                                        "正在获取《${album.title}》官方完整曲目表…"
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = colors.textSecondary
                                                )
                                            }
                                        }
                                        HorizontalDivider(color = colors.hairline)
                                        displayTracks.forEachIndexed { idx, track ->
                                            val alts = mergedAlternates[track.uniqueKey].orEmpty()
                                            SongRowItem(
                                                track = track,
                                                isPlayingCurrent = currentPlayingKey == track.uniqueKey,
                                                isDownloaded = track.uniqueKey in downloadedKeys,
                                                showSourceBadge = true,
                                                mergedAlternateCount = alts.size,
                                                onClick = {
                                                    val index = playable.indexOf(track)
                                                    if (index >= 0) onPlayTrack(playable, index) else onInspectTrack(track, alts)
                                                },
                                                onDownloadClick = { onDownloadTrack(track) },
                                                onMoreClick = { onInspectTrack(track, alts) }
                                            )
                                            if (idx < displayTracks.lastIndex) {
                                                HorizontalDivider(modifier = Modifier.padding(start = 76.dp), color = colors.hairline)
                                            }
                                        }
                                        if (completion?.completed == true && (!completion.hasOfficialList || completion.unavailableCount > 0)) {
                                            HorizontalDivider(color = colors.hairline)
                                            Text(
                                                text = buildString {
                                                    if (!completion.hasOfficialList) append("未获取完整曲目表，暂用搜索结果。")
                                                    if (completion.unavailableCount > 0) append(completion.unavailableCount).append(" 首暂无可用直链，可能是网络超时或平台限制。")
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.textSecondary,
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                            )
                                            TextButton(onClick = { onCompleteAlbum(album, seedTracksForCompletion, false) }) {
                                                Text("重新检查专辑")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    SearchViewMode.ARTISTS -> {
                        items(groupedArtists, key = { "sart_${it.name}" }) { artist ->
                            val expanded = expandedGroupKey == "art_${artist.name}"
                            val downloadableCount = artist.tracks.count { it.isDownloadable }
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                                shape = RoundedCornerShape(14.dp),
                                color = colors.surfaceCard
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { expandedGroupKey = if (expanded) null else "art_${artist.name}" }
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(50.dp)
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
                                            Text(artist.name, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(
                                                text = "${artist.albums.size} 张专辑 · ${artist.tracks.size} 首可播",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = colors.textSecondary
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                onDownloadCategoryGroup(artist.tracks, "艺人「${artist.name}」", DownloadFolderMode.BY_ARTIST_ALBUM)
                                            },
                                            enabled = downloadableCount > 0,
                                            shape = RoundedCornerShape(10.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier.height(38.dp)
                                        ) {
                                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(15.dp), tint = colors.accentText)
                                            Spacer(Modifier.width(4.dp))
                                            Text("归档全下", style = MaterialTheme.typography.labelSmall, color = colors.accentText)
                                        }
                                        Icon(
                                            imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                            contentDescription = if (expanded) "收起" else "展开",
                                            tint = colors.textSecondary,
                                            modifier = Modifier.padding(start = 4.dp)
                                        )
                                    }

                                    if (expanded) {
                                        HorizontalDivider(color = colors.hairline)
                                        artist.tracks.forEachIndexed { idx, track ->
                                            val alts = alternatesByKey[track.uniqueKey].orEmpty()
                                            SongRowItem(
                                                track = track,
                                                isPlayingCurrent = currentPlayingKey == track.uniqueKey,
                                                isDownloaded = track.uniqueKey in downloadedKeys,
                                                showSourceBadge = true,
                                                mergedAlternateCount = alts.size,
                                                onClick = { onPlayTrack(artist.tracks, idx) },
                                                onDownloadClick = { onDownloadTrack(track) },
                                                onMoreClick = { onInspectTrack(track, alts) }
                                            )
                                            if (idx < artist.tracks.lastIndex) {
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

            // Honest hidden-items bar
            if (snap.hiddenTotalCount > 0 && !snap.stageAInProgress && viewMode != SearchViewMode.ALBUMS) {
                item {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = colors.surfaceCard
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.Info, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "已过滤 ${snap.hiddenTotalCount} 首无直链/试听片段",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textSecondary,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onToggleShowHidden) {
                                Text(if (searchState.showHiddenRows) "隐藏" else "查看")
                            }
                            IconButton(onClick = onRetryHidden, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "重试探测被过滤的歌曲", tint = colors.accentText)
                            }
                        }
                    }
                }
            }
        }

        // Bottom Multi-Select Batch Action Bar
        if (searchState.multiSelectMode && viewMode == SearchViewMode.TRACKS) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                shape = RoundedCornerShape(16.dp),
                color = colors.surfaceElevated,
                shadowElevation = 8.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextButton(onClick = { onSelectAllVisible(visibleTracks) }) {
                        val allPicked = visibleTracks.isNotEmpty() && searchState.selectedKeys.size == visibleTracks.size
                        Text(if (allPicked) "全不选" else "全选")
                    }
                    Text(
                        text = "已选 ${searchState.selectedKeys.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        enabled = searchState.selectedKeys.isNotEmpty(),
                        onClick = { onDownloadSelected(visibleTracks, true) }
                    ) {
                        Text("仅下歌词")
                    }
                    Button(
                        enabled = searchState.selectedKeys.isNotEmpty(),
                        onClick = { onDownloadSelected(visibleTracks, false) },
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accentFill, contentColor = Color.White),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.height(44.dp)
                    ) {
                        Text("下载 (${searchState.selectedKeys.size})")
                    }
                }
            }
        }
    }
}
