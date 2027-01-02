package com.lenomusic.android.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lenomusic.android.BuildConfig
import com.lenomusic.android.LenoMusicApp
import com.lenomusic.android.data.AppSettings
import com.lenomusic.android.playback.AudioPathSnapshot
import com.lenomusic.android.ui.theme.*
import com.lenomusic.engine.model.SourceId

@Composable
internal fun SettingsNavigation(
    settings: AppSettings,
    audioPath: AudioPathSnapshot,
    cache: String,
    enabled: Boolean,
    close: () -> Unit,
    modifier: Modifier,
    detail: @Composable (SettingSection, (SettingsPage) -> Unit) -> Unit
) {
    val c = LenoTheme.colors
    val focus = LocalFocusManager.current
    var page by rememberSaveable { mutableStateOf(SettingsPage.HOME) }
    var parent by rememberSaveable { mutableStateOf(SettingsPage.HOME) }
    var query by rememberSaveable { mutableStateOf("") }
    var target by rememberSaveable { mutableStateOf<SettingSection?>(null) }
    val home = rememberLazyListState()
    val results = rememberLazyListState()
    val category = rememberLazyListState()
    val nested = rememberLazyListState()
    val searching = query.isNotBlank()
    fun open(next: SettingsPage, section: SettingSection? = null) {
        focus.clearFocus()
        parent = page
        page = next
        target = section
        val index = SettingSection.entries.filter { it.page == next }.indexOf(section).coerceAtLeast(0)
        (if (parent == SettingsPage.HOME) category else nested).requestScrollToItem(index)
    }
    val back = {
        focus.clearFocus()
        when {
            page != SettingsPage.HOME -> {
                page = parent
                parent = SettingsPage.HOME
                target = null
            }
            query.isNotEmpty() -> query = ""
            else -> close()
        }
    }
    BackHandler(enabled = enabled, onBack = back)

    // Include gutters and the space below the final card in the overlay's hit area.
    Box(modifier.fillMaxSize().musicCanvas(c).pointerInput(Unit) {}) {
        if (c.isJade) {
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(142.dp)) {
                Landscape(Modifier.matchParentSize())
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(paper, paper.copy(alpha = .53f)))))
            }
        }
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(
            WindowInsetsSides.Horizontal + WindowInsetsSides.Top)).navigationBarsPadding().imePadding(),
            horizontalAlignment = Alignment.CenterHorizontally) {
            SettingsBar(page.title, back)
            val body = Modifier.widthIn(max = 700.dp).fillMaxSize()
            if (page == SettingsPage.HOME) {
                Spacer(Modifier.height(12.dp))
                Box(Modifier.widthIn(max = 700.dp).fillMaxWidth()) {
                    SettingsSearch(query) {
                        query = it
                        results.requestScrollToItem(0)
                    }
                }
                if (searching) {
                    val matches = remember(query) { SettingSection.search(query) }
                    LazyColumn(body, state = results, contentPadding = PaddingValues(vertical = 16.dp)) {
                        if (matches.isEmpty()) item {
                            SettingsGroup("没有找到设置") {
                                Text("试试「USB」「缓存」或「歌词」", color = c.textSecondary)
                            }
                        } else item {
                            SettingsGroup("搜索结果", inset = false) {
                                matches.forEachIndexed { i, section ->
                                    SettingsLink(section.resultTitle(query), Icons.Rounded.Search, section.page.title, divider = i > 0) {
                                        open(section.page, section)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    val assistant = (LocalContext.current.applicationContext as LenoMusicApp).assistant
                    val state by assistant.state.collectAsStateWithLifecycle()
                    LazyColumn(body, state = home, contentPadding = PaddingValues(top = 14.dp, bottom = 36.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        item {
                            SettingsBanner(settings.style.label) { open(SettingsPage.APPEARANCE) }
                        }
                        item {
                            SettingsGroup("听音乐", inset = false) {
                                SettingsLink(SettingsPage.AUDIO.title, Icons.Rounded.Headphones,
                                    audioPath.activeRouteLabel, divider = false) { open(SettingsPage.AUDIO) }
                                SettingsLink(SettingsPage.LYRICS.title, Icons.Rounded.MusicNote,
                                    tile = Color(0xFF8E56CC)) { open(SettingsPage.LYRICS) }
                                SettingsLink(SettingsPage.APPEARANCE.title, Icons.Rounded.Brush,
                                    tile = Color(0xFF238DB8)) { open(SettingsPage.APPEARANCE) }
                            }
                        }
                        item {
                            SettingsGroup("管理音乐", inset = false) {
                                val count = SourceId.searchable.count { it in settings.enabledSources }
                                SettingsLink(SettingsPage.SOURCES.title, Icons.Rounded.Layers, "$count 个音源",
                                    Color(0xFFE77D17), divider = false) { open(SettingsPage.SOURCES) }
                                SettingsLink(SettingsPage.DOWNLOADS.title, Icons.Rounded.Download, cache) {
                                    open(SettingsPage.DOWNLOADS)
                                }
                                if (state.address.isNotBlank()) {
                                    SettingsLink("聚合曲库", Icons.Rounded.Cloud,
                                        if (state.info != null) "已连接" else "已配置", Color(0xFF439DCC)) {
                                        open(SettingsPage.SOURCES, SettingSection.ASSISTANT)
                                    }
                                }
                            }
                        }
                        item {
                            SettingsGroup("", inset = false) {
                                SettingsLink(SettingsPage.ABOUT.title, Icons.Rounded.Info, BuildConfig.VERSION_NAME,
                                    Color(0xFF64738A), divider = false) { open(SettingsPage.ABOUT) }
                            }
                        }
                    }
                }
            } else key(page) {
                val sections = remember(page) { SettingSection.entries.filter { it.page == page } }
                LazyColumn(body, state = if (parent == SettingsPage.HOME) category else nested,
                    contentPadding = PaddingValues(top = 14.dp, bottom = 40.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    items(sections, key = { it.name }) { section ->
                        val marker = if (target == section) Modifier.drawBehind {
                            drawRoundRect(c.accentText, Offset(7.dp.toPx(), 2.dp.toPx()),
                                Size(3.dp.toPx(), 20.dp.toPx()), CornerRadius(2.dp.toPx()))
                        } else Modifier
                        Box(marker) { detail(section) { open(it) } }
                    }
                }
            }
        }
    }
}
