package com.lenomusic.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lenomusic.android.ui.components.MetaBadge
import com.lenomusic.android.ui.state.PlaylistImportUiState
import com.lenomusic.android.ui.theme.*
import com.lenomusic.engine.dedupe.DedupeHit
import com.lenomusic.engine.matching.MatchTier
import com.lenomusic.engine.playlist.ImportMatchState
import com.lenomusic.engine.playlist.MatchedImportRow

/**
 * Batch Playlist Import screen ported from LenoMusic PR #41 (`import_win.leno`):
 * Supports Netease / QQ Music / Kugou public playlist URLs (including share text & short links)
 * as well as CSV / M3U / M3U8 / TXT track lists with multi-source scoring, dedupe markers,
 * candidate source switching, and one-tap batch download.
 */
@Composable
fun PlaylistImportScreen(
    state: PlaylistImportUiState,
    onBack: () -> Unit,
    onInputChange: (String) -> Unit,
    onStartImport: () -> Unit,
    onStopMatching: () -> Unit,
    onToggleChecked: (Int) -> Unit,
    onCycleCandidate: (Int) -> Unit,
    onSelectAll: (Boolean) -> Unit,
    onDownloadChecked: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LenoTheme.colors
    val checkedCount = state.rows.count { it.checked && it.selectedCandidate != null }
    val matchedCount = state.rows.count { it.candidates.isNotEmpty() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .musicCanvas(colors)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Top App Bar
        if (colors.isClassic) {
            ClassicBar("导入歌单", onBack, trailing = {
                if (state.rows.isNotEmpty()) ClassicKey(
                    if (checkedCount < matchedCount) "全选" else "全不选",
                    { onSelectAll(checkedCount < matchedCount) }
                )
            })
            if (state.playlistName.isNotBlank()) {
                Text(state.playlistName, style = MaterialTheme.typography.labelLarge, color = colors.accentText,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 16.dp))
            }
        } else Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = colors.textPrimary)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "批量导入歌单",
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.textPrimary
                )
                if (state.playlistName.isNotBlank()) {
                    Text(
                        text = "歌单：${state.playlistName}",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.accentText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (state.rows.isNotEmpty()) {
                TextButton(
                    onClick = { onSelectAll(checkedCount < matchedCount) }
                ) {
                    Text(
                        text = if (checkedCount < matchedCount) "全选" else "全不选",
                        color = colors.accentText
                    )
                }
            }
        }

        // Input Card
        Surface(
            shape = RoundedCornerShape(LenoRadii.card),
            color = colors.surfaceCard,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = "粘贴公开歌单链接（网易云 / QQ / 酷狗）或 CSV / M3U / TXT 曲目清单",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textPrimary
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = state.inputText,
                    onValueChange = onInputChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (state.rows.isNotEmpty()) 68.dp else 104.dp),
                    placeholder = {
                        Text(
                            "示例：\nhttps://music.163.com/#/playlist?id=...\n或每行一首：晴天 - 周杰伦",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )
                    },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.textPrimary),
                    shape = RoundedCornerShape(12.dp)
                )
                if (state.errorMessage.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = state.errorMessage,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.signalDanger
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (state.matching || state.parsing) {
                        OutlinedButton(
                            onClick = onStopMatching,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f).height(44.dp)
                        ) {
                            Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("停止匹配")
                        }
                    } else {
                        Button(
                            onClick = onStartImport,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = colors.accentFill),
                            modifier = Modifier.weight(1f).height(44.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("解析并多源匹配")
                        }
                    }
                }
            }
        }

        // Progress Indicator
        if (state.parsing || state.matching) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                val frac = if (state.totalCount > 0) {
                    (state.doneCount.toFloat() / state.totalCount.toFloat()).coerceIn(0f, 1f)
                } else 0f
                if (state.parsing || state.totalCount == 0) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = colors.accentText
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { frac },
                        modifier = Modifier.fillMaxWidth(),
                        color = colors.accentText
                    )
                }
                Spacer(Modifier.height(4.dp))
                val statusText = if (state.parsing) {
                    "正在拉取并解析歌单曲目…"
                } else {
                    "并发匹配中 ${state.doneCount}/${state.totalCount}：${state.currentTitle}" +
                        if (state.currentSourceLabel.isNotBlank()) "（${state.currentSourceLabel}）" else ""
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Pinned Summary Bar (never gets clipped by LazyColumn scroll edge)
        if (state.rows.isNotEmpty()) {
            val highCnt = state.rows.count { it.matchState == ImportMatchState.DONE && it.tier == MatchTier.HIGH }
            val dupCnt = state.rows.count { it.dedupeHit != DedupeHit.NONE }
            Text(
                text = "共 ${state.rows.size} 首 · 高置信 $highCnt · 已下载去重 $dupCnt · 已勾选 $checkedCount",
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }

        // Results List
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(state.rows, key = { idx, r -> "${idx}_${r.item.title}_${r.item.artist}" }) { idx, row ->
                ImportMatchRowCard(
                    row = row,
                    onToggle = { onToggleChecked(idx) },
                    onCycleSource = { onCycleCandidate(idx) }
                )
            }
        }

        // Bottom Download Action Bar
        if (state.rows.isNotEmpty()) {
            HorizontalDivider(color = colors.hairline)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceCard)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onDownloadChecked,
                    enabled = checkedCount > 0,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accentFill),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("批量下载已勾选曲目（$checkedCount 首）")
                }
            }
        }
    }
}

@Composable
private fun ImportMatchRowCard(
    row: MatchedImportRow,
    onToggle: () -> Unit,
    onCycleSource: () -> Unit
) {
    val colors = LenoTheme.colors
    val cand = row.selectedCandidate

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = colors.surfaceCard,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = cand != null, onClick = onToggle)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = row.checked,
                onCheckedChange = { if (cand != null) onToggle() },
                enabled = cand != null
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = row.item.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (row.item.artist.isNotBlank()) {
                    Text(
                        text = row.item.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    when (row.matchState) {
                        ImportMatchState.PENDING -> {
                            MetaBadge(text = "等待匹配", highlighted = false)
                        }
                        ImportMatchState.MATCHING -> {
                            MetaBadge(text = "匹配中…", highlighted = true)
                        }
                        ImportMatchState.DONE -> {
                            val tierHighlighted = row.tier == MatchTier.HIGH
                            val scoreLabel = if (row.topScore >= 0) "${row.tier.label} ${row.topScore}%" else row.tier.label
                            MetaBadge(text = scoreLabel, highlighted = tierHighlighted)
                        }
                    }
                    if (cand != null) {
                        MetaBadge(
                            text = "${cand.track.source.displayName} · ${cand.track.ext.uppercase().ifBlank { "MP3" }}",
                            highlighted = cand.track.isLossless
                        )
                    }
                    if (row.dedupeHit != DedupeHit.NONE) {
                        MetaBadge(text = row.dedupeHit.label, highlighted = false)
                    }
                }
                if (cand != null && (cand.track.name != row.item.title || cand.track.artist != row.item.artist)) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "匹配：${cand.track.name} - ${cand.track.artist}",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (row.candidates.size > 1) {
                IconButton(onClick = onCycleSource) {
                    Icon(
                        imageVector = Icons.Rounded.SwapHoriz,
                        contentDescription = "切换音源候选",
                        tint = colors.accentText
                    )
                }
            }
        }
    }
}
