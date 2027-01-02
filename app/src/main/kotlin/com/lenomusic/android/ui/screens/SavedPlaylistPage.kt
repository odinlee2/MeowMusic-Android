package com.lenomusic.android.ui.screens

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lenomusic.android.data.SavedPlaylist
import com.lenomusic.android.ui.state.AppViewModel
import com.lenomusic.engine.discovery.DiscoverPlaylistCard
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.playlist.PlaylistLinkResult

@Composable
internal fun SavedPlaylistPage(
    vm: AppViewModel, card: DiscoverPlaylistCard, saved: SavedPlaylist?, local: List<SongTrack>,
    folder: List<SongTrack>, back: () -> Unit, padding: PaddingValues, modifier: Modifier
) {
    val discovery by vm.discoverState.collectAsStateWithLifecycle()
    var snapshot by remember(card.bookmarkKey) { mutableStateOf(saved?.items.orEmpty()) }
    var result by remember(card.bookmarkKey) { mutableStateOf<PlaylistLinkResult?>(null) }
    var attempt by remember(card.bookmarkKey) { mutableIntStateOf(0) }
    LaunchedEffect(card.bookmarkKey, attempt) {
        result = null
        val updated = vm.loadOnlinePlaylist(card, refreshBookmark = true)
        if (updated.ok) snapshot = updated.items
        result = updated
    }
    val fallback = snapshot.isEmpty() && folder.isNotEmpty()
    val rows = remember(snapshot, folder) {
        snapshot.ifEmpty {
            folder.map { com.lenomusic.engine.playlist.ImportTrackItem(it.name, it.artist, it.album,
                it.durationSec, platform = it.source.id, platformId = it.id) }
        }
    }
    DiscoverPlaylistDetailView(
        card = card, localTracks = local, saved = saved != null,
        onSavedChange = { vm.setPlaylistSaved(card, it, snapshot) },
        onRetry = { attempt++ }, tracks = rows, loading = result == null,
        resolvingTrackKey = discovery.resolvingItemKey,
        errorMessage = result?.takeUnless { it.ok }?.error.orEmpty(), onBack = back,
        onImportAll = { vm.importDiscoverPlaylistToBatch(card) },
        onPlayItem = { items, index ->
            if (fallback) vm.playFromList(folder, index) else vm.playDiscoverItem(items, index)
        },
        onDownloadItem = { vm.downloadDiscoverItem(it, card.name) },
        bottomContentPadding = padding, modifier = modifier
    )
}
