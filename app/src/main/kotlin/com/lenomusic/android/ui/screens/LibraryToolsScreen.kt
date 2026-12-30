package com.lenomusic.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Upgrade
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lenomusic.android.ui.components.MetaBadge
import com.lenomusic.android.ui.state.LibraryToolsUiState
import com.lenomusic.android.ui.theme.*
import com.lenomusic.engine.library.HealthSeverity
import com.lenomusic.engine.library.LibraryAudioItem
import com.lenomusic.engine.model.FormatUtils
import com.lenomusic.engine.playlist.MatchCandidate

/**
 * Local Library Maintenance screen ported from LenoMusic PR #41 (`library_win.leno`):
 * - Tab 0: Health Diagnostics (small/corrupted files, missing tags, low bitrate, duplicates)
 * - Tab 1: Duplicate Grouping & Safe Recycle (keeps highest quality, moves extras to `.recycle/`)
 * - Tab 2: Safe Quality Upgrade (scans non-lossless tracks for FLAC/320K & replaces via `.upgrade/`)
 */
@Composable
fun LibraryToolsScreen(
    state: LibraryToolsUiState,
    onBack: () -> Unit,
    onRescan: () -> Unit,
    onRecyclePaths: (List<String>) -> Unit,
    onCheckUpgrade: (LibraryAudioItem) -> Unit,
    onExecuteUpgrade: (LibraryAudioItem, MatchCandidate) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LenoTheme.colors
    var selectedTab by remember { mutableIntStateOf(0) }
    val report = state.report
    val tabs = listOf(
        "体检 (${report?.healthIssues?.size ?: 0})",
        "查重 (${report?.duplicateGroups?.size ?: 0})",
        "音质升级 (${report?.upgradableItems?.size ?: 0})"
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .musicCanvas(colors)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        if (colors.isClassic) ClassicBar("曲库体检与维护", onBack, trailing = {
            ClassicKey("重新扫描", onRescan, Icons.Rounded.Refresh, !state.scanning)
        }) else Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = colors.textPrimary)
            }
            Text(
                text = "曲库体检与维护",
                style = MaterialTheme.typography.headlineSmall,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onRescan, enabled = !state.scanning) {
                Icon(Icons.Rounded.Refresh, contentDescription = "重新扫描", tint = colors.accentText)
            }
        }

        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
        ) {
            tabs.forEachIndexed { idx, label ->
                SegmentedButton(
                    selected = selectedTab == idx,
                    onClick = { selectedTab = idx },
                    shape = SegmentedButtonDefaults.itemShape(idx, tabs.size),
                    label = { Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                )
            }
        }

        if (state.scanning) {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                CircularProgressIndicator(color = colors.accentText)
                Spacer(Modifier.height(12.dp))
                Text("正在扫描本地音乐库标签、音质与重复项…", color = colors.textSecondary)
            }
            return
        }

        if (report == null) return

        when (selectedTab) {
            // Tab 0: Health Diagnostics
            0 -> {
                if (report.healthIssues.isEmpty()) {
                    EmptyToolsCard("本地曲库状态良好", "共扫描 ${report.items.size} 首歌曲，未发现文件损坏、重复或低码率问题。")
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(report.healthIssues) { issue ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = colors.surfaceCard,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        MetaBadge(
                                            text = issue.severity.label,
                                            highlighted = issue.severity == HealthSeverity.SUGGEST
                                        )
                                        Text(
                                            text = issue.issue,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = colors.textPrimary
                                        )
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = issue.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = issue.detail,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.textSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Tab 1: Duplicate Grouping & Safe Recycle
            1 -> {
                val allRemovable = report.duplicateGroups.flatMap { g -> g.removableItems.map { it.path } }
                if (report.duplicateGroups.isEmpty()) {
                    EmptyToolsCard("未发现重复曲目", "已按歌名核心、版本标记、歌手相似度综合比对 ${report.items.size} 首本地歌曲。")
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item {
                            Button(
                                onClick = { onRecyclePaths(allRemovable) },
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = colors.accentFill),
                                modifier = Modifier.fillMaxWidth().height(46.dp)
                            ) {
                                Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("一键清理全部多余副本（${allRemovable.size} 个移至 .recycle）")
                            }
                        }
                        items(report.duplicateGroups, key = { it.groupId }) { group ->
                            Surface(
                                shape = RoundedCornerShape(LenoRadii.card),
                                color = colors.surfaceCard,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Text(
                                        text = "${group.items.first().title} - ${group.items.first().artist}",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    group.items.forEachIndexed { idx, item ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            MetaBadge(
                                                text = if (item.recommendedKeep) "建议保留" else "可回收",
                                                highlighted = item.recommendedKeep
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "${item.ext.uppercase()} · ${item.rank.label} · ${FormatUtils.formatSize(item.sizeBytes)}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = colors.textPrimary
                                                )
                                                Text(
                                                    text = item.path.substringAfterLast('/'),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = colors.textSecondary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            if (!item.recommendedKeep) {
                                                OutlinedButton(
                                                    onClick = { onRecyclePaths(listOf(item.path)) },
                                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                                    modifier = Modifier.height(34.dp)
                                                ) {
                                                    Text("回收", style = MaterialTheme.typography.labelSmall)
                                                }
                                            }
                                        }
                                        if (idx < group.items.lastIndex) {
                                            HorizontalDivider(color = colors.hairline)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Tab 2: Quality Upgrade
            2 -> {
                if (report.upgradableItems.isEmpty()) {
                    EmptyToolsCard("全部曲目均已达到无损或最高音质", "本地曲库无需音质升级。")
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item {
                            Text(
                                text = "安全升级流程：下载高音质到 .upgrade → 校验时长与体积 → 原文件移至 .recycle 备份 → 替换。",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textSecondary
                            )
                        }
                        items(report.upgradableItems, key = { it.path }) { item ->
                            val checking = item.path in state.checkingUpgradePaths
                            val upgrading = item.path in state.upgradingPaths
                            val cand = state.upgradeCandidates[item.path]
                            val checked = item.path in state.upgradeCandidates

                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = colors.surfaceCard,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = colors.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${item.artist} · 当前 ${item.ext.uppercase()} (${item.rank.label})",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (cand != null) {
                                            Spacer(Modifier.height(4.dp))
                                            MetaBadge(
                                                text = "可升级：${cand.track.source.displayName} ${cand.track.ext.uppercase()} ${cand.track.sizeText}",
                                                highlighted = true
                                            )
                                        } else if (checked) {
                                            Text(
                                                text = "未找到更高音质同版本音源",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.textSecondary
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    when {
                                        checking || upgrading -> CircularProgressIndicator(
                                            modifier = Modifier.size(24.dp),
                                            strokeWidth = 2.dp,
                                            color = colors.accentText
                                        )
                                        cand != null -> Button(
                                            onClick = { onExecuteUpgrade(item, cand) },
                                            shape = RoundedCornerShape(10.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = colors.accentFill),
                                            contentPadding = PaddingValues(horizontal = 12.dp),
                                            modifier = Modifier.height(38.dp)
                                        ) {
                                            Icon(Icons.Rounded.Upgrade, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("升级", style = MaterialTheme.typography.labelSmall)
                                        }
                                        else -> OutlinedButton(
                                            onClick = { onCheckUpgrade(item) },
                                            shape = RoundedCornerShape(10.dp),
                                            contentPadding = PaddingValues(horizontal = 12.dp),
                                            modifier = Modifier.height(38.dp)
                                        ) {
                                            Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("检测", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyToolsCard(title: String, subtitle: String) {
    val colors = LenoTheme.colors
    Surface(
        shape = RoundedCornerShape(LenoRadii.card),
        color = colors.surfaceCard,
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            Spacer(Modifier.height(6.dp))
            Text(text = subtitle, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
        }
    }
}
