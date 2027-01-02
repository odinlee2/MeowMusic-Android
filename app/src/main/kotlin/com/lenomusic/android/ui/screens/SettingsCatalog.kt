package com.lenomusic.android.ui.screens

internal enum class SettingsPage(val title: String) {
    HOME("设置"), AUDIO("播放与音质"), ADVANCED("高级音频设置"),
    LYRICS("歌词与显示"), APPEARANCE("外观与动效"), SOURCES("音源与搜索"),
    DOWNLOADS("下载与存储"), FILES("文件命名与归档"), ABOUT("关于喵喵音乐")
}

// Display order and search destinations share this list, including conditional sections.
internal enum class SettingSection(val page: SettingsPage, val title: String, private val keywords: String, vararg val labels: String) {
    OUTPUT(SettingsPage.AUDIO, "当前输出", "耳机 蓝牙 扬声器 音频设备"),
    PLAY(SettingsPage.AUDIO, "连续播放", "渐强 渐弱 预加载", "淡入淡出", "提前缓冲在线歌曲"),
    SOUND(SettingsPage.AUDIO, "音频输出", "UAC 小尾巴 调音台 PEQ 卷积 旁路", "USB 独占直通", "分设备音量记忆", "均衡器与 DSP"),
    MORE(SettingsPage.AUDIO, "高级音频设置", "高级参数"),
    USB(SettingsPage.ADVANCED, "USB 兼容性与诊断", "DAC 小尾巴 独占权限 刷新 检测 采样率 音量控制 反馈 诊断报告 Hi-Res UAC 直通策略"),
    VOLUME(SettingsPage.ADVANCED, "设备音量", "记忆 预设", "固定 100% 数字满幅输出", "当前设备音量"),
    DISPLAY(SettingsPage.LYRICS, "歌词显示模式", "默认 双语 仅原文 仅译文 翻译"),
    LYRIC_FILE(SettingsPage.LYRICS, "下载歌词", "逐字歌词 lrc lrcx 同时下载歌词"),
    STYLE(SettingsPage.APPEARANCE, "界面风格", "主题 换肤 皮肤 现代简约 经典拟物 iOS 青山听雨 经典随身听 Walkman 白昼 CD"),
    MOTION(SettingsPage.APPEARANCE, "青山听雨 · 画卷动效", "动态云雾 水波涟漪 动画"),
    SEARCH(SettingsPage.SOURCES, "多源搜索", "启用音源 QQ音乐 网易云 酷狗 酷我 音乐库", "每源返回条数", "搜索结果自动跨平台去重"),
    UPDATE(SettingsPage.SOURCES, "音源接口", "同步上游 恢复内置", "自动更新接口配置", "导入 JSON"),
    HEALTH(SettingsPage.SOURCES, "连接诊断", "接口记录 清除记录 恢复 限流"),
    ASSISTANT(SettingsPage.SOURCES, "聚合曲库", "Music Assistant 服务器 账号 远端播放器"),
    STORAGE(SettingsPage.DOWNLOADS, "下载目录", "下载位置 保存位置 存储路径 公共音乐目录 权限 私有目录 迁移旧目录歌曲"),
    CACHE(SettingsPage.DOWNLOADS, "试听缓存", "保留 已下载曲库", "清理试听缓存", "试听缓存上限", "边下边播时保存歌曲"),
    DOWNLOAD(SettingsPage.DOWNLOADS, "下载选项", "保存同名专辑封面 元数据 ID3 FLAC", "并行下载通道数", "下载前智能去重", "另存专辑封面", "内嵌封面与歌词到音频标签"),
    ORGANIZE(SettingsPage.DOWNLOADS, "文件命名与归档", "文件管理"),
    NAMING(SettingsPage.FILES, "文件命名", "本地文件命名顺序 歌名 歌手 同名文件处理 同名文件冲突策略 覆盖 自动改名 跳过"),
    FOLDERS(SettingsPage.FILES, "归档目录", "下载分类整理 专辑 艺人 语言 扁平目录"),
    TEMPLATE(SettingsPage.FILES, "文件名与目录模板", "文件名模板 路径模板 预览 命名规则"),
    VERSION(SettingsPage.ABOUT, "关于喵喵音乐", "版本 MeowMusic");

    fun resultTitle(query: String): String {
        val term = query.normalized()
        if (term in title.normalized()) return title
        return labels.firstOrNull { term in it.normalized() } ?: title
    }

    companion object {
        private fun String.normalized() = filterNot { it.isWhitespace() || it == '·' }.lowercase()

        fun search(query: String): List<SettingSection> {
            val term = query.normalized()
            if (term.isEmpty()) return emptyList()
            val pages = mutableSetOf<SettingsPage>()
            return entries.filter { section ->
                val firstInPage = pages.add(section.page)
                term in section.title.normalized() || term in section.keywords.normalized() ||
                    section.labels.any { term in it.normalized() } ||
                    (firstInPage && term in section.page.title.normalized())
            }.sortedByDescending { term in it.title.normalized() }
        }
    }
}
