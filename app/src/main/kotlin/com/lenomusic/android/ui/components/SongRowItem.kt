package com.lenomusic.android.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.lenomusic.android.ui.theme.LenoRadii
import com.lenomusic.android.ui.theme.LenoTheme
import com.lenomusic.android.ui.theme.musicCover
import com.lenomusic.engine.model.ProbeState
import com.lenomusic.engine.model.SongTrack

/**
 * Unified track row designed for Dynamic Type survival (stacks metadata cleanly at 200% font scale),
 * 48dp touch targets, color + icon status redundancy (never color alone).
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun SongRowItem(
    track: SongTrack,
    isPlayingCurrent: Boolean,
    isDownloaded: Boolean,
    showSourceBadge: Boolean = true,
    mergedAlternateCount: Int = 0,
    multiSelectMode: Boolean = false,
    isSelected: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onDownloadClick: (() -> Unit)? = null,
    onMoreClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    titlePrefix: String = ""
) {
    val colors = LenoTheme.colors
    val rowModifier = modifier
        .fillMaxWidth()
        .combinedClickable(
            onClick = onClick,
            onLongClick = onLongClick
        )
        .padding(horizontal = 16.dp, vertical = 10.dp)

    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (multiSelectMode) {
            Checkbox(
                checked = isSelected,
                onCheckedChange = { onClick() },
                colors = CheckboxDefaults.colors(checkedColor = colors.accentFill),
                modifier = Modifier.padding(end = 4.dp)
            )
        }

        // 48dp album art with 8dp radius
        Box(
            modifier = Modifier
                .size(48.dp)
                .musicCover(colors)
                .clip(RoundedCornerShape(if (colors.isClassic) 2.dp else LenoRadii.rowArt))
                .background(colors.chipContainer),
            contentAlignment = Alignment.Center
        ) {
            if (track.coverUrl.isNotBlank()) {
                AsyncImage(
                    model = track.coverUrl,
                    contentDescription = "${track.name} 封面",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(48.dp)
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(22.dp)
                )
            }
            if (isPlayingCurrent) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(colors.surfaceCanvas.copy(alpha = 0.65f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = "正在播放",
                        tint = colors.accentText,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = (if (titlePrefix.isBlank()) "" else "$titlePrefix  ") + track.name.ifBlank { "未知歌曲" },
                style = MaterialTheme.typography.titleMedium,
                color = if (isPlayingCurrent) colors.accentText else colors.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(Modifier.height(2.dp))

            val artistAlbum = listOf(track.artist, track.album).filter { it.isNotBlank() }.joinToString(" · ")
            Text(
                text = artistAlbum.ifBlank { "未知歌手" },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(Modifier.height(4.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (track.ext.isNotBlank()) {
                    MetaBadge(
                        text = track.ext.uppercase(),
                        highlighted = track.isLossless
                    )
                }
                if (track.sizeText.isNotBlank()) {
                    Text(
                        text = track.sizeText,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary
                    )
                }
                if (showSourceBadge) {
                    Text(
                        text = "· ${track.source.displayName}",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary
                    )
                    if (mergedAlternateCount > 0) {
                        MetaBadge(
                            text = "+${mergedAlternateCount}源",
                            highlighted = false
                        )
                    }
                }
                if (track.durationSec > 0) {
                    Text(
                        text = "· ${track.durationText}",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary
                    )
                }
                if (isDownloaded) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "已离线下载",
                            tint = colors.signalSuccess,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(2.dp))
                        Text(
                            text = "已离线",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.signalSuccess
                        )
                    }
                }
                if (track.probeState == ProbeState.PROBING) {
                    Text(
                        text = "探测直链中…",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary
                    )
                } else if (track.probeState == ProbeState.NO_LINK || track.probeState == ProbeState.TRIAL_ONLY) {
                    Text(
                        text = if (track.probeState == ProbeState.TRIAL_ONLY) "仅试听" else "无可用直链",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.signalDanger
                    )
                }
            }
        }

        if (!multiSelectMode) {
            if (track.probeState == ProbeState.PROBING) {
                Box(
                    modifier = Modifier.size(48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = colors.textSecondary
                    )
                }
            } else if (onDownloadClick != null && !isDownloaded && track.isDownloadable) {
                IconButton(
                    onClick = onDownloadClick,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = "下载 ${track.name}",
                        tint = colors.accentText,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            if (onMoreClick != null) {
                IconButton(
                    onClick = onMoreClick,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "${track.name} 更多操作",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun MetaBadge(
    text: String,
    highlighted: Boolean = false,
    modifier: Modifier = Modifier
) {
    val colors = LenoTheme.colors
    val bg = if (highlighted) colors.accentText.copy(alpha = 0.14f) else colors.chipContainer
    val fg = if (highlighted) colors.accentText else colors.textSecondary
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(LenoRadii.badge))
            .background(bg)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            maxLines = 1,
            softWrap = false
        )
    }
}
