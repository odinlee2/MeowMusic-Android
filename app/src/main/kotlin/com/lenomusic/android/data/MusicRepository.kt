package com.lenomusic.android.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import androidx.core.net.toUri
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat
import com.lenomusic.android.playback.StreamCacheBridge
import com.lenomusic.engine.dedupe.CompletedTrackRecord
import com.lenomusic.engine.dedupe.DownloadDeduper
import com.lenomusic.engine.dedupe.HistoryDedupeIndex
import com.lenomusic.engine.discovery.DiscoverPlaylistCard
import com.lenomusic.engine.discovery.DiscoveryEngine
import com.lenomusic.engine.discovery.DiscoveryPlan
import com.lenomusic.engine.discovery.RadioTrackItem
import com.lenomusic.engine.discovery.TasteSeed
import com.lenomusic.engine.download.RangeDownloadEngine
import com.lenomusic.engine.library.AudioQualityRank
import com.lenomusic.engine.library.DuplicateGroup
import com.lenomusic.engine.library.LibraryAudioItem
import com.lenomusic.engine.library.LibraryHealthIssue
import com.lenomusic.engine.library.LibraryMaintenanceEngine
import com.lenomusic.engine.library.UpgradeResult
import com.lenomusic.engine.lyric.LyricFetcher
import com.lenomusic.engine.model.AlbumOrder
import com.lenomusic.engine.model.AlbumCatalog
import com.lenomusic.engine.model.AlbumReport
import com.lenomusic.engine.model.DownloadFolderMode
import com.lenomusic.engine.model.DownloadOptions
import com.lenomusic.engine.model.DownloadStatus
import com.lenomusic.engine.model.DownloadTaskItem
import com.lenomusic.engine.model.FormatUtils
import com.lenomusic.engine.model.NameOrder
import com.lenomusic.engine.model.ProbeState
import com.lenomusic.engine.model.SearchSnapshot
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.SourceId
import com.lenomusic.engine.model.TrackClassifier
import com.lenomusic.engine.model.TrackLanguage
import com.lenomusic.engine.net.EngineHttpClient
import com.lenomusic.engine.playlist.ImportTrackItem
import com.lenomusic.engine.playlist.MatchCandidate
import com.lenomusic.engine.playlist.PlaylistLinkFetcher
import com.lenomusic.engine.playlist.PlaylistLinkResult
import com.lenomusic.engine.playlist.PlaylistListParser
import com.lenomusic.engine.playlist.PlaylistMatchProgress
import com.lenomusic.engine.playlist.PlaylistMatcher
import com.lenomusic.engine.search.AlbumCompletionEngine
import com.lenomusic.engine.search.AlbumCompletionState
import com.lenomusic.engine.search.TwoStageSearchEngine
import com.lenomusic.engine.tag.AudioTagPayload
import com.lenomusic.engine.tag.AudioTagWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class BatchEnqueueReport(
    val enqueuedCount: Int,
    val skippedDuplicateCount: Int
)

data class LibraryScanReport(
    val items: List<LibraryAudioItem>,
    val duplicateGroups: List<DuplicateGroup>,
    val healthIssues: List<LibraryHealthIssue>,
    val upgradableItems: List<LibraryAudioItem>
)

data class StorageStatus(
    val usingPublicMusicDir: Boolean,
    val activePath: String,
    val publicPath: String,
    val legacyPath: String,
    val legacyFileCount: Int
)

/**
 * Central coordinator combining LenoMusic's multi-source search, concurrent Range downloader,
 * playlist link/file import & smart matcher, download deduper, local library health/dedupe/upgrade,
 * batch rename, and lyric/tag repair utilities.
 */
class MusicRepository(
    private val context: Context,
    val http: EngineHttpClient,
    val database: LocalMusicDatabase,
    val settings: SettingsRepository,
    val streamCache: StreamCacheBridge
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val lyricFetcher = LyricFetcher(http)
    private val searchEngine = TwoStageSearchEngine(http)
    private val albumCompletionEngine = AlbumCompletionEngine(http)
    private val discoveryEngine = DiscoveryEngine(http)
    private val downloadEngine = RangeDownloadEngine(http, lyricFetcher)
    private val playlistMatcher = PlaylistMatcher(http)

    private val queueCommands = Dispatchers.IO.limitedParallelism(1)
    private val queue = DownloadQueue(
        scope = scope,
        tasks = { database.tasksFlow.value },
        save = database::upsertTask,
        remove = database::deleteTask,
        discard = { item ->
            if (item.outputPath.isNotBlank()) {
                RangeDownloadEngine.partFor(File(item.outputPath), item.taskId).delete()
            }
        },
        execute = { item, stopped, update ->
            downloadEngine.executeTask(item, downloadsDir, streamCache::reuse, stopped, update)
        },
        onResult = ::downloadFinished
    )

    private val _localTracks = MutableStateFlow<List<SongTrack>>(emptyList())
    val localTracksFlow: StateFlow<List<SongTrack>> = _localTracks.asStateFlow()

    private val _trackLanguages = MutableStateFlow<Map<String, TrackLanguage>>(emptyMap())
    val trackLanguagesFlow: StateFlow<Map<String, TrackLanguage>> = _trackLanguages.asStateFlow()

    val legacyPrivateDir: File
        get() {
            val base = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir
            return File(base, "LenoMusic")
        }

    val publicMusicDir: File
        get() = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
            "MeowMusic"
        )

    fun hasPublicMusicStorageAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    val downloadsDir: File
        get() {
            if (hasPublicMusicStorageAccess()) {
                val pub = publicMusicDir
                if (pub.exists() || pub.mkdirs()) return pub
            }
            return legacyPrivateDir.apply { mkdirs() }
        }

    private val _storageStatus = MutableStateFlow(computeStorageStatus(legacyCount = 0))
    val storageStatusFlow: StateFlow<StorageStatus> = _storageStatus.asStateFlow()

    private fun countLegacyAudioFiles(): Int {
        val leg = legacyPrivateDir
        if (!leg.exists()) return 0
        return leg.walkTopDown()
            .onEnter { sub -> sub == leg || !sub.name.startsWith('.') }
            .count { it.isFile && !it.name.startsWith('.') && !it.name.startsWith('@') && FormatUtils.isPlayableFormat(it.extension) }
    }

    private fun computeStorageStatus(legacyCount: Int = countLegacyAudioFiles()): StorageStatus {
        val pubOk = hasPublicMusicStorageAccess()
        val pub = publicMusicDir
        val leg = legacyPrivateDir
        return StorageStatus(
            usingPublicMusicDir = pubOk,
            activePath = if (pubOk) pub.absolutePath else leg.absolutePath,
            publicPath = pub.absolutePath,
            legacyPath = leg.absolutePath,
            legacyFileCount = legacyCount
        )
    }

    private val migrationLock = Mutex()
    private val scanLock = Mutex()
    private val shelf by lazy { AlbumShelf(context.getSharedPreferences("album_shelf", Context.MODE_PRIVATE), http) }
    private var indexedTracks: List<SongTrack> = emptyList()
    private val albumOrders by lazy { AlbumOrderCache(context, http) }
    private val libraryIndex by lazy { LibraryIndex(database.loadLibraryIndex()) }

    init {
        scope.launch {
            localTracksFlow.collect { tracks ->
                albumOrders.resolve(tracks, settings.settingsFlow.first().enabledSources, ::publishOrder)
            }
        }
        scope.launch {
            settings.settingsFlow.distinctUntilChangedBy { it.downloadWorkers }.collect { s ->
                queue.resize(s.downloadWorkers)
            }
        }
        scope.launch {
            if (hasPublicMusicStorageAccess() && countLegacyAudioFiles() > 0) {
                migrateLegacyTracksToPublicMusic()
            } else {
                _storageStatus.value = computeStorageStatus()
                refreshLocalLibrary()
            }
        }
    }

    suspend fun refreshStorageStatus(autoMigrateIfReady: Boolean = true, rescan: Boolean = false): Int = withContext(Dispatchers.IO) {
        val prev = _storageStatus.value
        val nowOk = hasPublicMusicStorageAccess()
        var migrated = 0
        if (autoMigrateIfReady && nowOk && countLegacyAudioFiles() > 0) {
            migrated = migrateLegacyTracksToPublicMusic()
        } else {
            _storageStatus.value = computeStorageStatus()
            if (rescan || prev.usingPublicMusicDir != nowOk) {
                refreshLocalLibrary()
            }
        }
        migrated
    }

    /**
     * Safely migrates audio + sidecar (.lrc/.lrcx/.jpg/.png) files from legacy app-private
     * `Android/data/.../LenoMusic` to persistent public `Music/MeowMusic`, preserving sub-folders
     * so tracks survive app uninstalls and signature switches.
     */
    suspend fun migrateLegacyTracksToPublicMusic(): Int = withContext(Dispatchers.IO) {
        migrationLock.withLock { migrateLegacyFiles() }
    }

    private fun migrateLegacyFiles(): Int {
        if (!hasPublicMusicStorageAccess()) return 0
        val leg = legacyPrivateDir
        val pub = publicMusicDir.apply { mkdirs() }
        if (!leg.exists() || !pub.exists()) {
            _storageStatus.value = computeStorageStatus()
            return 0
        }
        val legCanon = leg.canonicalPath
        val audioFiles = leg.walkTopDown()
            .onEnter { sub -> sub == leg || !sub.name.startsWith('.') }
            .filter { it.isFile && !it.name.startsWith('.') && !it.name.startsWith('@') && FormatUtils.isPlayableFormat(it.extension) }
            .toList()

        val scannedPaths = mutableListOf<String>()
        var movedCount = 0
        for (srcAudio in audioFiles) {
            val relParent = runCatching {
                srcAudio.parentFile?.canonicalPath?.removePrefix(legCanon)?.trimStart(File.separatorChar, '/')
            }.getOrDefault("").orEmpty()
            val targetDir = if (relParent.isBlank()) pub else File(pub, relParent).apply { mkdirs() }
            val destination = migrateSong(srcAudio, targetDir) ?: continue
            scannedPaths += destination.absolutePath
            movedCount++
        }

        // Prune empty legacy folders
        leg.walkBottomUp().forEach { f ->
            if (f.isDirectory && !f.name.startsWith('.') && f.canonicalPath != legCanon && f.listFiles().isNullOrEmpty()) {
                f.delete()
            }
        }

        if (scannedPaths.isNotEmpty()) {
            runCatching {
                MediaScannerConnection.scanFile(context, scannedPaths.toTypedArray(), null, null)
            }
        }
        _storageStatus.value = computeStorageStatus()
        refreshLocalLibrary()
        return movedCount
    }

    fun search(keyword: String, sources: Set<SourceId>, limit: Int): Flow<SearchSnapshot> {
        database.addSearchKeyword(keyword)
        return searchEngine.search(keyword, sources, limit)
    }

    fun retryHidden(snapshot: SearchSnapshot): Flow<SearchSnapshot> =
        searchEngine.retryHidden(snapshot)

    fun completeAlbum(
        albumKey: String,
        albumTitle: String,
        artistName: String,
        seedTracks: List<SongTrack>,
        enabledSources: Set<SourceId>
    ): Flow<AlbumCompletionState> = albumCompletionEngine.completeAlbum(
        albumKey = albumKey,
        albumTitle = albumTitle,
        artistName = artistName,
        seedTracks = seedTracks,
        enabledSources = enabledSources
    )

    private suspend fun publishOrder(positions: Map<SongTrack, Int>) {
        scanLock.withLock {
            _localTracks.value = _localTracks.value.map { t ->
                positions[t]?.let { t.copy(albumPosition = it) } ?: t
            }
        }
    }

    private fun publishShelf() {
        _localTracks.value = shelf.project(albumOrders.cached(indexedTracks))
    }

    fun resolveOpenAlbum(tracks: List<SongTrack>) {
        scope.launch { checkAlbum(tracks, false) }
    }

    suspend fun checkAlbum(tracks: List<SongTrack>, force: Boolean, reference: SourceId? = null): AlbumReport? = withContext(Dispatchers.IO) {
        val first = tracks.firstOrNull() ?: return@withContext null
        val key = TrackClassifier.albumKey(first)
        if (!force) AlbumCatalog.trusted(tracks, shelf.catalog(key))?.let { return@withContext it }
        val best = if (reference != null) {
            val session = (context.applicationContext as com.lenomusic.android.LenoMusicApp).assistant
            run {
                val converter = if (android.os.Build.VERSION.SDK_INT >= 29)
                    android.icu.text.Transliterator.getInstance("Simplified-Traditional") else null
                val catalog = com.lenomusic.engine.sources.ReferenceCatalog(http.okHttp) { text ->
                    if (android.os.Build.VERSION.SDK_INT >= 29) converter?.transliterate(text) ?: text else text
                }
                catalog.lookup(tracks, reference, session.connectedClient())
            }
        } else shelf.lookup(tracks, settings.settingsFlow.first().enabledSources).firstOrNull()
        if (best == null) return@withContext null
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        scanLock.withLock {
            shelf.save(key, best)
            publishShelf()
        }
        best
    }

    suspend fun setAlbumLock(key: String, order: List<SongTrack>?) = withContext(Dispatchers.IO) {
        scanLock.withLock {
            shelf.pin(key, order)
            publishShelf()
        }
    }

    suspend fun fillAlbum(key: String, requested: List<SongTrack>): BatchEnqueueReport = withContext(Dispatchers.IO) {
        val local = localTracksFlow.value.filter { TrackClassifier.albumKey(it) == key }
        val enabled = settings.settingsFlow.first().enabledSources
        val missing = AlbumCatalog.trusted(local, shelf.catalog(key))?.missing.orEmpty()
        val rows = missing.filter { row -> requested.any { it.uniqueKey == row.uniqueKey } }
        if (rows.isEmpty()) return@withContext BatchEnqueueReport(0, 0)
        val ready = shelf.resolveMissing(rows, shelf.lookup(local, enabled), enabled)
        val current = localTracksFlow.value.filter { TrackClassifier.albumKey(it) == key }
        val eligible = ready.filter { AlbumCatalog.inspect(current, listOf(it)).matches.isEmpty() }
        enqueueBatchChecked(eligible)
    }

    fun refreshLocalLibrary(force: Boolean = false) {
        scope.launch { updateLibrary(force = force) }
    }

    private suspend fun updateLibrary(paths: List<File>? = null, force: Boolean = false) = scanLock.withLock {
        val entries = scanLocalAudioFiles(paths, force)
        _trackLanguages.value = entries.associate { it.track.localPath to it.language }
        indexedTracks = entries.map { it.track }
        publishShelf()
    }

    private val embeddedCoverCacheDir: File
        get() = File(context.cacheDir, "embedded_covers").apply { mkdirs() }

    private fun scanLocalAudioFiles(paths: List<File>?, force: Boolean): List<IndexedSong> {
        val started = android.os.SystemClock.elapsedRealtime()
        var extracted = 0
        val roots = buildList {
            val pub = publicMusicDir
            if (pub.exists() && pub.canRead()) add(pub)
            val leg = legacyPrivateDir
            if (leg.exists() && leg.canRead()) add(leg)
        }.distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }

        val rootCanons = roots.map { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
        val files = paths ?: roots.flatMap { root ->
            root.walkTopDown()
                .onEnter { sub -> sub == root || !sub.name.startsWith('.') }
                .filter { it.isFile && !it.name.startsWith('.') && !it.name.startsWith('@') && FormatUtils.isPlayableFormat(it.extension) }
                .toList()
        }.distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }


        fun detectPlaylistFromPath(audioFile: File): String {
            val fCanon = runCatching { audioFile.canonicalPath }.getOrDefault(audioFile.absolutePath)
            for (rc in rootCanons) {
                val prefix = if (rc.endsWith(File.separator)) rc else "$rc${File.separator}"
                if (fCanon.startsWith(prefix)) {
                    val rel = fCanon.substring(prefix.length).replace('\\', '/')
                    val parts = rel.split('/').filter { it.isNotBlank() }
                    if (parts.size >= 3 && (parts[0] == "歌单" || parts[0].equals("Playlists", ignoreCase = true))) {
                        return parts[1].trim()
                    }
                }
            }
            return ""
        }

        // Index download history by outputPath and title+artist as cover/source fallback
        val historyEntries by lazy {
            val recent = database.historyFlow.value
            val rows = if (recent.size >= 200 && (paths == null || paths.any { file ->
                    recent.none { it.outputPath == file.absolutePath }
                })) database.libraryHistory() else recent
            rows.filter { it.status == DownloadStatus.COMPLETED }
        }
        val historyByPath by lazy { historyEntries.asReversed().associateBy { it.outputPath } }
        val historyTracksByTitle by lazy { historyEntries.asReversed().mapNotNull { entry ->
            database.decodeTrack(entry.trackJson)?.let { "${entry.title.lowercase()}|${entry.artist.lowercase()}" to it }
        }.toMap() }

        fun extract(file: File): SongTrack {
            extracted++
            val stem = file.nameWithoutExtension
            val sepIdx = stem.lastIndexOf(" - ")
            val parsedName = if (sepIdx > 0) stem.substring(0, sepIdx).trim() else stem
            val parsedArtist = if (sepIdx > 0) stem.substring(sepIdx + 3).trim() else ""

            var title = parsedName
            var artist = parsedArtist
            var album = ""
            var year = 0
            var disc = 0
            var number = 0
            var durationSec = 0
            val parentFolder = file.parentFile
            val sidecarCover = File(parentFolder, "$stem.jpg").takeIf { it.length() > 128 }
                ?: File(parentFolder, "$stem.png").takeIf { it.length() > 128 }
            var embeddedArt: ByteArray? = null

            runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(file.absolutePath)
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                        ?.takeIf { it.isNotBlank() }?.let { title = it }
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                        ?.takeIf { it.isNotBlank() }?.let { artist = it }
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                        ?.takeIf { it.isNotBlank() }?.let { album = it }
                    year = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR)?.take(4)?.toIntOrNull() ?: 0
                    disc = AlbumOrder.number(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER))
                    number = AlbumOrder.number(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER))
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull()?.let { durationSec = (it / 1000L).toInt() }
                    if (sidecarCover == null) embeddedArt = retriever.embeddedPicture
                } finally {
                    retriever.release()
                }
            }

            val historyEntry = historyByPath[file.absolutePath]
            val historyTrack = historyEntry?.let { database.decodeTrack(it.trackJson) }
                ?: historyTracksByTitle["${title.lowercase()}|${artist.lowercase()}"]

            val original = historyTrack?.takeIf {
                (historyEntry != null || album.isNotBlank()) &&
                    (album.isBlank() || it.album.isBlank() || it.album.trim().equals(album.trim(), true))
            }
            val coverUri = when {
                sidecarCover != null -> Uri.fromFile(sidecarCover).toString()
                embeddedArt != null && embeddedArt!!.size > 128 -> {
                    val keyHash = UUID.nameUUIDFromBytes(embeddedArt!!)
                    val cached = File(embeddedCoverCacheDir, "$keyHash.jpg")
                    if (force || !cached.exists() || cached.length() != embeddedArt!!.size.toLong() || cached.lastModified() < file.lastModified()) {
                        runCatching { cached.writeBytes(embeddedArt!!) }
                    }
                    if (cached.exists() && cached.length() > 128) Uri.fromFile(cached).toString() else ""
                }
                !historyTrack?.coverUrl.isNullOrBlank() -> historyTrack!!.coverUrl
                else -> ""
            }

            return SongTrack(
                id = historyTrack?.id?.ifBlank { file.name } ?: file.name,
                name = title,
                artist = artist.ifBlank { "本地曲目" },
                album = album.ifBlank { original?.album.orEmpty() },
                albumId = original?.albumId.orEmpty(),
                releaseYear = year.takeIf { it > 0 } ?: original?.releaseYear ?: 0,
                discNumber = disc.takeIf { it > 0 } ?: original?.discNumber ?: 0,
                trackNumber = number.takeIf { it > 0 } ?: original?.trackNumber ?: 0,
                albumPosition = original?.albumPosition ?: 0,
                playlistName = detectPlaylistFromPath(file),
                durationSec = durationSec,
                ext = file.extension.lowercase(),
                sizeBytes = file.length(),
                source = historyTrack?.source ?: SourceId.KUWO,
                coverUrl = coverUri,
                localPath = file.absolutePath,
                probeState = ProbeState.READY
            )
        }
        val entries = libraryIndex.update(files, fullTree = paths == null, force = force,
            validCover = { url ->
                !url.startsWith("file:") || url.toUri().path?.let { File(it).length() > 128 } == true
            },
            extract = ::extract, persist = database::updateLibraryIndex
        )
        if (paths == null) {
            val elapsed = android.os.SystemClock.elapsedRealtime() - started
            android.util.Log.i("MeowLibrary", "tracks=${entries.size} extracted=$extracted elapsedMs=$elapsed")
        }
        return entries
    }

    fun buildDedupeIndex(): HistoryDedupeIndex {
        val records = mutableListOf<CompletedTrackRecord>()
        database.historyFlow.value
            .filter { it.status == DownloadStatus.COMPLETED && it.outputPath.isNotBlank() }
            .forEach { h ->
                val rawId = h.uniqueKey.substringAfter(':', "")
                records += CompletedTrackRecord(
                    title = h.title,
                    artist = h.artist,
                    sourceId = h.source.id,
                    songId = rawId,
                    filePath = h.outputPath
                )
            }
        _localTracks.value.forEach { t ->
            if (t.localPath.isNotBlank()) {
                records += CompletedTrackRecord(
                    title = t.name,
                    artist = t.artist,
                    sourceId = t.source.id,
                    songId = t.id,
                    filePath = t.localPath
                )
            }
        }
        return DownloadDeduper.buildIndex(records, verifyFileExists = true)
    }

    suspend fun enqueueDownloadChecked(
        track: SongTrack,
        optionsOverride: DownloadOptions? = null,
        forceRedownload: Boolean = false
    ): Boolean {
        val cfg = settings.settingsFlow.first()
        val opts = optionsOverride ?: cfg.toDownloadOptions()
        return enqueue(listOf(track), cfg.dedupeBeforeDownload && !forceRedownload) { opts }.enqueuedCount > 0
    }

    private suspend fun enqueue(
        tracks: List<SongTrack>,
        smart: Boolean,
        options: (Int) -> DownloadOptions
    ): BatchEnqueueReport = withContext(queueCommands) {
        if (tracks.isEmpty()) return@withContext BatchEnqueueReport(0, 0)
        val first = options(0)
        val seen = QueueDedupe(database.tasksFlow.value, first.playlistName, first.lyricOnly,
            if (smart && !first.lyricOnly) buildDedupeIndex() else null)
        var count = 0
        tracks.forEachIndexed { index, track ->
            if (seen.accept(track)) {
                queue.submit(DownloadTaskItem(
                    taskId = UUID.randomUUID().toString(),
                    track = track,
                    options = options(index),
                    totalBytes = track.sizeBytes
                ))
                count++
            }
        }
        BatchEnqueueReport(count, tracks.size - count)
    }

    fun enqueueDownload(
        track: SongTrack,
        optionsOverride: DownloadOptions? = null,
        forceRedownload: Boolean = false
    ) {
        scope.launch {
            enqueueDownloadChecked(track, optionsOverride, forceRedownload)
        }
    }

    suspend fun enqueueBatchChecked(
        tracks: List<SongTrack>,
        lyricOnly: Boolean = false,
        folderModeOverride: DownloadFolderMode? = null,
        playlistName: String = "",
        forceRedownload: Boolean = false
    ): BatchEnqueueReport {
        val cfg = settings.settingsFlow.first()
        return enqueue(tracks, cfg.dedupeBeforeDownload && !forceRedownload) { idx ->
            cfg.toDownloadOptions(
                lyricOnly = lyricOnly,
                folderModeOverride = folderModeOverride,
                playlistName = playlistName,
                trackNumber = if (playlistName.isNotBlank()) idx + 1 else 0
            )
        }
    }

    fun enqueueBatch(
        tracks: List<SongTrack>,
        lyricOnly: Boolean = false,
        folderModeOverride: DownloadFolderMode? = null
    ) {
        scope.launch {
            enqueueBatchChecked(tracks, lyricOnly, folderModeOverride)
        }
    }

    /**
     * Port of LenoMusic 110a3c5: retry a failed/existing history item using another enabled source.
     */
    suspend fun retryHistoryWithOtherSource(
        entry: DownloadHistoryEntry,
        enabledSources: Set<SourceId>
    ): SongTrack? = withContext(Dispatchers.IO) {
        val altSources = enabledSources.filter { it != entry.source }.ifEmpty { enabledSources.toList() }
        if (altSources.isEmpty()) return@withContext null
        val item = ImportTrackItem(
            title = entry.title,
            artist = entry.artist,
            album = entry.album
        )
        val matched = playlistMatcher.matchSingleItem(
            item = item,
            sources = altSources,
            limitPerSource = 6,
            dedupeIndex = null
        )
        val best = matched.selectedCandidate?.track ?: return@withContext null
        enqueueDownloadChecked(best, forceRedownload = true)
        best
    }

    // ==================== Playlist Import (Port of LenoMusic PR #41) ====================

    suspend fun parsePlaylistInput(rawText: String, filename: String = ""): PlaylistLinkResult =
        withContext(Dispatchers.IO) {
            val trimmed = rawText.trim()
            if (trimmed.isEmpty()) {
                return@withContext PlaylistLinkResult(ok = false, error = "请粘贴公开歌单链接，或 CSV / M3U / TXT 曲目清单")
            }
            if (PlaylistLinkFetcher.extractUrls(trimmed).isNotEmpty()) {
                val res = PlaylistLinkFetcher.fetch(http, trimmed)
                return@withContext if (res.ok) {
                    res.copy(items = PlaylistListParser.dedupe(res.items))
                } else res
            }
            val parsed = PlaylistListParser.dedupe(PlaylistListParser.parseText(trimmed, filename))
            if (parsed.isEmpty()) {
                PlaylistLinkResult(ok = false, error = "未能解析出任何曲目，请检查链接或文本格式（如：晴天 - 周杰伦）")
            } else {
                val pname = parsed.firstOrNull { it.playlistName.isNotBlank() }?.playlistName.orEmpty()
                PlaylistLinkResult(ok = true, name = pname, platform = "text", items = parsed)
            }
        }

    fun matchImportedPlaylist(
        items: List<ImportTrackItem>,
        sources: List<SourceId>,
        limitPerSource: Int = 8
    ): Flow<PlaylistMatchProgress> =
        playlistMatcher.matchPlaylist(
            items = items,
            sources = sources,
            limitPerSource = limitPerSource,
            dedupeIndex = buildDedupeIndex()
        )

    // ==================== Discovery, Personal Radio & Curated Playlists ====================

    suspend fun fetchPersonalRadio(
        seeds: List<TasteSeed>,
        topArtists: List<String>,
        excludeKeys: Set<String>,
        enabledSources: Set<SourceId>,
        plan: DiscoveryPlan,
        targetCount: Int = 12
    ): List<RadioTrackItem> = withContext(Dispatchers.IO) {
        discoveryEngine.buildPersonalRadio(
            seeds = seeds,
            topArtists = topArtists,
            excludeKeys = excludeKeys,
            enabledSources = enabledSources,
            plan = plan,
            targetCount = targetCount
        )
    }

    suspend fun fetchForYouPlaylists(
        topArtists: List<String>,
        seedTracks: List<TasteSeed>, plan: DiscoveryPlan
    ): List<DiscoverPlaylistCard> = withContext(Dispatchers.IO) {
        discoveryEngine.fetchForYouPlaylists(topArtists, seedTracks, plan)
    }

    suspend fun fetchCategoryPlaylists(category: String): List<DiscoverPlaylistCard> =
        withContext(Dispatchers.IO) {
            discoveryEngine.categoryPool(category)
        }

    suspend fun fetchDiscoverPlaylistDetail(playlistId: String): PlaylistLinkResult =
        withContext(Dispatchers.IO) {
            discoveryEngine.fetchPlaylistDetail(playlistId)
        }

    suspend fun resolveDiscoverTrack(item: ImportTrackItem, enabledSources: Set<SourceId>): SongTrack? =
        withContext(Dispatchers.IO) {
            val ordered = buildList {
                if (SourceId.KUWO in enabledSources) add(SourceId.KUWO)
                if (SourceId.NETEASE in enabledSources) add(SourceId.NETEASE)
                if (SourceId.QQ in enabledSources) add(SourceId.QQ)
                if (SourceId.KUGOU in enabledSources) add(SourceId.KUGOU)
                if (isEmpty()) {
                    add(SourceId.KUWO)
                    add(SourceId.NETEASE)
                }
            }
            discoveryEngine.resolvePlayableRadioTrack(item, ordered)
        }

    // ==================== Library Health, Dedupe & Safe Quality Upgrade ====================

    private fun probeDurationAndSampleRate(file: File): Pair<Int, Int> {
        var dur = 0
        var sr = 0
        runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()?.let { dur = (it / 1000L).toInt() }
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)
                        ?.toIntOrNull()?.let { sr = it }
                }
            } finally {
                retriever.release()
            }
        }
        return dur to sr
    }

    suspend fun scanLibraryReport(): LibraryScanReport = withContext(Dispatchers.IO) {
        val root = downloadsDir
        val files = LibraryMaintenanceEngine.collectAudioFiles(root)
        val rawItems = files.map { f ->
            val (dur, sr) = probeDurationAndSampleRate(f)
            LibraryMaintenanceEngine.buildItemFromFile(
                file = f,
                durationSec = dur,
                sampleRateOverride = sr
            )
        }
        val marked = LibraryMaintenanceEngine.groupAndMarkKeeps(rawItems)
        val historyEntries = database.historyFlow.value
        val histPaths = historyEntries.mapNotNull { it.outputPath.takeIf(String::isNotBlank) }.toSet()
        val histNameSizes = historyEntries.mapNotNull { h ->
            val bn = File(h.outputPath).name
            if (bn.isNotBlank() && h.sizeBytes > 0L) "$bn|${h.sizeBytes}" else null
        }.toSet()

        val dupGroups = LibraryMaintenanceEngine.extractDuplicateGroups(marked)
        val issues = LibraryMaintenanceEngine.runHealthCheck(marked, histPaths, histNameSizes)
        val upgradable = marked.filter {
            it.rank != AudioQualityRank.UNKNOWN && it.rank.level < AudioQualityRank.LOSSLESS.level
        }
        LibraryScanReport(
            items = marked,
            duplicateGroups = dupGroups,
            healthIssues = issues,
            upgradableItems = upgradable
        )
    }

    suspend fun recycleDuplicateFiles(paths: List<String>): Int = withContext(Dispatchers.IO) {
        val root = downloadsDir
        var moved = 0
        for (p in paths) {
            val f = File(p)
            if (LibraryMaintenanceEngine.moveToRecycle(root, f) != null) {
                moved++
            }
        }
        if (moved > 0) refreshLocalLibrary()
        moved
    }

    suspend fun findUpgradeForItem(item: LibraryAudioItem, sources: Set<SourceId>): MatchCandidate? =
        withContext(Dispatchers.IO) {
            LibraryMaintenanceEngine.findUpgradeCandidate(http, item, sources.toList())
        }

    suspend fun upgradeLibraryItem(item: LibraryAudioItem, candidate: MatchCandidate): UpgradeResult =
        withContext(Dispatchers.IO) {
            val cfg = settings.settingsFlow.first()
            val res = LibraryMaintenanceEngine.upgradeTrackSafely(
                downloadEngine = downloadEngine,
                rootDir = downloadsDir,
                item = item,
                candidate = candidate,
                options = cfg.toDownloadOptions(),
                probeDurationSec = { f -> probeDurationAndSampleRate(f).first }
            )
            if (res.ok) {
                val upgradedTrack = candidate.track.copy(
                    localPath = res.newPath,
                    sizeBytes = File(res.newPath).length(),
                    ext = File(res.newPath).extension.lowercase()
                )
                database.recordHistory(
                    DownloadTaskItem(
                        taskId = "upg_${UUID.randomUUID()}",
                        track = upgradedTrack,
                        status = DownloadStatus.COMPLETED,
                        downloadedBytes = upgradedTrack.sizeBytes,
                        totalBytes = upgradedTrack.sizeBytes,
                        outputPath = res.newPath
                    )
                )
                refreshLocalLibrary()
            }
            res
        }

    fun pauseTask(taskId: String) {
        scope.launch(queueCommands) { queue.stop(taskId, cancel = false) }
    }

    fun resumeTask(taskId: String) {
        scope.launch(queueCommands) { queue.resume(taskId) }
    }

    fun pauseAll() {
        scope.launch(queueCommands) { queue.pauseAll() }
    }

    fun resumeAll() {
        scope.launch(queueCommands) { queue.resumeAll() }
    }

    fun cancelTask(taskId: String, deletePartialFile: Boolean = false) {
        scope.launch(queueCommands) { queue.stop(taskId, cancel = true, deletePartial = deletePartialFile) }
    }

    private fun downloadFinished(result: DownloadTaskItem) {
        if (result.status == DownloadStatus.FAILED) {
            database.recordHistory(result)
            return
        }
        if (result.status != DownloadStatus.COMPLETED) return
        if (result.outputPath.isNotBlank()) database.recordHistory(result)
        database.deleteTask(result.taskId)
        scope.launch {
            if (result.outputPath.isNotBlank()) {
                runCatching {
                    MediaScannerConnection.scanFile(context, arrayOf(result.outputPath), null, null)
                }
                val audio = File(result.outputPath)
                updateLibrary(listOf(audio), force = true)
                if (!hasPublicMusicStorageAccess()) {
                    val prefix = legacyPrivateDir.absolutePath + File.separator
                    _storageStatus.value = computeStorageStatus(_localTracks.value.count {
                        it.localPath.startsWith(prefix)
                    })
                }
            } else if (result.lyricPath.isNotBlank()) {
                val lyric = File(result.lyricPath)
                val audio = _localTracks.value.map { File(it.localPath) }.filter {
                    it.parentFile == lyric.parentFile && it.nameWithoutExtension == lyric.nameWithoutExtension
                }
                if (audio.isNotEmpty()) updateLibrary(audio, force = true)
            }
        }
    }

    suspend fun deleteLocalTrack(track: SongTrack): Boolean = withContext(Dispatchers.IO) {
        if (track.localPath.isBlank()) return@withContext false
        val audio = File(track.localPath)
        val stem = audio.nameWithoutExtension
        val parent = audio.parentFile
        val deleted = audio.delete()
        if (parent != null) {
            File(parent, "$stem.lrc").delete()
            File(parent, "$stem.lrcx").delete()
            File(parent, "$stem.jpg").delete()
        }
        updateLibrary(listOf(audio))
        deleted
    }

    /**
     * Port of LenoMusic's batch rename for downloaded files + sidecar .lrc/.lrcx/.jpg files.
     */
    suspend fun batchRenameDownloaded(order: NameOrder): Int = withContext(Dispatchers.IO) {
        val tracks = _localTracks.value
        var renamed = 0
        for (t in tracks) {
            val oldAudio = File(t.localPath)
            if (!oldAudio.exists()) continue
            val newName = t.buildFileName(order, oldAudio.extension)
            if (newName == oldAudio.name) continue
            val parent = oldAudio.parentFile ?: continue
            val newAudio = File(parent, newName)
            if (newAudio.exists()) continue
            val oldStem = oldAudio.nameWithoutExtension
            val newStem = newAudio.nameWithoutExtension
            if (oldAudio.renameTo(newAudio)) {
                renamed++
                listOf("lrc", "lrcx", "jpg").forEach { ext ->
                    val oldSide = File(parent, "$oldStem.$ext")
                    if (oldSide.exists()) {
                        oldSide.renameTo(File(parent, "$newStem.$ext"))
                    }
                }
            }
        }
        if (renamed > 0) refreshLocalLibrary()
        renamed
    }

    /**
     * Organizes all existing downloaded audio + sidecar (.lrc/.lrcx/.jpg/.png) files into
     * folders matching the selected DownloadFolderMode (Flat / Artist / Artist-Album / Language),
     * then prunes empty leftover folders.
     */
    suspend fun organizeDownloadedByFolderMode(mode: DownloadFolderMode): Int = withContext(Dispatchers.IO) {
        val root = downloadsDir
        val tracks = _localTracks.value
        val langs = _trackLanguages.value
        var movedCount = 0

        for (track in tracks) {
            if (track.playlistName.isNotBlank()) continue // Preserve playlist folder structure
            val oldAudio = File(track.localPath)
            if (!oldAudio.exists()) continue
            val detectedLang = langs[track.localPath.ifBlank { track.uniqueKey }]
            val subRel = track.buildSubFolderPath(mode, detectedLang)
            val targetDir = if (subRel.isBlank()) root else File(root, subRel).apply { mkdirs() }
            val newAudio = File(targetDir, oldAudio.name)
            if (oldAudio.canonicalPath == newAudio.canonicalPath || newAudio.exists()) continue

            val oldParent = oldAudio.parentFile ?: continue
            val stem = oldAudio.nameWithoutExtension
            val moved = oldAudio.renameTo(newAudio) || runCatching {
                oldAudio.copyTo(newAudio, overwrite = false)
                oldAudio.delete()
            }.getOrDefault(false)

            if (moved) {
                movedCount++
                listOf("lrc", "lrcx", "jpg", "png").forEach { ext ->
                    val oldSide = File(oldParent, "$stem.$ext")
                    if (oldSide.exists()) {
                        val newSide = File(targetDir, "$stem.$ext")
                        if (!oldSide.renameTo(newSide)) {
                            runCatching {
                                oldSide.copyTo(newSide, overwrite = true)
                                oldSide.delete()
                            }
                        }
                    }
                }
            }
        }

        // Prune empty sub-folders left behind after re-organization (never touch hidden .recycle/.upgrade)
        root.walkBottomUp().forEach { f ->
            if (f.isDirectory &&
                !f.name.startsWith('.') &&
                f.canonicalPath != root.canonicalPath &&
                f.listFiles().isNullOrEmpty()
            ) {
                f.delete()
            }
        }

        if (movedCount > 0) refreshLocalLibrary()
        movedCount
    }

    suspend fun organizeAndEmbedMissingLyrics(): Int = withContext(Dispatchers.IO) {
        var updated = 0
        for (t in _localTracks.value) {
            val audio = File(t.localPath)
            if (!audio.exists()) continue
            val lrcFile = File(audio.parentFile, "${audio.nameWithoutExtension}.lrc")
            val coverFile = File(audio.parentFile, "${audio.nameWithoutExtension}.jpg").takeIf { it.exists() }
                ?: File(audio.parentFile, "${audio.nameWithoutExtension}.png").takeIf { it.exists() }
            val lrcText = if (lrcFile.exists()) runCatching { lrcFile.readText(Charsets.UTF_8) }.getOrDefault("") else ""
            val covBytes = coverFile?.let { f -> runCatching { f.readBytes() }.getOrNull() }
                ?.takeIf { FormatUtils.isValidCoverImage(it) && it.size <= FormatUtils.MAX_EMBED_COVER_BYTES }
            if (lrcText.isNotBlank() || covBytes != null) {
                val ok = AudioTagWriter.writeTags(
                    audio,
                    AudioTagPayload(
                        title = t.name,
                        artist = t.artist,
                        album = t.album,
                        lyrics = lrcText.removePrefix("\uFEFF"),
                        coverBytes = covBytes
                    )
                )
                if (ok) updated++
            }
        }
        if (updated > 0) refreshLocalLibrary()
        updated
    }
}
