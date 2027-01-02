package com.lenomusic.android.data

import android.content.Context
import android.net.Uri
import com.lenomusic.engine.sources.SourceConfig
import com.lenomusic.engine.sources.SourceSync
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.io.IOException

class SourceUpdates(private val context: Context, client: OkHttpClient, private val scope: CoroutineScope) {
    private val prefs = context.getSharedPreferences("source_updates", Context.MODE_PRIVATE)
    private val sync = SourceSync(client)
    data class Status(val label: String, val automatic: Boolean, val busy: Boolean = false, val message: String = "")
    private fun status(message: String = ""): Status {
        val mode = when {
            !prefs.contains("config") -> "内置"
            prefs.contains("revision") -> "上游同步"
            else -> "本地导入"
        }
        return Status("$mode · ${SourceConfig.current.version}", prefs.getBoolean("auto", false), message = message)
    }
    val state: MutableStateFlow<Status>

    init {
        prefs.getString("config", null)?.let { raw ->
            runCatching { SourceConfig.activate(Json.decodeFromString<SourceConfig>(raw)) }
                .onFailure { prefs.edit().clear().apply() }
        }
        state = MutableStateFlow(status())
        if (state.value.automatic && System.currentTimeMillis() - prefs.getLong("checked", 0) >= 86400000L) checkNow()
    }

    private fun runUpdate(task: suspend () -> String) {
        val old = state.value
        if (old.busy || !state.compareAndSet(old, old.copy(busy = true, message = ""))) return
        scope.launch(Dispatchers.IO) {
            val message = try {
                task()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: IOException) {
                "读取失败，请检查网络或文件。已保留当前配置"
            } catch (_: Exception) {
                "配置不兼容，已保留当前配置。仅支持安卓 JSON，不支持桌面版 sources.bin"
            }
            state.value = status(message)
        }
    }

    private fun install(config: SourceConfig, revision: String?) {
        config.validated()
        val edit = prefs.edit().putString("config", Json.encodeToString(config)).putString("revision", revision)
        if (revision == null) edit.putBoolean("auto", false)
        edit.apply()
        SourceConfig.activate(config)
    }

    fun checkNow() = runUpdate {
        val result = sync.fetch(prefs.getString("revision", null))
        prefs.edit().putLong("checked", System.currentTimeMillis()).apply()
        if (result == null) return@runUpdate "接口配置已是最新"
        val changed = result.second.values != SourceConfig.current.values
        install(result.second, result.first)
        if (changed) "接口配置已更新，下次请求生效" else "已核对上游，接口配置一致"
    }

    fun automatic(enabled: Boolean) {
        if (state.value.busy) return
        prefs.edit().putBoolean("auto", enabled).apply()
        state.value = status()
        if (enabled) checkNow()
    }

    fun restore() = runUpdate {
        prefs.edit().clear().apply()
        SourceConfig.activate(SourceConfig.builtin)
        "已恢复内置配置并关闭自动更新"
    }

    fun importFile(uri: Uri) = runUpdate {
        val bytes = ByteArray(16385)
        val stream = context.contentResolver.openInputStream(uri) ?: throw IOException()
        val size = stream.use {
            var count = 0
            while (count < bytes.size) {
                val n = it.read(bytes, count, bytes.size - count)
                if (n < 0) break
                count += n
            }
            count
        }
        require(size in 1..16384)
        install(Json.decodeFromString<SourceConfig>(String(bytes, 0, size, Charsets.UTF_8)), null)
        "已导入，自动更新已关闭"
    }
}
