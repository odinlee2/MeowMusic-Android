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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.lenomusic.android.ui.components.MetaBadge
import com.lenomusic.android.ui.state.DiscoverUiState
import com.lenomusic.android.ui.state.LocalSmartMix
import com.lenomusic.android.ui.theme.LenoRadii
import com.lenomusic.android.ui.theme.LenoTheme
import com.lenomusic.engine.discovery.DiscoverPlaylistCard
import com.lenomusic.engine.discovery.DiscoveryEngine
import com.lenomusic.engine.discovery.RadioTrackItem
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.playlist.ImportTrackItem

/**
 * Unauthenticated local-taste Discovery & Personal Radio FM screen:
 * - Personal Radio FM built from local favorites, listening stats, and top artists
 * - Offline Local Smart Mixes (Heavy Rotation, Rediscover, Lossless Gems, Late-Night Instrumental)
 * - Personalized "For You" Curated Playlists
 * - Genre Curated Playlist Plaza + Full Playlist Detail inspection with instant streaming & batch import
 */
@Composable
fun DiscoverScreen(
    state: DiscoverUiState,
    localSmartMixes: List<LocalSmartMix>,
    tasteSummary: String,
    currentPlayingKey: String?,
    onEnsureInitialLoad: () -> Unit,
    onRefreshRadio: () -> Unit,
    onRefreshAll: () -> Unit,
    onSelectCategory: (String) -> Unit,
    onOpenPlaylist: (DiscoverPlaylistCard) -> Unit,
    onClosePlaylistDetail: () -> Unit,
    onImportPlaylistToBatch: (DiscoverPlaylistCard) -> Unit,
    onPlayRadioList: (List<SongTrack>, Int) -> Unit,
    onDownloadTrack: (SongTrack) -> Unit,
    onPlaySmartMix: (LocalSmartMix) -> Unit,
    onPlayDiscoverItem: (ImportTrackItem) -> Unit,
    onDownloadDiscoverItem: (ImportTrackItem) -> Unit,
    bottomContentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    LaunchedEffect(Unit) {
        onEnsureInitialLoad()
    }

    val openedPlaylist = state.openedPlaylist
    if (openedPlaylist != null) {
        DiscoverPlaylistDetailView(
            card = openedPlaylist,
            tracks = state.openedPlaylistTracks,
            loading = state.loadingPlaylistDetail,
            resolvingTrackKey = state.resolvingItemKey,
            errorMessage = state.playlistDetailError,
            onBack = onClosePlaylistDetail,
            onImportAll = { onImportPlaylistToBatch(openedPlaylist) },
            onPlayItem = onPlayDiscoverItem,
            onDownloadItem = onDownloadDiscoverItem,
            bottomContentPadding = bottomContentPadding,
            modifier = modifier
        )
        return
    }

    val colors = LenoTheme.colors
    var showAllRadio by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(colors.surfaceCanvas),
        contentPadding = bottomContentPadding
    ) {
        // Large Header
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp, top = 16.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "发现",
                    style = MaterialTheme.typography.displaySmall,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onRefreshAll, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "刷新推荐", tint = colors.textSecondary)
                }
            }
        }

        // 1. Personal Radio FM Hero Card
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                shape = RoundedCornerShape(18.dp),
                color = colors.surfaceCard
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        colors.accentFill.copy(alpha = 0.18f),
                                        colors.accentText.copy(alpha = 0.06f)
                                    )
                                )
                            )
                            .padding(16.dp)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.Radio,
                                    contentDescription = null,
                                    tint = colors.accentText,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "私人漫游 FM",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.textPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                if (state.loadingRadio) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = colors.accentText
                                    )
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = tasteSummary,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = {
                                        if (state.radioTracks.isNotEmpty()) {
                                            onPlayRadioList(state.radioTracks.map { it.track }, 0)
                                        } else {
                                            onRefreshRadio()
                                        }
                                    },
                                    enabled = !state.loadingRadio,
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colors.accentFill,
                                        contentColor = Color.White
                                    ),
                                    modifier = Modifier.height(42.dp)
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (state.radioTracks.isNotEmpty()) "开始漫游 (${state.radioTracks.size})" else "生成漫游电台")
                                }
                                OutlinedButton(
                                    onClick = onRefreshRadio,
                                    enabled = !state.loadingRadio,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.height(42.dp)
                                ) {
                                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.accentText)
                                    Spacer(Modifier.width(4.dp))
                                    Text("换一批", color = colors.accentText)
                                }
                            }
                        }
                    }

                    if (state.loadingRadio && state.radioTracks.isEmpty()) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(2.dp),
                            color = colors.accentText,
                            trackColor = colors.hairline
                        )
                        Text(
                            text = "正在根据你的本地曲库与收藏匹配相似无损歌曲…",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.textSecondary,
                            modifier = Modifier.padding(16.dp)
                        )
                    } else if (state.radioTracks.isNotEmpty()) {
                        val visibleRadio = if (showAllRadio) state.radioTracks else state.radioTracks.take(5)
                        val fullQueue = state.radioTracks.map { it.track }
                        HorizontalDivider(color = colors.hairline)
                        visibleRadio.forEachIndexed { idx, item ->
                            RadioTrackRow(
                                item = item,
                                isPlayingCurrent = currentPlayingKey == item.track.uniqueKey,
                                onPlay = { onPlayRadioList(fullQueue, idx) },
                                onDownload = { onDownloadTrack(item.track) }
                            )
                            if (idx < visibleRadio.lastIndex) {
                                HorizontalDivider(modifier = Modifier.padding(start = 70.dp), color = colors.hairline)
                            }
                        }
                        if (state.radioTracks.size > 5) {
                            HorizontalDivider(color = colors.hairline)
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center
                            ) {
                                TextButton(onClick = { showAllRadio = !showAllRadio }) {
                                    Text(
                                        text = if (showAllRadio) "收起漫游列表" else "展开全部 ${state.radioTracks.size} 首漫游推荐",
                                        color = colors.accentText
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Local Smart Mixes (Instant Offline Personalization)
        if (localSmartMixes.isNotEmpty()) {
            item {
                SectionHeader(title = "本地智能合集", subtitle = "纯离线画像 · 零流量即点即播")
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(localSmartMixes, key = { it.id }) { mix ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = colors.surfaceCard,
                            modifier = Modifier
                                .width(156.dp)
                                .clickable { onPlaySmartMix(mix) }
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Rounded.AutoAwesome,
                                        contentDescription = null,
                                        tint = colors.accentText,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = mix.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "${mix.subtitle} · ${mix.tracks.size} 首",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. Personalized "For You" Playlists
        if (state.forYouPlaylists.isNotEmpty() || state.loadingForYou) {
            item {
                SectionHeader(title = "为你推荐歌单", subtitle = "基于你的常听艺人、红心收藏与相似偏好")
                if (state.loadingForYou && state.forYouPlaylists.isEmpty()) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(2.dp),
                        color = colors.accentText
                    )
                } else {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(state.forYouPlaylists, key = { "fy_${it.id}" }) { card ->
                            PlaylistSquareCard(
                                card = card,
                                onClick = { onOpenPlaylist(card) },
                                modifier = Modifier.width(146.dp)
                            )
                        }
                    }
                }
            }
        }

        // 4. Curated Genre Playlist Plaza
        item {
            SectionHeader(title = "曲风歌单广场", subtitle = "点进歌单可直接试听单曲或整单无损导入")
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(DiscoveryEngine.CURATED_CATEGORIES) { cat ->
                    val selected = state.selectedCategory == cat
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectCategory(cat) },
                        label = { Text(cat, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = colors.accentText.copy(alpha = 0.14f),
                            selectedLabelColor = colors.accentText
                        )
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            if (state.loadingCategory && state.categoryPlaylists.isEmpty()) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(2.dp),
                    color = colors.accentText
                )
            }
        }

        val rows = state.categoryPlaylists.chunked(2)
        items(rows, key = { pair -> pair.joinToString("_") { it.id } }) { pair ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                PlaylistSquareCard(
                    card = pair[0],
                    onClick = { onOpenPlaylist(pair[0]) },
                    modifier = Modifier.weight(1f)
                )
                if (pair.size > 1) {
                    PlaylistSquareCard(
                        card = pair[1],
                        onClick = { onOpenPlaylist(pair[1]) },
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String, subtitle: String) {
    val colors = LenoTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 10.dp)
    ) {
        Text(text = title, style = MaterialTheme.typography.titleLarge, color = colors.textPrimary)
        Spacer(Modifier.height(2.dp))
        Text(text = subtitle, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
    }
}

@Composable
private fun RadioTrackRow(
    item: RadioTrackItem,
    isPlayingCurrent: Boolean,
    onPlay: () -> Unit,
    onDownload: () -> Unit
) {
    val colors = LenoTheme.colors
    val track = item.track
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onPlay)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.chipContainer),
            contentAlignment = Alignment.Center
        ) {
            if (track.coverUrl.isNotBlank()) {
                AsyncImage(
                    model = track.coverUrl,
                    contentDescription = track.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = colors.textSecondary)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.name,
                style = MaterialTheme.typography.titleSmall,
                color = if (isPlayingCurrent) colors.accentText else colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = track.artist.ifBlank { "未知艺人" },
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (track.ext.isNotBlank()) {
                    MetaBadge(text = track.ext.uppercase(), highlighted = track.isLossless)
                }
            }
            if (item.reason.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = item.reason,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.accentText.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        IconButton(onClick = onDownload, modifier = Modifier.size(42.dp)) {
            Icon(Icons.Rounded.Download, contentDescription = "下载 ${track.name}", tint = colors.accentText, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun PlaylistSquareCard(
    card: DiscoverPlaylistCard,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LenoTheme.colors
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.chipContainer)
        ) {
            if (card.coverUrl.isNotBlank()) {
                AsyncImage(
                    model = card.coverUrl,
                    contentDescription = card.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            if (card.playCountText.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color.Black.copy(alpha = 0.55f),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                ) {
                    Text(
                        text = card.playCountText,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = card.name,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        val sub = card.reason.ifBlank {
            if (card.trackCount > 0) "${card.trackCount} 首" else card.creator
        }
        if (sub.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = sub,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DiscoverPlaylistDetailView(
    card: DiscoverPlaylistCard,
    tracks: List<ImportTrackItem>,
    loading: Boolean,
    resolvingTrackKey: String?,
    errorMessage: String,
    onBack: () -> Unit,
    onImportAll: () -> Unit,
    onPlayItem: (ImportTrackItem) -> Unit,
    onDownloadItem: (ImportTrackItem) -> Unit,
    bottomContentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    val colors = LenoTheme.colors
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(colors.surfaceCanvas),
        contentPadding = bottomContentPadding
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = colors.textPrimary)
                }
                Text(
                    text = "精选歌单",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(LenoRadii.card),
                color = colors.surfaceCard,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(86.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.chipContainer)
                        ) {
                            if (card.coverUrl.isNotBlank()) {
                                AsyncImage(
                                    model = card.coverUrl,
                                    contentDescription = card.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = card.name,
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.textPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(4.dp))
                            val meta = listOfNotNull(
                                card.creator.takeIf { it.isNotBlank() },
                                "${if (tracks.isNotEmpty()) tracks.size else card.trackCount} 首"
                            ).joinToString(" · ")
                            Text(text = meta, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                            if (card.reason.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                MetaBadge(text = card.reason, highlighted = true)
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = onImportAll,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accentFill, contentColor = Color.White),
                        modifier = Modifier.fillMaxWidth().height(44.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("整单多源无损匹配下载")
                    }
                }
            }
        }

        if (loading) {
            item {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = colors.accentText)
                    Spacer(Modifier.height(6.dp))
                    Text("正在拉取歌单完整曲目表…", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                }
            }
        } else if (errorMessage.isNotBlank()) {
            item {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.signalDanger,
                    modifier = Modifier.padding(16.dp)
                )
            }
        } else {
            itemsIndexed(tracks, key = { idx, t -> "${idx}_${t.platformId}_${t.title}" }) { idx, item ->
                val itemKey = "${item.platform}:${item.platformId}:${item.title}"
                val isResolving = resolvingTrackKey == itemKey
                Surface(color = colors.surfaceCard, modifier = Modifier.fillMaxWidth()) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isResolving) { onPlayItem(item) }
                                .padding(horizontal = 16.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${idx + 1}",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textSecondary,
                                modifier = Modifier.width(28.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val sub = listOf(item.artist, item.album).filter { it.isNotBlank() }.joinToString(" · ")
                                if (sub.isNotBlank()) {
                                    Text(
                                        text = sub,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (isResolving) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = colors.accentText
                                )
                            } else {
                                IconButton(onClick = { onDownloadItem(item) }, modifier = Modifier.size(42.dp)) {
                                    Icon(
                                        Icons.Rounded.Download,
                                        contentDescription = "下载 ${item.title}",
                                        tint = colors.accentText,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                        if (idx < tracks.lastIndex) {
                            HorizontalDivider(modifier = Modifier.padding(start = 44.dp), color = colors.hairline)
                        }
                    }
                }
            }
        }
    }
}
