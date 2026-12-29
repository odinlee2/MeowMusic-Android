package com.lenomusic.android.ui.state

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lenomusic.android.LenoMusicApp
import com.lenomusic.android.data.AppSettings
import com.lenomusic.android.data.DownloadHistoryEntry
import com.lenomusic.android.playback.AudioPathSnapshot
import com.lenomusic.android.playback.PlaybackUiState
import com.lenomusic.engine.model.DownloadFolderMode
import com.lenomusic.engine.model.DownloadTaskItem
import com.lenomusic.engine.model.LoopMode
import com.lenomusic.engine.model.LyricMode
import com.lenomusic.engine.model.NameOrder
import com.lenomusic.engine.model.SearchSnapshot
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.SourceId
import com.lenomusic.engine.model.TrackClassifier
import com.lenomusic.engine.model.TrackLanguage
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class RootTab(val label: String) {
    LIBRARY("资料库"),
    SEARCH("搜索"),
    DOWNLOADS("下载")
}

enum class DownloadsSegment(val label: String) {
    TASKS("任务"),
    HISTORY("历史"),
    DOWNLOADED("已下载")
}

enum class DownloadsCategory(val label: String) {
    ALL("单曲"),
    ALBUMS("专辑"),
    ARTISTS("艺人"),
    LANGUAGES("语言"),
    LOSSLESS("无损")
}

enum class SearchViewMode(val label: String) {
    TRACKS("单曲"),
    ALBUMS("按专辑"),
    ARTISTS("按艺人")
}

sealed interface LibraryRoute {
    data object Home : LibraryRoute
    data object Songs : LibraryRoute
    data object Albums : LibraryRoute
    data object Artists : LibraryRoute
    data object Languages : LibraryRoute
    data object Favorites : LibraryRoute
    data object Lossless : LibraryRoute
    data class AlbumDetail(val albumKey: String) : LibraryRoute
    data class ArtistDetail(val artistName: String) : LibraryRoute
    data class LanguageDetail(val language: TrackLanguage) : LibraryRoute
}

data class SearchUiState(
    val query: String = "",
    val snapshot: SearchSnapshot = SearchSnapshot(),
    val showHiddenRows: Boolean = false,
    val multiSelectMode: Boolean = false,
    val selectedKeys: Set<String> = emptySet()
)

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as LenoMusicApp
    private val repository = app.repository
    private val playback = app.playbackController
    private val settingsRepo = app.settingsRepository
    private val database = app.database

    val settings: StateFlow<AppSettings> = settingsRepo.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    val playbackState: StateFlow<PlaybackUiState> = playback.state
    val audioPath: StateFlow<AudioPathSnapshot> = app.usbHiResAudioManager.snapshot
    val localTracks: StateFlow<List<SongTrack>> = repository.localTracksFlow
    val trackLanguages: StateFlow<Map<String, TrackLanguage>> = repository.trackLanguagesFlow
    val downloadTasks: StateFlow<List<DownloadTaskItem>> = database.tasksFlow
    val downloadHistory: StateFlow<List<DownloadHistoryEntry>> = database.historyFlow
    val recentSearches: StateFlow<List<String>> = database.recentSearchesFlow
    val favorites: StateFlow<Set<String>> = database.favoritesFlow

    private val _activeTab = MutableStateFlow(RootTab.LIBRARY)
    val activeTab: StateFlow<RootTab> = _activeTab.asStateFlow()

    private val _libraryBackStack = MutableStateFlow<List<LibraryRoute>>(listOf(LibraryRoute.Home))
    val libraryBackStack: StateFlow<List<LibraryRoute>> = _libraryBackStack.asStateFlow()

    private val _downloadsSegment = MutableStateFlow(DownloadsSegment.TASKS)
    val downloadsSegment: StateFlow<DownloadsSegment> = _downloadsSegment.asStateFlow()

    private val _downloadsCategory = MutableStateFlow(DownloadsCategory.ALL)
    val downloadsCategory: StateFlow<DownloadsCategory> = _downloadsCategory.asStateFlow()

    private val _searchViewMode = MutableStateFlow(SearchViewMode.TRACKS)
    val searchViewMode: StateFlow<SearchViewMode> = _searchViewMode.asStateFlow()

    private val _searchState = MutableStateFlow(SearchUiState())
    val searchState: StateFlow<SearchUiState> = _searchState.asStateFlow()

    private val _showNowPlaying = MutableStateFlow(false)
    val showNowPlaying: StateFlow<Boolean> = _showNowPlaying.asStateFlow()

    private val _showSettings = MutableStateFlow(false)
    val showSettings: StateFlow<Boolean> = _showSettings.asStateFlow()

    private val _inspectTrack = MutableStateFlow<SongTrack?>(null)
    val inspectTrack: StateFlow<SongTrack?> = _inspectTrack.asStateFlow()

    private val _deleteCandidate = MutableStateFlow<SongTrack?>(null)
    val deleteCandidate: StateFlow<SongTrack?> = _deleteCandidate.asStateFlow()

    private val _snackbarMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarMessages = _snackbarMessages.asSharedFlow()

    private var searchJob: Job? = null

    init {
        viewModelScope.launch {
            settings.collect { cfg ->
                playback.setLoopMode(cfg.loopMode)
            }
        }
        app.usbHiResAudioManager.onVolumeRestoredNotice = { notice ->
            _snackbarMessages.tryEmit(notice)
        }
    }

    fun selectTab(tab: RootTab) {
        if (tab == RootTab.LIBRARY && _activeTab.value == RootTab.LIBRARY) {
            _libraryBackStack.value = listOf(LibraryRoute.Home)
        }
        _activeTab.value = tab
    }

    fun navigateLibrary(route: LibraryRoute) {
        _activeTab.value = RootTab.LIBRARY
        _libraryBackStack.update { stack ->
            if (stack.lastOrNull() == route) stack else stack + route
        }
    }

    fun popLibraryBack(): Boolean {
        val stack = _libraryBackStack.value
        if (stack.size <= 1) return false
        _libraryBackStack.value = stack.dropLast(1)
        return true
    }

    fun jumpToAlbumOf(track: SongTrack) {
        val alb = track.album.trim().ifBlank { "单曲合集" }
        val primaryArtist = TrackClassifier.splitArtists(track.artist).first()
        val key = "${alb.lowercase()}|${primaryArtist.lowercase()}"
        _showNowPlaying.value = false
        navigateLibrary(LibraryRoute.AlbumDetail(key))
    }

    fun jumpToArtistOf(track: SongTrack) {
        val primaryArtist = TrackClassifier.splitArtists(track.artist).first()
        _showNowPlaying.value = false
        navigateLibrary(LibraryRoute.ArtistDetail(primaryArtist))
    }

    fun selectDownloadsSegment(seg: DownloadsSegment) {
        _downloadsSegment.value = seg
    }

    fun selectDownloadsCategory(cat: DownloadsCategory) {
        _downloadsCategory.value = cat
    }

    fun selectSearchViewMode(mode: SearchViewMode) {
        _searchViewMode.value = mode
    }

    fun openNowPlaying() {
        if (playbackState.value.currentTrack != null) _showNowPlaying.value = true
    }

    fun closeNowPlaying() {
        _showNowPlaying.value = false
    }

    fun openSettings() {
        _showSettings.value = true
    }

    fun closeSettings() {
        _showSettings.value = false
    }

    fun openTrackDetails(track: SongTrack) {
        _inspectTrack.value = track
    }

    fun closeTrackDetails() {
        _inspectTrack.value = null
    }

    fun requestDeleteLocalTrack(track: SongTrack) {
        _deleteCandidate.value = track
    }

    fun dismissDeleteDialog() {
        _deleteCandidate.value = null
    }

    fun confirmDeleteLocalTrack() {
        val target = _deleteCandidate.value ?: return
        _deleteCandidate.value = null
        viewModelScope.launch {
            val ok = repository.deleteLocalTrack(target)
            _snackbarMessages.tryEmit(if (ok) "已删除《${target.name}》" else "删除失败")
        }
    }

    // ==================== Search ====================

    fun updateSearchQuery(q: String) {
        _searchState.update { it.copy(query = q) }
    }

    fun submitSearch(overrideQuery: String? = null) {
        val q = (overrideQuery ?: _searchState.value.query).trim()
        if (q.isEmpty()) return
        val cfg = settings.value
        if (cfg.enabledSources.isEmpty()) {
            _snackbarMessages.tryEmit("请至少勾选一个搜索音源")
            return
        }
        _searchState.update {
            it.copy(
                query = q,
                multiSelectMode = false,
                selectedKeys = emptySet(),
                showHiddenRows = false
            )
        }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            repository.search(q, cfg.enabledSources, cfg.limitPerSource).collect { snap ->
                _searchState.update { it.copy(snapshot = snap) }
            }
        }
    }

    fun retryHiddenSearchTracks() {
        val snap = _searchState.value.snapshot
        if (snap.hiddenTotalCount == 0) return
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            repository.retryHidden(snap).collect { updated ->
                _searchState.update { it.copy(snapshot = updated) }
            }
        }
    }

    fun toggleShowHiddenRows() {
        _searchState.update { it.copy(showHiddenRows = !it.showHiddenRows) }
    }

    fun toggleMultiSelect(initialKey: String? = null) {
        _searchState.update { st ->
            if (st.multiSelectMode) {
                st.copy(multiSelectMode = false, selectedKeys = emptySet())
            } else {
                st.copy(
                    multiSelectMode = true,
                    selectedKeys = if (initialKey != null) setOf(initialKey) else emptySet()
                )
            }
        }
    }

    fun toggleSelectTrack(trackKey: String) {
        _searchState.update { st ->
            val next = if (trackKey in st.selectedKeys) st.selectedKeys - trackKey else st.selectedKeys + trackKey
            st.copy(selectedKeys = next)
        }
    }

    fun selectAllVisible(visibleTracks: List<SongTrack>) {
        _searchState.update { st ->
            val allKeys = visibleTracks.map { it.uniqueKey }.toSet()
            val next = if (st.selectedKeys.size == allKeys.size && allKeys.isNotEmpty()) emptySet() else allKeys
            st.copy(selectedKeys = next)
        }
    }

    fun downloadSelectedTracks(visibleTracks: List<SongTrack>, lyricOnly: Boolean = false) {
        val keys = _searchState.value.selectedKeys
        val picked = visibleTracks.filter { it.uniqueKey in keys }
        if (picked.isEmpty()) return
        repository.enqueueBatch(picked, lyricOnly = lyricOnly)
        _searchState.update { it.copy(multiSelectMode = false, selectedKeys = emptySet()) }
        _snackbarMessages.tryEmit(
            if (lyricOnly) "已加入 ${picked.size} 首仅下歌词任务" else "已加入 ${picked.size} 首下载任务"
        )
    }

    fun clearSearchHistory() {
        database.clearSearchHistory()
    }

    // ==================== Playback ====================

    fun playFromList(tracks: List<SongTrack>, index: Int) {
        playback.playTracks(tracks, index, settings.value.lyricMode)
    }

    fun playAllLocal(shuffle: Boolean = false) {
        val list = localTracks.value
        if (list.isEmpty()) {
            _snackbarMessages.tryEmit("本地曲库暂无歌曲，去搜索页试试边下边播")
            return
        }
        val playList = if (shuffle) list.shuffled() else list
        playback.playTracks(playList, 0, settings.value.lyricMode)
    }

    fun togglePlayPause() = playback.togglePlayPause()
    fun nextTrack() = playback.nextTrack(settings.value.lyricMode)
    fun previousTrack() = playback.previousTrack(settings.value.lyricMode)
    fun seekTo(ms: Long) = playback.seekTo(ms)

    fun cycleLoopMode() {
        val next = when (settings.value.loopMode) {
            LoopMode.ALL -> LoopMode.ONE
            LoopMode.ONE -> LoopMode.SHUFFLE
            LoopMode.SHUFFLE -> LoopMode.OFF
            LoopMode.OFF -> LoopMode.ALL
        }
        viewModelScope.launch { settingsRepo.updateLoopMode(next) }
        _snackbarMessages.tryEmit("播放模式：${next.label}")
    }

    fun cycleLyricMode() {
        val next = when (settings.value.lyricMode) {
            LyricMode.BOTH -> LyricMode.ORIG
            LyricMode.ORIG -> LyricMode.TRANS
            LyricMode.TRANS -> LyricMode.BOTH
        }
        viewModelScope.launch { settingsRepo.updateLyricMode(next) }
        playbackState.value.currentTrack?.let { playback.loadLyricsFor(it, next) }
        _snackbarMessages.tryEmit("歌词模式：${next.label}")
    }

    fun toggleFavorite(track: SongTrack) {
        val fav = database.toggleFavorite(track.uniqueKey)
        _snackbarMessages.tryEmit(if (fav) "已收藏《${track.name}》" else "已取消收藏")
    }

    // ==================== Downloads & Library Maintenance ====================

    fun downloadTrack(track: SongTrack, lyricOnly: Boolean = false) {
        repository.enqueueDownload(track, settings.value.toDownloadOptions(lyricOnly = lyricOnly))
        _snackbarMessages.tryEmit(
            if (lyricOnly) "正在下载《${track.name}》歌词" else "已加入下载：《${track.name}》"
        )
    }

    fun downloadCategoryGroup(
        tracks: List<SongTrack>,
        groupLabel: String,
        folderModeOverride: DownloadFolderMode? = null
    ) {
        val downloadable = tracks.filter { it.isDownloadable }
        if (downloadable.isEmpty()) {
            _snackbarMessages.tryEmit("「$groupLabel」下暂无可下载直链")
            return
        }
        repository.enqueueBatch(
            tracks = downloadable,
            lyricOnly = false,
            folderModeOverride = folderModeOverride
        )
        val modeName = (folderModeOverride ?: settings.value.folderMode).label
        _snackbarMessages.tryEmit("已按「$modeName」批量加入「$groupLabel」共 ${downloadable.size} 首")
    }

    fun setDownloadFolderMode(mode: DownloadFolderMode) {
        viewModelScope.launch { settingsRepo.updateFolderMode(mode) }
        _snackbarMessages.tryEmit("下载归档方式已设为：${mode.label}")
    }

    fun organizeDownloadedFolders(modeOverride: DownloadFolderMode? = null) {
        val targetMode = modeOverride ?: settings.value.folderMode
        viewModelScope.launch {
            val count = repository.organizeDownloadedByFolderMode(targetMode)
            _snackbarMessages.tryEmit(
                if (count > 0) "已按「${targetMode.label}」整理归档 $count 首歌曲"
                else "所有本地曲目均已按「${targetMode.label}」整理完毕"
            )
        }
    }

    fun redownloadFromHistory(entry: DownloadHistoryEntry) {
        val track = database.decodeTrack(entry.trackJson) ?: return
        downloadTrack(track)
    }

    fun pauseTask(taskId: String) = repository.pauseTask(taskId)
    fun resumeTask(taskId: String) = repository.resumeTask(taskId)
    fun cancelTask(taskId: String, deletePartial: Boolean) = repository.cancelTask(taskId, deletePartial)
    fun pauseAllDownloads() = repository.pauseAll()
    fun resumeAllDownloads() = repository.resumeAll()
    fun clearDownloadHistory() = database.clearHistory()
    fun refreshLocalLibrary() = repository.refreshLocalLibrary()

    fun batchRenameByCurrentOrder() {
        val order = settings.value.nameOrder
        viewModelScope.launch {
            val count = repository.batchRenameDownloaded(order)
            _snackbarMessages.tryEmit(
                if (count > 0) "已按「${order.label}」重命名 $count 首歌曲" else "所有本地曲目文件名均已符合「${order.label}」"
            )
        }
    }

    fun organizeLyricsAndTags() {
        viewModelScope.launch {
            val count = repository.organizeAndEmbedMissingLyrics()
            _snackbarMessages.tryEmit(
                if (count > 0) "已为 $count 首本地曲目整理并写入歌词/封面标签" else "未发现可写入的旁车歌词或封面文件"
            )
        }
    }

    fun clearStreamCache() {
        app.streamCacheBridge.clearAll()
        _snackbarMessages.tryEmit("已清理边下边播临时缓存")
    }

    val downloadsDirPath: String get() = repository.downloadsDir.absolutePath

    // ==================== Settings Updates ====================

    fun toggleSource(sourceId: SourceId) {
        val current = settings.value.enabledSources
        val next = if (sourceId in current) current - sourceId else current + sourceId
        viewModelScope.launch { settingsRepo.updateSources(next) }
    }

    fun setFormatFilter(ext: String) {
        viewModelScope.launch { settingsRepo.updateFormatFilter(ext) }
    }

    fun setLimitPerSource(limit: Int) {
        viewModelScope.launch { settingsRepo.updateLimit(limit) }
    }

    fun setDownloadWorkers(workers: Int) {
        viewModelScope.launch { settingsRepo.updateWorkers(workers) }
    }

    fun setDownloadLyricDefault(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateDownloadLyric(enabled) }
    }

    fun setLyricMode(mode: LyricMode) {
        viewModelScope.launch { settingsRepo.updateLyricMode(mode) }
    }

    fun setSaveCoverFile(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateSaveCover(enabled) }
    }

    fun setEmbedTags(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateEmbedTags(enabled) }
    }

    fun setNameOrder(order: NameOrder) {
        viewModelScope.launch { settingsRepo.updateNameOrder(order) }
    }

    fun setKeepStreamCache(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateKeepStreamCache(enabled) }
    }

    fun setUsbDirectBypass(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateUsbDirectBypass(enabled) }
        _snackbarMessages.tryEmit(
            if (enabled) "已开启 USB 音频直通（绕过原生 SRC）" else "已关闭 USB 音频直通"
        )
    }

    fun setFixedDigitalVolume(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateFixedDigitalVolume(enabled) }
        _snackbarMessages.tryEmit(
            if (enabled) "已开启满幅数字输出，请用小尾巴硬件音量键控制音量" else "已恢复常规数字音量"
        )
    }

    fun setRememberDeviceVolume(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateRememberDeviceVolume(enabled) }
        _snackbarMessages.tryEmit(
            if (enabled) "已开启分设备音量记忆，插拔小尾巴将自动恢复音量" else "已关闭分设备音量记忆"
        )
    }

    fun setCurrentDeviceVolume(percent: Int) {
        app.usbHiResAudioManager.setCurrentDeviceVolumePercent(percent)
    }

    fun setSavedVolumeForDevice(routeKey: String, percent: Int) {
        viewModelScope.launch { settingsRepo.saveDeviceVolume(routeKey, percent) }
        if (routeKey == audioPath.value.activeRouteKey) {
            app.usbHiResAudioManager.setCurrentDeviceVolumePercent(percent)
        }
    }

    fun refreshUsbAudioStatus() {
        app.usbHiResAudioManager.refreshUsbDeviceAndNegotiate()
        val snap = app.usbHiResAudioManager.snapshot.value
        _snackbarMessages.tryEmit(
            if (snap.usbConnected) "已检测 USB DAC：${snap.usbDeviceName}" else "未检测到 USB 小尾巴接入"
        )
    }
}
