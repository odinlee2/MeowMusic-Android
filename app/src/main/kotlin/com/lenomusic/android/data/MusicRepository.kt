package com.lenomusic.android.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat
import com.lenomusic.android.playback.StreamCacheBridge
import com.lenomusic.engine.dedupe.CompletedTrackRecord
import com.lenomusic.engine.dedupe.DedupeHit
import com.lenomusic.engine.dedupe.DownloadDeduper
import com.lenomusic.engine.dedupe.HistoryDedupeIndex
import com.lenomusic.engine.discovery.DiscoverPlaylistCard
import com.lenomusic.engine.discovery.DiscoveryEngine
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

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

    private val runningJobs = ConcurrentHashMap<String, Job>()
    private val pausedFlags = ConcurrentHashMap<String, Boolean>()
    @Volatile
    private var workerSemaphore = Semaphore(4)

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

    private val _storageStatus = MutableStateFlow(computeStorageStatus())
    val storageStatusFlow: StateFlow<StorageStatus> = _storageStatus.asStateFlow()

    private fun countLegacyAudioFiles(): Int {
        val leg = legacyPrivateDir
        if (!leg.exists()) return 0
        return leg.walkTopDown()
            .onEnter { sub -> sub == leg || !sub.name.startsWith('.') }
            .count { it.isFile && !it.name.startsWith('.') && !it.name.startsWith('@') && FormatUtils.isPlayableFormat(it.extension) }
    }

    private fun computeStorageStatus(): StorageStatus {
        val pubOk = hasPublicMusicStorageAccess()
        val pub = publicMusicDir
        val leg = legacyPrivateDir
        return StorageStatus(
            usingPublicMusicDir = pubOk,
            activePath = if (pubOk) pub.absolutePath else leg.absolutePath,
            publicPath = pub.absolutePath,
            legacyPath = leg.absolutePath,
            legacyFileCount = countLegacyAudioFiles()
        )
    }

    init {
        scope.launch {
            settings.settingsFlow.collect { s ->
                workerSemaphore = Semaphore(s.downloadWorkers.coerceIn(1, 16))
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

    suspend fun refreshStorageStatus(autoMigrateIfReady: Boolean = true): Int = withContext(Dispatchers.IO) {
        val prev = _storageStatus.value
        val nowOk = hasPublicMusicStorageAccess()
        var migrated = 0
        if (autoMigrateIfReady && nowOk && countLegacyAudioFiles() > 0) {
            migrated = migrateLegacyTracksToPublicMusic()
        } else {
            _storageStatus.value = computeStorageStatus()
            if (prev.usingPublicMusicDir != nowOk) {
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
        if (!hasPublicMusicStorageAccess()) return@withContext 0
        val leg = legacyPrivateDir
        val pub = publicMusicDir.apply { mkdirs() }
        if (!leg.exists() || !pub.exists()) {
            _storageStatus.value = computeStorageStatus()
            return@withContext 0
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
            val dstAudio = File(targetDir, srcAudio.name)

            val audioOk = when {
                dstAudio.exists() && dstAudio.length() == srcAudio.length() -> {
                    srcAudio.delete()
                    true
                }
                dstAudio.exists() -> {
                    // Preserve both if different size
                    val altName = "${srcAudio.nameWithoutExtension} (2).${srcAudio.extension}"
                    val altDst = File(targetDir, altName)
                    moveFileSafely(srcAudio, altDst)
                }
                else -> moveFileSafely(srcAudio, dstAudio)
            }

            if (audioOk) {
                movedCount++
                val finalDst = if (dstAudio.exists()) dstAudio else File(targetDir, "${srcAudio.nameWithoutExtension} (2).${srcAudio.extension}")
                if (finalDst.exists()) scannedPaths += finalDst.absolutePath
                val stem = srcAudio.nameWithoutExtension
                val srcParent = srcAudio.parentFile
                if (srcParent != null) {
                    listOf("lrc", "lrcx", "jpg", "png").forEach { ext ->
                        val srcSide = File(srcParent, "$stem.$ext")
                        if (srcSide.exists()) {
                            val dstSide = File(targetDir, "$stem.$ext")
                            if (!dstSide.exists()) {
                                moveFileSafely(srcSide, dstSide)
                            } else {
                                srcSide.delete()
                            }
                        }
                    }
                }
            }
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
        movedCount
    }

    private fun moveFileSafely(src: File, dst: File): Boolean {
        if (src.renameTo(dst)) return true
        return runCatching {
            src.copyTo(dst, overwrite = false)
            if (dst.exists() && dst.length() == src.length()) {
                src.delete()
                true
            } else {
                dst.delete()
                false
            }
        }.getOrDefault(false)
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

    fun refreshLocalLibrary() {
        scope.launch {
            val scanned = scanLocalAudioFiles()
            _localTracks.value = scanned
            val langMap = scanned.associate { track ->
                val audio = File(track.localPath)
                val lrcSample = File(audio.parentFile, "${audio.nameWithoutExtension}.lrc")
                    .takeIf { it.exists() }
                    ?.let { f -> runCatching { f.readText(Charsets.UTF_8).take(800) }.getOrDefault("") }
                    .orEmpty()
                (track.localPath.ifBlank { track.uniqueKey }) to TrackClassifier.detectLanguage(track, lrcSample)
            }
            _trackLanguages.value = langMap
        }
    }

    private val embeddedCoverCacheDir: File
        get() = File(context.cacheDir, "embedded_covers").apply { mkdirs() }

    private fun scanLocalAudioFiles(): List<SongTrack> {
        val roots = buildList {
            val pub = publicMusicDir
            if (pub.exists() && pub.canRead()) add(pub)
            val leg = legacyPrivateDir
            if (leg.exists() && leg.canRead()) add(leg)
        }.distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }

        val rootCanons = roots.map { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
        val files = roots.flatMap { root ->
            root.walkTopDown()
                .onEnter { sub -> sub == root || !sub.name.startsWith('.') }
                .filter { it.isFile && !it.name.startsWith('.') && !it.name.startsWith('@') && FormatUtils.isPlayableFormat(it.extension) }
                .toList()
        }.distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
            .sortedByDescending { it.lastModified() }
        val dir = downloadsDir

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
        val historyEntries = database.historyFlow.value
        val historyByPath = historyEntries.associateBy { it.outputPath }
        val historyTracksByTitle = historyEntries.mapNotNull { entry ->
            database.decodeTrack(entry.trackJson)?.let { "${entry.title.lowercase()}|${entry.artist.lowercase()}" to it }
        }.toMap()

        return files.map { file ->
            val stem = file.nameWithoutExtension
            val sepIdx = stem.lastIndexOf(" - ")
            val parsedName = if (sepIdx > 0) stem.substring(0, sepIdx).trim() else stem
            val parsedArtist = if (sepIdx > 0) stem.substring(sepIdx + 3).trim() else ""

            var title = parsedName
            var artist = parsedArtist
            var album = ""
            var durationSec = 0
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
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull()?.let { durationSec = (it / 1000L).toInt() }
                    embeddedArt = retriever.embeddedPicture
                } finally {
                    retriever.release()
                }
            }

            val historyEntry = historyByPath[file.absolutePath]
            val historyTrack = historyEntry?.let { database.decodeTrack(it.trackJson) }
                ?: historyTracksByTitle["${title.lowercase()}|${artist.lowercase()}"]

            // 1. Standalone sidecar cover (.jpg / .png) in same folder as audio
            val parentFolder = file.parentFile ?: dir
            val sidecarCover = File(parentFolder, "${file.nameWithoutExtension}.jpg").takeIf { it.exists() && it.length() > 128 }
                ?: File(parentFolder, "${file.nameWithoutExtension}.png").takeIf { it.exists() && it.length() > 128 }

            // 2. Extract embedded artwork from FLAC/MP3 tags into cache for fast Coil + MediaSession loading
            val coverUri = when {
                sidecarCover != null -> Uri.fromFile(sidecarCover).toString()
                embeddedArt != null && embeddedArt!!.size > 128 -> {
                    val keyHash = "${file.name}_${file.lastModified()}".hashCode().toUInt().toString(16)
                    val cached = File(embeddedCoverCacheDir, "$keyHash.jpg")
                    if (!cached.exists() || cached.length() != embeddedArt!!.size.toLong()) {
                        runCatching { cached.writeBytes(embeddedArt!!) }
                    }
                    if (cached.exists() && cached.length() > 128) Uri.fromFile(cached).toString() else ""
                }
                !historyTrack?.coverUrl.isNullOrBlank() -> historyTrack!!.coverUrl
                else -> ""
            }

            SongTrack(
                id = historyTrack?.id?.ifBlank { file.name } ?: file.name,
                name = title,
                artist = artist.ifBlank { "本地曲目" },
                album = album,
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
    ): Boolean = withContext(Dispatchers.IO) {
        val cfg = settings.settingsFlow.first()
        val opts = optionsOverride ?: cfg.toDownloadOptions()
        if (!forceRedownload && !opts.lyricOnly && cfg.dedupeBeforeDownload) {
            val hit = DownloadDeduper.checkHit(
                index = buildDedupeIndex(),
                title = track.name,
                artist = track.artist,
                sourceId = track.source.id,
                songId = track.id
            )
            if (hit != DedupeHit.NONE) return@withContext false
        }
        val taskId = UUID.randomUUID().toString()
        val item = DownloadTaskItem(
            taskId = taskId,
            track = track,
            options = opts,
            status = DownloadStatus.QUEUED,
            totalBytes = track.sizeBytes
        )
        database.upsertTask(item)
        launchDownloadWorker(item)
        true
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
    ): BatchEnqueueReport = withContext(Dispatchers.IO) {
        val cfg = settings.settingsFlow.first()
        val dedupeIdx = if (!forceRedownload && !lyricOnly && cfg.dedupeBeforeDownload) {
            buildDedupeIndex()
        } else null

        var enqueued = 0
        var skipped = 0
        tracks.forEachIndexed { idx, track ->
            if (dedupeIdx != null) {
                val hit = DownloadDeduper.checkHit(
                    index = dedupeIdx,
                    title = track.name,
                    artist = track.artist,
                    sourceId = track.source.id,
                    songId = track.id
                )
                if (hit != DedupeHit.NONE) {
                    skipped++
                    return@forEachIndexed
                }
            }
            val opts = cfg.toDownloadOptions(
                lyricOnly = lyricOnly,
                folderModeOverride = folderModeOverride,
                playlistName = playlistName,
                trackNumber = if (playlistName.isNotBlank()) idx + 1 else 0
            )
            val item = DownloadTaskItem(
                taskId = UUID.randomUUID().toString(),
                track = track,
                options = opts,
                status = DownloadStatus.QUEUED,
                totalBytes = track.sizeBytes
            )
            database.upsertTask(item)
            launchDownloadWorker(item)
            enqueued++
        }
        BatchEnqueueReport(enqueuedCount = enqueued, skippedDuplicateCount = skipped)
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
        targetCount: Int = 12
    ): List<RadioTrackItem> = withContext(Dispatchers.IO) {
        discoveryEngine.buildPersonalRadio(
            seeds = seeds,
            topArtists = topArtists,
            excludeKeys = excludeKeys,
            enabledSources = enabledSources,
            targetCount = targetCount
        )
    }

    suspend fun fetchForYouPlaylists(
        topArtists: List<String>,
        seedTracks: List<TasteSeed>
    ): List<DiscoverPlaylistCard> = withContext(Dispatchers.IO) {
        discoveryEngine.fetchForYouPlaylists(topArtists, seedTracks)
    }

    suspend fun fetchCategoryPlaylists(category: String): List<DiscoverPlaylistCard> =
        withContext(Dispatchers.IO) {
            discoveryEngine.fetchCategoryPlaylists(category, limit = 18)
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
        pausedFlags[taskId] = true
        runningJobs.remove(taskId)?.cancel()
        val existing = database.tasksFlow.value.firstOrNull { it.taskId == taskId } ?: return
        database.upsertTask(
            existing.copy(
                status = DownloadStatus.PAUSED,
                speedBytesPerSec = 0L,
                updatedAtMs = System.currentTimeMillis()
            )
        )
    }

    fun resumeTask(taskId: String) {
        val existing = database.tasksFlow.value.firstOrNull { it.taskId == taskId } ?: return
        pausedFlags.remove(taskId)
        val queued = existing.copy(
            status = DownloadStatus.QUEUED,
            errorMessage = "",
            updatedAtMs = System.currentTimeMillis()
        )
        database.upsertTask(queued)
        launchDownloadWorker(queued)
    }

    fun pauseAll() {
        database.tasksFlow.value
            .filter { it.status in setOf(DownloadStatus.QUEUED, DownloadStatus.RESOLVING, DownloadStatus.DOWNLOADING) }
            .forEach { pauseTask(it.taskId) }
    }

    fun resumeAll() {
        database.tasksFlow.value
            .filter { it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED }
            .forEach { resumeTask(it.taskId) }
    }

    fun cancelTask(taskId: String, deletePartialFile: Boolean = false) {
        pausedFlags[taskId] = true
        runningJobs.remove(taskId)?.cancel()
        val existing = database.tasksFlow.value.firstOrNull { it.taskId == taskId }
        if (deletePartialFile && existing != null && existing.outputPath.isNotBlank()) {
            File("${existing.outputPath}.part").delete()
        }
        database.deleteTask(taskId)
    }

    private fun launchDownloadWorker(initialItem: DownloadTaskItem) {
        val job = scope.launch {
            workerSemaphore.withPermit {
                if (pausedFlags[initialItem.taskId] == true) return@withPermit
                val preCached = streamCache.findReusablePart(initialItem.track)
                val result = downloadEngine.executeTask(
                    initialTask = initialItem,
                    outputDir = downloadsDir,
                    preCachedPartFile = preCached,
                    isPausedOrCancelled = { pausedFlags[initialItem.taskId] == true },
                    onUpdate = { updated -> database.upsertTask(updated) }
                )
                if (result.status == DownloadStatus.COMPLETED) {
                    database.recordHistory(result)
                    database.deleteTask(result.taskId)
                    if (result.outputPath.isNotBlank()) {
                        runCatching {
                            MediaScannerConnection.scanFile(context, arrayOf(result.outputPath), null, null)
                        }
                    }
                    _storageStatus.value = computeStorageStatus()
                    refreshLocalLibrary()
                } else if (result.status == DownloadStatus.FAILED) {
                    database.recordHistory(result)
                }
            }
            runningJobs.remove(initialItem.taskId)
        }
        runningJobs[initialItem.taskId] = job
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
        refreshLocalLibrary()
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
        updated
    }
}
