package com.lenomusic.android.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.lenomusic.android.playback.PlaybackUiState
import com.lenomusic.android.ui.theme.*

/**
 * Signature Element: "Living Track Capsule" (活态音轨胶囊)
 * - Floating functional layer above navigation bar with concentric corners (20dp outer / 12dp art)
 * - 2dp dual-rail progress line at bottom: buffer/stream-download rail + foreground playback rail
 * - All controls preserve >= 48dp touch targets (Android accessibility baseline)
 */
@Composable
fun LivingTrackCapsule(
    playback: PlaybackUiState,
    onExpand: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier
) {
    val track = playback.currentTrack ?: return
    val colors = LenoTheme.colors
    val shape = RoundedCornerShape(if (colors.usesBar) 0.dp else LenoRadii.capsuleOuter)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(if (colors.usesBar) Modifier else Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
            .clip(shape)
            .clickable(onClick = onExpand)
            .semantics { contentDescription = "正在播放 ${track.name}，点击展开全屏播放页" },
        shape = shape,
        color = colors.glassFill,
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, colors.glassBorder)
    ) {
        Column(modifier = Modifier.fillMaxWidth().then(if (colors.isJade) Modifier.silk(true) else if (colors.isTape) Modifier.tapeMetal() else if (colors.isClassic) Modifier.background(classicMetal) else Modifier)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 4.dp, top = 8.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Concentric 44dp artwork (12dp radius inside 20dp outer with 8dp inset)
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .musicCover(colors)
                        .clip(RoundedCornerShape(if (colors.isClassic) 2.dp else LenoRadii.capsuleInnerArt))
                        .background(colors.chipContainer),
                    contentAlignment = Alignment.Center
                ) {
                    if (track.coverUrl.isNotBlank()) {
                        AsyncImage(
                            model = track.coverUrl,
                            contentDescription = "${track.name} 专辑封面",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(44.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.MusicNote,
                            contentDescription = null,
                            tint = colors.textSecondary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Spacer(Modifier.width(12.dp))

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = track.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitle = buildString {
                        append(track.artist.ifBlank { "未知歌手" })
                        if (track.ext.isNotBlank()) {
                            append(" · ")
                            append(track.ext.uppercase())
                        }
                        if (playback.isBuffering) {
                            append(" · 缓冲中")
                        }
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // 48dp touch targets
                IconButton(
                    onClick = onTogglePlayPause,
                    modifier = Modifier.size(48.dp).then(if (colors.isJade) Modifier.padding(5.dp).jadeStone(pale = true) else Modifier.classicChrome(colors.isClassic))
                ) {
                    if (playback.isBuffering) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = colors.accentText
                        )
                    } else {
                        Icon(
                            imageVector = if (playback.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (playback.isPlaying) "暂停" else "播放",
                            tint = colors.textPrimary,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }

                IconButton(
                    onClick = onNext,
                    modifier = Modifier.size(48.dp).then(if (colors.isJade) Modifier.padding(5.dp).jadeStone(pale = true) else Modifier.classicChrome(colors.isClassic))
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = "下一首",
                        tint = colors.textPrimary,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            // 2dp Dual-rail progress bar (bottom: buffer/download cache; top: playback)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 2.dp)
                    .height(2.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(colors.hairline)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(playback.bufferedFraction.coerceIn(0f, 1f))
                        .height(2.dp)
                        .background(colors.textSecondary.copy(alpha = 0.35f))
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(playback.progressFraction.coerceIn(0f, 1f))
                        .height(2.dp)
                        .background(colors.accentText)
                )
            }
        }
    }
}
