package com.lenomusic.android.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lenomusic.android.LenoMusicApp
import com.lenomusic.android.data.AssistantSession
import com.lenomusic.android.data.AssistantState
import com.lenomusic.android.ui.theme.LenoTheme
import com.lenomusic.engine.sources.*

@Composable
internal fun SourceHealthPanel() {
    val health = (LocalContext.current.applicationContext as LenoMusicApp).httpClient.health
    val reports by health.statuses.collectAsStateWithLifecycle()
    var expanded by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.nanoTime() / 1_000_000) }
    LaunchedEffect(expanded, reports) {
        while (expanded) {
            now = System.nanoTime() / 1_000_000
            if (reports.values.none { it.retryAt > now }) break
            kotlinx.coroutines.delay(1000)
        }
    }
    SettingsGroup("连接诊断") {
        Text("记录本次运行中的搜索与 QQ 链接请求。连续失败 3 次或遇到限流后暂停该接口 60 秒，到期后下次请求自动重试。",
            style = MaterialTheme.typography.bodySmall, color = LenoTheme.colors.textSecondary)
        if (reports.isEmpty()) Text("等待首次请求", Modifier.padding(top = 8.dp), color = LenoTheme.colors.textSecondary)
        else Row {
            TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起" else "查看接口记录") }
            TextButton(onClick = health::reset) { Text("清除记录并恢复") }
        }
        if (expanded) reports.forEach { (name, status) ->
            Text(name, style = MaterialTheme.typography.titleSmall, color = LenoTheme.colors.textPrimary)
            Text(status.message + " · " + status.millis + " ms" +
                if (status.retryAt > now) " · 暂停 " + ((status.retryAt - now + 999) / 1000) + " 秒" else "",
                Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.bodySmall, color = LenoTheme.colors.textSecondary)
        }
    }
}

@Composable
internal fun AssistantEntry(query: String? = null) {
    val session = (LocalContext.current.applicationContext as LenoMusicApp).assistant
    val state by session.state.collectAsStateWithLifecycle()
    val colors = LenoTheme.colors
    val configured = state.address.isNotEmpty()
    var panel by remember { mutableStateOf("") }
    if (query == null) {
        SettingsGroup("Music Assistant · 聚合曲库") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(state.info?.account ?: if (configured) "已保存服务器" else "连接自己的音乐服务器",
                        style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                    Text(state.info?.let { info ->
                        "${info.providers.count { it.online }} 个在线音源 · ${info.players.size} 台播放器"
                    } ?: "在服务端绑定 QQ 音乐、网易云等账号", style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary)
                }
                TextButton(onClick = { panel = "settings" }) { Text(if (configured) "管理" else "连接") }
            }
            if (configured) TextButton(onClick = { panel = "library" }) { Text("打开聚合曲库") }
        }
    } else if (configured) {
        TextButton(onClick = { panel = "library" }, modifier = Modifier.padding(horizontal = 12.dp)) {
            Icon(Icons.Rounded.Cast, null, modifier = Modifier.size(18.dp), tint = colors.accentText)
            Text("  聚合曲库 · " + (state.player?.name ?: "选择远端播放器"), color = colors.accentText)
        }
    }
    if (panel.isEmpty()) return
    Dialog(onDismissRequest = { panel = "" }, properties = DialogProperties(
        usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn)) {
        Surface(modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(16.dp).imePadding()
            .heightIn(max = 720.dp), shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceCard,
            contentColor = colors.textPrimary) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (panel == "library") "聚合曲库" else "Music Assistant",
                        Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    IconButton(onClick = { panel = "" }) { Icon(Icons.Rounded.Close, "关闭") }
                }
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = colors.accentText)
                if (state.message.isNotBlank()) Text(state.message, color = colors.textSecondary,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 6.dp))
                if (panel == "settings" || !configured) ConnectionForm(session, state) { panel = "library" }
                else RemoteLibrary(session, state, query.orEmpty()) { panel = "settings" }
            }
        }
    }
}

@Composable
private fun ConnectionForm(session: AssistantSession, state: AssistantState, library: () -> Unit) {
    var address by remember(state.address) { mutableStateOf(state.address) }
    // Never place a credential in saved instance state or the clipboard.
    var token by remember { mutableStateOf("") }
    var plain by remember { mutableStateOf(false) }
    val busy = state.busy
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.address.isNotEmpty()) {
            Text(state.address, style = MaterialTheme.typography.bodyMedium)
            state.info?.let { info ->
                Text("账号 · " + info.account, style = MaterialTheme.typography.titleMedium)
                info.providers.forEach {
                    Text(it.name + if (it.online) "  ·  在线" else "  ·  暂不可用",
                        color = if (it.online) LenoTheme.colors.signalSuccess else LenoTheme.colors.textSecondary)
                }
                if (info.providers.isEmpty()) Text("尚无可用音源，请先在服务端添加音乐账号")
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(onClick = session::refresh, enabled = !busy) { Text("刷新") }
                TextButton(onClick = library, enabled = !busy) { Text("聚合曲库") }
                TextButton(onClick = session::disconnect, enabled = !busy) { Text("断开并清除") }
            }
            HorizontalDivider()
        }
        Text("在 Music Assistant 网页的设置中添加音乐服务并扫码登录。然后在个人资料 → 安全创建长期访问令牌。请使用普通用户账号，无需输入音乐平台密码。",
            style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(address, { address = it; plain = false }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("服务器地址") }, placeholder = { Text("https://music.example.com") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), enabled = !busy)
        if (address.trim().startsWith("http:", true)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(plain, { plain = it }, enabled = !busy)
                Text("允许可信局域网 HTTP。令牌会明文传输，建议使用 HTTPS。", style = MaterialTheme.typography.bodySmall)
            }
        }
        OutlinedTextField(token, { token = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("长期访问令牌") }, visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), enabled = !busy)
        Button(onClick = {
            session.connect(address, token, plain)
            token = ""
        }, enabled = !busy && token.isNotBlank() && address.isNotBlank() &&
            (!address.trim().startsWith("http:", true) || plain), modifier = Modifier.fillMaxWidth()) {
            Text(if (state.address.isBlank()) "验证并连接" else "验证并替换连接")
        }
    }
}

@Composable
private fun ColumnScope.RemoteLibrary(session: AssistantSession, state: AssistantState, initial: String, settings: () -> Unit) {
    var text by remember { mutableStateOf(initial.ifBlank { state.query }) }
    var only by remember { mutableStateOf(false) }
    val target = state.player
    val busy = state.busy
    val info = state.info
    val enabled = !busy && info != null && text.isNotBlank()
    LaunchedEffect(state.address) { if (info == null && !busy) session.refresh() }
    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("通过服务器播放，手机本地队列不变", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                IconButton(onClick = session::refresh, enabled = !busy) { Icon(Icons.Rounded.Refresh, "刷新播放器") }
                IconButton(onClick = settings) { Icon(Icons.Rounded.Settings, "账号管理") }
            }
            if (info != null && info.players.isEmpty()) Text("未找到在线播放器，仍可搜索曲库", style = MaterialTheme.typography.bodySmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                info?.players?.forEach { player ->
                    FilterChip(selected = player == target, enabled = !busy, onClick = { session.select(player) },
                        label = { Text(player.name) })
                }
            }
            if (target != null) Row {
                TextButton(onClick = { session.control(QueueAction.TOGGLE) }, enabled = !busy) { Text("播放 / 暂停") }
                TextButton(onClick = { session.control(QueueAction.NEXT) }, enabled = !busy) { Text("下一首") }
            }
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("歌曲、专辑、歌单") }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { if (enabled) session.search(text, only) }),
                trailingIcon = { IconButton(onClick = { session.search(text, only) }, enabled = enabled) {
                    Icon(Icons.Rounded.Search, "搜索聚合曲库")
                } })
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(only, { only = it })
                Text("只搜服务端资料库", style = MaterialTheme.typography.bodyMedium)
            }
            if (state.query.isNotBlank()) Text("「${state.query}」 · ${state.items.size} 项", style = MaterialTheme.typography.labelMedium)
        }
        items(state.items, key = { it.uri }) { item ->
            HorizontalDivider(color = LenoTheme.colors.hairline)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                    Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                    val kind = when (item.kind) { "track" -> "单曲"; "album" -> "专辑"; else -> "歌单" }
                    val names = item.sources.map { id -> info?.providers?.find { it.id == id }?.name ?: id }.distinct()
                    Text(listOf(kind, item.artist, names.joinToString(" / "), if (item.available) "" else "不可用")
                        .filter(String::isNotBlank).joinToString(" · "), color = LenoTheme.colors.textSecondary,
                        style = MaterialTheme.typography.bodySmall)
                }
                if (target != null && item.available) {
                    IconButton(onClick = { session.control(QueueAction.ADD, item) }, enabled = !busy) {
                        Icon(Icons.Rounded.Add, "加入远端队列")
                    }
                    IconButton(onClick = { session.control(QueueAction.PLAY, item) }, enabled = !busy) {
                        Icon(Icons.Rounded.PlayArrow, "在远端播放")
                    }
                }
            }
        }
    }
}
