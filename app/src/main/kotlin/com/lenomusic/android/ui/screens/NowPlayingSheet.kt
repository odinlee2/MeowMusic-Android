package com.lenomusic.android.ui.screens

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.ViewCarousel
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import com.lenomusic.android.ui.theme.*
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.lenomusic.android.playback.AudioOutputMode
import com.lenomusic.android.playback.AudioPathSnapshot
import com.lenomusic.android.playback.PlaybackUiState
import com.lenomusic.engine.lyric.LyricParser
import com.lenomusic.engine.model.FormatUtils
import com.lenomusic.engine.model.LoopMode
import com.lenomusic.engine.model.LyricGapStage
import com.lenomusic.engine.model.LyricLine
import com.lenomusic.engine.model.LyricMode
import com.lenomusic.engine.model.SongTrack

/**
 * Full-screen immersive Now Playing view (also reusable in Expanded tablet split-pane):
 * - Deep atmospheric dark gradient stage keeping >= 7:1 contrast on white lyrics & controls
 * - Tappable quality/source pill -> Track Details sheet
 * - Synchronized word-by-word (.lrcx) & dual-language lyrics with intro/interlude 3-dot breathing indicator
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingView(
    playback: PlaybackUiState,
    audioPath: AudioPathSnapshot,
    lyricMode: LyricMode,
    isFavorite: Boolean,
    onWall: (() -> Unit)?,
    showDismissHeader: Boolean,
    onDismiss: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onCycleLoopMode: () -> Unit,
    onCycleLyricMode: () -> Unit,
    onToggleFavorite: (SongTrack) -> Unit,
    onDownloadCurrent: (SongTrack) -> Unit,
    onInspectTrack: (SongTrack) -> Unit,
    onToggleUsbBypass: (Boolean) -> Unit,
    onRequestUsbPermission: () -> Unit,
    onToggleDspBypass: (Boolean) -> Unit,
    onOpenDspStudio: () -> Unit,
    onSetCurrentVolume: (Int) -> Unit,
    onSelectQueueIndex: (Int) -> Unit,
    onQueueNext: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    onRemove: (Int) -> Unit,
    onKeepCurrent: () -> Unit,
    modifier: Modifier = Modifier,
    playerVisible: Boolean = true,
    tapeTracks: List<SongTrack> = emptyList()
) {
    val track = playback.currentTrack ?: return
    var showLyricsFull by rememberSaveable { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var showSignalPathSheet by remember { mutableStateOf(false) }

    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    val useDeck = LenoTheme.colors.usesBar || LenoTheme.colors.isDaylight
    val playerAccent = Color(0xFFFF5C82)
    val keyColor = Color.White
    val stageGradient = Brush.verticalGradient(
        colors = listOf(
            Color(0xFF281722),
            Color(0xFF141218),
            Color(0xFF0A0A0C)
        )
    )

    val viewport = LocalWindowInfo.current.containerSize
    if (useDeck || (showDismissHeader && viewport.width > viewport.height)) {
        DeckPlayer(
            playback, audioPath, lyricMode, isFavorite, onDismiss.takeIf { showDismissHeader }, onWall,
            onTogglePlayPause, onNext, onPrevious, onSeekTo, onCycleLoopMode, showLyricsFull,
            { showLyricsFull = !showLyricsFull }, onCycleLyricMode, { onToggleFavorite(track) },
            { onDownloadCurrent(track) }, { onInspectTrack(track) }, { showQueueSheet = true },
            { showSignalPathSheet = true }, onSetCurrentVolume, modifier,
            tapeTracks = tapeTracks,
            motionVisible = playerVisible && !showSignalPathSheet && !showQueueSheet
        )
    } else Box(
        modifier = modifier
            .fillMaxSize()
            .background(stageGradient)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 8.dp)
        ) {
            // Grabber & top header
            if (showDismissHeader) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(top = 4.dp, bottom = 8.dp)
                        .width(36.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.28f))
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (showDismissHeader) {
                    IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                        Icon(
                            Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "收起播放页",
                            tint = Color.White,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = if (track.localPath.isNotBlank()) "本地曲库" else "正在播放 · ${track.source.displayName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.72f)
                    )
                }
                if (onWall != null) IconButton(onClick = onWall) {
                    Icon(Icons.Rounded.ViewCarousel, "专辑封面墙", tint = Color.White)
                }
                IconButton(onClick = { onInspectTrack(track) }, modifier = Modifier.size(48.dp)) {
                    Icon(
                        Icons.Rounded.MoreVert,
                        contentDescription = "曲目详情与更多操作",
                        tint = Color.White
                    )
                }
            }

            if (showLyricsFull) {
                // Compact top track header while lyrics own the stage
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showLyricsFull = false }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White.copy(alpha = 0.10f)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (track.coverUrl.isNotBlank()) {
                            AsyncImage(
                                model = track.coverUrl,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = Color.White.copy(alpha = 0.6f))
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = track.artist,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.7f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    TextButton(onClick = onCycleLyricMode) {
                        Text(lyricMode.label, color = playerAccent)
                    }
                }

                SynchronizedLyricStage(
                    lines = playback.lyricDocument.lines,
                    positionMs = playback.positionMs,
                    lyricMode = lyricMode,
                    isLoading = playback.lyricLoading,
                    onSeekTo = onSeekTo,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
            } else {
                // The pane can be much wider than the remaining space above the transport.
                Spacer(Modifier.height(12.dp))
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(minOf(maxWidth * .86f, maxHeight))
                            .clip(RoundedCornerShape(LenoRadii.heroArt))
                            .background(Color.White.copy(alpha = 0.08f))
                            .clickable { showLyricsFull = true },
                        contentAlignment = Alignment.Center
                    ) {
                        if (track.coverUrl.isNotBlank()) {
                            AsyncImage(
                                model = track.coverUrl,
                                contentDescription = "${track.name} 专辑大封面，点击切换歌词",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else if (!showDismissHeader) {
                            TabletSleeve(track.album.ifBlank { track.name })
                        } else {
                            Icon(
                                Icons.Rounded.MusicNote,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.45f),
                                modifier = Modifier.size(72.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))

                // Title + Favorite + Quality/Source Pill
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track.name,
                            style = MaterialTheme.typography.headlineSmall,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = listOf(track.artist, track.album).filter { it.isNotBlank() }.joinToString(" · "),
                            style = MaterialTheme.typography.bodyLarge,
                            color = Color.White.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = { onToggleFavorite(track) }, modifier = Modifier.size(48.dp)) {
                        Icon(
                            imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = if (isFavorite) "取消收藏" else "收藏",
                            tint = if (isFavorite) Color(0xFFFF5C82) else Color.White.copy(alpha = 0.85f)
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Tappable Quality / Signal Path Badge Pill (shows real sample rate & USB SRC bypass status)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val isExclusiveDirect = audioPath.outputMode == AudioOutputMode.USB_EXCLUSIVE_DIRECT
                    val isExclusiveDsp = audioPath.outputMode == AudioOutputMode.USB_EXCLUSIVE_DSP
                    val isBitPerfect = isExclusiveDirect || isExclusiveDsp || audioPath.outputMode == AudioOutputMode.BIT_PERFECT_USB
                    val qualityLabel = buildString {
                        if (audioPath.sourceSampleRateHz > 0) {
                            append(audioPath.sourceSpecLabel)
                        } else {
                            append(track.ext.uppercase().ifBlank { "AUDIO" })
                            if (track.sizeText.isNotBlank()) append(" · ${track.sizeText}")
                        }
                        if (audioPath.usbConnected) {
                            append(" · ")
                            append(
                                when {
                                    isExclusiveDsp -> "USB 独占·DSP"
                                    isExclusiveDirect -> "USB 独占直出"
                                    isBitPerfect -> "USB 直通"
                                    else -> "USB DAC"
                                }
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isBitPerfect) {
                            Color(0xFF30D158).copy(alpha = 0.20f)
                        } else {
                            Color.White.copy(alpha = 0.12f)
                        },
                        modifier = Modifier.clickable { showSignalPathSheet = true }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            if (audioPath.usbConnected) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(if (isBitPerfect) Color(0xFF30D158) else Color(0xFFFFD60A))
                                )
                            }
                            Text(
                                text = "$qualityLabel ▾",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isBitPerfect) Color(0xFF8EF5A8) else Color.White.copy(alpha = 0.90f)
                            )
                        }
                    }

                    if (track.localPath.isBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xFFD62254).copy(alpha = 0.25f),
                            modifier = Modifier.clickable { onDownloadCurrent(track) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Rounded.Download,
                                    contentDescription = "下载当前曲目",
                                    tint = Color(0xFFFF85A1),
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "落盘保存",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFFF85A1)
                                )
                            }
                        }
                    }
                }
            }

            if (playback.errorMessage.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = playback.errorMessage,
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFFFF6165)
                )
            }

            Spacer(Modifier.height(12.dp))

            // Scrubber + Monospace Timestamps
            val sliderVal = if (dragging) dragFraction else playback.progressFraction
            val scrub: (Float) -> Unit = {
                dragging = true
                dragFraction = it
            }
            val finishScrub = {
                dragging = false
                onSeekTo((dragFraction * playback.durationMs).toLong())
            }
            Slider(
                value = sliderVal.coerceIn(0f, 1f),
                onValueChange = scrub,
                onValueChangeFinished = finishScrub,
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = Color.White,
                    inactiveTrackColor = Color.White.copy(alpha = 0.22f)
                )
            )

            Row(modifier = Modifier.fillMaxWidth()) {
                val displayPos = if (dragging) (dragFraction * playback.durationMs).toLong() else playback.positionMs
                Text(
                    text = FormatUtils.formatDurationMs(displayPos),
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.72f)
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = FormatUtils.formatDurationMs(playback.durationMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.72f)
                )
            }

            Spacer(Modifier.height(12.dp))

            // Transport Controls (56-64dp comfortable targets)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onCycleLoopMode, modifier = Modifier.size(48.dp)) {
                    val loopIcon = when (playback.loopMode) {
                        LoopMode.ONE -> Icons.Rounded.RepeatOne
                        LoopMode.SHUFFLE -> Icons.Rounded.Shuffle
                        else -> Icons.Rounded.Repeat
                    }
                    Icon(
                        imageVector = loopIcon,
                        contentDescription = playback.loopMode.label,
                        tint = if (playback.loopMode == LoopMode.OFF) Color.White.copy(alpha = 0.45f) else playerAccent
                    )
                }

                IconButton(onClick = onPrevious, modifier = Modifier.size(56.dp)) {
                    Icon(
                        Icons.Rounded.SkipPrevious,
                        contentDescription = "上一首",
                        tint = keyColor,
                        modifier = Modifier.size(34.dp)
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = Color.White,
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onTogglePlayPause)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (playback.isBuffering) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(26.dp),
                                strokeWidth = 2.5.dp,
                                color = Color(0xFF111113)
                            )
                        } else {
                            Icon(
                                imageVector = if (playback.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (playback.isPlaying) "暂停" else "播放",
                                tint = Color(0xFF111113),
                                modifier = Modifier.size(36.dp)
                            )
                        }
                    }
                }

                IconButton(onClick = onNext, modifier = Modifier.size(56.dp)) {
                    Icon(
                        Icons.Rounded.SkipNext,
                        contentDescription = "下一首",
                        tint = keyColor,
                        modifier = Modifier.size(34.dp)
                    )
                }

                IconButton(onClick = { showQueueSheet = true }, modifier = Modifier.size(48.dp)) {
                    Icon(
                        Icons.AutoMirrored.Rounded.QueueMusic,
                        contentDescription = "播放队列",
                        tint = Color.White.copy(alpha = 0.85f)
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // Bottom utility bar: Lyrics toggle + Lyric Mode
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { showLyricsFull = !showLyricsFull }) {
                    Icon(
                        Icons.Rounded.Lyrics,
                        contentDescription = null,
                        tint = if (showLyricsFull) playerAccent else Color.White.copy(alpha = 0.78f),
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (showLyricsFull) "返回封面" else "逐字歌词 · ${lyricMode.label}",
                        color = if (showLyricsFull) playerAccent else Color.White.copy(alpha = 0.78f)
                    )
                }

                if (!showLyricsFull && playback.lyricDocument.lines.isNotEmpty()) {
                    val activeIdx = LyricParser.activeLineIndex(playback.lyricDocument.lines, playback.positionMs)
                    val preview = playback.lyricDocument.lines.getOrNull(activeIdx)?.text.orEmpty()
                    if (preview.isNotBlank()) {
                        Text(
                            text = preview,
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.65f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 12.dp)
                                .clickable { showLyricsFull = true }
                        )
                    }
                }
            }
        }
    }

    if (showSignalPathSheet) {
        ModalBottomSheet(onDismissRequest = { showSignalPathSheet = false },
            containerColor = LenoTheme.colors.surfaceCard) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 28.dp)
            ) {
                Text(
                    text = "音频信号链路透视",
                    style = MaterialTheme.typography.headlineSmall
                )
                Spacer(Modifier.height(4.dp))
                val isPureOrExclusive = audioPath.outputMode == AudioOutputMode.USB_EXCLUSIVE_DIRECT ||
                    audioPath.outputMode == AudioOutputMode.USB_EXCLUSIVE_DSP ||
                    audioPath.outputMode == AudioOutputMode.BIT_PERFECT_USB
                Text(
                    text = audioPath.outputMode.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isPureOrExclusive) {
                        LenoTheme.colors.signalSuccess
                    } else {
                        MaterialTheme.colorScheme.secondary
                    }
                )
                Spacer(Modifier.height(14.dp))

                SignalNodeRow(
                    step = "1. 音频源文件",
                    detail = buildString {
                        append(audioPath.sourceSpecLabel)
                        if (track.sizeText.isNotBlank()) append("  ·  ${track.sizeText}")
                        append("  ·  ${audioPath.sourceChannelCount}ch")
                    }
                )
                val engineDetail = when {
                    audioPath.usbExclusiveReady && !audioPath.dspActive -> buildString {
                        append("USBFS ${audioPath.usbUacVersionLabel} 独占输出 · DSP 旁路")
                        if (audioPath.usbAsyncFeedbackLocked && audioPath.usbAsyncFeedbackHz > 0) {
                            append("\n异步晶振时钟锁定：${audioPath.usbAsyncFeedbackHz} Hz")
                        }
                    }
                    audioPath.usbExclusiveReady && audioPath.dspActive -> buildString {
                        append("64-bit 双精度 DSP 管线（解码线程上游处理 → 4 MiB 缓冲 → ${audioPath.usbUacVersionLabel} 独占输出）")
                        if (audioPath.dspPeqActive) {
                            val autoStr = String.format(java.util.Locale.US, "%.1f", audioPath.dspAutoPreampDb)
                            val totalStr = String.format(java.util.Locale.US, "%.1f", audioPath.dspTotalPreampDb)
                            append("\n• 64-bit TDF-II PEQ · 自动 Preamp $autoStr dB（总 $totalStr dB）")
                        }
                        if (audioPath.dspConvolverActive && audioPath.dspActiveIrName.isNotBlank()) {
                            append(
                                "\n• 脉冲卷积：${audioPath.dspActiveIrName}（" +
                                    "${AudioPathSnapshot.formatKhz(audioPath.dspIrOriginalRateHz)} → " +
                                    "${AudioPathSnapshot.formatKhz(audioPath.dspIrAlignedRateHz)} · ${audioPath.dspIrChannels}ch）"
                            )
                        }
                        if (audioPath.usbAsyncFeedbackLocked && audioPath.usbAsyncFeedbackHz > 0) {
                            append(" · 晶振锁定 ${audioPath.usbAsyncFeedbackHz} Hz")
                        }
                    }
                    audioPath.bypassEnabled -> audioPath.outputMode.label
                    else -> "Android 系统标准音频通路（AudioFlinger 混音）"
                }
                SignalNodeRow(
                    step = "2. MeowMusic 音频引擎 & DSP",
                    detail = engineDetail
                )
                SignalNodeRow(
                    step = "3. 硬件输出路由",
                    detail = if (audioPath.usbConnected) {
                        val uacTag = if (audioPath.usbUacVersionLabel.isNotBlank()) " · ${audioPath.usbUacVersionLabel}" else ""
                        val rate = when {
                            audioPath.negotiatedSampleRateHz > 0 -> AudioPathSnapshot.formatKhz(audioPath.negotiatedSampleRateHz)
                            audioPath.usbExclusiveStreaming -> "采样率未验证"
                            else -> "系统协商或空闲"
                        }
                        "${audioPath.usbDeviceName}$uacTag（$rate / ${audioPath.negotiatedEncodingLabel}）"
                    } else {
                        "本机扬声器 / 蓝牙耳机（未检测到 USB 小尾巴）"
                    }
                )

                Spacer(Modifier.height(8.dp))
                Text(
                    text = audioPath.diagnosticMessage,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (audioPath.usbNeedsPermission) {
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = onRequestUsbPermission,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.Usb, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("申请 USB 独占权限（绕过系统 SRC）")
                    }
                }

                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Usb, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("USB 独占直通（绕过原生 SRC）", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = "切歌时自动锁定小尾巴原生采样率，关闭即时切回系统音频",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = audioPath.bypassEnabled,
                        onCheckedChange = onToggleUsbBypass,
                        colors = SwitchDefaults.colors(checkedTrackColor = Color(0xFF30D158))
                    )
                }

                HorizontalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Equalizer, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("纯源码直通（Bit-Perfect 硬旁路）", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = "一键 A/B 切换：开=纯原码零浮点处理，关=启用 PEQ/卷积",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = audioPath.dspBitPerfectBypass,
                        onCheckedChange = onToggleDspBypass,
                        colors = SwitchDefaults.colors(checkedTrackColor = Color(0xFF30D158))
                    )
                }

                OutlinedButton(
                    onClick = {
                        showSignalPathSheet = false
                        onOpenDspStudio()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Equalizer, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("打开 64-bit DSP 调音台（PEQ / 脉冲卷积）")
                }

                Spacer(Modifier.height(10.dp))
                HorizontalDivider()
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${audioPath.activeRouteLabel} 记忆音量",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Text(
                        text = "${audioPath.currentVolumePercent}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
                Slider(
                    value = audioPath.currentVolumePercent.toFloat(),
                    onValueChange = { onSetCurrentVolume(kotlin.math.round(it).toInt()) },
                    valueRange = 0f..100f
                )
            }
        }
    }

    if (showQueueSheet) {
        PlaybackQueueSheet(
            order = playback.order, playing = playback.isPlaying,
            onDismiss = { showQueueSheet = false },
            onSelect = { index ->
                if (index != playback.currentIndex) onSelectQueueIndex(index)
                showQueueSheet = false
            },
            onNext = onQueueNext, onMove = onMove, onRemove = onRemove, onKeepCurrent = onKeepCurrent
        )
    }
}

@Composable
private fun SignalNodeRow(step: String, detail: String) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(text = step, style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(2.dp))
        Text(
            text = detail,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun SynchronizedLyricStage(
    lines: List<LyricLine>,
    positionMs: Long,
    lyricMode: LyricMode,
    isLoading: Boolean,
    onSeekTo: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val jade = LenoTheme.colors.isJade
    val textInk = if (LenoTheme.colors.isDaylight) LenoTheme.colors.textPrimary else if (jade) pine else Color.White
    if (isLoading || lines.isEmpty()) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            if (isLoading) CircularProgressIndicator(color = textInk.copy(alpha = 0.8f))
            else Text("暂无同步歌词", color = textInk.copy(alpha = 0.65f))
        }
        return
    }
    val list = rememberLazyListState()
    val active = LyricParser.activeLineIndex(lines, positionMs)
    val gap = LyricParser.detectGapStage(lines, positionMs)
    val dragging by list.interactionSource.collectIsDraggedAsState()
    var browsing by remember(lines) { mutableStateOf(false) }
    LaunchedEffect(dragging, lines) {
        if (dragging) browsing = true
        else if (browsing) {
            kotlinx.coroutines.delay(3200)
            browsing = false
        }
    }
    LaunchedEffect(active, lines, browsing, dragging, lyricMode) {
        if (!browsing && !dragging) list.animateScrollToItem(active.coerceAtLeast(0))
    }
    val accent = if (LenoTheme.colors.isTape || LenoTheme.colors.isDaylight) LenoTheme.colors.accentText else if (jade) Color(0xFF005740) else if (LenoTheme.colors.isClassic) Color(0xFF9BDBFF) else Color(0xFFFFA5B8)
    BoxWithConstraints(modifier) {
        val pad = (maxHeight * 0.46f - 22.dp).coerceAtLeast(0.dp)
        LazyColumn(
            state = list,
            contentPadding = PaddingValues(top = pad, bottom = maxHeight * 0.53f),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.12f to Color.Black,
                        0.87f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
                }
        ) {
            itemsIndexed(lines) { index, line ->
                val current = index == active
                val focus by animateFloatAsState(if (current) 1f else 0f, tween(310), label = "lyric focus")
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                    .clickable { browsing = false; onSeekTo(line.startMs) }
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(if (jade) 0.5f else 0f, 0.5f)
                        scaleX = 0.88f + focus * 0.12f
                        scaleY = scaleX
                        alpha = if (jade) 0.72f + focus * 0.28f else 0.46f + focus * 0.54f
                    }.padding(vertical = 7.dp), horizontalAlignment = if (jade) Alignment.CenterHorizontally else Alignment.Start) {
                    val translated = lyricMode == LyricMode.TRANS && line.translation.isNotBlank()
                    val text = when {
                        translated -> line.translation
                        line.words.isNotEmpty() -> line.words.joinToString("") { it.text }
                        else -> line.text
                    }
                    if (current && !translated && line.words.isNotEmpty() && text.isNotEmpty()) {
                        TimedLyric(text, line, positionMs, accent)
                    } else {
                        Text(text, color = if ((jade || LenoTheme.colors.isDaylight) && current) accent else textInk, fontWeight = FontWeight.Bold,
                            textAlign = if (jade) androidx.compose.ui.text.style.TextAlign.Center else null,
                            fontSize = 22.sp, lineHeight = 30.sp)
                    }
                    if (lyricMode == LyricMode.BOTH && line.translation.isNotBlank()) {
                        Spacer(Modifier.height(3.dp))
                        Text(line.translation, style = MaterialTheme.typography.bodyMedium,
                            color = textInk.copy(alpha = 0.78f))
                    }
                }
            }
        }
        if (browsing) {
            TextButton(onClick = { browsing = false }, modifier = Modifier.align(Alignment.BottomEnd)
                .background(if (LenoTheme.colors.isDaylight) LenoTheme.colors.surfaceCard else if (jade) paper else Color(0xDC15171B), RoundedCornerShape(20.dp))) {
                Text("回到当前句", color = accent)
            }
        } else if (gap != LyricGapStage.NONE) {
            BreathingGapIndicator(if (gap == LyricGapStage.INTRO) "前奏中" else "间奏中",
                Modifier.align(Alignment.TopStart))
        }
    }
}

internal fun wordProgress(position: Long, start: Long, duration: Long): Float = when {
    position < start -> 0f
    duration <= 0 -> 1f
    else -> ((position - start).toFloat() / duration).coerceIn(0f, 1f)
}

@Composable
private fun TimedLyric(text: String, line: LyricLine, position: Long, accent: Color) {
    // Interpolate between position ticks. Seeking should jump straight to the new word.
    val clock = remember(line) { Animatable(position.toFloat()) }
    LaunchedEffect(position, line) {
        if (kotlin.math.abs(clock.value - position) > 450f) clock.snapTo(position.toFloat())
        else clock.animateTo(position.toFloat(), tween(115, easing = LinearEasing))
    }
    val jade = LenoTheme.colors.isJade
    val align = if (jade) androidx.compose.ui.text.style.TextAlign.Center else null
    val words = line.words
    val base = remember(line) { words.runningFold(0) { offset, word -> offset + word.text.length } }
    var layout by remember(line) { mutableStateOf<TextLayoutResult?>(null) }
    Box {
        Text(text, fontSize = 22.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold,
            textAlign = align, color = if (LenoTheme.colors.isDaylight) LenoTheme.colors.textSecondary else if (jade) Color(0xFF82796B) else Color.White.copy(alpha = 0.52f), onTextLayout = { layout = it })
        Text(text, fontSize = 22.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, textAlign = align, color = accent,
            modifier = Modifier.clearAndSetSemantics { }.drawWithContent {
                val result = layout ?: return@drawWithContent
                val time = clock.value.toLong()
                val i = words.indexOfLast { it.startMs <= time }
                if (i < 0) return@drawWithContent
                val word = words[i]
                val offset = base[i] + word.text.length * wordProgress(time, word.startMs, word.durationMs)
                if (offset >= text.length) {
                    drawContent()
                } else {
                    val glyph = offset.toInt()
                    val box = result.getBoundingBox(glyph)
                    val x = box.left + box.width * (offset - glyph)
                    val path = result.getPathForRange(0, glyph)
                    path.addRect(box.copy(right = x))
                    clipPath(path) { this@drawWithContent.drawContent() }
                }
            })
    }
}

@Composable
private fun BreathingGapIndicator(
    label: String,
    modifier: Modifier = Modifier
) {
    val dot = if (LenoTheme.colors.isDaylight) LenoTheme.colors.accentText else if (LenoTheme.colors.isJade) pine else Color.White
    val transition = rememberInfiniteTransition(label = "gap_dots")
    val a1 by transition.animateFloat(
        initialValue = 0.25f, targetValue = 0.95f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "d1"
    )
    val a2 by transition.animateFloat(
        initialValue = 0.25f, targetValue = 0.95f,
        animationSpec = infiniteRepeatable(tween(900, delayMillis = 220), RepeatMode.Reverse), label = "d2"
    )
    val a3 by transition.animateFloat(
        initialValue = 0.25f, targetValue = 0.95f,
        animationSpec = infiniteRepeatable(tween(900, delayMillis = 440), RepeatMode.Reverse), label = "d3"
    )

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        listOf(a1, a2, a3).forEach { alpha ->
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .alpha(alpha)
                    .clip(CircleShape)
                    .background(dot)
            )
        }
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = dot.copy(alpha = 0.68f)
        )
    }
}
