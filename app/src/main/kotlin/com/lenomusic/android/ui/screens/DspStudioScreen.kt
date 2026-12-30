package com.lenomusic.android.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lenomusic.android.dsp.DspStoreSnapshot
import com.lenomusic.android.dsp.PeqBand
import com.lenomusic.android.dsp.PeqFilterType
import com.lenomusic.android.dsp.SavedImpulseItem
import com.lenomusic.android.dsp.SavedPeqPreset
import com.lenomusic.android.playback.AudioPathSnapshot
import com.lenomusic.android.ui.theme.*
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DspStudioScreen(
    dspStore: DspStoreSnapshot,
    audioPath: AudioPathSnapshot,
    onBack: () -> Unit,
    onSetBitPerfectBypass: (Boolean) -> Unit,
    onSetPeqEnabled: (Boolean) -> Unit,
    onSetAutoPreamp: (Boolean) -> Unit,
    onSetManualPreampDb: (Double) -> Unit,
    onSetTpdfDither: (Boolean) -> Unit,
    onUpdatePeqBand: (Int, PeqBand) -> Unit,
    onAddPeqBand: () -> Unit,
    onResetPeqFlat: () -> Unit,
    onApplyPeqPreset: (SavedPeqPreset) -> Unit,
    onTogglePeqFavorite: (SavedPeqPreset) -> Unit,
    onDeletePeqPreset: (String) -> Unit,
    onImportAutoEqTxt: (Uri) -> Unit,
    onExportAutoEqTxt: (Uri) -> Unit,
    onSetConvolverEnabled: (Boolean) -> Unit,
    onSetConvolverWetMix: (Double) -> Unit,
    onSelectImpulse: (SavedImpulseItem) -> Unit,
    onToggleImpulseFavorite: (String) -> Unit,
    onDeleteImpulse: (String) -> Unit,
    onImportImpulseFile: (Uri) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LenoTheme.colors
    val cfg = dspStore.settings
    var expandedBandIndex by remember { mutableStateOf<Int?>(null) }

    val importAutoEqLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) onImportAutoEqTxt(uri) }

    val exportAutoEqLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri -> if (uri != null) onExportAutoEqTxt(uri) }

    val importIrLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) onImportImpulseFile(uri) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .musicCanvas(colors)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Top Header
        if (colors.isClassic) {
            ClassicBar("64-bit DSP 调音台", onBack)
            Text(
                if (audioPath.usbExclusiveReady) "USB 独占直通就绪 · " + audioPath.usbDeviceName
                else "请先在设置中授权 USB 独占权限以启用 DSP",
                style = MaterialTheme.typography.labelMedium, color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp)
            )
        } else Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "返回",
                    tint = colors.textPrimary
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "64-bit DSP 调音台",
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.textPrimary
                )
                Text(
                    text = if (audioPath.usbExclusiveReady) {
                        "USB 独占直通就绪 · ${audioPath.usbDeviceName} (${audioPath.usbUacVersionLabel})"
                    } else {
                        "需先在设置中授权 USB 独占权限，64-bit DSP 将在 C++ 音频管线实时生效"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (audioPath.usbExclusiveReady) colors.signalSuccess else colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Section 0: Bit-Perfect Bypass & TPDF Dither
            item {
                DspSectionCard(title = "源码直通与安全保护") {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (cfg.bitPerfectBypass) {
                            colors.signalSuccess.copy(alpha = 0.14f)
                        } else {
                            colors.accentFill.copy(alpha = 0.12f)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "纯源码直通（Bit-Perfect 物理硬旁路）",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.textPrimary
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = if (cfg.bitPerfectBypass) {
                                        "已开启：解码后原生整型 PCM 直接写入 4 MiB 环形缓冲，严禁任何浮点转换或限幅"
                                    } else {
                                        "已关闭：允许下方 64-bit PEQ 与脉冲卷积器介入（仍保持原生采样率零 SRC 直出）"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textSecondary
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Switch(
                                checked = cfg.bitPerfectBypass,
                                onCheckedChange = onSetBitPerfectBypass,
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = colors.signalSuccess
                                )
                            )
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    DspSwitchRow(
                        title = "TPDF 抖动（1-LSB 三角概率抖动）",
                        subtitle = "仅 DSP 生效时在 64-bit 浮点转整型 USB 槽位前启用，消除量化谐波失真",
                        checked = cfg.tpdfDitherEnabled,
                        onCheckedChange = onSetTpdfDither
                    )
                }
            }

            // Section 1: Module A - 64-bit PEQ Overview, Preamp & Presets
            item {
                DspSectionCard(title = "模块 A · 64-bit 双精度 PEQ 参数均衡（TDF-II）") {
                    DspSwitchRow(
                        title = "启用参数均衡器（最多 16 段）",
                        subtitle = "RBJ Audio EQ 双二阶 64-bit 浮点级联滤波，实时生效无爆音",
                        checked = cfg.peqEnabled,
                        onCheckedChange = onSetPeqEnabled
                    )

                    HorizontalDivider(color = colors.hairline)

                    DspSwitchRow(
                        title = "自动防削波前级衰减（Auto Preamp）",
                        subtitle = String.format(
                            Locale.US,
                            "自动扫描频响峰值避免数字削波 · 当前自动 %.1f dB（总前级 %.1f dB）",
                            audioPath.dspAutoPreampDb,
                            audioPath.dspTotalPreampDb
                        ),
                        checked = cfg.peqAutoPreamp,
                        onCheckedChange = onSetAutoPreamp
                    )

                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "手动前级增益（Preamp）",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textPrimary
                        )
                        Text(
                            text = String.format(Locale.US, "%+.1f dB", cfg.peqManualPreampDb),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.accentText
                        )
                    }
                    Slider(
                        value = cfg.peqManualPreampDb.toFloat(),
                        onValueChange = { onSetManualPreampDb((it * 2f).roundToInt() / 2.0) },
                        valueRange = -18f..6f,
                        colors = SliderDefaults.colors(
                            thumbColor = colors.accentFill,
                            activeTrackColor = colors.accentFill
                        )
                    )

                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { importAutoEqLauncher.launch(arrayOf("text/plain", "*/*")) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("导入 AutoEq", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = { exportAutoEqLauncher.launch("MeowMusic_PEQ.txt") },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("导出 .txt", style = MaterialTheme.typography.labelMedium)
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    HorizontalDivider(color = colors.hairline)
                    Spacer(Modifier.height(10.dp))

                    Text(
                        text = "预设方案库（支持星标置顶）",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textSecondary
                    )
                    Spacer(Modifier.height(6.dp))

                    dspStore.peqPresets.forEach { preset ->
                        val isActive = preset.id == cfg.activePeqPresetId
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isActive) {
                                colors.accentFill.copy(alpha = 0.14f)
                            } else {
                                colors.chipContainer
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp)
                                .clickable { onApplyPeqPreset(preset) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = preset.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = if (isActive) colors.accentText else colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${preset.bands.count { it.enabled }}/${preset.bands.size} 段启用 · Preamp ${String.format(Locale.US, "%+.1f dB", preset.manualPreampDb)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textSecondary
                                    )
                                }
                                IconButton(
                                    onClick = { onTogglePeqFavorite(preset) },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = if (preset.isFavorite) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                                        contentDescription = "收藏预设",
                                        tint = if (preset.isFavorite) Color(0xFFFFD60A) else colors.textSecondary
                                    )
                                }
                                if (!preset.isBuiltIn) {
                                    IconButton(
                                        onClick = { onDeletePeqPreset(preset.id) },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = "删除预设",
                                            tint = colors.textSecondary
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "频段微调（${cfg.peqBands.size}/16 段，点击展开）",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.textSecondary
                        )
                        Row {
                            if (cfg.peqBands.size < 16) {
                                TextButton(onClick = onAddPeqBand) {
                                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text("加段", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            TextButton(onClick = onResetPeqFlat) {
                                Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text("拉平", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }

            // Individual PEQ Bands (expandable rows)
            itemsIndexed(cfg.peqBands) { idx, band ->
                val expanded = expandedBandIndex == idx
                Surface(
                    shape = RoundedCornerShape(LenoRadii.card),
                    color = colors.surfaceCard,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { expandedBandIndex = if (expanded) null else idx },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Band ${idx + 1} · ${band.type.label} · ${formatFreqHz(band.freqHz)}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (band.enabled) colors.textPrimary else colors.textSecondary
                                )
                                Text(
                                    text = String.format(Locale.US, "Gain %+.1f dB · Q %.2f", band.gainDb, band.q),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (band.enabled) colors.accentText else colors.textSecondary
                                )
                            }
                            Switch(
                                checked = band.enabled,
                                onCheckedChange = { onUpdatePeqBand(idx, band.copy(enabled = it)) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = colors.accentFill
                                )
                            )
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = null,
                                tint = colors.textSecondary
                            )
                        }

                        if (expanded) {
                            Spacer(Modifier.height(8.dp))
                            HorizontalDivider(color = colors.hairline)
                            Spacer(Modifier.height(8.dp))

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                PeqFilterType.entries.forEach { ft ->
                                    FilterChip(
                                        selected = band.type == ft,
                                        onClick = { onUpdatePeqBand(idx, band.copy(type = ft)) },
                                        label = { Text(ft.label, style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }

                            Spacer(Modifier.height(6.dp))
                            // Logarithmic frequency slider: 20 Hz .. 20000 Hz
                            val minLog = ln(20.0)
                            val maxLog = ln(20000.0)
                            val freqNorm = ((ln(band.freqHz.coerceIn(20.0, 20000.0)) - minLog) / (maxLog - minLog)).toFloat()
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("中心频率", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                                Text(formatFreqHz(band.freqHz), style = MaterialTheme.typography.labelMedium, color = colors.accentText)
                            }
                            Slider(
                                value = freqNorm.coerceIn(0f, 1f),
                                onValueChange = { norm ->
                                    val hz = 20.0 * (1000.0).pow(norm.toDouble())
                                    val rounded = if (hz < 200.0) hz.roundToInt().toDouble() else ((hz / 10.0).roundToInt() * 10.0)
                                    onUpdatePeqBand(idx, band.copy(freqHz = rounded.coerceIn(20.0, 20000.0)))
                                },
                                valueRange = 0f..1f,
                                colors = SliderDefaults.colors(thumbColor = colors.accentFill, activeTrackColor = colors.accentFill)
                            )

                            if (band.type != PeqFilterType.LOW_PASS && band.type != PeqFilterType.HIGH_PASS) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("增益 Gain", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                                    Text(String.format(Locale.US, "%+.1f dB", band.gainDb), style = MaterialTheme.typography.labelMedium, color = colors.accentText)
                                }
                                Slider(
                                    value = band.gainDb.toFloat(),
                                    onValueChange = { onUpdatePeqBand(idx, band.copy(gainDb = (it * 2f).roundToInt() / 2.0)) },
                                    valueRange = -15f..15f,
                                    colors = SliderDefaults.colors(thumbColor = colors.accentFill, activeTrackColor = colors.accentFill)
                                )
                            }

                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("品质因数 Q", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                                Text(String.format(Locale.US, "%.2f", band.q), style = MaterialTheme.typography.labelMedium, color = colors.accentText)
                            }
                            Slider(
                                value = band.q.toFloat().coerceIn(0.2f, 10f),
                                onValueChange = { onUpdatePeqBand(idx, band.copy(q = (it * 20f).roundToInt() / 20.0)) },
                                valueRange = 0.2f..10f,
                                colors = SliderDefaults.colors(thumbColor = colors.accentFill, activeTrackColor = colors.accentFill)
                            )
                        }
                    }
                }
            }

            // Section 2: Module B - Partitioned FFT Impulse Convolver
            item {
                DspSectionCard(title = "模块 B · 分区 FFT 脉冲卷积器（.irs / .wav）") {
                    DspSwitchRow(
                        title = "启用脉冲卷积器",
                        subtitle = "支持 Viper4Android .irs 及标准 WAV 脉冲，切歌时自动将脉冲重采样对齐至当前母带采样率",
                        checked = cfg.convolverEnabled,
                        onCheckedChange = onSetConvolverEnabled
                    )

                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("干湿混合比（Wet Mix）", style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
                        Text("${(cfg.convolverWetMix * 100.0).roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = colors.accentText)
                    }
                    Slider(
                        value = (cfg.convolverWetMix * 100.0).toFloat(),
                        onValueChange = { onSetConvolverWetMix(it.roundToInt() / 100.0) },
                        valueRange = 0f..100f,
                        colors = SliderDefaults.colors(thumbColor = colors.accentFill, activeTrackColor = colors.accentFill)
                    )

                    if (audioPath.dspActiveIrName.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = colors.chipContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "当前激活：${audioPath.dspActiveIrName}\n脉冲对齐：${AudioPathSnapshot.formatKhz(audioPath.dspIrOriginalRateHz)} → ${AudioPathSnapshot.formatKhz(audioPath.dspIrAlignedRateHz)}（${audioPath.dspIrChannels}ch）",
                                modifier = Modifier.padding(10.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                    }

                    OutlinedButton(
                        onClick = { importIrLauncher.launch(arrayOf("*/*")) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("导入本地脉冲文件（.irs / .wav）")
                    }

                    if (dspStore.impulses.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        HorizontalDivider(color = colors.hairline)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "脉冲文件库（${dspStore.impulses.size}）",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.textSecondary
                        )
                        Spacer(Modifier.height(6.dp))

                        dspStore.impulses.forEach { ir ->
                            val isActive = ir.id == cfg.activeImpulseId
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (isActive) {
                                    colors.accentFill.copy(alpha = 0.14f)
                                } else {
                                    colors.chipContainer
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp)
                                    .clickable { onSelectImpulse(ir) }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = ir.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = if (isActive) colors.accentText else colors.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${AudioPathSnapshot.formatKhz(ir.originalSampleRateHz)} · ${ir.bitsPerSample}-bit · ${ir.channelLayoutLabel}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textSecondary
                                        )
                                    }
                                    IconButton(
                                        onClick = { onToggleImpulseFavorite(ir.id) },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (ir.isFavorite) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                                            contentDescription = "收藏脉冲",
                                            tint = if (ir.isFavorite) Color(0xFFFFD60A) else colors.textSecondary
                                        )
                                    }
                                    IconButton(
                                        onClick = { onDeleteImpulse(ir.id) },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = "删除脉冲",
                                            tint = colors.textSecondary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(28.dp)) }
        }
    }
}

private fun formatFreqHz(hz: Double): String = when {
    hz >= 1000.0 -> {
        val khz = hz / 1000.0
        if (khz % 1.0 == 0.0) "${khz.toInt()} kHz" else String.format(Locale.US, "%.1f kHz", khz)
    }
    else -> "${hz.roundToInt()} Hz"
}

@Composable
private fun DspSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    val colors = LenoTheme.colors
    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = colors.textSecondary,
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)
        )
        Surface(
            shape = RoundedCornerShape(LenoRadii.card),
            color = colors.surfaceCard,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                content()
            }
        }
    }
}

@Composable
private fun DspSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = LenoTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary)
            Spacer(Modifier.height(2.dp))
            Text(text = subtitle, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = colors.accentFill
            )
        )
    }
}
