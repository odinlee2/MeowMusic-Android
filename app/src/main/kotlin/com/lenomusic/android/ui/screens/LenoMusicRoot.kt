package com.lenomusic.android.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalDensity
import com.lenomusic.android.playback.PlaybackUiState
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import android.app.Activity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lenomusic.android.ui.components.LivingTrackCapsule
import com.lenomusic.android.ui.state.AppViewModel
import com.lenomusic.android.ui.state.LibraryRoute
import com.lenomusic.android.ui.state.RootTab
import com.lenomusic.android.ui.theme.*
import com.lenomusic.engine.model.DownloadStatus
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.TrackClassifier
import com.lenomusic.engine.model.TrackLanguage

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LenoMusicRoot(
    viewModel: AppViewModel,
    settings: com.lenomusic.android.data.AppSettings,
    libraryScroll: LazyListState = rememberLazyListState(),
    playback: PlaybackUiState = viewModel.playbackState.collectAsStateWithLifecycle().value,
    localTracks: List<SongTrack> = viewModel.localTracks.collectAsStateWithLifecycle().value,
    onRequestPublicStorageAccess: () -> Unit = {}
) {
    val colors = LenoTheme.colors
    val activeTab by viewModel.activeTab.collectAsStateWithLifecycle()
    val libraryBackStack by viewModel.libraryBackStack.collectAsStateWithLifecycle()
    val libraryRoute = libraryBackStack.lastOrNull() ?: LibraryRoute.Home
    val downloadsSeg by viewModel.downloadsSegment.collectAsStateWithLifecycle()
    val downloadsCategory by viewModel.downloadsCategory.collectAsStateWithLifecycle()
    val searchViewMode by viewModel.searchViewMode.collectAsStateWithLifecycle()
    val dspStore by viewModel.dspStore.collectAsStateWithLifecycle()
    val audioPath by viewModel.audioPath.collectAsStateWithLifecycle()
    val storageStatus by viewModel.storageStatus.collectAsStateWithLifecycle()
    val trackLanguages by viewModel.trackLanguages.collectAsStateWithLifecycle()
    val tasks by viewModel.downloadTasks.collectAsStateWithLifecycle()
    val history by viewModel.downloadHistory.collectAsStateWithLifecycle()
    val recentSearches by viewModel.recentSearches.collectAsStateWithLifecycle()
    val searchState by viewModel.searchState.collectAsStateWithLifecycle()
    val discoverState by viewModel.discoverState.collectAsStateWithLifecycle()
    val favorites by viewModel.favorites.collectAsStateWithLifecycle()
    val playStats by viewModel.playStats.collectAsStateWithLifecycle()
    val showNowPlaying by viewModel.showNowPlaying.collectAsStateWithLifecycle()
    val showSettings by viewModel.showSettings.collectAsStateWithLifecycle()
    val showDspStudio by viewModel.showDspStudio.collectAsStateWithLifecycle()
    val showPlaylistImport by viewModel.showPlaylistImport.collectAsStateWithLifecycle()
    val playlistImportState by viewModel.playlistImportState.collectAsStateWithLifecycle()
    val showLibraryTools by viewModel.showLibraryTools.collectAsStateWithLifecycle()
    val libraryToolsState by viewModel.libraryToolsState.collectAsStateWithLifecycle()
    val historyFilter by viewModel.historyFilter.collectAsStateWithLifecycle()
    val inspectTrack by viewModel.inspectTrack.collectAsStateWithLifecycle()
    val inspectAlternates by viewModel.inspectAlternates.collectAsStateWithLifecycle()
    val deleteCandidate by viewModel.deleteCandidate.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        viewModel.snackbarMessages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val downloadedKeys = remember(history, localTracks) {
        buildSet {
            history.filter { it.status == DownloadStatus.COMPLETED }.forEach { add(it.uniqueKey) }
            localTracks.forEach { add(it.uniqueKey) }
        }
    }
    val activeDownloadCount = remember(tasks) {
        tasks.count { it.status in setOf(DownloadStatus.QUEUED, DownloadStatus.RESOLVING, DownloadStatus.DOWNLOADING, DownloadStatus.TAGGING) }
    }

    val viewport = LocalWindowInfo.current.containerSize
    val landscape = viewport.width > viewport.height
    val density = LocalDensity.current.density
    val workspace = workspaceFor((viewport.width / density).toInt(), (viewport.height / density).toInt())
    var paneHidden by rememberSaveable { mutableStateOf(false) }
    val dual = workspace == Workspace.Dual && playback.currentTrack != null
    val docked = dual && !paneHidden
    val fullPlayer = showNowPlaying && !docked && playback.currentTrack != null
    LaunchedEffect(docked, showNowPlaying) {
        if (docked && showNowPlaying) viewModel.closeNowPlaying()
    }
    val overlay = showSettings || showDspStudio || showLibraryTools || showPlaylistImport ||
        inspectTrack != null || deleteCandidate != null
    var openWall by rememberSaveable { mutableStateOf(false) }
    var dismissed by remember(landscape) { mutableStateOf(false) }
    val libraryFront = activeTab == RootTab.LIBRARY &&
        (libraryRoute == LibraryRoute.Home || libraryRoute == LibraryRoute.Albums)
    val automatic = workspace == Workspace.Phone && landscape && !dismissed && (libraryFront || showNowPlaying)
    val wallAlbums = remember(localTracks) {
        TrackClassifier.groupByAlbum(localTracks.filter { it.playlistName.isBlank() })
    }
    val tapeTracks = remember(colors.isTape, wallAlbums, playback.currentTrack) {
        val song = playback.currentTrack
        if (colors.isTape && song != null) {
            wallAlbums.firstOrNull { album -> album.tracks.any { it.matchesRecording(song) } }?.tracks.orEmpty()
        } else emptyList()
    }
    val wallVisible = !overlay && (openWall || automatic) && wallAlbums.isNotEmpty()
    // The wall is opaque. Keep the browser/player state, but don't render their artwork or
    // expose hidden controls to accessibility services while the wall covers them.
    val behindWall = if (wallVisible) Modifier.drawWithContent { }.clearAndSetSemantics { } else Modifier
    val openAlbumWall: () -> Unit = { openWall = true }
    val closeAlbumWall: () -> Unit = { openWall = false; dismissed = true }

    val view = LocalView.current
    val window = (view.context as? Activity)?.window
    if (window != null) {
        val darkStage = if (wallVisible) colors.isClassic || colors.isTape
            else !colors.isDaylight && !colors.isJade && fullPlayer && !overlay
        SideEffect {
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !colors.isDark && !darkStage
                isAppearanceLightNavigationBars = !colors.isDark && !darkStage &&
                    (!colors.isClassic || showSettings || showDspStudio || showPlaylistImport || showLibraryTools)
            }
        }
    }

    // Predictive Back handling for overlays and nested Library/Discover pages
    BackHandler(
        enabled = showDspStudio || showNowPlaying || showSettings || showPlaylistImport || showLibraryTools ||
            (activeTab == RootTab.LIBRARY && libraryBackStack.size > 1) ||
            (activeTab == RootTab.DISCOVER && discoverState.openedPlaylist != null)
    ) {
        when {
            showDspStudio -> viewModel.closeDspStudio()
            showNowPlaying -> viewModel.closeNowPlaying()
            showPlaylistImport -> viewModel.closePlaylistImport()
            showLibraryTools -> viewModel.closeLibraryTools()
            showSettings -> viewModel.closeSettings()
            activeTab == RootTab.DISCOVER && discoverState.openedPlaylist != null -> viewModel.closeDiscoverPlaylist()
            else -> viewModel.popLibraryBack()
        }
    }

    val playerVisible = !wallVisible && !overlay
    val motionScene = when {
        !colors.isJade || showDspStudio || showLibraryTools || showPlaylistImport || inspectTrack != null || deleteCandidate != null -> null
        showSettings -> JadeScene.Preview
        wallVisible -> JadeScene.Wall
        fullPlayer || docked -> JadeScene.Player
        else -> JadeScene.Banner
    }
    val browser: @Composable (androidx.compose.ui.unit.Dp) -> Unit = { bottom ->
        TabContentHost(
            activeTab = activeTab,
            libraryRoute = libraryRoute,
            libraryScroll = libraryScroll,
            openAlbumWall = openAlbumWall,
            downloadsSeg = downloadsSeg,
            downloadsCategory = downloadsCategory,
            historyFilter = historyFilter,
            searchViewMode = searchViewMode,
            viewModel = viewModel,
            localTracks = localTracks,
            trackLanguages = trackLanguages,
            favorites = favorites,
            storageStatus = storageStatus,
            onRequestPublicStorageAccess = onRequestPublicStorageAccess,
            tasks = tasks,
            history = history,
            recentSearches = recentSearches,
            searchState = searchState,
            discoverState = discoverState,
            playStats = playStats,
            settings = settings,
            downloadedKeys = downloadedKeys,
            currentPlayingKey = playback.currentTrack?.uniqueKey,
            bottomContentPadding = PaddingValues(bottom = bottom)
        )
    }
    JadeSurface(Modifier.fillMaxSize().background(colors.surfaceCanvas), motionScene, settings.jadeMist, settings.jadeRipples, split = docked) {
        if (workspace != Workspace.Phone) {
            val playerWidth = (maxWidth * .39f).coerceIn(360.dp, 500.dp)
            Scaffold(
                modifier = behindWall,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                containerColor = colors.surfaceCanvas
            ) { innerPad ->
                Row(Modifier.fillMaxSize().padding(innerPad).consumeWindowInsets(innerPad)) {
                    TabletRail(
                        activeTab, activeDownloadCount, viewModel::selectTab,
                        wall = openAlbumWall.takeIf { wallAlbums.isNotEmpty() },
                        togglePane = if (dual) ({ paneHidden = !paneHidden }) else null,
                        expanded = docked, settings = viewModel::openSettings
                    )
                    VerticalDivider(color = colors.hairline)
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                            val columns = albumColumns(maxWidth.value.toInt())
                            CompositionLocalProvider(LocalAlbumColumns provides columns) {
                                browser(24.dp)
                            }
                        }
                        if (!docked && playback.currentTrack != null && !searchState.multiSelectMode) {
                            LivingTrackCapsule(playback,
                                onExpand = { if (dual) paneHidden = false else viewModel.openNowPlaying() },
                                onTogglePlayPause = viewModel::togglePlayPause, onNext = viewModel::nextTrack)
                        }
                    }
                    if (docked) {
                        VerticalDivider(color = colors.hairline)
                        Box(Modifier.width(playerWidth).fillMaxHeight()) {
                            NowPlayingView(
                                tapeTracks = tapeTracks,
                                playerVisible = playerVisible,
                                playback = playback,
                                audioPath = audioPath,
                                lyricMode = settings.lyricMode,
                                isFavorite = playback.currentTrack?.uniqueKey in favorites,
                                onWall = openAlbumWall.takeIf { wallAlbums.isNotEmpty() },
                                showDismissHeader = false,
                                onDismiss = {},
                                onTogglePlayPause = viewModel::togglePlayPause,
                                onNext = viewModel::nextTrack,
                                onPrevious = viewModel::previousTrack,
                                onSeekTo = viewModel::seekTo,
                                onCycleLoopMode = viewModel::cycleLoopMode,
                                onCycleLyricMode = viewModel::cycleLyricMode,
                                onToggleFavorite = viewModel::toggleFavorite,
                                onDownloadCurrent = { viewModel.downloadTrack(it) },
                                onInspectTrack = viewModel::openTrackDetails,
                                onToggleUsbBypass = viewModel::setUsbDirectBypass,
                                onRequestUsbPermission = viewModel::requestUsbExclusivePermission,
                                onToggleDspBypass = viewModel::setDspBitPerfectBypass,
                                onOpenDspStudio = viewModel::openDspStudio,
                                onSetCurrentVolume = viewModel::setCurrentDeviceVolume,
                                onSelectQueueIndex = viewModel::selectQueueTrack,
                                onQueueNext = viewModel::playQueueNext,
                                onMove = viewModel::moveQueueTrack,
                                onRemove = viewModel::removeQueueTrack,
                                onKeepCurrent = viewModel::keepCurrentTrack
                            )
                        }
                    }
                }
            }
        } else {
            // Compact Phone Layout: 3-Tab Bottom NavigationBar + Floating Living Track Capsule
            Scaffold(
                modifier = behindWall,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                containerColor = colors.surfaceCanvas,
                bottomBar = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (colors.isClassic) Color.Black else colors.surfaceCanvas)
                            .navigationBarsPadding()
                    ) {
                        if (playback.currentTrack != null && !searchState.multiSelectMode) {
                            LivingTrackCapsule(
                                playback = playback,
                                onExpand = viewModel::openNowPlaying,
                                onTogglePlayPause = viewModel::togglePlayPause,
                                onNext = viewModel::nextTrack
                            )
                        }
                        if (colors.usesBar) {
                            ThemedTabs(activeTab, activeDownloadCount, viewModel::selectTab)
                        } else NavigationBar(
                            containerColor = colors.surfaceCard,
                            tonalElevation = 0.dp
                        ) {
                            RootTab.entries.forEach { tab ->
                                NavigationBarItem(
                                    selected = activeTab == tab,
                                    onClick = { viewModel.selectTab(tab) },
                                    icon = { TabIconWithBadge(tab, activeDownloadCount) },
                                    label = { Text(tab.label, style = MaterialTheme.typography.labelSmall) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = colors.accentText,
                                        selectedTextColor = colors.accentText,
                                        unselectedIconColor = colors.textSecondary,
                                        unselectedTextColor = colors.textSecondary,
                                        indicatorColor = colors.accentText.copy(alpha = 0.12f)
                                    )
                                )
                            }
                        }
                    }
                }
            ) { innerPad ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                ) {
                    browser(innerPad.calculateBottomPadding() + 16.dp)
                }
            }
        }

        // Full-screen player in single-pane windows
        AnimatedVisibility(
            visible = fullPlayer,
            modifier = behindWall,
            enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it }) + fadeOut()
        ) {
            NowPlayingView(
                tapeTracks = tapeTracks,
                playerVisible = playerVisible && showNowPlaying,
                playback = playback,
                audioPath = audioPath,
                lyricMode = settings.lyricMode,
                isFavorite = playback.currentTrack?.uniqueKey in favorites,
                onWall = openAlbumWall.takeIf { wallAlbums.isNotEmpty() },
                showDismissHeader = true,
                onDismiss = viewModel::closeNowPlaying,
                onTogglePlayPause = viewModel::togglePlayPause,
                onNext = viewModel::nextTrack,
                onPrevious = viewModel::previousTrack,
                onSeekTo = viewModel::seekTo,
                onCycleLoopMode = viewModel::cycleLoopMode,
                onCycleLyricMode = viewModel::cycleLyricMode,
                onToggleFavorite = viewModel::toggleFavorite,
                onDownloadCurrent = { viewModel.downloadTrack(it) },
                onInspectTrack = viewModel::openTrackDetails,
                onToggleUsbBypass = viewModel::setUsbDirectBypass,
                onRequestUsbPermission = viewModel::requestUsbExclusivePermission,
                onToggleDspBypass = viewModel::setDspBitPerfectBypass,
                onOpenDspStudio = viewModel::openDspStudio,
                onSetCurrentVolume = viewModel::setCurrentDeviceVolume,
                onSelectQueueIndex = viewModel::selectQueueTrack,
                onQueueNext = viewModel::playQueueNext,
                onMove = viewModel::moveQueueTrack,
                onRemove = viewModel::removeQueueTrack,
                onKeepCurrent = viewModel::keepCurrentTrack
            )
        }

        if (wallVisible) {
            AlbumWall(
                albums = wallAlbums, current = playback.currentTrack, playing = playback.isPlaying,
                trackProgress = if (colors.isTape) playback.progressFraction else 0f,
                resolveOrder = viewModel::resolveOpenAlbum,
                close = closeAlbumWall, onPlay = viewModel::playFromList,
                toggle = viewModel::togglePlayPause, previous = viewModel::previousTrack, next = viewModel::nextTrack,
                showPlayer = {
                    closeAlbumWall()
                    if (dual) paneHidden = false else viewModel.openNowPlaying()
                }
            )
        }

        // Secondary Settings Screen Overlay
        AnimatedVisibility(
            visible = showSettings,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            SettingsScreen(
                active = showSettings && !showDspStudio,
                settings = settings,
                audioPath = audioPath,
                storageStatus = storageStatus,
                onBack = viewModel::closeSettings,
                onToggleSource = viewModel::toggleSource,
                onSetStyle = viewModel::setStyle,
                onSetJadeMist = viewModel::setJadeMist,
                onSetJadeRipples = viewModel::setJadeRipples,
                onSetLimit = viewModel::setLimitPerSource,
                onSetDedupeSearch = viewModel::setDedupeSearchResults,
                onSetWorkers = viewModel::setDownloadWorkers,
                onSetDownloadLyric = viewModel::setDownloadLyricDefault,
                onSetLyricMode = viewModel::setLyricMode,
                onSetSaveCover = viewModel::setSaveCoverFile,
                onSetEmbedTags = viewModel::setEmbedTags,
                onSetNameOrder = viewModel::setNameOrder,
                onSetFolderMode = viewModel::setDownloadFolderMode,
                onSetConflictPolicy = viewModel::setConflictPolicy,
                onSetNameTemplate = viewModel::setNameTemplate,
                onSetPathTemplate = viewModel::setPathTemplate,
                onSetDedupeBeforeDownload = viewModel::setDedupeBeforeDownload,
                onSetFade = viewModel::setFade,
                onSetPrebuffer = viewModel::setPrebuffer,
                onSetKeepStreamCache = viewModel::setKeepStreamCache,
                onSetUsbDirectBypass = viewModel::setUsbDirectBypass,
                onRequestUsbPermission = viewModel::requestUsbExclusivePermission,
                onOpenDspStudio = viewModel::openDspStudio,
                onSetFixedDigitalVolume = viewModel::setFixedDigitalVolume,
                onSetRememberDeviceVolume = viewModel::setRememberDeviceVolume,
                onSetCurrentDeviceVolume = viewModel::setCurrentDeviceVolume,
                onSetSavedDeviceVolume = viewModel::setSavedVolumeForDevice,
                onRefreshUsbStatus = viewModel::refreshUsbAudioStatus,
                dac = viewModel.dacInfo.collectAsStateWithLifecycle().value,
                onUsbProfile = viewModel::setUsbProfile,
                onRequestPublicStorageAccess = onRequestPublicStorageAccess,
                onMigrateLegacyTracks = viewModel::migrateLegacyTracksNow,
                previewCacheBytes = viewModel.previewCacheBytes.collectAsStateWithLifecycle().value,
                onSetPreviewCacheMb = viewModel::setPreviewCacheMb,
                onClearStreamCache = viewModel::clearStreamCache
            )
        }

        // Batch Playlist Import Overlay (LenoMusic PR #41)
        AnimatedVisibility(
            visible = showPlaylistImport,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            PlaylistImportScreen(
                state = playlistImportState,
                onBack = viewModel::closePlaylistImport,
                onInputChange = viewModel::updatePlaylistImportText,
                onStartImport = viewModel::parseAndMatchPlaylist,
                onStopMatching = viewModel::stopPlaylistMatching,
                onToggleChecked = viewModel::toggleImportRowChecked,
                onCycleCandidate = viewModel::cycleImportRowCandidate,
                onSelectAll = viewModel::selectAllMatchedImportRows,
                onDownloadChecked = viewModel::downloadCheckedImportRows
            )
        }

        // Local Library Health / Dedupe / Quality Upgrade Overlay (LenoMusic PR #41)
        AnimatedVisibility(
            visible = showLibraryTools,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            LibraryToolsScreen(
                state = libraryToolsState,
                onBack = viewModel::closeLibraryTools,
                onRescan = viewModel::scanLibraryHealthAndDuplicates,
                onRecyclePaths = viewModel::recycleDuplicatePaths,
                onCheckUpgrade = viewModel::checkQualityUpgradeFor,
                onExecuteUpgrade = viewModel::executeQualityUpgrade
            )
        }

        // 64-bit DSP Studio Overlay (PEQ + Partitioned FFT Convolver + Bit-Perfect Bypass)
        AnimatedVisibility(
            visible = showDspStudio,
            enter = slideInVertically(initialOffsetY = { it / 3 }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it / 3 }) + fadeOut()
        ) {
            DspStudioScreen(
                dspStore = dspStore,
                audioPath = audioPath,
                onBack = viewModel::closeDspStudio,
                onSetBitPerfectBypass = viewModel::setDspBitPerfectBypass,
                onSetPeqEnabled = viewModel::setPeqEnabled,
                onSetAutoPreamp = viewModel::setPeqAutoPreamp,
                onSetManualPreampDb = viewModel::setPeqManualPreampDb,
                onSetTpdfDither = viewModel::setTpdfDitherEnabled,
                onUpdatePeqBand = viewModel::updatePeqBand,
                onAddPeqBand = viewModel::addPeqBand,
                onResetPeqFlat = viewModel::resetPeqFlat,
                onApplyPeqPreset = viewModel::applyPeqPreset,
                onTogglePeqFavorite = viewModel::togglePeqPresetFavorite,
                onDeletePeqPreset = viewModel::deletePeqPreset,
                onImportAutoEqTxt = viewModel::importAutoEqTxt,
                onExportAutoEqTxt = viewModel::exportAutoEqTxt,
                onSetConvolverEnabled = viewModel::setConvolverEnabled,
                onSetConvolverWetMix = viewModel::setConvolverWetMix,
                onSelectImpulse = viewModel::selectImpulse,
                onToggleImpulseFavorite = viewModel::toggleImpulseFavorite,
                onDeleteImpulse = viewModel::deleteImpulse,
                onImportImpulseFile = viewModel::importImpulseFile
            )
        }
    }

    // Track Details & Actions BottomSheet (Medium detent progressive disclosure)
    val addTrack = remember { androidx.compose.runtime.mutableStateOf<SongTrack?>(null) }
    addTrack.value?.let { track ->
        ChoosePersonalList(viewModel, listOf(track)) { addTrack.value = null }
    }
    inspectTrack?.let { track ->
        ModalBottomSheet(onDismissRequest = viewModel::closeTrackDetails, containerColor = colors.surfaceCard) {
            TrackDetailSheetContent(
                track = track,
                alternates = inspectAlternates,
                isFavorite = track.uniqueKey in favorites,
                onAddToList = {
                    viewModel.closeTrackDetails()
                    addTrack.value = track
                },
                onQueue = { next ->
                    viewModel.addToQueue(track, next)
                    viewModel.closeTrackDetails()
                },
                onJumpToAlbum = {
                    viewModel.closeTrackDetails()
                    viewModel.jumpToAlbumOf(track)
                },
                onJumpToArtist = {
                    viewModel.closeTrackDetails()
                    viewModel.jumpToArtistOf(track)
                },
                onDownloadAudio = {
                    viewModel.downloadTrack(track, lyricOnly = false)
                    viewModel.closeTrackDetails()
                },
                onDownloadLyricOnly = {
                    viewModel.downloadTrack(track, lyricOnly = true)
                    viewModel.closeTrackDetails()
                },
                onPlayAlternate = { alt ->
                    viewModel.closeTrackDetails()
                    viewModel.playFromList(listOf(alt), 0)
                },
                onDownloadAlternate = { alt ->
                    viewModel.downloadTrack(alt, lyricOnly = false)
                    viewModel.closeTrackDetails()
                },
                onToggleFavorite = {
                    viewModel.toggleFavorite(track)
                    viewModel.closeTrackDetails()
                },
                onDeleteLocal = {
                    viewModel.closeTrackDetails()
                    viewModel.requestDeleteLocalTrack(track)
                }
            )
        }
    }

    // Irreversible Destructive Action Confirmation (alerts.md > Best practices)
    deleteCandidate?.let { target ->
        AlertDialog(
            onDismissRequest = viewModel::dismissDeleteDialog,
            title = { Text("删除本地音频？") },
            text = {
                Text("将从存储中移除《${target.name}》及其关联的本地歌词与封面文件，此操作不可撤销。")
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirmDeleteLocalTrack) {
                    Text("确认删除", color = colors.signalDanger)
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissDeleteDialog) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun ThemedTabs(activeTab: RootTab, downloads: Int, select: (RootTab) -> Unit) {
    val jade = LenoTheme.colors.isJade
    Row(Modifier.fillMaxWidth().then(if (jade) Modifier.silk(true) else if (LenoTheme.colors.isTape) Modifier.tapeMetal() else Modifier.background(classicTabGlass)).selectableGroup().padding(4.dp)) {
        RootTab.entries.forEach { tab ->
            val selected = activeTab == tab
            val tint = if (jade) pine else if (selected && LenoTheme.colors.isTape) tapeOrange else if (selected) Color(0xFF6FCEFF) else Color(0xFFCCCCD1)
            Column(
                Modifier.weight(1f).background(
                    if (selected && LenoTheme.colors.isTape) Color(0x88000911) else if (!jade && selected) Color.White.copy(alpha = 0.14f) else Color.Transparent,
                    RoundedCornerShape(6.dp)
                ).selectable(selected, role = Role.Tab) { select(tab) }.padding(vertical = 5.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(if (jade) Modifier.size(34.dp) else Modifier, contentAlignment = Alignment.Center) {
                    if (jade && selected) Box(Modifier.matchParentSize().jadeStone())
                    CompositionLocalProvider(LocalContentColor provides if (jade && selected) paper else tint) {
                        TabIconWithBadge(tab, downloads)
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(tab.label, color = if (!jade && selected) Color.White else tint, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
internal fun TabIconWithBadge(tab: RootTab, activeDownloads: Int) {
    val icon: ImageVector = when (tab) {
        RootTab.LIBRARY -> Icons.Rounded.LibraryMusic
        RootTab.DISCOVER -> Icons.Rounded.Explore
        RootTab.SEARCH -> Icons.Rounded.Search
        RootTab.DOWNLOADS -> Icons.Rounded.Download
    }
    if (tab == RootTab.DOWNLOADS && activeDownloads > 0) {
        BadgedBox(badge = { Badge { Text(activeDownloads.toString()) } }) {
            Icon(icon, contentDescription = tab.label)
        }
    } else {
        Icon(icon, contentDescription = tab.label)
    }
}

@Composable
private fun TabContentHost(
    activeTab: RootTab,
    libraryRoute: LibraryRoute,
    libraryScroll: LazyListState,
    openAlbumWall: () -> Unit,
    downloadsSeg: com.lenomusic.android.ui.state.DownloadsSegment,
    downloadsCategory: com.lenomusic.android.ui.state.DownloadsCategory,
    historyFilter: com.lenomusic.android.ui.state.HistoryFilter,
    searchViewMode: com.lenomusic.android.ui.state.SearchViewMode,
    viewModel: AppViewModel,
    localTracks: List<SongTrack>,
    trackLanguages: Map<String, TrackLanguage>,
    favorites: Set<String>,
    storageStatus: com.lenomusic.android.data.StorageStatus,
    onRequestPublicStorageAccess: () -> Unit,
    tasks: List<com.lenomusic.engine.model.DownloadTaskItem>,
    history: List<com.lenomusic.android.data.DownloadHistoryEntry>,
    recentSearches: List<String>,
    searchState: com.lenomusic.android.ui.state.SearchUiState,
    discoverState: com.lenomusic.android.ui.state.DiscoverUiState,
    playStats: List<com.lenomusic.android.data.PlayStatEntry>,
    settings: com.lenomusic.android.data.AppSettings,
    downloadedKeys: Set<String>,
    currentPlayingKey: String?,
    bottomContentPadding: PaddingValues
) {
    when (activeTab) {
        RootTab.LIBRARY -> LibraryScreen(
            viewModel = viewModel,
            route = libraryRoute,
            homeScroll = libraryScroll,
            openAlbumWall = openAlbumWall,
            localTracks = localTracks,
            trackLanguages = trackLanguages,
            favorites = favorites,
            storageStatus = storageStatus,
            currentPlayingKey = currentPlayingKey,
            onNavigate = viewModel::navigateLibrary,
            onPopBack = { viewModel.popLibraryBack() },
            onPlayTrack = viewModel::playFromList,
            onPlayAll = { list, shuffle ->
                val target = if (shuffle) list.shuffled() else list
                viewModel.playFromList(target, 0)
            },
            onRefresh = viewModel::refreshLocalLibrary,
            onOpenSettings = viewModel::openSettings,
            onRequestPublicStorageAccess = onRequestPublicStorageAccess,
            onGoToSearch = { viewModel.selectTab(RootTab.SEARCH) },
            onInspectTrack = viewModel::openTrackDetails,
            bottomContentPadding = bottomContentPadding
        )

        RootTab.DISCOVER -> {
            val smartMixes = remember(localTracks, playStats, trackLanguages, favorites, discoverState.mixRevision) {
                viewModel.buildLocalSmartMixes(localTracks, playStats, trackLanguages)
            }
            val tasteSummary = remember(localTracks, playStats, favorites) {
                viewModel.buildTasteSummary(localTracks, playStats, favorites)
            }
            DiscoverScreen(
                state = discoverState,
                localSmartMixes = smartMixes,
                tasteSummary = tasteSummary,
                currentPlayingKey = currentPlayingKey,
                onEnsureInitialLoad = viewModel::ensureDiscoverLoaded,
                onRefreshRadio = viewModel::refreshPersonalRadio,
                onRefreshAll = viewModel::refreshDiscoverAll,
                onExploration = viewModel::setExploration,
                onHide = viewModel::hideSuggestion,
                onRestore = viewModel::restoreSuggestions,
                onSelectCategory = viewModel::selectDiscoverCategory,
                savedPlaylists = viewModel.savedPlaylists.collectAsStateWithLifecycle().value,
                localTracks = localTracks,
                onSavePlaylist = { card, saved -> viewModel.setPlaylistSaved(card, saved) },
                onOpenPlaylist = viewModel::openDiscoverPlaylist,
                onClosePlaylistDetail = viewModel::closeDiscoverPlaylist,
                onImportPlaylistToBatch = viewModel::importDiscoverPlaylistToBatch,
                onPlayRadioList = viewModel::playFromList,
                onDownloadTrack = { viewModel.downloadTrack(it) },
                onPlaySmartMix = viewModel::playSmartMix,
                onPlayDiscoverItem = viewModel::playDiscoverItem,
                onDownloadDiscoverItem = { viewModel.downloadDiscoverItem(it) },
                bottomContentPadding = bottomContentPadding
            )
        }

        RootTab.SEARCH -> SearchScreen(
            searchState = searchState,
            viewMode = searchViewMode,
            settings = settings,
            recentSearches = recentSearches,
            downloadedKeys = downloadedKeys,
            currentPlayingKey = currentPlayingKey,
            onSelectViewMode = viewModel::selectSearchViewMode,
            onQueryChange = viewModel::updateSearchQuery,
            onSubmitSearch = viewModel::submitSearch,
            onClearSearchHistory = viewModel::clearSearchHistory,
            onToggleSource = viewModel::toggleSource,
            onSetFormatFilter = viewModel::setFormatFilter,
            onToggleDedupeSearch = viewModel::setDedupeSearchResults,
            onToggleShowHidden = viewModel::toggleShowHiddenRows,
            onRetryHidden = viewModel::retryHiddenSearchTracks,
            onToggleMultiSelect = viewModel::toggleMultiSelect,
            onToggleSelectTrack = viewModel::toggleSelectTrack,
            onSelectAllVisible = viewModel::selectAllVisible,
            onDownloadSelected = viewModel::downloadSelectedTracks,
            onDownloadCategoryGroup = viewModel::downloadCategoryGroup,
            onCompleteAlbum = viewModel::completeSearchAlbum,
            onPlayTrack = viewModel::playSearchResult,
            onDownloadTrack = { viewModel.downloadTrack(it) },
            onInspectTrack = viewModel::openTrackDetails,
            onOpenPlaylistImport = viewModel::openPlaylistImport,
            bottomContentPadding = bottomContentPadding
        )

        RootTab.DOWNLOADS -> DownloadsScreen(
            segment = downloadsSeg,
            category = downloadsCategory,
            historyFilter = historyFilter,
            tasks = tasks,
            history = history,
            localTracks = localTracks,
            trackLanguages = trackLanguages,
            settings = settings,
            currentPlayingKey = currentPlayingKey,
            onSelectSegment = viewModel::selectDownloadsSegment,
            onSelectCategory = viewModel::selectDownloadsCategory,
            onSelectHistoryFilter = viewModel::setHistoryFilter,
            onSetFolderMode = viewModel::setDownloadFolderMode,
            onOrganizeFolders = viewModel::organizeDownloadedFolders,
            onOpenLibraryRoute = viewModel::navigateLibrary,
            onOpenPlaylistImport = viewModel::openPlaylistImport,
            onOpenLibraryTools = viewModel::openLibraryTools,
            onPauseTask = viewModel::pauseTask,
            onResumeTask = viewModel::resumeTask,
            onCancelTask = viewModel::cancelTask,
            onPauseAll = viewModel::pauseAllDownloads,
            onResumeAll = viewModel::resumeAllDownloads,
            onRedownloadHistory = viewModel::redownloadFromHistory,
            onRetryHistoryOtherSource = viewModel::retryHistoryWithOtherSource,
            onClearHistory = viewModel::clearDownloadHistory,
            onBatchRename = viewModel::batchRenameByCurrentOrder,
            onOrganizeLyrics = viewModel::organizeLyricsAndTags,
            onPlayLocal = viewModel::playFromList,
            onInspectTrack = viewModel::openTrackDetails,
            bottomContentPadding = bottomContentPadding
        )
    }
}

@Composable
private fun TrackDetailSheetContent(
    track: SongTrack,
    alternates: List<SongTrack>,
    isFavorite: Boolean,
    onAddToList: () -> Unit,
    onQueue: (Boolean) -> Unit,
    onJumpToAlbum: () -> Unit,
    onJumpToArtist: () -> Unit,
    onDownloadAudio: () -> Unit,
    onDownloadLyricOnly: () -> Unit,
    onPlayAlternate: (SongTrack) -> Unit,
    onDownloadAlternate: (SongTrack) -> Unit,
    onToggleFavorite: () -> Unit,
    onDeleteLocal: () -> Unit
) {
    val colors = LenoTheme.colors
    val primaryArtist = TrackClassifier.splitArtists(track.artist).first()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .verticalScroll(rememberScrollState())
            .padding(bottom = 28.dp)
    ) {
        Text(text = track.name, style = MaterialTheme.typography.headlineSmall, color = colors.textPrimary)
        Spacer(Modifier.height(4.dp))
        Text(
            text = listOf(track.artist, track.album).filter { it.isNotBlank() }.joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary
        )
        Spacer(Modifier.height(8.dp))
        val meta = buildString {
            append("格式：${track.ext.uppercase().ifBlank { "未知" }}")
            if (track.sizeText.isNotBlank()) append("  ·  大小：${track.sizeText}")
            append("  ·  来源：${if (track.localPath.isNotBlank()) "本地文件" else track.source.displayName}")
        }
        Text(text = meta, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
        if (track.playlistName.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(text = "所属歌单：${track.playlistName}", style = MaterialTheme.typography.labelSmall, color = colors.accentText)
        }
        if (track.localPath.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(text = "路径：${track.localPath}", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
        }

        Spacer(Modifier.height(14.dp))
        HorizontalDivider(color = colors.hairline)

        SheetActionRow(Icons.Rounded.LibraryMusic, "添加到歌单", onClick = onAddToList)
        SheetActionRow(Icons.Rounded.SkipNext, "下一首播放", onClick = { onQueue(true) })
        SheetActionRow(Icons.AutoMirrored.Rounded.PlaylistAdd, "加入队尾", onClick = { onQueue(false) })
        SheetActionRow(
            icon = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            label = if (isFavorite) "取消收藏" else "加入收藏",
            onClick = onToggleFavorite
        )

        if (track.localPath.isNotBlank()) {
            if (track.album.isNotBlank()) {
                SheetActionRow(
                    icon = Icons.Rounded.Album,
                    label = "前往专辑《${track.album}》",
                    onClick = onJumpToAlbum
                )
            }
            SheetActionRow(
                icon = Icons.Rounded.Person,
                label = "前往艺人「$primaryArtist」",
                onClick = onJumpToArtist
            )
        }

        if (track.localPath.isBlank()) {
            SheetActionRow(
                icon = Icons.Rounded.Download,
                label = "下载到本地曲库（含封面与歌词标签）",
                onClick = onDownloadAudio
            )
            SheetActionRow(
                icon = Icons.Rounded.Lyrics,
                label = "仅下载歌词（.lrc / .lrcx）",
                onClick = onDownloadLyricOnly
            )
            if (alternates.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                HorizontalDivider(color = colors.hairline)
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "已自动去重合并的其他平台音源（${alternates.size}）",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textSecondary
                )
                Spacer(Modifier.height(6.dp))
                alternates.take(5).forEach { alt ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${alt.source.displayName} · ${alt.ext.uppercase().ifBlank { "未知" }} ${alt.sizeText}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textPrimary
                            )
                            if (alt.album.isNotBlank()) {
                                Text(
                                    text = alt.album,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textSecondary
                                )
                            }
                        }
                        IconButton(onClick = { onPlayAlternate(alt) }) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = "试听该音源", tint = colors.accentText)
                        }
                        IconButton(onClick = { onDownloadAlternate(alt) }) {
                            Icon(Icons.Rounded.Download, contentDescription = "下载该音源", tint = colors.textPrimary)
                        }
                    }
                }
            }
        } else {
            SheetActionRow(
                icon = Icons.Rounded.DeleteOutline,
                label = "删除本地音频文件",
                isDanger = true,
                onClick = onDeleteLocal
            )
        }
    }
}

@Composable
private fun SheetActionRow(
    icon: ImageVector,
    label: String,
    isDanger: Boolean = false,
    onClick: () -> Unit
) {
    val colors = LenoTheme.colors
    val tint = if (isDanger) colors.signalDanger else colors.textPrimary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Text(text = label, style = MaterialTheme.typography.bodyLarge, color = tint)
    }
}
