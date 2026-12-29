package com.lenomusic.android.dsp

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Locale
import java.util.UUID

private val Context.dspDataStore: DataStore<Preferences> by preferencesDataStore(name = "meow_dsp_store")

data class DspStoreSnapshot(
    val settings: DspSettings = DspSettings(),
    val peqPresets: List<SavedPeqPreset> = DspSettings.builtInPresets(),
    val impulses: List<SavedImpulseItem> = emptyList()
)

class DspRepository(private val context: Context) {
    private object Keys {
        val DSP_SETTINGS_JSON = stringPreferencesKey("dsp_settings_json")
        val PEQ_PRESETS_JSON = stringPreferencesKey("peq_presets_json")
        val IMPULSES_JSON = stringPreferencesKey("impulses_json")
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val irDir: File = File(context.filesDir, "dsp/irs").apply { mkdirs() }

    private val decodedIrCache = object : LinkedHashMap<String, DecodedImpulseWav>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, DecodedImpulseWav>?): Boolean {
            return size > 6
        }
    }

    val storeFlow: Flow<DspStoreSnapshot> = context.dspDataStore.data.map { prefs ->
        val settings = prefs[Keys.DSP_SETTINGS_JSON]?.let { raw ->
            runCatching { json.decodeFromString<DspSettings>(raw) }.getOrNull()
        } ?: DspSettings()

        val savedPresets = prefs[Keys.PEQ_PRESETS_JSON]?.let { raw ->
            runCatching { json.decodeFromString<List<SavedPeqPreset>>(raw) }.getOrNull()
        }.orEmpty()

        val savedById = savedPresets.associateBy { it.id }
        val builtIns = DspSettings.builtInPresets().map { bi ->
            val override = savedById[bi.id]
            if (override != null) bi.copy(isFavorite = override.isFavorite) else bi
        }
        val builtInIds = builtIns.map { it.id }.toSet()
        val customs = savedPresets.filter { it.id !in builtInIds && !it.isBuiltIn }
        val mergedPresets = (builtIns + customs).sortedByDescending { it.isFavorite }

        val impulses = prefs[Keys.IMPULSES_JSON]?.let { raw ->
            runCatching { json.decodeFromString<List<SavedImpulseItem>>(raw) }.getOrNull()
        }.orEmpty()
            .filter { File(it.filePath).exists() }
            .sortedByDescending { it.isFavorite }

        DspStoreSnapshot(
            settings = settings,
            peqPresets = mergedPresets,
            impulses = impulses
        )
    }

    suspend fun updateSettings(transform: (DspSettings) -> DspSettings) {
        context.dspDataStore.edit { prefs ->
            val current = prefs[Keys.DSP_SETTINGS_JSON]?.let { raw ->
                runCatching { json.decodeFromString<DspSettings>(raw) }.getOrNull()
            } ?: DspSettings()
            val updated = transform(current)
            prefs[Keys.DSP_SETTINGS_JSON] = json.encodeToString(updated)
        }
    }

    suspend fun importAutoEqFromUri(uri: Uri): Result<SavedPeqPreset> = withContext(Dispatchers.IO) {
        runCatching {
            val text = context.contentResolver.openInputStream(uri)?.use { input ->
                input.bufferedReader(Charsets.UTF_8).readText()
            } ?: error("无法读取所选配置文件")

            val parsed = AutoEqParser.parse(text)
            if (parsed.bands.isEmpty()) {
                error("未在 .txt 中解析到有效的 AutoEq / Equalizer APO Filter 条目")
            }

            val rawName = resolveDisplayName(uri)
                .substringBeforeLast('.')
                .ifBlank { "AutoEq 预设" }
            val preset = SavedPeqPreset(
                id = "peq_${UUID.randomUUID().toString().take(8)}",
                name = rawName,
                bands = parsed.bands,
                manualPreampDb = parsed.preampDb,
                isFavorite = true,
                isBuiltIn = false
            )
            saveCustomPeqPreset(preset)
            updateSettings { st ->
                st.copy(
                    bitPerfectBypass = false,
                    peqEnabled = true,
                    peqManualPreampDb = preset.manualPreampDb,
                    peqBands = preset.bands,
                    activePeqPresetId = preset.id
                )
            }
            preset
        }
    }

    suspend fun exportAutoEqToUri(
        uri: Uri,
        preampDb: Double,
        bands: List<PeqBand>
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val content = AutoEqParser.serialize(preampDb, bands)
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
            } ?: error("无法写入导出文件")
        }
    }

    suspend fun saveCustomPeqPreset(preset: SavedPeqPreset) {
        context.dspDataStore.edit { prefs ->
            val current = prefs[Keys.PEQ_PRESETS_JSON]?.let { raw ->
                runCatching { json.decodeFromString<List<SavedPeqPreset>>(raw) }.getOrNull()
            }?.toMutableList() ?: mutableListOf()
            current.removeAll { it.id == preset.id }
            current.add(preset)
            prefs[Keys.PEQ_PRESETS_JSON] = json.encodeToString(current)
        }
    }

    suspend fun togglePeqPresetFavorite(preset: SavedPeqPreset) {
        context.dspDataStore.edit { prefs ->
            val current = prefs[Keys.PEQ_PRESETS_JSON]?.let { raw ->
                runCatching { json.decodeFromString<List<SavedPeqPreset>>(raw) }.getOrNull()
            }?.toMutableList() ?: mutableListOf()
            val toggled = preset.copy(isFavorite = !preset.isFavorite)
            val idx = current.indexOfFirst { it.id == preset.id }
            if (idx >= 0) {
                current[idx] = toggled
            } else {
                current.add(toggled)
            }
            prefs[Keys.PEQ_PRESETS_JSON] = json.encodeToString(current)
        }
    }

    suspend fun deletePeqPreset(presetId: String) {
        context.dspDataStore.edit { prefs ->
            val current = prefs[Keys.PEQ_PRESETS_JSON]?.let { raw ->
                runCatching { json.decodeFromString<List<SavedPeqPreset>>(raw) }.getOrNull()
            }?.toMutableList() ?: mutableListOf()
            current.removeAll { it.id == presetId && !it.isBuiltIn }
            prefs[Keys.PEQ_PRESETS_JSON] = json.encodeToString(current)
        }
    }

    suspend fun importImpulseFromUri(uri: Uri): Result<SavedImpulseItem> = withContext(Dispatchers.IO) {
        runCatching {
            val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("无法读取所选脉冲文件")
            val decoded = WavIrParser.parse(rawBytes)
                ?: error("仅支持标准 RIFF WAV / Viper4Android .irs（16/24/32-bit 整型或 32-bit Float，1/2/4 声道）")

            val displayName = resolveDisplayName(uri)
                .ifBlank { "Impulse_${System.currentTimeMillis()}.irs" }
            val id = "ir_${UUID.randomUUID().toString().take(8)}"
            val ext = displayName.substringAfterLast('.', "irs").lowercase(Locale.ROOT)
            val destFile = File(irDir, "$id.$ext")
            destFile.writeBytes(rawBytes)

            synchronized(decodedIrCache) {
                decodedIrCache[id] = decoded
            }

            val item = SavedImpulseItem(
                id = id,
                name = displayName,
                filePath = destFile.absolutePath,
                originalSampleRateHz = decoded.sampleRateHz,
                channels = decoded.channels,
                frameCount = decoded.frameCount,
                bitsPerSample = decoded.bitsPerSample,
                isFavorite = true
            )

            context.dspDataStore.edit { prefs ->
                val current = prefs[Keys.IMPULSES_JSON]?.let { raw ->
                    runCatching { json.decodeFromString<List<SavedImpulseItem>>(raw) }.getOrNull()
                }?.toMutableList() ?: mutableListOf()
                current.removeAll { it.id == item.id }
                current.add(item)
                prefs[Keys.IMPULSES_JSON] = json.encodeToString(current)
            }

            updateSettings { st ->
                st.copy(
                    bitPerfectBypass = false,
                    convolverEnabled = true,
                    activeImpulseId = item.id
                )
            }
            item
        }
    }

    suspend fun toggleImpulseFavorite(impulseId: String) {
        context.dspDataStore.edit { prefs ->
            val current = prefs[Keys.IMPULSES_JSON]?.let { raw ->
                runCatching { json.decodeFromString<List<SavedImpulseItem>>(raw) }.getOrNull()
            }?.toMutableList() ?: mutableListOf()
            val idx = current.indexOfFirst { it.id == impulseId }
            if (idx >= 0) {
                current[idx] = current[idx].copy(isFavorite = !current[idx].isFavorite)
                prefs[Keys.IMPULSES_JSON] = json.encodeToString(current)
            }
        }
    }

    suspend fun deleteImpulse(impulseId: String) {
        var fileToDelete: String? = null
        context.dspDataStore.edit { prefs ->
            val current = prefs[Keys.IMPULSES_JSON]?.let { raw ->
                runCatching { json.decodeFromString<List<SavedImpulseItem>>(raw) }.getOrNull()
            }?.toMutableList() ?: mutableListOf()
            fileToDelete = current.firstOrNull { it.id == impulseId }?.filePath
            current.removeAll { it.id == impulseId }
            prefs[Keys.IMPULSES_JSON] = json.encodeToString(current)
        }
        fileToDelete?.let { path -> runCatching { File(path).delete() } }
        synchronized(decodedIrCache) {
            decodedIrCache.remove(impulseId)
        }
        updateSettings { st ->
            if (st.activeImpulseId == impulseId) {
                st.copy(convolverEnabled = false, activeImpulseId = "")
            } else st
        }
    }

    suspend fun loadDecodedImpulse(item: SavedImpulseItem): DecodedImpulseWav? = withContext(Dispatchers.IO) {
        synchronized(decodedIrCache) {
            decodedIrCache[item.id]?.let { return@withContext it }
        }
        val file = File(item.filePath)
        if (!file.exists()) return@withContext null
        val decoded = runCatching { WavIrParser.parse(file.readBytes()) }.getOrNull() ?: return@withContext null
        synchronized(decodedIrCache) {
            decodedIrCache[item.id] = decoded
        }
        decoded
    }

    private fun resolveDisplayName(uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val col = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (col >= 0) return c.getString(col).orEmpty()
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':').orEmpty()
    }
}
