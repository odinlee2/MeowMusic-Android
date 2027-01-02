package com.lenomusic.android.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.sp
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
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material3.IconToggleButton
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import com.lenomusic.engine.discovery.Exploration
import kotlin.math.roundToInt
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.lenomusic.android.ui.components.MetaBadge
import com.lenomusic.android.ui.state.DiscoverUiState
import com.lenomusic.android.ui.state.LocalSmartMix
import com.lenomusic.android.ui.theme.*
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
    onExploration: (Exploration) -> Unit,
    onHide: (SongTrack?, DiscoverPlaylistCard?) -> Unit,
    onRestore: () -> Unit,
    onSelectCategory: (String) -> Unit,
    savedPlaylists: List<com.lenomusic.android.data.SavedPlaylist>,
    localTracks: List<SongTrack>,
    onSavePlaylist: (DiscoverPlaylistCard, Boolean) -> Unit,
    onOpenPlaylist: (DiscoverPlaylistCard) -> Unit,
    onClosePlaylistDetail: () -> Unit,
    onImportPlaylistToBatch: (DiscoverPlaylistCard) -> Unit,
    onPlayRadioList: (List<SongTrack>, Int) -> Unit,
    onDownloadTrack: (SongTrack) -> Unit,
    onPlaySmartMix: (LocalSmartMix) -> Unit,
    onPlayDiscoverItem: (List<ImportTrackItem>, Int) -> Unit,
    onDownloadDiscoverItem: (ImportTrackItem) -> Unit,
    bottomContentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    LaunchedEffect(Unit) {
        onEnsureInitialLoad()
    }

    val colors = LenoTheme.colors
    val homeScroll = rememberLazyListState()
    var showAllRadio by rememberSaveable { mutableStateOf(false) }
    val recommendedScroll = rememberLazyListState()
    val categoryScroll = rememberLazyListState()
    val savedKeys = remember(savedPlaylists) { savedPlaylists.mapTo(hashSetOf()) { it.bookmarkKey } }
    val openedPlaylist = state.openedPlaylist
    if (openedPlaylist != null) {
        DiscoverPlaylistDetailView(
            card = openedPlaylist,
            localTracks = localTracks,
            saved = openedPlaylist.bookmarkKey in savedKeys,
            onSavedChange = { onSavePlaylist(openedPlaylist, it) },
            onRetry = { onOpenPlaylist(openedPlaylist) },
            tracks = state.openedPlaylistTracks.ifEmpty {
                savedPlaylists.firstOrNull { it.bookmarkKey == openedPlaylist.bookmarkKey }?.items.orEmpty()
            },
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

    var tuning by rememberSaveable { mutableStateOf(false) }
    if (tuning) ExplorationDialog(state.exploration, state.hiddenCount, onRestore,
        { tuning = false }, { tuning = false; onExploration(it) })
    LaunchedEffect(state.mixRevision) {
        showAllRadio = false
        recommendedScroll.scrollToItem(0)
    }
    val queue = remember(state.radioTracks) { state.radioTracks.map { it.track } }
    BoxWithConstraints(modifier.fillMaxSize().musicCanvas(colors)) {
        val columns = ((maxWidth - 24.dp) / 164.dp).toInt().coerceIn(2, 5)
        val cardWidth = ((maxWidth - 40.dp) / 2).coerceIn(138.dp, 206.dp)
        val rows = remember(state.categoryPlaylists, columns) { state.categoryPlaylists.chunked(columns) }
        LazyColumn(
            state = homeScroll,
            modifier = Modifier.fillMaxSize(),
            contentPadding = bottomContentPadding
        ) {
            item("header") {
                if (colors.usesBar) ClassicBar("发现", leading = {
                    if (colors.isJade) CatSeal(Modifier.padding(10.dp).size(24.dp))
                }, trailing = {
                    ClassicKey("刷新推荐", onRefreshAll, Icons.Rounded.Refresh)
                }) else Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("发现", style = MaterialTheme.typography.displaySmall, color = colors.textPrimary,
                        modifier = Modifier.weight(1f))
                    IconButton(onClick = onRefreshAll) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "刷新推荐", tint = colors.textSecondary)
                    }
                }
            }
            item("radio") {
                RadioHero(
                    summary = if (state.exploration == Exploration.RANDOM) "随机探索不同曲风" else tasteSummary,
                    loading = state.loadingRadio,
                    hasQueue = queue.isNotEmpty(),
                    onPlay = { if (queue.isEmpty()) onRefreshRadio() else onPlayRadioList(queue, 0) },
                    onRefresh = { showAllRadio = false; onRefreshRadio() }
                )
            }
            item("exploration") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { tuning = true }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                        Icon(Icons.Rounded.Tune, null, Modifier.size(18.dp), tint = colors.accentText)
                        Text("  探索度 · " + state.exploration.label, color = colors.accentText)
                    }
                    Spacer(Modifier.weight(1f))
                    if (state.loadingRadio) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.accentText)
                    else if (queue.isNotEmpty()) Text("本轮 " + queue.size + " 首", style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary)
                }
                if (state.radioNotice.isNotEmpty()) Text(state.radioNotice,
                    Modifier.padding(horizontal = 20.dp, vertical = 6.dp), color = colors.textSecondary,
                    style = MaterialTheme.typography.labelMedium)
            }
            if (queue.isNotEmpty()) {
                val visible = if (showAllRadio) state.radioTracks else state.radioTracks.take(2)
                item("radio-gap") { Spacer(Modifier.height(10.dp)) }
                itemsIndexed(visible, key = { index, _ -> "radio-$index" }) { idx, item ->
                    RadioTrackRow(
                        item = item,
                        onHide = { onHide(item.track, null) },
                        first = idx == 0,
                        last = idx == visible.lastIndex,
                        isPlayingCurrent = currentPlayingKey == item.track.uniqueKey,
                        onPlay = { onPlayRadioList(queue, idx) },
                        onDownload = { onDownloadTrack(item.track) }
                    )
                }
                if (queue.size > 2) {
                    item("expand") {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            TextButton(onClick = { showAllRadio = !showAllRadio }) {
                                Text(if (showAllRadio) "收起" else "全部 ${queue.size} 首", color = colors.accentText)
                                Icon(if (showAllRadio) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = null, tint = colors.accentText, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }

            if (state.forYouPlaylists.isNotEmpty() || state.loadingForYou) {
                item("personalized") {
                    SectionHeader("为你推荐", state.loadingForYou)
                    LazyRow(
                        state = recommendedScroll,
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        items(state.forYouPlaylists, key = { it.id }) { card ->
                            PlaylistSquareCard(card, { onOpenPlaylist(card) }, { onHide(null, card) },
                            card.bookmarkKey in savedKeys, { onSavePlaylist(card, it) }, Modifier.width(cardWidth))
                        }
                    }
                }
            }

            if (localSmartMixes.isNotEmpty()) {
                item("mixes") {
                    SectionHeader("本地精选")
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        items(localSmartMixes, key = { it.id }) { mix ->
                            SmartMixCard(mix) { onPlaySmartMix(mix) }
                        }
                    }
                }
            }

            item("genres") {
                SectionHeader("探索曲风", state.loadingCategory)
                LazyRow(
                    state = categoryScroll,
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(DiscoveryEngine.CURATED_CATEGORIES, key = { it }) { cat ->
                        val selected = state.selectedCategory == cat
                        Surface(
                            selected = selected,
                            onClick = { onSelectCategory(cat) },
                            shape = CircleShape,
                            color = if (selected) colors.accentFill else colors.surfaceCard,
                            contentColor = if (selected) Color.White else colors.textSecondary
                        ) {
                            Text(cat, style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp))
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                if (!state.loadingCategory && state.categoryPlaylists.isEmpty()) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        TextButton(onClick = { onSelectCategory(state.selectedCategory) }) {
                            Text("暂时没有歌单，点此重试", color = colors.accentText)
                        }
                    }
                }
            }
            items(rows, key = { "genre-" + it.first().id }) { row ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    row.forEach { card ->
                        PlaylistSquareCard(card, { onOpenPlaylist(card) }, { onHide(null, card) },
                            card.bookmarkKey in savedKeys, { onSavePlaylist(card, it) }, Modifier.weight(1f))
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String, loading: Boolean = false) {
    val colors = LenoTheme.colors
    if (colors.isJade) return JadeSection(title, loading)
    Row(Modifier.padding(start = 20.dp, top = 28.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.headlineSmall, color = colors.textPrimary)
        if (loading) {
            Spacer(Modifier.width(12.dp))
            CircularProgressIndicator(Modifier.size(16.dp), color = colors.accentText, strokeWidth = 2.dp)
        }
    }
}

@Composable
private fun RadioHero(summary: String, loading: Boolean, hasQueue: Boolean, onPlay: () -> Unit, onRefresh: () -> Unit) {
    if (LenoTheme.colors.isDaylight) return DaylightRadio(summary, loading, hasQueue, onPlay, onRefresh)
    if (LenoTheme.colors.isTape) return TapeRadio(summary, loading, hasQueue, onPlay, onRefresh)
    if (LenoTheme.colors.isJade) return JadeRadio(summary, loading, hasQueue, onPlay, onRefresh)
    if (LenoTheme.colors.isClassic) {
        ClassicRadio(summary, loading, hasQueue, onPlay, onRefresh)
        return
    }
    val dark = LenoTheme.colors.isDark
    val gradient = if (dark) listOf(Color(0xFF441635), Color(0xFF902746), Color(0xFFD96363))
        else listOf(Color(0xFF781735), Color(0xFFBE3053), Color(0xFFFF936E))
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp).clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(gradient))
    ) {
        VinylArt(Modifier.matchParentSize())
        Column(Modifier.padding(22.dp)) {
            Text("私人漫游 FM", style = MaterialTheme.typography.headlineSmall, fontSize = 25.sp,
                lineHeight = 32.sp, color = Color.White)
            Spacer(Modifier.height(8.dp))
            Text(summary, style = MaterialTheme.typography.bodyMedium, color = Color.White,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth(0.64f))
            Spacer(Modifier.height(26.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onPlay, enabled = hasQueue || !loading,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White,
                        contentColor = Color(0xFF981F40), disabledContainerColor = Color.White.copy(alpha = 0.9f),
                        disabledContentColor = Color(0xFF981F40))
                ) {
                    if (loading && !hasQueue) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Color(0xFF981F40))
                    } else {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(4.dp))
                    Text(when { hasQueue -> "开始漫游"; loading -> "匹配中"; else -> "生成电台" })
                }
                if (hasQueue) {
                    IconButton(onClick = onRefresh, enabled = !loading,
                        modifier = Modifier.background(Color.Black.copy(alpha = 0.2f), CircleShape)) {
                        if (loading) CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                        else Icon(Icons.Rounded.Refresh, contentDescription = "换一批", tint = Color.White)
                    }
                }
            }
        }
    }
}

// The record is drawn locally so the header remains complete offline.
@Composable
private fun VinylArt(modifier: Modifier) {
    Canvas(modifier) {
        val r = minOf(size.height * 0.62f, size.width * 0.34f)
        val center = Offset(size.width - r * 0.39f, size.height * 0.52f)
        val black = Color(0xFF18131F)
        val sheen = Color(0xFF564856)
        drawCircle(Color.Black.copy(alpha = 0.15f), r * 1.03f, center + Offset(0f, r * 0.05f))
        drawCircle(Brush.sweepGradient(listOf(black, sheen, black, black, sheen, black, black), center), r, center)
        repeat(24) { i ->
            drawCircle(Color.White.copy(alpha = if (i % 6 == 0) 0.18f else 0.08f),
                r * (0.43f + i * 0.024f), center, style = Stroke(0.65.dp.toPx()))
        }
        drawCircle(Color(0xFFFFD2AD), r * 0.37f, center)
        drawCircle(Color(0xFFFF846F), r * 0.31f, center)
        drawCircle(black, r * 0.055f, center)
        drawCircle(Color.White.copy(alpha = 0.6f), r * 0.065f, center, style = Stroke(1.dp.toPx()))
    }
}

@Composable
private fun SmartMixCard(mix: LocalSmartMix, onPlay: () -> Unit) {
    val colors = LenoTheme.colors
    val (icon, tint) = when (mix.id) {
        "artist" -> Icons.Rounded.MusicNote to colors.accentFill
        "unheard" -> Icons.Rounded.MusicNote to colors.accentFill
        "heavy" -> Icons.Rounded.Repeat to Color(0xFFC52A55)
        "rediscover" -> Icons.Rounded.History to Color(0xFF6C54B3)
        "lossless" -> Icons.Rounded.GraphicEq to Color(0xFF008575)
        else -> Icons.Rounded.NightsStay to Color(0xFF396BBF)
    }
    Surface(onClick = onPlay, shape = RoundedCornerShape(LenoRadii.card), color = colors.surfaceCard) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (colors.isJade) Box(Modifier.size(42.dp).jadeStone(pale = true), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = pine)
            } else if (colors.isClassic) ClassicTile(icon, tint) else Box(Modifier.size(48.dp).background(tint, CircleShape), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = Color.White)
            }
            Spacer(Modifier.width(12.dp))
            Column {
                Text(mix.title, color = colors.textPrimary, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text("${mix.tracks.size} 首", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
            }
        }
    }
}

@Composable
private fun RadioTrackRow(
    item: RadioTrackItem,
    onHide: () -> Unit,
    first: Boolean,
    last: Boolean,
    isPlayingCurrent: Boolean,
    onPlay: () -> Unit,
    onDownload: () -> Unit
) {
    val colors = LenoTheme.colors
    val track = item.track
    val rowFrame = if (colors.isClassic) {
        val top = if (first) 11.dp else 0.dp
        val bottom = if (last) 11.dp else 0.dp
        Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(top, top, bottom, bottom))
            .background(colors.surfaceCard)
    } else Modifier
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(rowFrame)
            .clickable(onClick = onPlay)
            .padding(start = if (colors.isClassic) 10.dp else 20.dp, end = if (colors.isClassic) 0.dp else 10.dp,
                top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .musicCover(colors)
                .clip(RoundedCornerShape(if (colors.isClassic) 2.dp else 12.dp))
                .background(colors.chipContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = colors.textSecondary)
            if (track.coverUrl.isNotBlank()) {
                AsyncImage(model = track.coverUrl, contentDescription = null,
                    contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.name,
                style = MaterialTheme.typography.titleMedium,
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
                    style = MaterialTheme.typography.labelMedium,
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
        IconButton(onClick = onHide, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Rounded.RemoveCircleOutline, "不感兴趣", tint = colors.textSecondary, modifier = Modifier.size(19.dp))
        }
        IconButton(onClick = onDownload, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Rounded.Download, contentDescription = "下载 ${track.name}", tint = colors.textSecondary, modifier = Modifier.size(21.dp))
        }
    }
}

@Composable
private fun PlaylistSquareCard(
    card: DiscoverPlaylistCard,
    onClick: () -> Unit,
    onHide: () -> Unit,
    saved: Boolean,
    onSavedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LenoTheme.colors
    Column(modifier = modifier.clickable(onClick = onClick)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .musicCover(colors)
                .clip(RoundedCornerShape(if (colors.usesBar) 2.dp else 16.dp))
                .background(colors.chipContainer)
        ) {
            Icon(Icons.Rounded.MusicNote, null, Modifier.align(Alignment.Center).size(32.dp), tint = colors.textSecondary)
            if (card.coverUrl.isNotBlank()) {
                AsyncImage(
                    model = card.coverUrl,
                    contentDescription = card.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            PlaylistHeart(saved, onSavedChange, Modifier.align(Alignment.BottomStart), overlay = true)
            IconButton(onClick = onHide, modifier = Modifier.align(Alignment.BottomEnd).size(48.dp)) {
                Icon(Icons.Rounded.RemoveCircleOutline, "不感兴趣",
                    Modifier.background(Color.Black.copy(alpha = .55f), CircleShape).padding(5.dp).size(18.dp), tint = Color.White)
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
        Spacer(Modifier.height(10.dp))
        Text(
            text = card.name,
            style = MaterialTheme.typography.bodyLarge,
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
internal fun PlaylistHeart(saved: Boolean, onChange: (Boolean) -> Unit,
                           modifier: Modifier = Modifier, overlay: Boolean = false) {
    val colors = LenoTheme.colors
    IconToggleButton(checked = saved, onCheckedChange = onChange, modifier = modifier.size(48.dp)) {
        Icon(if (saved) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            if (saved) "取消收藏歌单" else "收藏歌单",
            modifier = if (overlay) Modifier.background(Color.Black.copy(alpha = .60f), CircleShape)
                .padding(5.dp).size(19.dp) else Modifier.size(25.dp),
            tint = when {
                saved -> if (overlay || colors.isDark) Color(0xFFFF657D) else Color(0xFFD92348)
                overlay -> Color.White
                else -> colors.textSecondary
            })
    }
}

@Composable
internal fun DiscoverPlaylistDetailView(
    card: DiscoverPlaylistCard,
    localTracks: List<SongTrack>,
    saved: Boolean,
    onSavedChange: (Boolean) -> Unit,
    onRetry: () -> Unit,
    tracks: List<ImportTrackItem>,
    loading: Boolean,
    resolvingTrackKey: String?,
    errorMessage: String,
    onBack: () -> Unit,
    onImportAll: () -> Unit,
    onPlayItem: (List<ImportTrackItem>, Int) -> Unit,
    onDownloadItem: (ImportTrackItem) -> Unit,
    bottomContentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    val colors = LenoTheme.colors
    val offline = remember(localTracks) { com.lenomusic.android.data.OfflineIndex(localTracks) }
    val available = remember(tracks, offline) { tracks.map { offline.match(it) != null } }
    val localOnly = errorMessage.isNotBlank() && available.any { it }
    val playable = remember(tracks, localOnly, available) {
        if (localOnly) tracks.filterIndexed { i, _ -> available[i] } else tracks
    }
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .musicCanvas(colors),
        contentPadding = bottomContentPadding
    ) {
        item {
            if (colors.usesBar) ClassicBar("精选歌单", onBack) else Row(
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
                        PlaylistHeart(saved, onSavedChange)
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onPlayItem(playable, 0) },
                            enabled = playable.isNotEmpty() && (errorMessage.isBlank() || localOnly),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = colors.accentFill, contentColor = Color.White),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.PlayArrow, null, Modifier.size(20.dp))
                            Text(if (localOnly) "播放离线歌曲" else "播放全部")
                        }
                        TextButton(onClick = onImportAll, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, null, Modifier.size(19.dp), tint = colors.accentText)
                            Text(" 整单下载", color = colors.accentText)
                        }
                    }
                }
            }
        }

        if (loading && tracks.isEmpty()) {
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
                    text = if (tracks.isEmpty()) errorMessage else "暂时无法更新，显示上次保存的曲目表",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.signalDanger,
                    modifier = Modifier.padding(16.dp)
                )
                TextButton(onClick = onRetry, modifier = Modifier.padding(horizontal = 10.dp)) {
                    Text("重新加载", color = colors.accentText)
                }
            }
        }
        if (tracks.isNotEmpty()) {
            itemsIndexed(tracks, key = { idx, t -> "${idx}_${t.platformId}_${t.title}" }) { idx, item ->
                val itemKey = "${item.platform}:${item.platformId}:${item.title}"
                val isResolving = resolvingTrackKey == itemKey
                Surface(color = colors.surfaceCard, modifier = Modifier.fillMaxWidth()) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isResolving) {
                                    if (localOnly && available[idx]) onPlayItem(playable, available.take(idx).count { it })
                                    else onPlayItem(tracks, idx)
                                }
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
                            if (available[idx]) {
                                Text("可离线", color = colors.signalSuccess, style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 6.dp))
                            } else if (isResolving) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = colors.accentText
                                )
                            } else {
                                IconButton(onClick = { onDownloadItem(item) }, modifier = Modifier.size(48.dp)) {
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExplorationDialog(
    current: Exploration, hidden: Int, restore: () -> Unit, dismiss: () -> Unit, apply: (Exploration) -> Unit
) {
    val colors = LenoTheme.colors
    var position by rememberSaveable { mutableStateOf(current.ordinal.toFloat()) }
    val selected = Exploration.entries[position.roundToInt().coerceIn(0, 3)]
    AlertDialog(onDismissRequest = dismiss, containerColor = colors.surfaceCard,
        title = { Text("推荐探索度", color = colors.textPrimary) },
        text = {
            Column {
                Text(selected.label, color = colors.accentText, style = MaterialTheme.typography.titleMedium)
                Slider(value = position, onValueChange = { position = it }, steps = 2, valueRange = 0f..3f,
                    colors = SliderDefaults.colors(activeTrackColor = colors.accentText, inactiveTrackColor = colors.chipContainer),
                    thumb = {
                        when {
                            colors.isTape -> TapeThumb()
                            colors.isClassic -> Box(Modifier.size(24.dp).classicChrome(true))
                            colors.isJade -> Box(Modifier.size(24.dp).jadeStone(pale = true))
                            else -> Box(Modifier.size(21.dp).background(colors.accentText, CircleShape))
                        }
                    })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("熟悉", color = colors.textSecondary)
                    Text("探索", color = colors.textSecondary)
                }
                Spacer(Modifier.height(14.dp))
                val (known, related, explore) = selected.weights
                Text("熟悉 $known%  ·  相似 $related%  ·  探索 $explore%", color = colors.textPrimary,
                    style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(8.dp))
                Text("私人 FM 和为你推荐会按这个比例尝试选取内容，曲目不足时自动调整。点 ⊖ 可隐藏歌曲或歌单 90 天。",
                    color = colors.textSecondary, style = MaterialTheme.typography.bodyMedium)
                if (hidden > 0) TextButton(onClick = { dismiss(); restore() }) {
                    Text("恢复全部隐藏项（$hidden）", color = colors.accentText)
                }
            }
        },
        confirmButton = { TextButton(onClick = { apply(selected) }) { Text("应用", color = colors.accentText) } },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消", color = colors.textSecondary) } })
}
