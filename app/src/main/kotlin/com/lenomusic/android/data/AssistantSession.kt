package com.lenomusic.android.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.lenomusic.engine.sources.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val ALIAS = "meow.ma.v1"

// Persist the address and credential together. Neither is eligible for Android backups.
private class AssistantVault(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "ma-session.bin"))
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    fun read(): JSONObject? {
        if (!file.baseFile.exists()) return null
        val bytes = file.readFully()
        require(bytes.size in 29..32768)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        return JSONObject(String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8))
    }

    fun save(address: String, token: String, allowHttp: Boolean) {
        val bytes = JSONObject().put("server", address).put("token", token).put("local", allowHttp)
            .toString().toByteArray()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val data = cipher.iv + cipher.doFinal(bytes)
        val out = file.startWrite()
        try {
            out.write(data)
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }

    fun delete() {
        file.delete()
        check(!file.baseFile.exists())
    }
}

data class AssistantState(
    val address: String = "",
    val info: AssistantInfo? = null,
    val player: AssistantPlayer? = null,
    val busy: Boolean = false,
    val message: String = "",
    val query: String = "",
    val items: List<AssistantItem> = emptyList()
)

class AssistantSession(context: Context, private val http: OkHttpClient, private val scope: CoroutineScope) {
    private val vault = AssistantVault(context)
    private val mutable = MutableStateFlow(AssistantState())
    val state = mutable.asStateFlow()
    @Volatile private var client: AssistantClient? = null

    init {
        run("正在读取连接") {
            val saved = vault.read() ?: return@run AssistantState()
            val api = AssistantClient(saved.getString("server"), saved.getString("token"), http, saved.getBoolean("local"))
            client = api
            AssistantState(address = api.address, message = "凭据已保存，点刷新验证连接")
        }
    }

    private fun run(label: String, replacing: Boolean = false, work: (AssistantState) -> AssistantState) {
        val before = mutable.value
        if (before.busy || !mutable.compareAndSet(before, before.copy(busy = true, message = label))) return
        scope.launch(Dispatchers.IO) {
            mutable.value = try {
                work(before)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val reason = when (e) {
                    is AssistantFailure -> when (e.status) {
                        401 -> "令牌无效或已过期，请重新连接"
                        403 -> "此账号没有操作权限"
                        404 -> "找不到 API，请核对服务器地址"
                        in 300..399 -> "为保护令牌已拒绝跳转，请填写最终地址"
                        else -> "服务器返回 HTTP " + e.status
                    }
                    is javax.net.ssl.SSLException -> "安全连接失败，请检查服务器证书"
                    is java.net.UnknownHostException -> "无法解析服务器地址"
                    is java.io.InterruptedIOException -> "请求超时，请先核对远端队列状态"
                    is IOException -> "连接失败，请检查地址和网络"
                    is IllegalArgumentException -> "地址、令牌或接口格式不兼容"
                    else -> "操作失败，请检查服务版本或重新配置"
                }
                if (!replacing && e is AssistantFailure && e.status == 401) {
                    AssistantState(address = before.address, message = reason)
                } else before.copy(message = reason)
            }
        }
    }

    fun connect(address: String, token: String, allowHttp: Boolean) = run("正在验证账号", replacing = true) {
        val api = AssistantClient(address, token.trim(), http, allowHttp)
        val info = api.inspect()
        vault.save(api.address, token.trim(), allowHttp)
        client = api
        AssistantState(api.address, info, message = "已验证并加密保存")
    }

    fun disconnect() = run("正在清除连接") {
        vault.delete()
        client = null
        AssistantState(message = "本机连接已清除。可在服务端撤销令牌。")
    }

    fun refresh() = run("正在读取音源和播放器") { current ->
        val info = checkNotNull(client).inspect()
        current.copy(info = info, player = info.players.find { it.id == current.player?.id },
            items = emptyList(), query = "", message = "已刷新")
    }

    fun select(player: AssistantPlayer) = mutable.update {
        if (!it.busy && player in it.info?.players.orEmpty()) it.copy(player = player, message = "") else it
    }

    fun search(query: String, libraryOnly: Boolean) = run("正在搜索聚合曲库") { current ->
        val rows = checkNotNull(client).search(query, libraryOnly)
        current.copy(query = query, items = rows, message = if (rows.isEmpty()) "没有匹配结果" else "找到 ${rows.size} 项")
    }

    fun control(action: QueueAction, item: AssistantItem? = null) = run("正在发送指令") { current ->
        val player = checkNotNull(current.player)
        require(item == null || item in current.items)
        checkNotNull(client).control(player, action, item)
        current.copy(message = "已发送至 " + player.name)
    }

    internal fun connectedClient() = client
}
