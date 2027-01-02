package com.lenomusic.android.ui.state

import com.lenomusic.android.data.AppStyle
import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lenomusic.android.LenoMusicApp
import com.lenomusic.android.data.AppSettings
import com.lenomusic.android.data.DownloadHistoryEntry
import com.lenomusic.android.data.LibraryScanReport
import com.lenomusic.android.data.PlayStatEntry
import com.lenomusic.android.data.StorageStatus
import com.lenomusic.android.dsp.DspSettings
import com.lenomusic.android.dsp.DspStoreSnapshot
import com.lenomusic.android.dsp.PeqBand
import com.lenomusic.android.dsp.PeqFilterType
import com.lenomusic.android.dsp.SavedImpulseItem
import com.lenomusic.android.dsp.SavedPeqPreset
import com.lenomusic.android.playback.AudioPathSnapshot
import com.lenomusic.android.playback.PlaybackUiState
import com.lenomusic.engine.discovery.DiscoverPlaylistCard
import com.lenomusic.engine.discovery.DiscoveryEngine
import com.lenomusic.engine.discovery.RadioTrackItem
import com.lenomusic.engine.discovery.TasteSeed
import com.lenomusic.engine.library.LibraryAudioItem
import com.lenomusic.engine.discovery.Exploration
import com.lenomusic.engine.discovery.Lane
import com.lenomusic.engine.discovery.Suggestion
import com.lenomusic.engine.discovery.songKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import com.lenomusic.engine.model.AlbumGroup
import com.lenomusic.engine.model.DownloadFolderMode
import com.lenomusic.engine.model.DownloadTaskItem
import com.lenomusic.engine.model.FileConflictPolicy
import com.lenomusic.engine.model.LoopMode
import com.lenomusic.engine.model.LyricMode
import com.lenomusic.engine.model.NameOrder
import com.lenomusic.engine.model.SearchSnapshot
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.SourceId
import com.lenomusic.engine.model.TrackClassifier
import com.lenomusic.engine.model.TrackLanguage
import com.lenomusic.engine.playlist.ImportTrackItem
import com.lenomusic.engine.playlist.MatchCandidate
import com.lenomusic.engine.playlist.MatchedImportRow
import com.lenomusic.engine.search.AlbumCompletionState
import com.lenomusic.engine.template.NameTemplateEngine
import kotlinx.coroutines.Dispatchers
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
    DISCOVER("发现"),
    SEARCH("搜索"),
    DOWNLOADS("下载")
}

data class LocalSmartMix(
    val id: String,
    val title: String,
    val subtitle: String,
    val tracks: List<SongTrack>
)

data class DiscoverUiState(
    val initialized: Boolean = false,
    val exploration: Exploration = Exploration.BALANCED,
    val mixRevision: Int = 0,
    val hiddenCount: Int = 0,
    val radioNotice: String = "",
    val loadingRadio: Boolean = false,
    val radioTracks: List<RadioTrackItem> = emptyList(),
    val loadingForYou: Boolean = false,
    val forYouPlaylists: List<DiscoverPlaylistCard> = emptyList(),
    val selectedCategory: String = DiscoveryEngine.CURATED_CATEGORIES.first(),
    val loadingCategory: Boolean = false,
    val categoryPlaylists: List<DiscoverPlaylistCard> = emptyList(),
    val openedPlaylist: DiscoverPlaylistCard? = null,
    val loadingPlaylistDetail: Boolean = false,
    val openedPlaylistTracks: List<ImportTrackItem> = emptyList(),
    val playlistDetailError: String = "",
    val resolvingItemKey: String? = null
)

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
    data object Playlists : LibraryRoute
    data class OnlinePlaylist(val card: DiscoverPlaylistCard) : LibraryRoute
    data object ListeningHistory : LibraryRoute
    data class Personal(val id: String) : LibraryRoute
    data object Albums : LibraryRoute
    data object Artists : LibraryRoute
    data object Languages : LibraryRoute
    data object Favorites : LibraryRoute
    data object Lossless : LibraryRoute
    data class PlaylistDetail(val playlistName: String) : LibraryRoute
    data class AlbumDetail(val albumKey: String) : LibraryRoute
    data class ArtistDetail(val artistName: String) : LibraryRoute
    data class LanguageDetail(val language: TrackLanguage) : LibraryRoute
}

data class SearchUiState(
    val query: String = "",
    val snapshot: SearchSnapshot = SearchSnapshot(),
    val showHiddenRows: Boolean = false,
    val multiSelectMode: Boolean = false,
    val selectedKeys: Set<String> = emptySet(),
    val completedAlbums: Map<String, AlbumCompletionState> = emptyMap()
)

data class PlaylistImportUiState(
    val inputText: String = "",
    val playlistName: String = "",
    val parsing: Boolean = false,
    val matching: Boolean = false,
    val doneCount: Int = 0,
    val totalCount: Int = 0,
    val currentTitle: String = "",
    val currentSourceLabel: String = "",
    val rows: List<MatchedImportRow> = emptyList(),
    val errorMessage: String = ""
)

data class LibraryToolsUiState(
    val scanning: Boolean = false,
    val report: LibraryScanReport? = null,
    val upgradeCandidates: Map<String, MatchCandidate?> = emptyMap(),
    val checkingUpgradePaths: Set<String> = emptySet(),
    val upgradingPaths: Set<String> = emptySet()
)

enum class HistoryFilter(val label: String) {
    ALL("全部"),
    COMPLETED("已完成"),
    FAILED("失败")
}

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as LenoMusicApp
    private val repository = app.repository
    private val playback = app.playbackController
    private val settingsRepo = app.settingsRepository
    private val dspRepo = app.dspRepository
    private val database = app.database

    val settings: StateFlow<AppSettings> = settingsRepo.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    val dspStore: StateFlow<DspStoreSnapshot> = dspRepo.storeFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, DspStoreSnapshot())

    val playbackState: StateFlow<PlaybackUiState> = playback.state
    val dacInfo = app.usbHiResAudioManager.exclusiveController.info
    fun setUsbProfile(model: String, profile: com.lenomusic.android.playback.UsbProfile) {
        app.usbHiResAudioManager.exclusiveController.setProfile(model, profile)
        app.usbHiResAudioManager.refreshUsbDeviceAndNegotiate()
    }

    val audioPath: StateFlow<AudioPathSnapshot> = app.usbHiResAudioManager.snapshot
    val storageStatus: StateFlow<StorageStatus> = repository.storageStatusFlow
    val localTracks: StateFlow<List<SongTrack>> = repository.localTracksFlow
    val trackLanguages: StateFlow<Map<String, TrackLanguage>> = repository.trackLanguagesFlow
    val downloadTasks: StateFlow<List<DownloadTaskItem>> = database.tasksFlow
    val downloadHistory: StateFlow<List<DownloadHistoryEntry>> = database.historyFlow
    val recentSearches: StateFlow<List<String>> = database.recentSearchesFlow
    val favorites: StateFlow<Set<String>> = database.favoritesFlow
    val playStats: StateFlow<List<PlayStatEntry>> = database.playStatsFlow

    private val bookmarks = com.lenomusic.android.data.PlaylistBookmarks(app)
    val savedPlaylists = bookmarks.cards.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun setPlaylistSaved(card: DiscoverPlaylistCard, saved: Boolean, snapshot: List<ImportTrackItem> = emptyList()) {
        viewModelScope.launch {
            try {
                val state = _discoverState.value
                val known = snapshot.ifEmpty {
                    if (state.openedPlaylist?.bookmarkKey == card.bookmarkKey) state.openedPlaylistTracks else emptyList()
                }
                bookmarks.set(card, saved, known)
                _snackbarMessages.tryEmit(if (saved) "已收藏到「资料库 → 歌单」" else "已取消歌单收藏")
                if (saved && known.isEmpty() && state.openedPlaylist?.bookmarkKey != card.bookmarkKey) {
                    loadOnlinePlaylist(card, refreshBookmark = true)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _snackbarMessages.tryEmit("歌单收藏保存失败，请重试")
            }
        }
    }

    private val memory = app.discoveryMemory
    private var discoveryDate: LocalDate? = null
    private val _discoverState = MutableStateFlow(DiscoverUiState(exploration = memory.mode,
        hiddenCount = memory.active("hide:").size))
    val discoverState: StateFlow<DiscoverUiState> = _discoverState.asStateFlow()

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

    private val _showDspStudio = MutableStateFlow(false)
    val showDspStudio: StateFlow<Boolean> = _showDspStudio.asStateFlow()

    private val _showPlaylistImport = MutableStateFlow(false)
    val showPlaylistImport: StateFlow<Boolean> = _showPlaylistImport.asStateFlow()

    private val _playlistImportState = MutableStateFlow(PlaylistImportUiState())
    val playlistImportState: StateFlow<PlaylistImportUiState> = _playlistImportState.asStateFlow()

    private val _showLibraryTools = MutableStateFlow(false)
    val showLibraryTools: StateFlow<Boolean> = _showLibraryTools.asStateFlow()

    private val _libraryToolsState = MutableStateFlow(LibraryToolsUiState())
    val libraryToolsState: StateFlow<LibraryToolsUiState> = _libraryToolsState.asStateFlow()

    private val _historyFilter = MutableStateFlow(HistoryFilter.ALL)
    val historyFilter: StateFlow<HistoryFilter> = _historyFilter.asStateFlow()

    private val _inspectTrack = MutableStateFlow<SongTrack?>(null)
    val inspectTrack: StateFlow<SongTrack?> = _inspectTrack.asStateFlow()

    private val _inspectAlternates = MutableStateFlow<List<SongTrack>>(emptyList())
    val inspectAlternates: StateFlow<List<SongTrack>> = _inspectAlternates.asStateFlow()

    private val _deleteCandidate = MutableStateFlow<SongTrack?>(null)
    val deleteCandidate: StateFlow<SongTrack?> = _deleteCandidate.asStateFlow()

    private val _snackbarMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarMessages = _snackbarMessages.asSharedFlow()

    private var searchJob: Job? = null
    private var importMatchJob: Job? = null
    private var radioJob: Job? = null
    private var forYouJob: Job? = null
    private var categoryJob: Job? = null
    private var playlistDetailJob: Job? = null
    private val albumCompletionJobs = mutableMapOf<String, Job>()

    init {
        app.usbHiResAudioManager.onVolumeRestoredNotice = { notice ->
            _snackbarMessages.tryEmit(notice)
        }
    }

    fun selectTab(tab: RootTab) {
        if (tab == RootTab.LIBRARY && _activeTab.value == RootTab.LIBRARY) {
            _libraryBackStack.value = listOf(LibraryRoute.Home)
        }
        if (tab == RootTab.DISCOVER && _activeTab.value == RootTab.DISCOVER) {
            closeDiscoverPlaylist()
        }
        _activeTab.value = tab
    }

    // ==================== Discovery, Personal Radio & Local Smart Mixes ====================

    fun buildTasteSummary(
        tracks: List<SongTrack>,
        stats: List<PlayStatEntry>,
        favs: Set<String>
    ): String {
        val topArtists = extractTopArtists(tracks, stats, favs).take(2)
        return if (topArtists.isNotEmpty()) {
            "常听 · ${topArtists.joinToString(" · ")}"
        } else {
            "从一首新歌开始"
        }
    }

    fun buildLocalSmartMixes(
        tracks: List<SongTrack>,
        stats: List<PlayStatEntry>,
        languages: Map<String, TrackLanguage>
    ): List<LocalSmartMix> {
        if (tracks.isEmpty()) return emptyList()
        val statByKey = stats.associateBy { it.uniqueKey }
        val mixes = mutableListOf<LocalSmartMix>()
        val fresh = tracks.filter { it.uniqueKey !in statByKey }.shuffled().take(20)
        if (fresh.isNotEmpty()) mixes += LocalSmartMix("unheard", "还没听过", "从曲库里找新歌", fresh)

        // 1. Heavy Rotation (most played & completed)
        val heavy = tracks
            .filter { (statByKey[it.uniqueKey]?.playCount ?: 0) > 0 }
            .sortedByDescending {
                val st = statByKey[it.uniqueKey]
                (st?.completedCount ?: 0) * 3 + (st?.playCount ?: 0) - (st?.skipCount ?: 0)
            }
            .take(25)
        if (heavy.isNotEmpty()) {
            mixes += LocalSmartMix("heavy", "常听循环", "完播偏好排行", heavy)
        }

        // 2. Rediscover (tracks not played recently or never played)
        val rediscover = tracks
            .filter { it.uniqueKey in statByKey && System.currentTimeMillis() - statByKey.getValue(it.uniqueKey).lastPlayedMs >= 7 * 86_400_000L }
            .sortedBy { statByKey[it.uniqueKey]?.lastPlayedMs }
            .take(30)
            .shuffled()
            .take(20)
        if (rediscover.isNotEmpty()) {
            mixes += LocalSmartMix("rediscover", "久未重温", "唤醒曲库宝藏", rediscover)
        }

        // 3. Lossless Gems
        val lossless = tracks.filter { it.isLossless }.shuffled().take(25)
        if (lossless.isNotEmpty()) {
            mixes += LocalSmartMix("lossless", "无损精选", "从本地无损曲目中挑选", lossless)
        }

        // 4. Late-Night Instrumental
        val inst = tracks.filter {
            (languages[it.localPath.ifBlank { it.uniqueKey }] ?: TrackClassifier.detectLanguage(it)) == TrackLanguage.INSTRUMENTAL
        }
        if (inst.isNotEmpty()) {
            mixes += LocalSmartMix("instrumental", "深夜器乐", "纯音乐与后摇氛围", inst)
        }
        val artist = extractTopArtists(tracks, stats, favorites.value).take(5).randomOrNull()
        if (artist != null) {
            val songs = tracks.filter { artist in TrackClassifier.splitArtists(it.artist) }
            if (songs.size >= 3) mixes += LocalSmartMix("artist", "重听 $artist", "来自你的资料库", songs.shuffled().take(20))
        }
        return mixes.shuffled().sortedByDescending { it.id == "instrumental" && LocalTime.now().hour !in 6..21 }
    }

    private fun extractTopArtists(
        tracks: List<SongTrack>,
        stats: List<PlayStatEntry>,
        favs: Set<String>
    ): List<String> {
        val scoreMap = LinkedHashMap<String, Int>()
        for (st in stats) {
            val w = (st.completedCount * 4 + st.playCount - st.skipCount * 3).coerceAtLeast(0)
            if (w == 0) continue
            TrackClassifier.splitArtists(st.artist).forEach { a ->
                if (a.isNotBlank() && a != "本地曲目" && a != "未知艺人") {
                    scoreMap[a] = (scoreMap[a] ?: 0) + w
                }
            }
        }
        for (t in tracks) {
            val w = if (t.uniqueKey in favs) 5 else 2
            TrackClassifier.splitArtists(t.artist).forEach { a ->
                if (a.isNotBlank() && a != "本地曲目" && a != "未知艺人") {
                    scoreMap[a] = (scoreMap[a] ?: 0) + w
                }
            }
        }
        return scoreMap.entries.sortedByDescending { it.value }.map { it.key }.take(8)
    }

    private fun extractTasteSeeds(): Triple<List<TasteSeed>, List<String>, Set<String>> {
        val tracks = localTracks.value
        val stats = playStats.value
        val favs = favorites.value
        val half = memory.active("half:")
        val loop = memory.active("loop:")
        val search = memory.active("search:")
        val downloaded = downloadHistory.value.mapTo(HashSet()) { it.uniqueKey }
        val blocked = memory.plan("song").blocked
        val now = System.currentTimeMillis()
        val seeds = mutableListOf<TasteSeed>()
        val excludeKeys = HashSet<String>()

        // Strongly weight high-completion / favorite played songs
        for (st in stats) {
            val k = songKey(st.title, st.artist)
            val age = (now - st.lastPlayedMs).coerceAtLeast(0L) / 86_400_000L
            if (k in blocked || (st.skipCount >= 2 && st.completedCount == 0 && age < 14)) {
                excludeKeys += k
                continue
            }
            val events = (st.completedCount * 4 + st.playCount - st.skipCount * 3).coerceAtLeast(0)
            val w = events.coerceAtMost(80) / (1 + age / 30).toInt() +
                (if (st.uniqueKey in favs) 10 else 0) + (if (st.uniqueKey in downloaded) 8 else 0) +
                (if (k in half) 2 else 0) + (if (k in loop) 7 else 0) + (if (k in search) 6 else 0)
            if (w <= 0) continue
            seeds += TasteSeed(
                title = st.title,
                artist = st.artist,
                source = st.source,
                songId = st.songId,
                weight = w
            )
        }
        // Add local library tracks as seeds & exclude already-owned tracks from new radio discovery
        val known = stats.mapTo(HashSet()) { songKey(it.title, it.artist) }
        for (t in tracks) {
            val key = songKey(t.name, t.artist)
            excludeKeys += key
            if (key in blocked || key in known) continue
            val w = (if (t.uniqueKey in favs) 10 else 1) + (if (t.uniqueKey in downloaded) 8 else 0)
            seeds += TasteSeed(
                title = t.name,
                artist = t.artist,
                source = t.source,
                songId = t.id,
                weight = w
            )
        }

        val topArtists = seeds.flatMap { seed -> TrackClassifier.splitArtists(seed.artist).map { it to seed.weight } }
            .groupBy({ it.first }, { it.second }).entries.sortedByDescending { (_, songs) ->
            songs.sortedDescending().take(5).sum()
        }.map { it.key }.filter { it.isNotBlank() && it != "未知艺人" }.take(12)
        return Triple(seeds, topArtists, excludeKeys)
    }

    fun ensureDiscoverLoaded() {
        val cur = _discoverState.value
        if (cur.initialized && discoveryDate == LocalDate.now()) return
        _discoverState.update { it.copy(initialized = true) }
        refreshDiscoverAll()
    }

    fun refreshDiscoverAll() {
        discoveryDate = LocalDate.now()
        _discoverState.update { it.copy(mixRevision = it.mixRevision + 1) }
        refreshPersonalRadio()
        refreshForYouPlaylists()
        selectDiscoverCategory(_discoverState.value.selectedCategory, forceRefresh = true)
    }

    fun setExploration(mode: Exploration) {
        if (memory.mode == mode) return
        memory.mode = mode
        _discoverState.update { it.copy(exploration = mode) }
        refreshDiscoverAll()
    }

    fun hideSuggestion(song: SongTrack?, card: DiscoverPlaylistCard?) {
        if (song != null) memory.hide("song", songKey(song.name, song.artist))
        if (card != null) memory.hide("list", card.id)
        _discoverState.update { state ->
            state.copy(
                hiddenCount = memory.active("hide:").size,
                radioTracks = state.radioTracks.filterNot { it.track == song },
                forYouPlaylists = state.forYouPlaylists.filterNot { it.id == card?.id },
                categoryPlaylists = state.categoryPlaylists.filterNot { it.id == card?.id }
            )
        }
        _snackbarMessages.tryEmit("已隐藏 90 天，可在探索度中恢复")
    }

    fun restoreSuggestions() {
        memory.restoreHidden()
        _discoverState.update { it.copy(hiddenCount = 0) }
        refreshDiscoverAll()
    }

    fun playSearchResult(tracks: List<SongTrack>, index: Int) {
        tracks.getOrNull(index)?.let { memory.signal("search", it) }
        playFromList(tracks, index)
    }

    private suspend fun <T> loadSuggestions(load: suspend () -> List<T>): List<T> = try {
        withContext(Dispatchers.IO) { load() }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        emptyList()
    }

    fun refreshPersonalRadio() {
        radioJob?.cancel()
        radioJob = viewModelScope.launch {
            _discoverState.update { it.copy(loadingRadio = true, radioNotice = "") }
            val radio = loadSuggestions {
                val (seeds, topArtists, excluded) = extractTasteSeeds()
                val previous = _discoverState.value.radioTracks.mapTo(HashSet()) { songKey(it.track.name, it.track.artist) }
                repository.fetchPersonalRadio(seeds, topArtists, excluded, settings.value.enabledSources,
                    memory.plan("song").copy(previous = previous))
            }
            ensureActive()
            val blocked = memory.plan("song").blocked
            val next = radio.filterNot { songKey(it.track.name, it.track.artist) in blocked }
            memory.rememberBatch("song", next.map { songKey(it.track.name, it.track.artist) })
            _discoverState.update { state ->
                state.copy(loadingRadio = false, radioTracks = next.ifEmpty { state.radioTracks },
                    radioNotice = when {
                        next.isNotEmpty() -> ""
                        state.radioTracks.isEmpty() -> "暂时没有可播放的新歌，点换一批重试"
                        else -> "暂时没有新结果，保留上一组"
                    })
            }
        }
    }

    private fun refreshForYouPlaylists() {
        forYouJob?.cancel()
        forYouJob = viewModelScope.launch {
            _discoverState.update { it.copy(loadingForYou = true) }
            val cards = loadSuggestions {
                val (seeds, artists, _) = extractTasteSeeds()
                val previous = _discoverState.value.forYouPlaylists.mapTo(HashSet()) { it.id }
                repository.fetchForYouPlaylists(artists, seeds, memory.plan("list").copy(previous = previous))
            }
            ensureActive()
            val hidden = memory.active("hide:list")
            val fresh = cards.filterNot { it.id in hidden }
            memory.rememberBatch("list", fresh.map { it.id })
            _discoverState.update { state ->
                val ids = fresh.mapTo(HashSet()) { it.id }
                state.copy(loadingForYou = false, forYouPlaylists = fresh.ifEmpty { state.forYouPlaylists },
                    categoryPlaylists = state.categoryPlaylists.filterNot { it.id in ids })
            }
        }
    }

    fun selectDiscoverCategory(category: String, forceRefresh: Boolean = false) {
        val cur = _discoverState.value
        if (!forceRefresh && cur.selectedCategory == category && cur.loadingCategory) return
        categoryJob?.cancel()
        categoryJob = viewModelScope.launch {
            _discoverState.update {
                it.copy(selectedCategory = category, loadingCategory = true,
                    categoryPlaylists = if (cur.selectedCategory == category) cur.categoryPlaylists else emptyList())
            }
            val cards = loadSuggestions { repository.fetchCategoryPlaylists(category) }
            ensureActive()
            val plan = memory.plan("list")
            val other = _discoverState.value.forYouPlaylists.map { it.id }
            val previous = cur.categoryPlaylists.mapTo(HashSet()) { it.id }
            val picked = plan.copy(blocked = plan.blocked + other, previous = previous).pick(
                cards.map { Suggestion(it, Lane.EXPLORE, it.id, it.creator) }, 18)
            memory.rememberBatch("list", picked.map { it.id })
            _discoverState.update { it.copy(loadingCategory = false,
                categoryPlaylists = picked.ifEmpty { it.categoryPlaylists }) }
        }
    }

    suspend fun loadOnlinePlaylist(card: DiscoverPlaylistCard, refreshBookmark: Boolean = false): com.lenomusic.engine.playlist.PlaylistLinkResult {
        return try {
            val result = repository.fetchDiscoverPlaylistDetail(card.id)
            if (result.ok && result.items.isNotEmpty() &&
                (refreshBookmark || savedPlaylists.value.any { it.bookmarkKey == card.bookmarkKey })) {
                try {
                    bookmarks.refresh(card, result.items)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    _snackbarMessages.tryEmit("歌单已打开，更新本地曲目表失败")
                }
            }
            if (result.ok && result.items.isEmpty()) result.copy(ok = false, error = "该歌单暂无公开曲目")
            else if (!result.ok && result.error.isBlank()) result.copy(error = "拉取歌单曲目失败")
            else result
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            com.lenomusic.engine.playlist.PlaylistLinkResult(false, error = "无法读取歌单，请检查网络后重试")
        }
    }

    fun openDiscoverPlaylist(card: DiscoverPlaylistCard) {
        playlistDetailJob?.cancel()
        _discoverState.update {
            it.copy(
                openedPlaylist = card,
                loadingPlaylistDetail = true,
                openedPlaylistTracks = emptyList(),
                playlistDetailError = ""
            )
        }
        playlistDetailJob = viewModelScope.launch {
            val res = loadOnlinePlaylist(card)
            ensureActive()
            _discoverState.update {
                if (it.openedPlaylist?.bookmarkKey != card.bookmarkKey) it
                else it.copy(loadingPlaylistDetail = false, openedPlaylistTracks = res.items,
                    playlistDetailError = if (res.ok) "" else res.error)
            }
        }
    }

    fun closeDiscoverPlaylist() {
        playlistDetailJob?.cancel()
        _discoverState.update { it.copy(openedPlaylist = null, loadingPlaylistDetail = false) }
    }

    fun importDiscoverPlaylistToBatch(card: DiscoverPlaylistCard) {
        val url = card.shareUrl
        if (url.isBlank()) return
        _playlistImportState.update {
            it.copy(inputText = url, playlistName = card.name, errorMessage = "")
        }
        _showPlaylistImport.value = true
        parseAndMatchPlaylist()
    }

    fun playSmartMix(mix: LocalSmartMix) {
        if (mix.tracks.isEmpty()) return
        playFromList(mix.tracks, 0)
    }

    fun playDiscoverItem(items: List<ImportTrackItem>, index: Int) {
        if (index !in items.indices) return
        val local = com.lenomusic.android.data.OfflineIndex(localTracks.value)
        val queue = com.lenomusic.android.playback.discoveryTracks(items).mapIndexed { i, pending ->
            local.match(items[i]) ?: pending
        }
        playFromList(queue, index)
    }

    fun downloadDiscoverItem(item: ImportTrackItem, playlistName: String = _discoverState.value.openedPlaylist?.name.orEmpty()) {
        val itemKey = "${item.platform}:${item.platformId}:${item.title}"
        viewModelScope.launch {
            _discoverState.update { it.copy(resolvingItemKey = itemKey) }
            val resolved = repository.resolveDiscoverTrack(item, settings.value.enabledSources)
            _discoverState.update { if (it.resolvingItemKey == itemKey) it.copy(resolvingItemKey = null) else it }
            if (resolved != null) {
                downloadTrack(resolved, playlistName = playlistName)
            } else {
                _snackbarMessages.tryEmit("暂未找到《${item.title}》的可用下载直链")
            }
        }
    }

    val personalLists = app.listening.playlists
    val listeningHistory = app.listening.history

    private fun changeListeningData(action: com.lenomusic.android.data.ListeningStore.() -> String?) {
        viewModelScope.launch(app.listeningIO) {
            app.playbackReady.await()
            val message = try {
                app.listening.action()
            } catch (e: IllegalArgumentException) {
                e.message
            } catch (_: Exception) {
                "保存失败，请稍后再试"
            }
            if (message != null) _snackbarMessages.tryEmit(message)
        }
    }

    fun namePersonalList(id: String?, name: String, initial: List<SongTrack> = emptyList()) = changeListeningData {
        nameList(id, name, initial)
        if (id == null) "已创建歌单《$name》" else "已更新歌单名称"
    }

    fun deletePersonalList(id: String) = changeListeningData {
        deleteList(id)
        "歌单已删除，曲库文件已保留"
    }

    fun addToPersonalList(id: String, tracks: List<SongTrack>) = changeListeningData {
        if (update(id) { it + tracks }) "已加入歌单" else "歌曲已在歌单中"
    }

    fun editListTrack(id: String, track: SongTrack, delta: Int) = changeListeningData {
        update(id) { items ->
            val at = items.indexOf(track)
            if (at < 0 || at + delta !in items.indices) items else items.toMutableList().apply {
                val removed = removeAt(at)
                if (delta != 0) add(at + delta, removed)
            }
        }
        null
    }

    fun forgetPlays(track: SongTrack?) = changeListeningData {
        forget(track)
        null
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

    suspend fun inspectAlbum(tracks: List<SongTrack>, force: Boolean, reference: SourceId? = null) = repository.checkAlbum(tracks, force, reference)

    fun lockAlbum(key: String, order: List<SongTrack>?) {
        viewModelScope.launch {
            repository.setAlbumLock(key, order)
            _snackbarMessages.tryEmit(if (order == null) "已恢复自动曲序" else "已锁定曲序，新曲目追加到末尾")
        }
    }

    private val _filling = MutableStateFlow<Set<String>>(emptySet())
    val fillingAlbums = _filling.asStateFlow()

    fun fillAlbum(key: String, rows: List<SongTrack>) {
        if (rows.isEmpty() || key in _filling.value) return
        _filling.update { it + key }
        viewModelScope.launch {
            try {
                val result = repository.fillAlbum(key, rows)
                val unavailable = rows.size - result.enqueuedCount - result.skippedDuplicateCount
                val summary = buildString {
                    append("加入下载 ").append(result.enqueuedCount).append(" 首")
                    if (result.skippedDuplicateCount > 0) append("，已跳过重复 ").append(result.skippedDuplicateCount).append(" 首")
                    if (unavailable > 0) append("，未匹配或已入库 ").append(unavailable).append(" 首")
                }
                _snackbarMessages.tryEmit(summary)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                _snackbarMessages.tryEmit("补全未完成，请检查下载列表后重试")
            } finally {
                _filling.update { it - key }
            }
        }
    }

    fun resolveOpenAlbum(tracks: List<SongTrack>) = repository.resolveOpenAlbum(tracks)

    fun jumpToAlbumOf(track: SongTrack) {
        val key = TrackClassifier.albumKey(track)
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

    fun openPlaylistImport() {
        _showPlaylistImport.value = true
    }

    fun closePlaylistImport() {
        importMatchJob?.cancel()
        _playlistImportState.update { it.copy(matching = false, parsing = false) }
        _showPlaylistImport.value = false
    }

    fun openLibraryTools() {
        _showLibraryTools.value = true
        scanLibraryHealthAndDuplicates()
    }

    fun closeLibraryTools() {
        _showLibraryTools.value = false
    }

    fun setHistoryFilter(filter: HistoryFilter) {
        _historyFilter.value = filter
    }

    fun openTrackDetails(track: SongTrack, alternates: List<SongTrack> = emptyList()) {
        _inspectTrack.value = track
        _inspectAlternates.value = alternates
    }

    fun closeTrackDetails() {
        _inspectTrack.value = null
        _inspectAlternates.value = emptyList()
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
                showHiddenRows = false,
                completedAlbums = emptyMap()
            )
        }
        albumCompletionJobs.values.forEach { it.cancel() }
        albumCompletionJobs.clear()
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            repository.search(q, cfg.enabledSources, cfg.limitPerSource).collect { snap ->
                _searchState.update { it.copy(snapshot = snap) }
            }
        }
    }

    fun completeSearchAlbum(
        album: AlbumGroup,
        seedTracksWithAlternates: List<SongTrack>,
        autoDownloadAfter: Boolean = false
    ) {
        val existing = _searchState.value.completedAlbums[album.key]
        if (existing != null && existing.completed && (autoDownloadAfter || (existing.hasOfficialList && existing.unavailableCount == 0))) {
            if (autoDownloadAfter) {
                val target = existing.tracks.ifEmpty { album.tracks }
                downloadCategoryGroup(target, "专辑《${album.title}》", DownloadFolderMode.BY_ARTIST_ALBUM)
            }
            return
        }
        if (existing != null && existing.inProgress && !autoDownloadAfter) return

        val cfg = settings.value
        if (cfg.enabledSources.isEmpty()) {
            _snackbarMessages.tryEmit("请至少勾选一个搜索音源")
            return
        }
        if (autoDownloadAfter) {
            _snackbarMessages.tryEmit("正在补全《${album.title}》整张专辑后再批量下载…")
        }

        albumCompletionJobs.remove(album.key)?.cancel()
        albumCompletionJobs[album.key] = viewModelScope.launch {
            var lastState: AlbumCompletionState? = null
            repository.completeAlbum(
                albumKey = album.key,
                albumTitle = album.title,
                artistName = album.artist,
                seedTracks = seedTracksWithAlternates,
                enabledSources = cfg.enabledSources
            ).collect { st ->
                lastState = st
                _searchState.update { cur ->
                    cur.copy(completedAlbums = cur.completedAlbums + (album.key to st))
                }
            }
            val finalState = lastState
            if (autoDownloadAfter && finalState != null && finalState.completed) {
                val target = finalState.tracks.ifEmpty { album.tracks }
                downloadCategoryGroup(target, "专辑《${album.title}》", DownloadFolderMode.BY_ARTIST_ALBUM)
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
        _searchState.update { it.copy(multiSelectMode = false, selectedKeys = emptySet()) }
        viewModelScope.launch {
            val report = repository.enqueueBatchChecked(picked, lyricOnly = lyricOnly)
            val msg = when {
                lyricOnly -> "已加入 ${report.enqueuedCount} 首仅下歌词任务"
                report.skippedDuplicateCount > 0 && report.enqueuedCount > 0 ->
                    "已加入 ${report.enqueuedCount} 首下载，智能去重跳过 ${report.skippedDuplicateCount} 首"
                report.skippedDuplicateCount > 0 ->
                    "所选 ${report.skippedDuplicateCount} 首均已在曲库或下载队列中（智能去重跳过）"
                else -> "已加入 ${report.enqueuedCount} 首下载任务"
            }
            _snackbarMessages.tryEmit(msg)
        }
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

    fun addToQueue(track: SongTrack, next: Boolean) {
        val empty = playbackState.value.queue.isEmpty()
        playback.insert(track, next)
        _snackbarMessages.tryEmit(when {
            empty -> "正在播放《${track.name}》"
            next -> "下一首播放《${track.name}》"
            else -> "已加入队尾"
        })
    }

    fun selectQueueTrack(index: Int) = playback.select(index)
    fun playQueueNext(index: Int) = playback.playNext(index)
    fun moveQueueTrack(index: Int, offset: Int) = playback.move(index, offset)
    fun removeQueueTrack(index: Int) = playback.remove(index)
    fun keepCurrentTrack() = playback.keepCurrent()

    fun setFade(seconds: Int) {
        viewModelScope.launch { settingsRepo.updateFade(seconds) }
    }

    fun setPrebuffer(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updatePrebuffer(enabled) }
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

    fun downloadTrack(
        track: SongTrack,
        lyricOnly: Boolean = false,
        forceRedownload: Boolean = false,
        playlistName: String = ""
    ) {
        viewModelScope.launch {
            val added = repository.enqueueDownloadChecked(
                track = track,
                optionsOverride = settings.value.toDownloadOptions(
                    lyricOnly = lyricOnly,
                    playlistName = playlistName
                ),
                forceRedownload = forceRedownload
            )
            val msg = when {
                !added -> "《${track.name}》已在曲库或下载队列中（去重跳过）"
                lyricOnly -> "正在下载《${track.name}》歌词"
                playlistName.isNotBlank() -> "已加入歌单《$playlistName》下载：《${track.name}》"
                else -> "已加入下载：《${track.name}》"
            }
            _snackbarMessages.tryEmit(msg)
        }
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
        val modeName = (folderModeOverride ?: settings.value.folderMode).label
        viewModelScope.launch {
            val report = repository.enqueueBatchChecked(
                tracks = downloadable,
                lyricOnly = false,
                folderModeOverride = folderModeOverride
            )
            val msg = if (report.skippedDuplicateCount > 0) {
                "已按「$modeName」加入 ${report.enqueuedCount} 首（去重跳过 ${report.skippedDuplicateCount} 首）"
            } else {
                "已按「$modeName」批量加入「$groupLabel」共 ${report.enqueuedCount} 首"
            }
            _snackbarMessages.tryEmit(msg)
        }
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
        downloadTrack(track, forceRedownload = true)
    }

    fun retryHistoryWithOtherSource(entry: DownloadHistoryEntry) {
        val enabled = settings.value.enabledSources
        _snackbarMessages.tryEmit("正在为《${entry.title}》跨平台搜索替代音源…")
        viewModelScope.launch {
            val found = repository.retryHistoryWithOtherSource(entry, enabled)
            if (found != null) {
                _snackbarMessages.tryEmit("已切换至「${found.source.displayName}」重新下载《${found.name}》")
            } else {
                _snackbarMessages.tryEmit("未在其他启用音源中找到《${entry.title}》的可用直链")
            }
        }
    }

    // ==================== Playlist Batch Import (PR #41) ====================

    fun updatePlaylistImportText(text: String) {
        _playlistImportState.update { it.copy(inputText = text, errorMessage = "") }
    }

    fun parseAndMatchPlaylist() {
        val raw = _playlistImportState.value.inputText.trim()
        if (raw.isEmpty()) {
            _playlistImportState.update { it.copy(errorMessage = "请先粘贴歌单链接或曲目清单文本") }
            return
        }
        val sources = settings.value.enabledSources.toList()
        if (sources.isEmpty()) {
            _playlistImportState.update { it.copy(errorMessage = "请先在设置中至少勾选一个搜索音源") }
            return
        }
        importMatchJob?.cancel()
        importMatchJob = viewModelScope.launch {
            _playlistImportState.update {
                it.copy(parsing = true, matching = false, errorMessage = "", rows = emptyList(), doneCount = 0, totalCount = 0)
            }
            val parsed = repository.parsePlaylistInput(raw)
            if (!parsed.ok || parsed.items.isEmpty()) {
                _playlistImportState.update {
                    it.copy(parsing = false, errorMessage = parsed.error.ifBlank { "未解析到曲目" })
                }
                return@launch
            }
            _playlistImportState.update {
                it.copy(
                    parsing = false,
                    matching = true,
                    playlistName = parsed.name,
                    totalCount = parsed.items.size,
                    doneCount = 0
                )
            }
            repository.matchImportedPlaylist(parsed.items, sources, limitPerSource = 8).collect { prog ->
                _playlistImportState.update {
                    it.copy(
                        matching = prog.doneCount < prog.totalCount,
                        doneCount = prog.doneCount,
                        totalCount = prog.totalCount,
                        currentTitle = prog.currentTitle,
                        currentSourceLabel = prog.currentSource?.displayName.orEmpty(),
                        rows = prog.rows
                    )
                }
            }
        }
    }

    fun stopPlaylistMatching() {
        importMatchJob?.cancel()
        _playlistImportState.update { it.copy(matching = false, parsing = false) }
    }

    fun toggleImportRowChecked(index: Int) {
        _playlistImportState.update { st ->
            val updated = st.rows.mapIndexed { idx, row ->
                if (idx == index && row.candidates.isNotEmpty()) row.copy(checked = !row.checked) else row
            }
            st.copy(rows = updated)
        }
    }

    fun cycleImportRowCandidate(index: Int) {
        _playlistImportState.update { st ->
            val updated = st.rows.mapIndexed { idx, row ->
                if (idx == index && row.candidates.size > 1) {
                    val next = (row.selectedCandidateIndex + 1) % row.candidates.size
                    row.copy(selectedCandidateIndex = next, checked = true)
                } else row
            }
            st.copy(rows = updated)
        }
    }

    fun selectAllMatchedImportRows(selectAll: Boolean) {
        _playlistImportState.update { st ->
            st.copy(
                rows = st.rows.map { row ->
                    if (row.candidates.isNotEmpty()) row.copy(checked = selectAll) else row.copy(checked = false)
                }
            )
        }
    }

    fun downloadCheckedImportRows() {
        val st = _playlistImportState.value
        val tracks = st.rows.filter { it.checked }.mapNotNull { it.selectedCandidate?.track }
        if (tracks.isEmpty()) {
            _snackbarMessages.tryEmit("请至少勾选一首已匹配的歌曲")
            return
        }
        val playlistFolder = st.playlistName.trim().ifBlank { "导入歌单" }
        viewModelScope.launch {
            val report = repository.enqueueBatchChecked(
                tracks = tracks,
                playlistName = playlistFolder,
                forceRedownload = true // User explicitly checked rows in import sheet
            )
            _snackbarMessages.tryEmit("已将 ${report.enqueuedCount} 首加入下载，跳过 ${report.skippedDuplicateCount} 首重复曲目 · 歌单 / $playlistFolder")
            closePlaylistImport()
            selectTab(RootTab.DOWNLOADS)
            selectDownloadsSegment(DownloadsSegment.TASKS)
        }
    }

    // ==================== Library Health / Dedupe / Quality Upgrade (PR #41) ====================

    fun scanLibraryHealthAndDuplicates() {
        viewModelScope.launch {
            _libraryToolsState.update { it.copy(scanning = true) }
            val report = repository.scanLibraryReport()
            _libraryToolsState.update { it.copy(scanning = false, report = report) }
        }
    }

    fun recycleDuplicatePaths(paths: List<String>) {
        if (paths.isEmpty()) return
        viewModelScope.launch {
            val moved = repository.recycleDuplicateFiles(paths)
            _snackbarMessages.tryEmit("已将 $moved 个重复文件安全移至 .recycle 回收目录")
            scanLibraryHealthAndDuplicates()
        }
    }

    fun checkQualityUpgradeFor(item: LibraryAudioItem) {
        val sources = settings.value.enabledSources
        if (sources.isEmpty()) {
            _snackbarMessages.tryEmit("请先在设置中启用至少一个音源")
            return
        }
        viewModelScope.launch {
            _libraryToolsState.update { it.copy(checkingUpgradePaths = it.checkingUpgradePaths + item.path) }
            val cand = repository.findUpgradeForItem(item, sources)
            _libraryToolsState.update { st ->
                st.copy(
                    checkingUpgradePaths = st.checkingUpgradePaths - item.path,
                    upgradeCandidates = st.upgradeCandidates + (item.path to cand)
                )
            }
            if (cand == null) {
                _snackbarMessages.tryEmit("未找到《${item.title}》更高音质的匹配音源")
            }
        }
    }

    fun executeQualityUpgrade(item: LibraryAudioItem, candidate: MatchCandidate) {
        viewModelScope.launch {
            _libraryToolsState.update { it.copy(upgradingPaths = it.upgradingPaths + item.path) }
            val res = repository.upgradeLibraryItem(item, candidate)
            _libraryToolsState.update { it.copy(upgradingPaths = it.upgradingPaths - item.path) }
            if (res.ok) {
                _snackbarMessages.tryEmit("《${item.title}》已安全升级为 ${candidate.track.ext.uppercase()}，旧文件已备份至 .recycle")
                scanLibraryHealthAndDuplicates()
            } else {
                _snackbarMessages.tryEmit("升级失败：${res.error}")
            }
        }
    }

    fun pauseTask(taskId: String) = repository.pauseTask(taskId)
    fun resumeTask(taskId: String) = repository.resumeTask(taskId)
    fun cancelTask(taskId: String, deletePartial: Boolean) = repository.cancelTask(taskId, deletePartial)
    fun pauseAllDownloads() = repository.pauseAll()
    fun resumeAllDownloads() = repository.resumeAll()
    fun clearDownloadHistory() = database.clearHistory()
    fun refreshLocalLibrary() = repository.refreshLocalLibrary(force = true)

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

    val previewCacheBytes = app.streamCacheBridge.usedBytes

    fun setPreviewCacheMb(mb: Int) {
        viewModelScope.launch { settingsRepo.updatePreviewCacheMb(mb) }
    }

    fun clearStreamCache() {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching { app.streamCacheBridge.clearAll() }
            _snackbarMessages.tryEmit(if (result.isSuccess) "已清理试听缓存" else "清理失败，请稍后再试")
        }
    }

    fun onStoragePermissionResume(returningFromBackground: Boolean) {
        val wasPublic = storageStatus.value.usingPublicMusicDir
        viewModelScope.launch {
            val migrated = repository.refreshStorageStatus(autoMigrateIfReady = true, rescan = returningFromBackground)
            val nowPublic = storageStatus.value.usingPublicMusicDir
            if (!wasPublic && nowPublic) {
                val msg = if (migrated > 0) {
                    "已开启公共音乐目录（卸载不丢歌），并自动迁移 $migrated 首旧曲目"
                } else {
                    "已开启公共音乐目录（Music/MeowMusic），以后卸载重装不丢歌"
                }
                _snackbarMessages.tryEmit(msg)
            }
        }
    }

    fun migrateLegacyTracksNow() {
        viewModelScope.launch {
            if (!storageStatus.value.usingPublicMusicDir) {
                _snackbarMessages.tryEmit("请先开启「所有文件访问权限」再迁移至公共音乐目录")
                return@launch
            }
            val moved = repository.migrateLegacyTracksToPublicMusic()
            _snackbarMessages.tryEmit(
                if (moved > 0) "已安全迁移 $moved 首旧曲目到 Music/MeowMusic"
                else "旧目录中没有需要迁移的音频文件"
            )
        }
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

    fun setDedupeSearchResults(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateDedupeSearchResults(enabled) }
        _snackbarMessages.tryEmit(
            if (enabled) "已开启搜索跨平台自动去重（优先保留最高音质）" else "已关闭搜索自动去重，显示全部平台结果"
        )
    }

    fun setJadeMist(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateJadeMist(enabled) }
    }

    fun setJadeRipples(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateJadeRipples(enabled) }
    }

    fun setStyle(style: AppStyle) {
        viewModelScope.launch { settingsRepo.updateStyle(style) }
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

    fun setConflictPolicy(policy: FileConflictPolicy) {
        viewModelScope.launch { settingsRepo.updateConflictPolicy(policy) }
        _snackbarMessages.tryEmit("同名冲突策略：${policy.label}")
    }

    fun setNameTemplate(template: String) {
        val err = NameTemplateEngine.validate(template)
        if (err.isNotEmpty()) {
            _snackbarMessages.tryEmit("文件名模板无效：$err")
            return
        }
        viewModelScope.launch { settingsRepo.updateNameTemplate(template) }
    }

    fun setPathTemplate(template: String) {
        val err = NameTemplateEngine.validate(template)
        if (err.isNotEmpty()) {
            _snackbarMessages.tryEmit("目录模板无效：$err")
            return
        }
        viewModelScope.launch { settingsRepo.updatePathTemplate(template) }
    }

    fun setDedupeBeforeDownload(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateDedupeBeforeDownload(enabled) }
        _snackbarMessages.tryEmit(
            if (enabled) "已开启下载智能去重（自动跳过曲库已有曲目）" else "已关闭下载自动去重"
        )
    }

    fun setKeepStreamCache(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateKeepStreamCache(enabled) }
    }

    fun setUsbDirectBypass(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateUsbDirectBypass(enabled) }
        if (enabled && app.usbHiResAudioManager.snapshot.value.usbNeedsPermission) {
            app.usbHiResAudioManager.requestUsbExclusivePermission()
        }
        _snackbarMessages.tryEmit(
            if (enabled) "已开启 USB 独占直通（绕过原生 SRC）" else "已切回 Android 系统音频通路"
        )
    }

    fun requestUsbExclusivePermission() {
        val found = app.usbHiResAudioManager.requestUsbExclusivePermission()
        if (!found) {
            _snackbarMessages.tryEmit("未检测到 USB 小尾巴，请先插入艾巴索马卡龙后再授权")
        }
    }

    fun openDspStudio() {
        _showDspStudio.value = true
    }

    fun closeDspStudio() {
        _showDspStudio.value = false
    }

    fun setFixedDigitalVolume(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateFixedDigitalVolume(enabled) }
        _snackbarMessages.tryEmit(
            if (enabled) "已开启满幅数字输出，请用小尾巴硬件音量键控制音量" else "已恢复可调音量（支持手机音量键与设备记忆）"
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
        app.usbHiResAudioManager.exclusiveController.retry()
        app.usbHiResAudioManager.refreshUsbDeviceAndNegotiate()
        val snap = app.usbHiResAudioManager.snapshot.value
        _snackbarMessages.tryEmit(
            if (snap.usbConnected) "已检测 USB DAC：${snap.usbDeviceName}" else "未检测到 USB 小尾巴接入"
        )
    }

    // ==================== 64-bit DSP Studio ====================

    fun setDspBitPerfectBypass(bypass: Boolean) {
        viewModelScope.launch { dspRepo.updateSettings { it.copy(bitPerfectBypass = bypass) } }
        _snackbarMessages.tryEmit(
            if (bypass) "已开启 Bit-Perfect 物理硬旁路（DSP 全关闭）" else "已解除硬旁路，允许 64-bit DSP 介入"
        )
    }

    fun setPeqEnabled(enabled: Boolean) {
        viewModelScope.launch {
            dspRepo.updateSettings {
                it.copy(
                    bitPerfectBypass = if (enabled) false else it.bitPerfectBypass,
                    peqEnabled = enabled
                )
            }
        }
    }

    fun setPeqAutoPreamp(enabled: Boolean) {
        viewModelScope.launch { dspRepo.updateSettings { it.copy(peqAutoPreamp = enabled) } }
    }

    fun setPeqManualPreampDb(db: Double) {
        viewModelScope.launch {
            dspRepo.updateSettings { it.copy(peqManualPreampDb = db.coerceIn(-24.0, 12.0)) }
        }
    }

    fun setTpdfDitherEnabled(enabled: Boolean) {
        viewModelScope.launch { dspRepo.updateSettings { it.copy(tpdfDitherEnabled = enabled) } }
    }

    fun updatePeqBand(index: Int, updated: PeqBand) {
        viewModelScope.launch {
            dspRepo.updateSettings { st ->
                val list = st.peqBands.toMutableList()
                if (index in list.indices) {
                    list[index] = updated
                }
                st.copy(peqBands = list, activePeqPresetId = "")
            }
        }
    }

    fun addPeqBand() {
        viewModelScope.launch {
            dspRepo.updateSettings { st ->
                if (st.peqBands.size >= 16) return@updateSettings st
                val nextId = (st.peqBands.maxOfOrNull { it.id } ?: 0) + 1
                st.copy(
                    peqBands = st.peqBands + PeqBand(
                        id = nextId,
                        enabled = true,
                        type = PeqFilterType.PEAK,
                        freqHz = 1000.0,
                        gainDb = 0.0,
                        q = 1.41
                    ),
                    activePeqPresetId = ""
                )
            }
        }
    }

    fun resetPeqFlat() {
        viewModelScope.launch {
            dspRepo.updateSettings {
                it.copy(
                    peqBands = DspSettings.defaultTenBandPeq(),
                    peqManualPreampDb = 0.0,
                    activePeqPresetId = "flat_10"
                )
            }
        }
        _snackbarMessages.tryEmit("PEQ 已重置为 10 段平直参考")
    }

    fun applyPeqPreset(preset: SavedPeqPreset) {
        viewModelScope.launch {
            dspRepo.updateSettings {
                it.copy(
                    bitPerfectBypass = false,
                    peqEnabled = true,
                    peqBands = preset.bands,
                    peqManualPreampDb = preset.manualPreampDb,
                    activePeqPresetId = preset.id
                )
            }
        }
        _snackbarMessages.tryEmit("已切换 PEQ 预设：${preset.name}")
    }

    fun togglePeqPresetFavorite(preset: SavedPeqPreset) {
        viewModelScope.launch { dspRepo.togglePeqPresetFavorite(preset) }
    }

    fun deletePeqPreset(presetId: String) {
        viewModelScope.launch { dspRepo.deletePeqPreset(presetId) }
    }

    fun importAutoEqTxt(uri: Uri) {
        viewModelScope.launch {
            dspRepo.importAutoEqFromUri(uri)
                .onSuccess { preset ->
                    _snackbarMessages.tryEmit("已导入 AutoEq：${preset.name}（${preset.bands.size} 段）")
                }
                .onFailure { err ->
                    _snackbarMessages.tryEmit("导入失败：${err.message ?: "格式不受支持"}")
                }
        }
    }

    fun exportAutoEqTxt(uri: Uri) {
        val cfg = dspStore.value.settings
        viewModelScope.launch {
            dspRepo.exportAutoEqToUri(uri, cfg.peqManualPreampDb, cfg.peqBands)
                .onSuccess { _snackbarMessages.tryEmit("已导出 Equalizer APO / AutoEq 配置") }
                .onFailure { err -> _snackbarMessages.tryEmit("导出失败：${err.message ?: "写入出错"}") }
        }
    }

    fun setConvolverEnabled(enabled: Boolean) {
        viewModelScope.launch {
            dspRepo.updateSettings {
                it.copy(
                    bitPerfectBypass = if (enabled) false else it.bitPerfectBypass,
                    convolverEnabled = enabled
                )
            }
        }
    }

    fun setConvolverWetMix(wetMix: Double) {
        viewModelScope.launch {
            dspRepo.updateSettings { it.copy(convolverWetMix = wetMix.coerceIn(0.0, 1.0)) }
        }
    }

    fun selectImpulse(item: SavedImpulseItem) {
        viewModelScope.launch {
            dspRepo.updateSettings {
                it.copy(
                    bitPerfectBypass = false,
                    convolverEnabled = true,
                    activeImpulseId = item.id
                )
            }
        }
        _snackbarMessages.tryEmit("已切换脉冲：${item.name}")
    }

    fun toggleImpulseFavorite(impulseId: String) {
        viewModelScope.launch { dspRepo.toggleImpulseFavorite(impulseId) }
    }

    fun deleteImpulse(impulseId: String) {
        viewModelScope.launch { dspRepo.deleteImpulse(impulseId) }
    }

    fun importImpulseFile(uri: Uri) {
        viewModelScope.launch {
            dspRepo.importImpulseFromUri(uri)
                .onSuccess { item ->
                    _snackbarMessages.tryEmit(
                        "已导入脉冲：${item.name}（${AudioPathSnapshot.formatKhz(item.originalSampleRateHz)} · ${item.channelLayoutLabel}）"
                    )
                }
                .onFailure { err ->
                    _snackbarMessages.tryEmit("脉冲导入失败：${err.message ?: "文件不受支持"}")
                }
        }
    }
}
