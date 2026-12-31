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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
    modifier: Modifier = Modifier
) {
    val colors = LenoTheme.colors

    Column(
        modifier = modifier
            .fillMaxSize()
            .musicCanvas(colors)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        if (colors.usesBar) ClassicBar("设置", onBack) else Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = colors.textPrimary)
            }
            Text(
                text = "设置",
                style = MaterialTheme.typography.headlineSmall,
                color = colors.textPrimary
            )
        }

        LazyColumn(
            modifier = Modifier.align(Alignment.CenterHorizontally).widthIn(max = 760.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item("appearance") {
                AppearancePicker(settings.style, onSetStyle)
            }

            if (colors.isJade) item("jadeMotion") {
                SettingsGroup(title = "青山听雨 · 画卷动效") {
                    JadePreview()
                    SwitchRow("动态云雾", "山间薄雾随风缓缓移动", settings.jadeMist, onSetJadeMist)
                    SwitchRow("水波涟漪", "轻点水面或翻动专辑，泛起涟漪", settings.jadeRipples, onSetJadeRipples)
                    Text("省电模式或系统关闭动画时，画卷保持静止。", color = colors.textSecondary,
                        style = MaterialTheme.typography.labelMedium)
                }
            }

            item("transitions") {
                SettingsGroup(title = "连续播放") {
                    Text("淡入淡出", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                    val seconds = listOf(0, 1, 2, 3, 5)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        seconds.forEachIndexed { index, value ->
                            SegmentedButton(
                                selected = settings.fadeSeconds == value,
                                onClick = { onSetFade(value) },
                                shape = SegmentedButtonDefaults.itemShape(index, seconds.size),
                                icon = {},
                                label = { Text(if (value == 0) "关闭" else "$value 秒", style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                    val direct = audioPath.bypassFades
                    Text(
                        when {
                            direct -> "当前输出保留原始音量，暂不应用淡入淡出。"
                            settings.fadeSeconds == 0 -> "本地歌曲自动预缓冲。听现场专辑时可保持关闭，保留曲目间的自然衔接。"
                            else -> "每首歌开头渐强、结尾渐弱。USB 直通和固定数字音量时自动停用。"
                        },
                        style = MaterialTheme.typography.bodySmall, color = colors.textSecondary
                    )
                    Spacer(Modifier.height(12.dp))
                    HorizontalDivider(color = colors.hairline)
                    SwitchRow(
                        title = "提前缓冲在线歌曲",
                        subtitle = "在当前歌曲最后 20 秒加载下一首，可能额外使用移动数据。",
                        checked = settings.prebufferOnline,
                        onCheckedChange = onSetPrebuffer
                    )
                }
            }

            // Section 0: Hi-Res USB Exclusive DAC & 64-bit DSP (Scheme B)
            item {
                SettingsGroup(title = "USB 独占直通与 64-bit DSP（Hi-Res）") {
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

                    Spacer(Modifier.height(10.dp))
                    UsbCompatibility(dac, audioPath, onUsbProfile)
                    Spacer(Modifier.height(10.dp))

                    OutlinedButton(
                        onClick = onOpenDspStudio,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.Equalizer, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(
                            text = if (audioPath.dspActive) {
                                "进入 64-bit DSP 调音台（PEQ / 卷积生效中）"
                            } else {
                                "进入 64-bit DSP 调音台（PEQ / 脉冲卷积 / 硬旁路）"
                            }
                        )
                    }

                    Spacer(Modifier.height(8.dp))

                    SwitchRow(
                        title = "USB 独占直通（UAC 1.0 / 2.0）",
                        subtitle = "输出规格取决于设备和音源。来电时暂停音乐并释放 USB 独占，通话耳机和麦克风由系统选择。挂断后点播放继续。",
                        checked = settings.usbDirectBypass,
                        onCheckedChange = onSetUsbDirectBypass
                    )
                    HorizontalDivider(color = colors.hairline)

                    SwitchRow(
                        title = "固定 100% 数字满幅输出",
                        subtitle = "适配艾巴索马卡龙等自带 100 级硬件音量的小尾巴，避免软件衰减损失位深（请通过小尾巴实体键调音量）",
                        checked = settings.fixedDigitalVolume,
                        onCheckedChange = onSetFixedDigitalVolume
                    )
                    HorizontalDivider(color = colors.hairline)

                    SwitchRow(
                        title = "分设备音量记忆（插拔小尾巴自动恢复）",
                        subtitle = "按设备名独立记住马卡龙 / 蓝牙 / 扬声器音量；首次接入陌生小尾巴自动限制至 25% 防炸耳",
                        checked = settings.rememberDeviceVolume,
                        onCheckedChange = onSetRememberDeviceVolume
                    )

                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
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
            }

            // Section 1: Search Sources & Limit
            item {
                SettingsGroup(title = "多源搜索") {
                    Text(
                        text = "默认启用音源（勾选即参与并发搜索）",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary
                    )
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SourceId.entries.forEach { src ->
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
                        subtitle = "合并来自不同平台的同一首歌曲，自动保留最高音质（保留 Live/伴奏 等不同版本，可在详情中查看其他音源）",
                        checked = settings.dedupeSearchResults,
                        onCheckedChange = onSetDedupeSearch
                    )
                }
            }

            // Section 2: Download Engine & Tagging
            item {
                SettingsGroup(title = "下载与元数据") {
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
                    Spacer(Modifier.height(12.dp))

                    Text("本地文件命名顺序", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary)
                    Spacer(Modifier.height(8.dp))
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        NameOrder.entries.forEachIndexed { idx, order ->
                            SegmentedButton(
                                selected = settings.nameOrder == order,
                                onClick = { onSetNameOrder(order) },
                                shape = SegmentedButtonDefaults.itemShape(idx, NameOrder.entries.size),
                                label = { Text(order.label, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    HorizontalDivider(color = colors.hairline)
                    Spacer(Modifier.height(12.dp))

                    Text("分类整理下载归档目录", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary)
                    Spacer(Modifier.height(4.dp))
                    Text(settings.folderMode.example, style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        DownloadFolderMode.entries.forEach { mode ->
                            val selected = settings.folderMode == mode
                            FilterChip(
                                selected = selected,
                                onClick = { onSetFolderMode(mode) },
                                leadingIcon = if (selected) {
                                    { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                } else null,
                                label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    HorizontalDivider(color = colors.hairline)
                    Spacer(Modifier.height(12.dp))

                    Text("同名文件冲突策略", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary)
                    Spacer(Modifier.height(8.dp))
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        FileConflictPolicy.entries.forEachIndexed { idx, policy ->
                            SegmentedButton(
                                selected = settings.conflictPolicy == policy,
                                onClick = { onSetConflictPolicy(policy) },
                                shape = SegmentedButtonDefaults.itemShape(idx, FileConflictPolicy.entries.size),
                                label = { Text(policy.label, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    HorizontalDivider(color = colors.hairline)
                    Spacer(Modifier.height(12.dp))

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
                    val previewDir = NameTemplateEngine.renderSubdir(settings.pathTemplate, sampleCtx)
                    val previewPath = if (previewDir.isNotEmpty()) "$previewDir/$previewName.flac" else "$previewName.flac"

                    Text("文件名与目录模板（LenoMusic PR #41）", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary)
                    Spacer(Modifier.height(4.dp))
                    Text("预览：$previewPath", style = MaterialTheme.typography.labelSmall, color = colors.accentText)
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        NameTemplateEngine.NAME_PRESETS.forEach { preset ->
                            val selected = settings.nameTemplate == preset.template
                            FilterChip(
                                selected = selected,
                                onClick = { onSetNameTemplate(preset.template) },
                                leadingIcon = if (selected) {
                                    { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                } else null,
                                label = { Text(preset.label, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        NameTemplateEngine.PATH_PRESETS.forEach { preset ->
                            val selected = settings.pathTemplate == preset.template &&
                                (preset.id != "flat" || settings.pathTemplate.isEmpty())
                            if (preset.id != "flat") {
                                FilterChip(
                                    selected = selected,
                                    onClick = { onSetPathTemplate(preset.template) },
                                    leadingIcon = if (selected) {
                                        { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                    } else null,
                                    label = { Text("目录:${preset.label}", style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    HorizontalDivider(color = colors.hairline)

                    SwitchRow(
                        title = "下载前智能去重（精确 ID + 歌名相似度）",
                        subtitle = "已存在于本地曲库的同版本歌曲自动跳过，避免重复下载",
                        checked = settings.dedupeBeforeDownload,
                        onCheckedChange = onSetDedupeBeforeDownload
                    )
                    HorizontalDivider(color = colors.hairline)

                    SwitchRow(
                        title = "同时下载歌词（.lrc + 逐字 .lrcx）",
                        subtitle = "保留兼容其他播放器的纯净 .lrc，并保存逐字时间旁车",
                        checked = settings.downloadLyricByDefault,
                        onCheckedChange = onSetDownloadLyric
                    )
                    HorizontalDivider(color = colors.hairline)

                    SwitchRow(
                        title = "保存同名专辑封面（.jpg）",
                        subtitle = "下载完成后在同目录额外保存 500px 封面图片",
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
            }

            // Section 3: Playback & Lyrics
            item {
                SettingsGroup(title = "播放与歌词") {
                    Text("默认歌词显示模式", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary)
                    Spacer(Modifier.height(8.dp))
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        LyricMode.entries.forEachIndexed { idx, mode ->
                            SegmentedButton(
                                selected = settings.lyricMode == mode,
                                onClick = { onSetLyricMode(mode) },
                                shape = SegmentedButtonDefaults.itemShape(idx, LyricMode.entries.size),
                                label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    HorizontalDivider(color = colors.hairline)

                    SwitchRow(
                        title = "边下边播自动保留到已下载曲库",
                        subtitle = "开启后自动加入下载队列，优先复用已缓存的开头片段。关闭后只保留临时缓存。",
                        checked = settings.keepStreamCacheAsDownload,
                        onCheckedChange = onSetKeepStreamCache
                    )
                }
            }

            // Section 4: Storage & About
            item {
                SettingsGroup(title = "存储与外观") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "下载落盘目录",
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
                            modifier = Modifier.fillMaxWidth().height(44.dp)
                        ) {
                            Text("开启公共音乐目录（Music/MeowMusic）", color = colors.accentText)
                        }
                        Spacer(Modifier.height(8.dp))
                    } else if (storageStatus.legacyFileCount > 0) {
                        OutlinedButton(
                            onClick = onMigrateLegacyTracks,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth().height(44.dp)
                        ) {
                            Text("迁移旧目录歌曲到公共目录（${storageStatus.legacyFileCount} 首）", color = colors.accentText)
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    Text("试听缓存上限", style = MaterialTheme.typography.labelLarge, color = colors.textPrimary)
                    val limits = listOf(100, 300, 512, 1024)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        limits.forEachIndexed { index, mb ->
                            SegmentedButton(
                                selected = settings.previewCacheMb == mb,
                                onClick = { onSetPreviewCacheMb(mb) },
                                shape = SegmentedButtonDefaults.itemShape(index, limits.size),
                                icon = {},
                                label = { Text(if (mb == 1024) "1 GB" else "$mb MB", style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                    Text("超过上限时优先清理最久没听的片段，不影响已下载的歌曲。",
                        style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = onClearStreamCache,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().height(44.dp)
                    ) {
                        Text("清理试听缓存 · " + com.lenomusic.engine.model.FormatUtils.formatSize(previewCacheBytes).ifBlank { "0 B" })
                    }
                    Spacer(Modifier.height(12.dp))
                    HorizontalDivider(color = colors.hairline)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "MeowMusic（喵喵音乐）支持现代简约与经典拟物两种风格。本应用仅用于个人学习试听与本地曲库管理，不内置任何版权音频。",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary
                    )
                }
                Spacer(Modifier.height(32.dp))
            }
        }
    }
}

@Composable
private fun SettingsGroup(
    title: String,
    content: @Composable () -> Unit
) {
    val colors = LenoTheme.colors
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = colors.textSecondary,
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)
        )
        Surface(
            shape = RoundedCornerShape(if (colors.isClassic) 11.dp else LenoRadii.card),
            color = colors.surfaceCard,
            modifier = Modifier.fillMaxWidth().musicGroup(colors)
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                content()
            }
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = LenoTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary)
            Spacer(Modifier.height(2.dp))
            Text(text = subtitle, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
        }
        if (colors.isClassic) ClassicSwitch(checked, title, onCheckedChange) else Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = colors.surfaceCard, checkedTrackColor = colors.signalSuccess)
        )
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
