package com.lenomusic.android.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import com.lenomusic.android.BuildConfig
import com.lenomusic.android.playback.DacInfo
import com.lenomusic.android.playback.UsbProfile
import com.lenomusic.android.data.AppStyle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.ui.graphics.Color
import com.lenomusic.engine.model.FormatUtils
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lenomusic.android.LenoMusicApp
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lenomusic.android.data.AppSettings
import com.lenomusic.android.data.StorageStatus
import com.lenomusic.android.playback.AudioOutputMode
import com.lenomusic.android.playback.AudioPathSnapshot
import com.lenomusic.android.playback.bypassFades
import com.lenomusic.android.ui.components.MetaBadge
import com.lenomusic.android.ui.theme.*
import com.lenomusic.engine.model.DownloadFolderMode
import com.lenomusic.engine.model.FileConflictPolicy
import com.lenomusic.engine.model.LyricMode
import com.lenomusic.engine.model.NameOrder
import com.lenomusic.engine.model.SourceId
import com.lenomusic.engine.template.NameTemplateEngine
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    audioPath: AudioPathSnapshot,
    storageStatus: StorageStatus,
    onBack: () -> Unit,
    onToggleSource: (SourceId) -> Unit,
    onSetStyle: (AppStyle) -> Unit,
    onSetJadeMist: (Boolean) -> Unit,
    onSetJadeRipples: (Boolean) -> Unit,
    onSetLimit: (Int) -> Unit,
    onSetDedupeSearch: (Boolean) -> Unit,
    onSetWorkers: (Int) -> Unit,
    onSetDownloadLyric: (Boolean) -> Unit,
    onSetLyricMode: (LyricMode) -> Unit,
    onSetSaveCover: (Boolean) -> Unit,
    onSetEmbedTags: (Boolean) -> Unit,
    onSetNameOrder: (NameOrder) -> Unit,
    onSetFolderMode: (DownloadFolderMode) -> Unit,
    onSetConflictPolicy: (FileConflictPolicy) -> Unit,
    onSetNameTemplate: (String) -> Unit,
    onSetPathTemplate: (String) -> Unit,
    onSetDedupeBeforeDownload: (Boolean) -> Unit,
    onSetFade: (Int) -> Unit,
    onSetPrebuffer: (Boolean) -> Unit,
    onSetKeepStreamCache: (Boolean) -> Unit,
    onSetUsbDirectBypass: (Boolean) -> Unit,
    onRequestUsbPermission: () -> Unit,
    onOpenDspStudio: () -> Unit,
    onSetFixedDigitalVolume: (Boolean) -> Unit,
    onSetRememberDeviceVolume: (Boolean) -> Unit,
    onSetCurrentDeviceVolume: (Int) -> Unit,
    onSetSavedDeviceVolume: (String, Int) -> Unit,
    onRefreshUsbStatus: () -> Unit,
    dac: DacInfo,
    onUsbProfile: (String, UsbProfile) -> Unit,
    onRequestPublicStorageAccess: () -> Unit,
    onMigrateLegacyTracks: () -> Unit,
    previewCacheBytes: Long,
    onSetPreviewCacheMb: (Int) -> Unit,
    onClearStreamCache: () -> Unit,
    active: Boolean = true,
    modifier: Modifier = Modifier
) {
    val colors = LenoTheme.colors
    val cache = FormatUtils.formatSize(previewCacheBytes).ifBlank { "0 B" }
    SettingsNavigation(settings, audioPath, cache, active, onBack, modifier) { section, open ->
        when (section) {
            SettingSection.STYLE -> AppearancePicker(settings.style, onSetStyle)
            SettingSection.MOTION -> SettingsGroup(section.title) {
                if (colors.isJade) JadePreview()
                SwitchRow("动态云雾", "山间薄雾随风缓缓移动", settings.jadeMist, onSetJadeMist)
                HorizontalDivider(color = colors.hairline)
                SwitchRow("水波涟漪", "轻点水面或翻动专辑时泛起涟漪", settings.jadeRipples, onSetJadeRipples)
                Text("仅在青山听雨主题下生效。省电模式或系统关闭动画时，画卷保持静止。",
                    color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
            SettingSection.OUTPUT -> SettingsBanner(audioPath.activeRouteLabel)
            SettingSection.PLAY -> SettingsGroup(section.title) {
                Text("淡入淡出", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                val seconds = listOf(0, 1, 2, 3, 5)
                Choices(seconds, settings.fadeSeconds, onSetFade) { if (it == 0) "关闭" else "$it 秒" }
                val direct = audioPath.bypassFades
                Text(
                    when {
                        direct -> "当前输出保留原始音量，暂不应用淡入淡出。"
                        settings.fadeSeconds == 0 -> "听现场专辑时建议关闭，让曲目自然衔接。"
                        else -> "每首歌开头渐强、结尾渐弱。USB 直通和固定数字音量时自动停用。"
                    },
                    style = MaterialTheme.typography.bodySmall, color = colors.textSecondary
                )
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = colors.hairline)
                SwitchRow(
                    title = "提前缓冲在线歌曲",
                    subtitle = "还剩 20 秒时加载下一首，可能消耗流量。",
                    checked = settings.prebufferOnline,
                    onCheckedChange = onSetPrebuffer
                )
            }
            SettingSection.SOUND -> SettingsGroup(section.title, inset = false) {
                Column(Modifier.padding(horizontal = 14.dp)) {
                    SwitchRow(
                        title = "USB 独占直通",
                        subtitle = "来电时交还系统，挂断后点播放继续。",
                        checked = settings.usbDirectBypass,
                        onCheckedChange = onSetUsbDirectBypass
                    )
                    HorizontalDivider(color = colors.hairline)
                    if (audioPath.usbNeedsPermission) {
                        OutlinedButton(onClick = onRequestUsbPermission) { Text("申请 USB 独占权限") }
                    }
                    SwitchRow(
                        title = "分设备音量记忆",
                        subtitle = "新接入的小尾巴首次限至 25%。",
                        checked = settings.rememberDeviceVolume,
                        onCheckedChange = onSetRememberDeviceVolume
                    )
                }
                SettingsLink("均衡器与 DSP", Icons.Rounded.Equalizer,
                    if (audioPath.dspActive) "生效中" else "未启用", open = onOpenDspStudio)
            }
            SettingSection.MORE -> SettingsGroup("", inset = false) {
                SettingsLink(section.title, Icons.Rounded.Tune, "USB · 音量", divider = false) {
                    open(SettingsPage.ADVANCED)
                }
            }
            SettingSection.USB -> SettingsGroup(section.title) {
                UsbDiagnostics(audioPath, onRefreshUsbStatus, onRequestUsbPermission)
                Spacer(Modifier.height(10.dp))
                UsbCompatibility(dac, audioPath, onUsbProfile)
            }
            SettingSection.VOLUME -> SettingsGroup(section.title) {
                var confirming by remember { mutableStateOf(false) }
                if (confirming) AlertDialog(
                    onDismissRequest = { confirming = false },
                    title = { Text("开启满幅输出？") },
                    text = { Text("数字音量将固定为 100%。请先调低小尾巴的硬件音量，避免突然大声播放。") },
                    confirmButton = {
                        TextButton(onClick = {
                            confirming = false
                            onSetFixedDigitalVolume(true)
                        }) { Text("确认开启") }
                    },
                    dismissButton = { TextButton(onClick = { confirming = false }) { Text("取消") } }
                )
                SwitchRow(
                    title = "固定 100% 数字满幅输出",
                    subtitle = "仅适用于有独立音量控制的小尾巴。开启前请先调低硬件音量。",
                    checked = settings.fixedDigitalVolume,
                    onCheckedChange = { if (it) confirming = true else onSetFixedDigitalVolume(false) }
                )
                HorizontalDivider(color = colors.hairline)
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        modifier = Modifier.weight(1f),
                        text = "当前设备音量（${audioPath.activeRouteLabel}）",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textPrimary
                    )
                    Text(
                        text = "${audioPath.currentVolumePercent}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.accentText
                    )
                }
                Slider(
                    value = audioPath.currentVolumePercent.toFloat(),
                    onValueChange = { onSetCurrentDeviceVolume(it.roundToInt()) },
                    valueRange = 0f..100f,
                    colors = SliderDefaults.colors(thumbColor = colors.accentFill, activeTrackColor = colors.accentFill)
                )

                if (settings.deviceVolumes.isNotEmpty()) {
                    HorizontalDivider(color = colors.hairline)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "已记忆的设备音量（可直接拖动预设）",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary
                    )
                    Spacer(Modifier.height(6.dp))
                    settings.deviceVolumes.entries.forEach { (key, pct) ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                modifier = Modifier.weight(1f),
                                text = AudioPathSnapshot.routeDisplayName(key),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textPrimary
                            )
                            Text(
                                text = "$pct%",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.accentText
                            )
                        }
                        Slider(
                            value = pct.toFloat(),
                            onValueChange = { onSetSavedDeviceVolume(key, it.roundToInt()) },
                            valueRange = 0f..100f,
                            colors = SliderDefaults.colors(thumbColor = colors.accentText, activeTrackColor = colors.accentText)
                        )
                    }
                }
            }
            SettingSection.DISPLAY -> SettingsGroup(section.title) {
                Choices(LyricMode.entries, settings.lyricMode, onSetLyricMode) { it.label }
            }
            SettingSection.LYRIC_FILE -> SettingsGroup(section.title) {
                SwitchRow(
                    title = "同时下载歌词（.lrc + 逐字 .lrcx）",
                    subtitle = "同时保存通用歌词和逐字时间信息。",
                    checked = settings.downloadLyricByDefault,
                    onCheckedChange = onSetDownloadLyric
                )
            }
            SettingSection.ASSISTANT -> AssistantEntry()
            SettingSection.UPDATE -> SourceUpdateSettings()
            SettingSection.HEALTH -> SourceHealthPanel()
            SettingSection.SEARCH -> SettingsGroup(section.title) {
                Text(
                    text = "搜索时同时查询选中的音源",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SourceId.searchable.forEach { src ->
                        val selected = src in settings.enabledSources
                        FilterChip(
                            selected = selected,
                            onClick = { onToggleSource(src) },
                            leadingIcon = if (selected) {
                                { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                            } else null,
                            label = { Text(src.displayName) }
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = colors.hairline)
                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("每源返回条数", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary)
                    Text("${settings.limitPerSource} 首", style = MaterialTheme.typography.labelMedium, color = colors.accentText)
                }
                Slider(
                    value = settings.limitPerSource.toFloat(),
                    onValueChange = { onSetLimit(it.roundToInt()) },
                    valueRange = 5f..50f,
                    steps = 8,
                    colors = SliderDefaults.colors(thumbColor = colors.accentFill, activeTrackColor = colors.accentFill)
                )

                Spacer(Modifier.height(6.dp))
                HorizontalDivider(color = colors.hairline)

                SwitchRow(
                    title = "搜索结果自动跨平台去重",
                    subtitle = "同一首歌优先保留最高音质，现场版、伴奏等单独显示。",
                    checked = settings.dedupeSearchResults,
                    onCheckedChange = onSetDedupeSearch
                )
            }
            SettingSection.DOWNLOAD -> SettingsGroup(section.title) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("并行下载通道数", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary)
                    Text("${settings.downloadWorkers} 路", style = MaterialTheme.typography.labelMedium, color = colors.accentText)
                }
                Slider(
                    value = settings.downloadWorkers.toFloat(),
                    onValueChange = { onSetWorkers(it.roundToInt()) },
                    valueRange = 1f..16f,
                    steps = 14,
                    colors = SliderDefaults.colors(thumbColor = colors.accentFill, activeTrackColor = colors.accentFill)
                )

                HorizontalDivider(color = colors.hairline)
                SwitchRow(
                    title = "下载前智能去重",
                    subtitle = "根据歌曲 ID 和歌名跳过本地已有的同版本歌曲。",
                    checked = settings.dedupeBeforeDownload,
                    onCheckedChange = onSetDedupeBeforeDownload
                )
                HorizontalDivider(color = colors.hairline)
                SwitchRow(
                    title = "另存专辑封面",
                    subtitle = "在歌曲目录保存同名的 500px JPG 图片。",
                    checked = settings.saveCoverFile,
                    onCheckedChange = onSetSaveCover
                )
                HorizontalDivider(color = colors.hairline)

                SwitchRow(
                    title = "内嵌封面与歌词到音频标签",
                    subtitle = "自动写入 MP3 ID3v2.3 / FLAC PICTURE 与歌词元数据",
                    checked = settings.embedTags,
                    onCheckedChange = onSetEmbedTags
                )
            }
            SettingSection.ORGANIZE -> SettingsGroup("", inset = false) {
                SettingsLink(section.title, Icons.Rounded.Folder, divider = false) { open(SettingsPage.FILES) }
            }
            SettingSection.NAMING -> SettingsGroup(section.title) {
                Text("命名顺序", color = colors.textPrimary)
                Choices(NameOrder.entries, settings.nameOrder, onSetNameOrder) { it.label }
                Text("同名文件处理", color = colors.textPrimary)
                Choices(FileConflictPolicy.entries, settings.conflictPolicy, onSetConflictPolicy) { it.label }
            }
            SettingSection.FOLDERS -> SettingsGroup(section.title) {
                Text(settings.folderMode.example, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                Choices(DownloadFolderMode.entries, settings.folderMode, onSetFolderMode) { it.label }
            }
            SettingSection.TEMPLATE -> SettingsGroup(section.title) {
                val sampleCtx = mapOf(
                    "title" to "晴天",
                    "artist" to "周杰伦",
                    "artists" to "周杰伦",
                    "album" to "叶惠美",
                    "platform" to "QQ音乐",
                    "quality" to "FLAC",
                    "playlist" to "华语精选",
                    "track" to "3"
                )
                val previewName = NameTemplateEngine.renderFileName(
                    settings.nameTemplate,
                    sampleCtx,
                    if (settings.nameOrder == NameOrder.ARTIST_NAME) "周杰伦 - 晴天" else "晴天 - 周杰伦"
                )
                val previewDir = if (settings.pathTemplate.isBlank()) {
                    settings.folderMode.example.removePrefix("MeowMusic/").substringBeforeLast('/', "")
                } else NameTemplateEngine.renderSubdir(settings.pathTemplate, sampleCtx)
                val previewPath = if (previewDir.isNotEmpty()) "$previewDir/$previewName.flac" else "$previewName.flac"
                Text("预览 · $previewPath", style = MaterialTheme.typography.bodyMedium, color = colors.accentText)
                Text("自定义模板会优先于上方的命名和归档规则。", style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary)
                Spacer(Modifier.height(12.dp))
                Text("文件名模板", color = colors.textPrimary)
                val names = NameTemplateEngine.NAME_PRESETS
                Choices(names, names.find { it.template == settings.nameTemplate }, { onSetNameTemplate(it.template) }) { it.label }
                Text("目录模板", color = colors.textPrimary)
                val paths = NameTemplateEngine.PATH_PRESETS.filterNot { it.id == "flat" }
                Choices(paths, paths.find { it.template == settings.pathTemplate }, { onSetPathTemplate(it.template) }) { it.label }
            }
            SettingSection.STORAGE -> SettingsGroup(section.title) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "保存位置",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    MetaBadge(
                        text = if (storageStatus.usingPublicMusicDir) "公共目录 · 卸载不丢歌" else "私有目录 · 卸载会清空",
                        highlighted = storageStatus.usingPublicMusicDir
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(storageStatus.activePath, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                Spacer(Modifier.height(10.dp))
                if (!storageStatus.usingPublicMusicDir) {
                    OutlinedButton(
                        onClick = onRequestPublicStorageAccess,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Text("开启公共音乐目录（Music/MeowMusic）", color = colors.accentText)
                    }
                    Spacer(Modifier.height(8.dp))
                } else if (storageStatus.legacyFileCount > 0) {
                    OutlinedButton(
                        onClick = onMigrateLegacyTracks,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Text("迁移旧目录歌曲到公共目录（${storageStatus.legacyFileCount} 首）", color = colors.accentText)
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
            SettingSection.CACHE -> SettingsGroup(section.title) {
                SwitchRow(
                    title = "边下边播时保存歌曲",
                    subtitle = "开启后自动加入下载队列，关闭后只保留临时缓存。",
                    checked = settings.keepStreamCacheAsDownload,
                    onCheckedChange = onSetKeepStreamCache
                )
                HorizontalDivider(color = colors.hairline)
                Spacer(Modifier.height(12.dp))
                Text("试听缓存上限", style = MaterialTheme.typography.labelLarge, color = colors.textPrimary)
                val limits = listOf(100, 300, 512, 1024)
                Choices(limits, settings.previewCacheMb, onSetPreviewCacheMb) { if (it == 1024) "1 GB" else "$it MB" }
                Text("超出上限时清理旧片段，已下载歌曲不受影响。",
                    style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onClearStreamCache,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Text("清理试听缓存 · $cache")
                }
            }
            SettingSection.VERSION -> SettingsGroup("MeowMusic") {
                Text("喵喵音乐  " + BuildConfig.VERSION_NAME, style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary)
                Spacer(Modifier.height(8.dp))
                Text("用于个人学习试听与本地曲库管理，不内置任何版权音频。",
                    style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choices(options: List<T>, selected: T?, pick: (T) -> Unit, label: (T) -> String) {
    val c = LenoTheme.colors
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { option ->
            FilterChip(selected == option, onClick = { pick(option) }, label = { Text(label(option)) },
                shape = RoundedCornerShape(if (c.isTape) 4.dp else 10.dp),
                colors = FilterChipDefaults.filterChipColors(labelColor = c.textPrimary,
                    selectedContainerColor = c.accentFill, selectedLabelColor = Color.White))
        }
    }
}

@Composable
private fun UsbDiagnostics(audioPath: AudioPathSnapshot, onRefreshUsbStatus: () -> Unit, onRequestUsbPermission: () -> Unit) {
    val colors = LenoTheme.colors
    val isExclusive = audioPath.usbExclusiveReady
    val isHighPurity = isExclusive || audioPath.outputMode == AudioOutputMode.BIT_PERFECT_USB
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = when {
            isExclusive -> colors.signalSuccess.copy(alpha = 0.14f)
            audioPath.usbConnected -> colors.accentFill.copy(alpha = 0.12f)
            else -> colors.chipContainer
        },
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Usb,
                    contentDescription = null,
                    tint = if (isHighPurity) colors.signalSuccess else colors.textSecondary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.size(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (audioPath.usbConnected) {
                            "已连接：${audioPath.usbDeviceName}" +
                                if (audioPath.usbUacVersionLabel.isNotBlank()) " · ${audioPath.usbUacVersionLabel}" else ""
                        } else {
                            "未检测到 USB 小尾巴"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary
                    )
                    Text(
                        text = audioPath.outputMode.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isHighPurity) colors.signalSuccess else colors.accentText
                    )
                }
                IconButton(onClick = onRefreshUsbStatus, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.Rounded.Refresh,
                        contentDescription = "重新检测 USB 小尾巴",
                        tint = colors.textSecondary
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = audioPath.diagnosticMessage,
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary
            )
            if (audioPath.usbAsyncFeedbackLocked && audioPath.usbAsyncFeedbackHz > 0) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "异步晶振反馈锁定：${audioPath.usbAsyncFeedbackHz} Hz",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.signalSuccess
                )
            }
            if (audioPath.usbVolumeControlLabel.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "音量控制方式：${audioPath.usbVolumeControlLabel}",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary
                )
            }
            if (audioPath.usbSupportedSampleRates.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                val ratesText = audioPath.usbSupportedSampleRates.joinToString(" / ") {
                    AudioPathSnapshot.formatKhz(it)
                }
                Text(
                    text = "${if (isExclusive) "设备报告" else "系统报告"}的采样率  $ratesText",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary
                )
            }
            if (audioPath.usbNeedsPermission) {
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = onRequestUsbPermission,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accentFill),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Usb, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("申请 USB 独占权限（绕过系统 SRC）")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceUpdateSettings() {
    val updates = (LocalContext.current.applicationContext as LenoMusicApp).sourceUpdates
    val state = updates.state.collectAsStateWithLifecycle().value
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        it?.let(updates::importFile)
    }
    SettingsGroup(title = "音源接口 · " + state.label) {
        SwitchRow(
            title = "自动更新接口配置",
            subtitle = "启动时每天最多检查一次。同步 LenoMusicSources 的五个音源接口，协议变更仍需升级应用。",
            checked = state.automatic,
            onCheckedChange = updates::automatic
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = updates::checkNow, enabled = !state.busy) {
                Text(if (state.busy) "处理中…" else "同步上游")
            }
            OutlinedButton(onClick = { picker.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
                enabled = !state.busy) { Text("导入 JSON") }
            OutlinedButton(onClick = updates::restore, enabled = !state.busy) { Text("恢复内置") }
        }
        Text(state.message.ifEmpty { "导入后暂停自动更新。同步上游会替换本地配置。" },
            style = MaterialTheme.typography.bodySmall, color = LenoTheme.colors.textSecondary)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UsbCompatibility(dac: DacInfo, path: AudioPathSnapshot, select: (String, UsbProfile) -> Unit) {
    val colors = LenoTheme.colors
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("USB 兼容性", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
        if (dac.model.isNotBlank()) {
            Text("型号 ${dac.model}  ·  ${dac.version.ifBlank { "待检测" }}", color = colors.textSecondary,
                style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                UsbProfile.entries.forEach { profile ->
                    FilterChip(selected = profile == dac.profile, onClick = { select(dac.model, profile) },
                        label = { Text(profile.label) })
                }
            }
            Text(if (path.bypassEnabled) dac.profile.hint else "全局独占已关闭，开启后使用此型号的设置。",
                color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
            if (dac.formats.isNotEmpty()) {
                Text(dac.clock + "  ·  " + dac.verification, color = colors.textPrimary,
                    style = MaterialTheme.typography.bodySmall)
                Text(dac.formats.joinToString("\n"), color = colors.textSecondary,
                    style = MaterialTheme.typography.labelSmall)
            }
            if (dac.failure.isNotBlank()) {
                Text("已退出独占。点上方刷新可重新尝试。", color = colors.accentText,
                    style = MaterialTheme.typography.bodySmall)
            }
        } else {
            Text("接入小尾巴后，可为该型号保存独占策略。", color = colors.textSecondary,
                style = MaterialTheme.typography.bodySmall)
        }
        OutlinedButton(onClick = {
            val report = dac.report(path, BuildConfig.VERSION_NAME, Build.VERSION.SDK_INT)
            context.getSystemService(ClipboardManager::class.java)
                ?.setPrimaryClip(ClipData.newPlainText("USB 音频诊断", report))
            if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "已复制 USB 诊断报告", Toast.LENGTH_SHORT).show()
        }, modifier = Modifier.fillMaxWidth()) { Text("复制 USB 诊断报告") }
    }
}
