package com.lenomusic.android.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.lenomusic.engine.model.DownloadFolderMode
import com.lenomusic.engine.model.DownloadOptions
import com.lenomusic.engine.model.FileConflictPolicy
import com.lenomusic.engine.model.LoopMode
import com.lenomusic.engine.model.LyricMode
import com.lenomusic.engine.model.NameOrder
import com.lenomusic.engine.model.SourceId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.lenoDataStore by preferencesDataStore(name = "lenomusic_settings")

enum class AppStyle(val key: String, val label: String) {
    MODERN("modern", "现代简约"),
    CLASSIC("classic", "经典拟物"),
    JADE("jade", "青山听雨"),
    WALKMAN("walkman", "经典随身听"),
    DAYLIGHT("daylight", "白昼 · CD");

    companion object {
        fun fromPreference(key: String?, legacyClassic: Boolean?) =
            entries.firstOrNull { it.key == key } ?: if (legacyClassic == true) CLASSIC else MODERN
    }
}

data class AppSettings(
    val enabledSources: Set<SourceId> = SourceId.defaultEnabled,
    val limitPerSource: Int = 20,
    val formatFilter: String = "",
    val dedupeSearchResults: Boolean = true,
    val downloadWorkers: Int = 4,
    val downloadLyricByDefault: Boolean = true,
    val lyricMode: LyricMode = LyricMode.BOTH,
    val saveCoverFile: Boolean = false,
    val embedTags: Boolean = true,
    val nameOrder: NameOrder = NameOrder.NAME_ARTIST,
    val folderMode: DownloadFolderMode = DownloadFolderMode.BY_ARTIST_ALBUM,
    val conflictPolicy: FileConflictPolicy = FileConflictPolicy.RENAME,
    val nameTemplate: String = "",
    val pathTemplate: String = "",
    val dedupeBeforeDownload: Boolean = true,
    val fadeSeconds: Int = 0,
    val prebufferOnline: Boolean = false,
    val previewCacheMb: Int = 300,
    val keepStreamCacheAsDownload: Boolean = false,
    val loopMode: LoopMode = LoopMode.ALL,
    val usbDirectBypass: Boolean = true,
    val fixedDigitalVolume: Boolean = false,
    val rememberDeviceVolume: Boolean = true,
    val style: AppStyle = AppStyle.MODERN,
    val jadeMist: Boolean = true,
    val jadeRipples: Boolean = true,
    val deviceVolumes: Map<String, Int> = emptyMap()
) {
    fun toDownloadOptions(
        lyricOnly: Boolean = false,
        folderModeOverride: DownloadFolderMode? = null,
        playlistName: String = "",
        trackNumber: Int = 0
    ): DownloadOptions = DownloadOptions(
        downloadLyric = downloadLyricByDefault,
        lyricOnly = lyricOnly,
        lyricMode = lyricMode,
        saveCoverFile = saveCoverFile,
        embedTags = embedTags,
        nameOrder = nameOrder,
        folderMode = folderModeOverride ?: folderMode,
        conflictPolicy = conflictPolicy,
        nameTemplate = nameTemplate,
        pathTemplate = pathTemplate,
        playlistName = playlistName,
        trackNumber = trackNumber
    )
}

class SettingsRepository(private val context: Context) {
    private object Keys {
        val SOURCES = stringSetPreferencesKey("enabled_sources")
        val SOURCES_SET = booleanPreferencesKey("sources_set")
        val LIMIT = intPreferencesKey("limit_per_source")
        val FORMAT_FILTER = stringPreferencesKey("format_filter")
        val DEDUPE_SEARCH = booleanPreferencesKey("dedupe_search_results")
        val WORKERS = intPreferencesKey("download_workers")
        val LYRIC_DEFAULT = booleanPreferencesKey("download_lyric_default")
        val LYRIC_MODE = stringPreferencesKey("lyric_mode")
        val SAVE_COVER = booleanPreferencesKey("save_cover_file")
        val EMBED_TAGS = booleanPreferencesKey("embed_tags")
        val NAME_ORDER = stringPreferencesKey("name_order")
        val FOLDER_MODE = stringPreferencesKey("folder_mode")
        val CONFLICT_POLICY = stringPreferencesKey("conflict_policy")
        val NAME_TEMPLATE = stringPreferencesKey("name_template")
        val PATH_TEMPLATE = stringPreferencesKey("path_template")
        val DEDUPE_BEFORE_DL = booleanPreferencesKey("dedupe_before_download")
        val PREVIEW_MB = intPreferencesKey("preview_cache_mb")
        val FADE = intPreferencesKey("fade_seconds")
        val PREBUFFER = booleanPreferencesKey("prebuffer_online")
        val KEEP_STREAM = booleanPreferencesKey("keep_stream_as_download")
        val LOOP_MODE = intPreferencesKey("loop_mode")
        val USB_DIRECT_BYPASS = booleanPreferencesKey("usb_direct_bypass")
        val FIXED_DIGITAL_VOLUME = booleanPreferencesKey("fixed_digital_volume")
        val REMEMBER_DEVICE_VOLUME = booleanPreferencesKey("remember_device_volume")
        val JADE_MIST = booleanPreferencesKey("jade_mist")
        val JADE_RIPPLES = booleanPreferencesKey("jade_ripples")
        val STYLE = stringPreferencesKey("appearance")
        val CLASSIC_STYLE = booleanPreferencesKey("classic_style")
        val DEVICE_VOLUMES_JSON = stringPreferencesKey("device_volumes_json")
    }

    private val json = Json { ignoreUnknownKeys = true }

    val settingsFlow: Flow<AppSettings> = context.lenoDataStore.data.map { prefs ->
        val sourcesSet = prefs[Keys.SOURCES_SET] ?: false
        val sources = if (!sourcesSet) {
            SourceId.defaultEnabled
        } else {
            prefs[Keys.SOURCES].orEmpty().mapNotNull { SourceId.fromId(it) }.filterNot { it.catalogOnly }.toSet()
        }
        AppSettings(
            enabledSources = sources,
            limitPerSource = (prefs[Keys.LIMIT] ?: 20).coerceIn(5, 50),
            formatFilter = prefs[Keys.FORMAT_FILTER] ?: "",
            dedupeSearchResults = prefs[Keys.DEDUPE_SEARCH] ?: true,
            downloadWorkers = (prefs[Keys.WORKERS] ?: 4).coerceIn(1, 16),
            downloadLyricByDefault = prefs[Keys.LYRIC_DEFAULT] ?: true,
            lyricMode = LyricMode.fromId(prefs[Keys.LYRIC_MODE] ?: "both"),
            saveCoverFile = prefs[Keys.SAVE_COVER] ?: false,
            embedTags = prefs[Keys.EMBED_TAGS] ?: true,
            nameOrder = NameOrder.fromId(prefs[Keys.NAME_ORDER] ?: "name_artist"),
            folderMode = DownloadFolderMode.fromId(prefs[Keys.FOLDER_MODE] ?: "artist_album"),
            conflictPolicy = FileConflictPolicy.fromId(prefs[Keys.CONFLICT_POLICY] ?: "rename"),
            nameTemplate = prefs[Keys.NAME_TEMPLATE] ?: "",
            pathTemplate = prefs[Keys.PATH_TEMPLATE] ?: "",
            dedupeBeforeDownload = prefs[Keys.DEDUPE_BEFORE_DL] ?: true,
            fadeSeconds = (prefs[Keys.FADE] ?: 0).coerceIn(0, 5),
            prebufferOnline = prefs[Keys.PREBUFFER] ?: false,
            previewCacheMb = (prefs[Keys.PREVIEW_MB] ?: 300).coerceIn(100, 1024),
            keepStreamCacheAsDownload = prefs[Keys.KEEP_STREAM] ?: false,
            loopMode = LoopMode.fromCode(prefs[Keys.LOOP_MODE] ?: LoopMode.ALL.code),
            usbDirectBypass = prefs[Keys.USB_DIRECT_BYPASS] ?: true,
            fixedDigitalVolume = prefs[Keys.FIXED_DIGITAL_VOLUME] ?: false,
            rememberDeviceVolume = prefs[Keys.REMEMBER_DEVICE_VOLUME] ?: true,
            jadeMist = prefs[Keys.JADE_MIST] ?: true,
            jadeRipples = prefs[Keys.JADE_RIPPLES] ?: true,
            style = AppStyle.fromPreference(prefs[Keys.STYLE], prefs[Keys.CLASSIC_STYLE]),
            deviceVolumes = prefs[Keys.DEVICE_VOLUMES_JSON]
                ?.let { raw -> runCatching { json.decodeFromString<Map<String, Int>>(raw) }.getOrNull() }
                .orEmpty()
        )
    }

    suspend fun updateJadeMist(enabled: Boolean) {
        context.lenoDataStore.edit { it[Keys.JADE_MIST] = enabled }
    }

    suspend fun updateJadeRipples(enabled: Boolean) {
        context.lenoDataStore.edit { it[Keys.JADE_RIPPLES] = enabled }
    }

    suspend fun updateStyle(style: AppStyle) {
        context.lenoDataStore.edit { it[Keys.STYLE] = style.key }
    }

    suspend fun updateSources(sources: Set<SourceId>) {
        context.lenoDataStore.edit {
            it[Keys.SOURCES_SET] = true
            it[Keys.SOURCES] = sources.map { s -> s.id }.toSet()
        }
    }

    suspend fun updateLimit(limit: Int) {
        context.lenoDataStore.edit { it[Keys.LIMIT] = limit.coerceIn(5, 50) }
    }

    suspend fun updateFormatFilter(ext: String) {
        context.lenoDataStore.edit { it[Keys.FORMAT_FILTER] = ext.lowercase() }
    }

    suspend fun updateDedupeSearchResults(enabled: Boolean) {
        context.lenoDataStore.edit { it[Keys.DEDUPE_SEARCH] = enabled }
    }

    suspend fun updateWorkers(workers: Int) {
        context.lenoDataStore.edit { it[Keys.WORKERS] = workers.coerceIn(1, 16) }
    }

    suspend fun updateDownloadLyric(enabled: Boolean) {
        context.lenoDataStore.edit { it[Keys.LYRIC_DEFAULT] = enabled }
    }

    suspend fun updateLyricMode(mode: LyricMode) {
        context.lenoDataStore.edit { it[Keys.LYRIC_MODE] = mode.id }
    }

    suspend fun updateSaveCover(enabled: Boolean) {
        context.lenoDataStore.edit { it[Keys.SAVE_COVER] = enabled }
    }

    suspend fun updateEmbedTags(enabled: Boolean) {
        context.lenoDataStore.edit { it[Keys.EMBED_TAGS] = enabled }
    }

    suspend fun updateNameOrder(order: NameOrder) {
        context.lenoDataStore.edit { it[Keys.NAME_ORDER] = order.id }
    }

    suspend fun updateFolderMode(mode: DownloadFolderMode) {
        context.lenoDataStore.edit { it[Keys.FOLDER_MODE] = mode.id }
    }

    suspend fun updateConflictPolicy(policy: FileConflictPolicy) {
        context.lenoDataStore.edit { it[Keys.CONFLICT_POLICY] = policy.id }
    }

    suspend fun updateNameTemplate(template: String) {
        context.lenoDataStore.edit { it[Keys.NAME_TEMPLATE] = template.trim() }
    }

    suspend fun updatePathTemplate(template: String) {
        context.lenoDataStore.edit { it[Keys.PATH_TEMPLATE] = template.trim() }
    }

    suspend fun updateDedupeBeforeDownload(enabled: Boolean) {
        context.lenoDataStore.edit { it[Keys.DEDUPE_BEFORE_DL] = enabled }
    }

    suspend fun updatePreviewCacheMb(mb: Int) {
        context.lenoDataStore.edit { it[Keys.PREVIEW_MB] = mb.coerceIn(100, 1024) }
    }

    suspend fun updateFade(seconds: Int) {
        context.lenoDataStore.edit { it[Keys.FADE] = seconds.coerceIn(0, 5) }
    }

    suspend fun updatePrebuffer(enabled: Boolean) {
        context.lenoDataStore.edit { it[Keys.PREBUFFER] = enabled }
    }

    suspend fun updateKeepStreamCache(enabled: Boolean) {
        context.lenoDataStore.edit { it[Keys.KEEP_STREAM] = enabled }
    }

    suspend fun updateLoopMode(mode: LoopMode) {
        context.lenoDataStore.edit { it[Keys.LOOP_MODE] = mode.code }
    }

    suspend fun updateUsbDirectBypass(enabled: Boolean) {
        context.lenoDataStore.edit { it[Keys.USB_DIRECT_BYPASS] = enabled }
    }

    suspend fun updateFixedDigitalVolume(enabled: Boolean) {
        context.lenoDataStore.edit { it[Keys.FIXED_DIGITAL_VOLUME] = enabled }
    }

    suspend fun updateRememberDeviceVolume(enabled: Boolean) {
        context.lenoDataStore.edit { it[Keys.REMEMBER_DEVICE_VOLUME] = enabled }
    }

    suspend fun saveDeviceVolume(deviceKey: String, volumePercent: Int) {
        val clamped = volumePercent.coerceIn(0, 100)
        context.lenoDataStore.edit { prefs ->
            val current = prefs[Keys.DEVICE_VOLUMES_JSON]
                ?.let { raw -> runCatching { json.decodeFromString<Map<String, Int>>(raw) }.getOrNull() }
                ?.toMutableMap()
                ?: mutableMapOf()
            current[deviceKey] = clamped
            prefs[Keys.DEVICE_VOLUMES_JSON] = json.encodeToString(current)
        }
    }
}
