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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.History
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lenomusic.android.ui.state.AppViewModel
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.lenomusic.android.data.StorageStatus
import com.lenomusic.android.ui.components.MetaBadge
import com.lenomusic.android.ui.components.SongRowItem
import com.lenomusic.android.ui.state.LibraryRoute
import com.lenomusic.android.ui.theme.*
import com.lenomusic.engine.model.AlbumOrder
import com.lenomusic.engine.model.AlbumGroup
import com.lenomusic.engine.model.ArtistGroup
import com.lenomusic.engine.model.FormatUtils
import com.lenomusic.engine.model.LanguageGroup
import com.lenomusic.engine.model.PlaylistGroup
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.TrackClassifier
import com.lenomusic.engine.model.TrackLanguage

/**
 * Apple Music style Library hierarchy:
 * Home (Grouped Category List + 2-column Recently Added grid)
 * -> Songs / Albums (2-col grid -> AlbumDetail) / Artists (-> ArtistDetail) / Languages (-> LanguageDetail) / Favorites / Lossless
 */
@Composable
fun LibraryScreen(
    viewModel: AppViewModel,
    route: LibraryRoute,
    homeScroll: LazyListState,
    openAlbumWall: () -> Unit,
    localTracks: List<SongTrack>,
    trackLanguages: Map<String, TrackLanguage>,
    favorites: Set<String>,
    storageStatus: StorageStatus,
    currentPlayingKey: String?,
    onNavigate: (LibraryRoute) -> Unit,
    onPopBack: () -> Unit,
    onPlayTrack: (List<SongTrack>, Int) -> Unit,
    onPlayAll: (List<SongTrack>, Boolean) -> Unit,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit,
    onRequestPublicStorageAccess: () -> Unit,
    onGoToSearch: () -> Unit,
    onInspectTrack: (SongTrack) -> Unit,
    bottomContentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    val personal = viewModel.personalLists.collectAsStateWithLifecycle().value
    val history = viewModel.listeningHistory.collectAsStateWithLifecycle().value
    val playlists = remember(localTracks) { TrackClassifier.groupByPlaylist(localTracks) }
    // Exclude tracks downloaded inside 歌单/<name>/ from Albums & Artists so importing a 60-track
    // multi-artist playlist never clutters Albums and Artists with dozens of 1-song artists.
    val standaloneTracks = remember(localTracks) { localTracks.filter { it.playlistName.isBlank() } }
    val albums = remember(standaloneTracks) { TrackClassifier.groupByAlbum(standaloneTracks) }
    val artists = remember(standaloneTracks) { TrackClassifier.groupByArtist(standaloneTracks) }
    val languages = remember(localTracks, trackLanguages) { TrackClassifier.groupByLanguage(localTracks, trackLanguages) }
    val favoriteTracks = remember(localTracks, favorites) { localTracks.filter { it.uniqueKey in favorites } }
    val losslessTracks = remember(localTracks) { localTracks.filter { it.isLossless } }

    when (route) {
        LibraryRoute.Home -> LibraryHomeView(
            scroll = homeScroll,
            currentPlayingKey = currentPlayingKey,
            onInspectTrack = onInspectTrack,
            localTracks = localTracks,
            historyCount = history.size,
            playlistCount = playlists.size + personal.size,
            albumCount = albums.size,
            artistCount = artists.size,
            languageCount = languages.size,
            favoriteCount = favoriteTracks.size,
            losslessCount = losslessTracks.size,
            albums = albums,
            storageStatus = storageStatus,
            onNavigate = onNavigate,
            onPlayTrack = onPlayTrack,
            onRefresh = onRefresh,
            onOpenSettings = onOpenSettings,
            onRequestPublicStorageAccess = onRequestPublicStorageAccess,
            onGoToSearch = onGoToSearch,
            bottomContentPadding = bottomContentPadding,
            modifier = modifier
        )

        LibraryRoute.ListeningHistory -> ListeningPage(
            viewModel, null, history, localTracks, currentPlayingKey, onPopBack, bottomContentPadding
        )

        is LibraryRoute.Personal -> personal.firstOrNull { it.id == route.id }?.let { list ->
            ListeningPage(viewModel, list, emptyList(), localTracks, currentPlayingKey, onPopBack, bottomContentPadding)
        } ?: Unit

        LibraryRoute.Playlists -> PlaylistsListView(
            viewModel = viewModel,
            personal = personal,
            playlists = playlists,
            onBack = onPopBack,
            onOpenPlaylist = { onNavigate(LibraryRoute.PlaylistDetail(it.name)) },
            bottomContentPadding = bottomContentPadding,
            modifier = modifier
        )

        is LibraryRoute.PlaylistDetail -> {
            val group = playlists.firstOrNull { it.name == route.playlistName }
            val sizeLabel = group?.totalSizeBytes?.takeIf { it > 0L }?.let { " · ${FormatUtils.formatSize(it)}" }.orEmpty()
            TrackCollectionView(
                title = route.playlistName,
                subtitle = "本地歌单 · ${group?.tracks?.size ?: 0} 首$sizeLabel",
                tracks = group?.tracks.orEmpty(),
                emptyHint = "该歌单目录下暂无音频文件。",
                currentPlayingKey = currentPlayingKey,
                onBack = onPopBack,
                onPlayTrack = onPlayTrack,
                onPlayAll = onPlayAll,
                onInspectTrack = onInspectTrack,
                bottomContentPadding = bottomContentPadding,
                modifier = modifier
            )
        }

        LibraryRoute.Songs -> LibrarySongs(
            viewModel, localTracks, currentPlayingKey, onPopBack, onPlayTrack, onInspectTrack,
            bottomContentPadding, modifier
        )

        LibraryRoute.Favorites -> TrackCollectionView(
            title = "收藏",
            subtitle = "${favoriteTracks.size} 首收藏曲目",
            tracks = favoriteTracks,
            emptyHint = "在播放页或曲目菜单中点亮红心，喜爱的歌曲就会归档在这里。",
            currentPlayingKey = currentPlayingKey,
            onBack = onPopBack,
            onPlayTrack = onPlayTrack,
            onPlayAll = onPlayAll,
            onInspectTrack = onInspectTrack,
            bottomContentPadding = bottomContentPadding,
            modifier = modifier
        )

        LibraryRoute.Lossless -> TrackCollectionView(
            title = "无损专区",
            subtitle = "${losslessTracks.size} 首 FLAC / APE / WAV 无损母带",
            tracks = losslessTracks,
            emptyHint = "在搜索页勾选「无损 FLAC」筛选并下载后，无损音频会自动收录于此。",
            currentPlayingKey = currentPlayingKey,
            onBack = onPopBack,
            onPlayTrack = onPlayTrack,
            onPlayAll = onPlayAll,
            onInspectTrack = onInspectTrack,
            bottomContentPadding = bottomContentPadding,
            modifier = modifier
        )

        LibraryRoute.Albums -> AlbumsGridView(
            openAlbumWall = openAlbumWall,
            albums = albums,
            onBack = onPopBack,
            onOpenAlbum = { onNavigate(LibraryRoute.AlbumDetail(it.key)) },
            bottomContentPadding = bottomContentPadding,
            modifier = modifier
        )

        LibraryRoute.Artists -> ArtistsListView(
            artists = artists,
            onBack = onPopBack,
            onOpenArtist = { onNavigate(LibraryRoute.ArtistDetail(it.name)) },
            bottomContentPadding = bottomContentPadding,
            modifier = modifier
        )

        LibraryRoute.Languages -> LanguagesListView(
            languages = languages,
            onBack = onPopBack,
            onOpenLanguage = { onNavigate(LibraryRoute.LanguageDetail(it.language)) },
            bottomContentPadding = bottomContentPadding,
            modifier = modifier
        )

        is LibraryRoute.AlbumDetail -> {
            val album = remember(localTracks, route.albumKey) {
                TrackClassifier.groupByAlbum(localTracks).firstOrNull { it.key == route.albumKey }
            }
            AlbumDetailView(
                viewModel = viewModel,
                album = album,
                currentPlayingKey = currentPlayingKey,
                onBack = onPopBack,
                onOpenArtist = { artistName -> onNavigate(LibraryRoute.ArtistDetail(artistName)) },
                onPlayTrack = onPlayTrack,
                onPlayAll = onPlayAll,
                onInspectTrack = onInspectTrack,
                bottomContentPadding = bottomContentPadding,
                modifier = modifier
            )
        }

        is LibraryRoute.ArtistDetail -> {
            val artist = artists.firstOrNull { it.name.equals(route.artistName, ignoreCase = true) }
            ArtistDetailView(
                artist = artist,
                artistNameFallback = route.artistName,
                currentPlayingKey = currentPlayingKey,
                onBack = onPopBack,
                onOpenAlbum = { onNavigate(LibraryRoute.AlbumDetail(it.key)) },
                onPlayTrack = onPlayTrack,
                onPlayAll = onPlayAll,
                onInspectTrack = onInspectTrack,
                bottomContentPadding = bottomContentPadding,
                modifier = modifier
            )
        }

        is LibraryRoute.LanguageDetail -> {
            val group = languages.firstOrNull { it.language == route.language }
            TrackCollectionView(
                title = route.language.label,
                subtitle = "${route.language.subtitle} · ${group?.tracks?.size ?: 0} 首",
                tracks = group?.tracks.orEmpty(),
                currentPlayingKey = currentPlayingKey,
                onBack = onPopBack,
                onPlayTrack = onPlayTrack,
                onPlayAll = onPlayAll,
                onInspectTrack = onInspectTrack,
                bottomContentPadding = bottomContentPadding,
                modifier = modifier
            )
        }
    }
}

@Composable
private fun LibraryHomeView(
    scroll: LazyListState,
    currentPlayingKey: String?,
    onInspectTrack: (SongTrack) -> Unit,
    localTracks: List<SongTrack>,
    historyCount: Int,
    playlistCount: Int,
    albumCount: Int,
    artistCount: Int,
    languageCount: Int,
    favoriteCount: Int,
    losslessCount: Int,
    albums: List<AlbumGroup>,
    storageStatus: StorageStatus,
    onNavigate: (LibraryRoute) -> Unit,
    onPlayTrack: (List<SongTrack>, Int) -> Unit,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit,
    onRequestPublicStorageAccess: () -> Unit,
    onGoToSearch: () -> Unit,
    bottomContentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    val colors = LenoTheme.colors

    val columns = LocalAlbumColumns.current
    Column(modifier.fillMaxSize().musicCanvas(colors)) {
        if (colors.usesBar) ClassicBar(
            title = "资料库",
            pinned = true,
            leading = { ClassicKey("刷新本地曲库", onRefresh, Icons.Rounded.Refresh) },
            trailing = { ClassicKey("设置", onOpenSettings, Icons.Rounded.Settings) }
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = scroll,
            contentPadding = bottomContentPadding
        ) {
            item {
                if (colors.isJade) {
                    Box(Modifier.fillMaxWidth().padding(bottom = 6.dp).height(94.dp)) {
                        RiverPanel(Modifier.matchParentSize())
                        CatSeal(Modifier.align(Alignment.BottomEnd).padding(10.dp).size(22.dp))
                    }
                } else if (colors.isTape) TapeBanner() else if (colors.isClassic) Spacer(Modifier.height(12.dp)) else Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 16.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (colors.isDaylight) DaylightPreview(Modifier.padding(end = 12.dp).size(46.dp))
                    Text(
                        text = "资料库",
                        style = if (colors.isDaylight) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.displaySmall,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onRefresh, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "刷新本地曲库", tint = colors.textSecondary)
                    }
                    IconButton(onClick = onOpenSettings, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Rounded.Settings, contentDescription = "设置", tint = colors.textPrimary)
                    }
                }
            }

            if (!storageStatus.usingPublicMusicDir) {
                item {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(LenoRadii.card),
                        color = colors.accentText.copy(alpha = 0.10f)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                Text(
                                    text = "开启公共音乐目录，卸载不丢歌",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.textPrimary
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = "授权后下载将存入 内部存储/Music/MeowMusic，并自动迁移已有曲目",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textSecondary
                                )
                            }
                            Button(
                                onClick = onRequestPublicStorageAccess,
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = colors.accentFill, contentColor = Color.White),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text("去开启", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }

            // Apple Music Style Category Navigation List (with disclosure chevrons)
            item {
                val categories = listOf(
                    CategoryEntry(Icons.AutoMirrored.Rounded.QueueMusic, "歌单", playlistCount, LibraryRoute.Playlists),
                    CategoryEntry(Icons.Rounded.MusicNote, "歌曲", localTracks.size, LibraryRoute.Songs),
                    CategoryEntry(Icons.Rounded.Album, "专辑", albumCount, LibraryRoute.Albums),
                    CategoryEntry(Icons.Rounded.Person, "艺人", artistCount, LibraryRoute.Artists),
                    CategoryEntry(Icons.Rounded.Language, "语言", languageCount, LibraryRoute.Languages),
                    CategoryEntry(Icons.Rounded.Favorite, "收藏", favoriteCount, LibraryRoute.Favorites),
                    CategoryEntry(Icons.Rounded.History, "播放历史", historyCount, LibraryRoute.ListeningHistory),
                    CategoryEntry(Icons.Rounded.HighQuality, "无损专区", losslessCount, LibraryRoute.Lossless)
                )

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .musicGroup(colors),
                    shape = RoundedCornerShape(if (colors.isClassic) 11.dp else LenoRadii.card),
                    color = colors.surfaceCard
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        val groups = categories.chunked(if (columns >= 3) 2 else 1)
                        groups.forEachIndexed { idx, group ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                group.forEachIndexed { col, item ->
                                    if (col > 0) Spacer(Modifier.width(1.dp).height(30.dp).background(colors.hairline))
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(if (colors.isJade) 48.dp else 54.dp)
                                            .clickable { onNavigate(item.route) }
                                            .padding(horizontal = 16.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (colors.isClassic) {
                                            val tint = when (item.route) {
                                                LibraryRoute.Playlists -> Color(0xFF4079BD)
                                                LibraryRoute.Songs -> Color(0xFFE77519)
                                                LibraryRoute.Albums -> Color(0xFF805AB5)
                                                LibraryRoute.Artists -> Color(0xFF358457)
                                                LibraryRoute.Languages -> Color(0xFF1596B2)
                                                LibraryRoute.ListeningHistory -> Color(0xFF497BA4)
                                                LibraryRoute.Favorites -> Color(0xFFD63847)
                                                else -> Color(0xFF414955)
                                            }
                                            ClassicTile(item.icon, tint)
                                        } else Icon(
                                            imageVector = item.icon,
                                            contentDescription = null,
                                            tint = colors.accentText,
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Spacer(Modifier.width(14.dp))
                                        Text(
                                            text = item.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = colors.textPrimary,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (item.count > 0) {
                                            Text(
                                                text = item.count.toString(),
                                                style = MaterialTheme.typography.labelMedium,
                                                color = colors.textSecondary
                                            )
                                            Spacer(Modifier.width(4.dp))
                                        }
                                        Icon(
                                            imageVector = Icons.Rounded.ChevronRight,
                                            contentDescription = null,
                                            tint = colors.textSecondary.copy(alpha = 0.6f),
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                            if (idx < groups.lastIndex) HorizontalDivider(
                                Modifier.padding(start = if (colors.isClassic || columns >= 3) 0.dp else 52.dp),
                                color = colors.hairline
                            )
                        }
                    }
                }
            }

            if (localTracks.isEmpty()) {
                item {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 16.dp),
                        shape = RoundedCornerShape(LenoRadii.card),
                        color = colors.surfaceCard
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("本地曲库还是空的", style = MaterialTheme.typography.headlineSmall, color = colors.textPrimary)
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "前往搜索页聚合检索五大音源，下载的无损歌曲会按专辑、艺人、语种自动归档在这里。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textSecondary
                            )
                            Spacer(Modifier.height(18.dp))
                            Button(
                                onClick = onGoToSearch,
                                colors = ButtonDefaults.buttonColors(containerColor = colors.accentFill, contentColor = Color.White),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.height(48.dp)
                            ) {
                                Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("前往多源搜索", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            } else {
                item {
                    if (colors.isJade) JadeSection("最近添加") else Text(
                        text = "最近添加",
                        style = MaterialTheme.typography.headlineSmall.letterpress(colors.isClassic),
                        color = colors.textPrimary,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 12.dp)
                    )
                }

                val rows = albums.take(maxOf(6, columns * 2)).chunked(columns)
                items(rows) { pair ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        pair.forEach { album ->
                            AlbumGridCard(
                                album = album,
                                onClick = { onNavigate(LibraryRoute.AlbumDetail(album.key)) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        repeat(columns - pair.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }

                // Quick access to recent individual tracks below
                item {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "最近曲目",
                            style = MaterialTheme.typography.headlineSmall.letterpress(colors.isClassic),
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "查看全部",
                            style = MaterialTheme.typography.labelLarge.letterpress(colors.isClassic),
                            color = colors.accentText,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onNavigate(LibraryRoute.Songs) }
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                        )
                    }
                }

                item {
                    val classic = colors.isClassic
                    Surface(
                        color = colors.surfaceCard,
                        modifier = if (colors.isJade || colors.isTape) Modifier.fillMaxWidth().padding(horizontal = 16.dp).musicGroup(colors)
                            else if (classic) Modifier.fillMaxWidth().padding(horizontal = 16.dp).tableBevel()
                            else Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(if (colors.usesBar) 11.dp else 0.dp)
                    ) {
                        Column {
                            localTracks.take(5).forEachIndexed { index, track ->
                                SongRowItem(
                                    track = track, isPlayingCurrent = currentPlayingKey == track.uniqueKey,
                                    isDownloaded = true, showSourceBadge = false,
                                    onClick = { onPlayTrack(localTracks, index) },
                                    onLongClick = { onInspectTrack(track) }
                                )
                                if (index < minOf(4, localTracks.lastIndex)) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(start = if (classic) 0.dp else 76.dp),
                                        thickness = if (classic) androidx.compose.ui.unit.Dp.Hairline else 1.dp,
                                        color = colors.hairline
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class CategoryEntry(
    val icon: ImageVector,
    val title: String,
    val count: Int,
    val route: LibraryRoute
)

@Composable
internal fun SubPageTopBar(
    title: String,
    onBack: () -> Unit
) {
    val colors = LenoTheme.colors
    if (colors.usesBar) ClassicBar(title, onBack) else Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回资料库", tint = colors.accentText)
        }
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun PlayShuffleActionRow(
    tracks: List<SongTrack>,
    onPlayAll: (List<SongTrack>, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LenoTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Button(
            onClick = { onPlayAll(tracks, false) },
            enabled = tracks.isNotEmpty(),
            colors = ButtonDefaults.buttonColors(containerColor = colors.accentFill, contentColor = Color.White),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.weight(1f).height(48.dp)
        ) {
            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
            Text("播放", style = MaterialTheme.typography.labelLarge)
        }
        OutlinedButton(
            onClick = { onPlayAll(tracks, true) },
            enabled = tracks.isNotEmpty(),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.weight(1f).height(48.dp)
        ) {
            Icon(Icons.Rounded.Shuffle, contentDescription = null, tint = colors.accentText, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("随机播放", style = MaterialTheme.typography.labelLarge, color = colors.accentText)
        }
    }
}

@Composable
private fun TrackCollectionView(
    title: String,
    subtitle: String,
    tracks: List<SongTrack>,
    currentPlayingKey: String?,
    onBack: () -> Unit,
    onPlayTrack: (List<SongTrack>, Int) -> Unit,
    onPlayAll: (List<SongTrack>, Boolean) -> Unit,
    onInspectTrack: (SongTrack) -> Unit,
    bottomContentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    emptyHint: String = "暂无符合该分类的本地歌曲。"
) {
    val colors = LenoTheme.colors
    LazyColumn(
        modifier = modifier.fillMaxSize().musicCanvas(colors),
        contentPadding = bottomContentPadding
    ) {
        item {
            SubPageTopBar(title = title, onBack = onBack)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)
            )
            if (tracks.isNotEmpty()) {
                PlayShuffleActionRow(tracks = tracks, onPlayAll = onPlayAll)
            }
        }
        if (tracks.isEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    shape = RoundedCornerShape(LenoRadii.card),
                    color = colors.surfaceCard
                ) {
                    Text(
                        text = emptyHint,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(20.dp)
                    )
                }
            }
        } else {
            itemsIndexed(tracks, key = { _, t -> "${title}_${t.localPath.ifBlank { t.uniqueKey }}" }) { index, track ->
                Surface(color = colors.surfaceCard, modifier = Modifier.fillMaxWidth()) {
                    Column {
                        SongRowItem(
                            track = track,
                            isPlayingCurrent = currentPlayingKey == track.uniqueKey,
                            isDownloaded = true,
                            showSourceBadge = false,
                            onClick = { onPlayTrack(tracks, index) },
                            onMoreClick = { onInspectTrack(track) }
                        )
                        if (index < tracks.lastIndex) {
                            HorizontalDivider(modifier = Modifier.padding(start = 76.dp), color = colors.hairline)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AlbumsGridView(
    openAlbumWall: () -> Unit,
    albums: List<AlbumGroup>,
    onBack: () -> Unit,
    onOpenAlbum: (AlbumGroup) -> Unit,
    bottomContentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    val colors = LenoTheme.colors
    val columns = LocalAlbumColumns.current
    val pairs = remember(albums, columns) { albums.chunked(columns) }
    LazyColumn(
        modifier = modifier.fillMaxSize().musicCanvas(colors),
        contentPadding = bottomContentPadding
    ) {
        item {
            SubPageTopBar(title = "专辑（${albums.size}）", onBack = onBack)
            if (albums.isNotEmpty()) {
                OutlinedButton(onClick = openAlbumWall, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    Icon(Icons.Rounded.Album, null)
                    Spacer(Modifier.width(8.dp))
                    Text("浏览专辑封面墙")
                }
            }
        }
        if (albums.isEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    shape = RoundedCornerShape(LenoRadii.card),
                    color = colors.surfaceCard
                ) {
                    Text(
                        text = "下载歌曲后将自动按专辑封面聚类展示。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(20.dp)
                    )
                }
            }
        } else {
            items(pairs) { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    pair.forEach { album ->
                        AlbumGridCard(album = album, onClick = { onOpenAlbum(album) }, modifier = Modifier.weight(1f))
                    }
                    repeat(columns - pair.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun AlbumGridCard(
    album: AlbumGroup,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LenoTheme.colors
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(if (colors.usesBar) 4.dp else 14.dp))
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .musicCover(colors)
                .clip(RoundedCornerShape(if (colors.usesBar) 2.dp else 14.dp))
                .background(colors.surfaceCard),
            contentAlignment = Alignment.Center
        ) {
            if (album.coverUrl.isNotBlank()) {
                AsyncImage(
                    model = album.coverUrl,
                    contentDescription = "${album.title} 专辑封面",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else if (LocalAlbumColumns.current >= 3) {
                TabletSleeve(album.title)
            } else {
                Icon(
                    imageVector = Icons.Rounded.Album,
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(44.dp)
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = album.title,
            style = MaterialTheme.typography.titleMedium.letterpress(colors.isClassic),
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = "${album.artist} · ${album.tracks.size} 首",
            style = MaterialTheme.typography.labelMedium.letterpress(colors.isClassic),
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun AlbumDetailView(
    viewModel: AppViewModel,
    album: AlbumGroup?,
    currentPlayingKey: String?,
    onBack: () -> Unit,
    onOpenArtist: (String) -> Unit,
    onPlayTrack: (List<SongTrack>, Int) -> Unit,
    onPlayAll: (List<SongTrack>, Boolean) -> Unit,
    onInspectTrack: (SongTrack) -> Unit,
    bottomContentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    val colors = LenoTheme.colors
    LazyColumn(
        modifier = modifier.fillMaxSize().musicCanvas(colors),
        contentPadding = bottomContentPadding
    ) {
        item {
            SubPageTopBar(title = "专辑", onBack = onBack)
        }
        if (album == null) {
            item {
                Text(
                    text = "本地曲库中暂未找到该专辑的其他曲目。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(20.dp)
                )
            }
            return@LazyColumn
        }
        item {
            if (colors.isJade) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.fillMaxWidth(0.42f).aspectRatio(1f).mount(), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Album, null, tint = paper)
                        if (album.coverUrl.isNotBlank()) AsyncImage(album.coverUrl, album.title,
                            Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    }
                    Column(Modifier.padding(start = 16.dp)) {
                        Text(album.title, style = MaterialTheme.typography.headlineSmall, color = pine,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(album.artist, Modifier.clickable { onOpenArtist(album.artist) }.padding(vertical = 12.dp),
                            color = colors.accentText, style = MaterialTheme.typography.titleMedium)
                        Text("${album.tracks.size} 首 · ${FormatUtils.formatSize(album.totalSizeBytes)}",
                            style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                        if (album.hasLossless) MetaBadge(text = "无损", highlighted = true)
                    }
                }
            } else Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(216.dp)
                        .clip(RoundedCornerShape(LenoRadii.heroArt))
                        .background(colors.surfaceCard),
                    contentAlignment = Alignment.Center
                ) {
                    if (album.coverUrl.isNotBlank()) {
                        AsyncImage(
                            model = album.coverUrl,
                            contentDescription = "${album.title} 封面",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(Icons.Rounded.Album, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(56.dp))
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = album.title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.textPrimary
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = album.artist,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.accentText,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onOpenArtist(album.artist) }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (album.hasLossless) MetaBadge(text = "无损", highlighted = true)
                    Text(
                        text = "${album.tracks.size} 首歌曲 · ${FormatUtils.formatSize(album.totalSizeBytes)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary
                    )
                }
            }
            PlayShuffleActionRow(tracks = album.tracks, onPlayAll = onPlayAll)
        }
        if (album.tracks.first().album.isNotBlank()) item("collection") {
            AlbumTools(album, viewModel)
        }
        val multi = album.tracks.any { it.discNumber > 1 }
        itemsIndexed(album.tracks, key = { _, t -> "alb_${t.localPath}" }) { index, track ->
            Surface(color = colors.surfaceCard, modifier = Modifier.fillMaxWidth()) {
                Column {
                    if (multi && track.discNumber != album.tracks.getOrNull(index - 1)?.discNumber) {
                        Text(if (track.discNumber > 0) "Disc " + track.discNumber else "碟号未知",
                            Modifier.fillMaxWidth().background(colors.chipContainer).padding(horizontal = 16.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.labelLarge, color = colors.accentText)
                    }
                    SongRowItem(
                        track = track,
                        isPlayingCurrent = currentPlayingKey == track.uniqueKey,
                        isDownloaded = true,
                        showSourceBadge = false,
                        titlePrefix = AlbumOrder.label(track),
                        onClick = { onPlayTrack(album.tracks, index) },
                        onMoreClick = { onInspectTrack(track) }
                    )
                    if (index < album.tracks.lastIndex) {
                        HorizontalDivider(modifier = Modifier.padding(start = 76.dp), color = colors.hairline)
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtistsListView(
    artists: List<ArtistGroup>,
    onBack: () -> Unit,
    onOpenArtist: (ArtistGroup) -> Unit,
    bottomContentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    val colors = LenoTheme.colors
    LazyColumn(
        modifier = modifier.fillMaxSize().musicCanvas(colors),
        contentPadding = bottomContentPadding
    ) {
        item { SubPageTopBar(title = "艺人（${artists.size}）", onBack = onBack) }
        itemsIndexed(artists, key = { _, a -> a.name }) { idx, artist ->
            Surface(color = colors.surfaceCard, modifier = Modifier.fillMaxWidth()) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenArtist(artist) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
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
                                AsyncImage(
                                    model = artist.coverUrl,
                                    contentDescription = artist.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(Icons.Rounded.Person, contentDescription = null, tint = colors.textSecondary)
                            }
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(artist.name, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                            Text(
                                text = "${artist.albums.size} 张专辑 · ${artist.tracks.size} 首歌曲",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textSecondary
                            )
                        }
                        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = colors.textSecondary.copy(alpha = 0.6f))
                    }
                    if (idx < artists.lastIndex) {
                        HorizontalDivider(modifier = Modifier.padding(start = 80.dp), color = colors.hairline)
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtistDetailView(
    artist: ArtistGroup?,
    artistNameFallback: String,
    currentPlayingKey: String?,
    onBack: () -> Unit,
    onOpenAlbum: (AlbumGroup) -> Unit,
    onPlayTrack: (List<SongTrack>, Int) -> Unit,
    onPlayAll: (List<SongTrack>, Boolean) -> Unit,
    onInspectTrack: (SongTrack) -> Unit,
    bottomContentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    val colors = LenoTheme.colors
    LazyColumn(
        modifier = modifier.fillMaxSize().musicCanvas(colors),
        contentPadding = bottomContentPadding
    ) {
        item { SubPageTopBar(title = artist?.name ?: artistNameFallback, onBack = onBack) }
        if (artist == null) {
            item {
                Text(
                    text = "本地曲库中暂未收录该艺人的歌曲。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(20.dp)
                )
            }
            return@LazyColumn
        }
        item {
            PlayShuffleActionRow(tracks = artist.tracks, onPlayAll = onPlayAll)
            if (artist.albums.isNotEmpty()) {
                Text(
                    text = "专辑（${artist.albums.size}）",
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.textPrimary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(artist.albums, key = { it.key }) { album ->
                        AlbumGridCard(
                            album = album,
                            onClick = { onOpenAlbum(album) },
                            modifier = Modifier.width(136.dp)
                        )
                    }
                }
            }
            Text(
                text = "全部歌曲（${artist.tracks.size}）",
                style = MaterialTheme.typography.headlineSmall,
                color = colors.textPrimary,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 8.dp)
            )
        }
        itemsIndexed(artist.tracks, key = { _, t -> "art_${t.localPath}" }) { idx, track ->
            Surface(color = colors.surfaceCard, modifier = Modifier.fillMaxWidth()) {
                Column {
                    SongRowItem(
                        track = track,
                        isPlayingCurrent = currentPlayingKey == track.uniqueKey,
                        isDownloaded = true,
                        showSourceBadge = false,
                        onClick = { onPlayTrack(artist.tracks, idx) },
                        onMoreClick = { onInspectTrack(track) }
                    )
                    if (idx < artist.tracks.lastIndex) {
                        HorizontalDivider(modifier = Modifier.padding(start = 76.dp), color = colors.hairline)
                    }
                }
            }
        }
    }
}

@Composable
private fun LanguagesListView(
    languages: List<LanguageGroup>,
    onBack: () -> Unit,
    onOpenLanguage: (LanguageGroup) -> Unit,
    bottomContentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    val colors = LenoTheme.colors
    LazyColumn(
        modifier = modifier.fillMaxSize().musicCanvas(colors),
        contentPadding = bottomContentPadding
    ) {
        item {
            SubPageTopBar(title = "按语言分类", onBack = onBack)
            Text(
                text = "根据歌曲元数据与本地歌词自动识别语种，点击可整组播放或随机播放。",
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
        }
        itemsIndexed(languages, key = { _, g -> g.language.id }) { idx, group ->
            Surface(color = colors.surfaceCard, modifier = Modifier.fillMaxWidth()) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenLanguage(group) }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.accentText.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            if (group.coverUrl.isNotBlank()) {
                                AsyncImage(
                                    model = group.coverUrl,
                                    contentDescription = group.language.label,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(Icons.Rounded.Language, contentDescription = null, tint = colors.accentText)
                            }
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(group.language.label, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                            Text(
                                text = "${group.language.subtitle} · ${group.tracks.size} 首",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textSecondary
                            )
                        }
                        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = colors.textSecondary.copy(alpha = 0.6f))
                    }
                    if (idx < languages.lastIndex) {
                        HorizontalDivider(modifier = Modifier.padding(start = 78.dp), color = colors.hairline)
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistsListView(
    viewModel: AppViewModel,
    personal: List<com.lenomusic.android.data.PersonalList>,
    playlists: List<PlaylistGroup>,
    onBack: () -> Unit,
    onOpenPlaylist: (PlaylistGroup) -> Unit,
    bottomContentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    val colors = LenoTheme.colors
    LazyColumn(
        modifier = modifier.fillMaxSize().musicCanvas(colors),
        contentPadding = bottomContentPadding
    ) {
        item {
            SubPageTopBar(title = "歌单", onBack = onBack)
        }
        personalListRows(viewModel, personal)
        item {
            Text(
                text = "已下载的歌单",
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
        }
        if (playlists.isEmpty()) {
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    shape = RoundedCornerShape(LenoRadii.card),
                    color = colors.surfaceCard
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.QueueMusic,
                            contentDescription = null,
                            tint = colors.textSecondary,
                            modifier = Modifier.size(36.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text("还没有下载的歌单", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "在「发现」点进精选歌单或在「搜索 → 导入歌单」批量下载后，歌单会自动完整收录在这里。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )
                    }
                }
            }
        } else {
            itemsIndexed(playlists, key = { _, g -> g.name }) { idx, group ->
                Surface(color = colors.surfaceCard, modifier = Modifier.fillMaxWidth()) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenPlaylist(group) }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(colors.accentText.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center
                            ) {
                                if (group.coverUrl.isNotBlank()) {
                                    AsyncImage(
                                        model = group.coverUrl,
                                        contentDescription = group.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Icon(
                                        Icons.AutoMirrored.Rounded.QueueMusic,
                                        contentDescription = null,
                                        tint = colors.accentText
                                    )
                                }
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = group.name,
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
                                    val sz = group.totalSizeBytes.takeIf { it > 0L }?.let { " · ${FormatUtils.formatSize(it)}" }.orEmpty()
                                    Text(
                                        text = "${group.tracks.size} 首$sz",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (group.hasLossless) {
                                        MetaBadge(text = "FLAC", highlighted = true)
                                    }
                                }
                            }
                            Icon(
                                Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                tint = colors.textSecondary.copy(alpha = 0.6f)
                            )
                        }
                        if (idx < playlists.lastIndex) {
                            HorizontalDivider(modifier = Modifier.padding(start = 84.dp), color = colors.hairline)
                        }
                    }
                }
            }
        }
    }
}
