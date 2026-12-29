# MeowMusic（喵喵音乐）

一款面向 Android 平台的原生高解析度音乐播放器与多源聚合下载工具，基于 **Kotlin + Jetpack Compose + Media3 (ExoPlayer)** 构建，界面设计遵循 Apple Human Interface Guidelines 风格，并为外置 USB DAC 小尾巴（如 iBasso Jr. Macaron 等 UAC 2.0 设备）提供原生高精音频通路与设备级音量记忆体验。

## 致谢与代码来源说明（Attribution）

本项目的核心音乐聚合引擎（`:music-engine` 模块）**使用了开源项目 [cheng8214/LenoMusic](https://github.com/cheng8214/LenoMusic)（Apache License 2.0）的部分代码逻辑与协议实现**，并将其移植、重构为纯 Kotlin JVM 模块，同时在此基础上扩展了 Android 端原生播放器、分类整理、USB Hi-Res 音频通路与设备音量记忆功能。

具体参考与移植自 **LenoMusic** 的部分包括：
- 多平台聚合搜索架构与两阶段搜索/曲目质量补全流程（酷我、网易云、酷狗、QQ 音乐、音乐库及第三方解析，含试听片段自动过滤）
- 各音源协议加解密算法（酷我 DES、网易云、QQ 音乐）与数据解析逻辑
- 多源歌词抓取（含逐字时间轴与双语歌词合并）
- 分片 Range 断点续传下载引擎（含 HTTP 200 截断防护、206 起始偏移校验、断流续传、`<32KB` 提示音拦截、同名冲突策略与自定义命名/目录模板）
- 封面魔数校验（JPEG / PNG）及 MP3 ID3v2.3 UTF-16LE / FLAC Vorbis 双歌词字段（`LYRICS` + `UNSYNCEDLYRICS`）+ `PICTURE` 标签内嵌逻辑
- 歌单批量导入（网易云 / QQ / 酷狗公开歌单链接及 CSV / M3U / M3U8 / TXT 清单）、多源智能打分匹配、下载智能去重（精确 ID + 二元组 Dice 相似度）、同曲试听缓存哈希隔离，以及本地曲库体检 / 查重回收（`.recycle`）/ 无损安全升级（`.upgrade`）

衷心感谢 **LenoMusic** 原作者及开源社区的贡献！本项目继续沿用 **Apache License 2.0** 协议，详见 [LICENSE](./LICENSE) 与 [NOTICE](./NOTICE)。

## 核心特性

- **Apple Music 风格资料库与分类体验**
  - 按「歌曲 / 专辑 / 艺人 / 语种 / 收藏 / 无损」多维分类浏览，支持 2 列专辑与艺人网格及独立详情页。
  - 自动提取本地 FLAC / MP3 内嵌高清封面，同步显示至播放列表、悬浮灵动胶囊播放条与系统锁屏媒体控件。
- **多源聚合搜索与分类下载**
  - 支持多音源聚合搜索与**跨平台自动去重**（按歌名核心、版本标记、歌手相似度与时长合并多平台重复结果，自动保留最高音质并补全封面/专辑信息，同时可在详情页查看与切换其他平台音源）。
  - 支持单曲试听（边听边缓存，默认临时缓存不污染曲库，可在设置中开启自动保存）与无损下载。
  - 支持按「单曲 / 专辑 / 艺人」分组展示与一键整专、整歌手批量下载。
  - 支持 4 种本地文件夹归档策略（平铺、按艺人、按艺人/专辑、按语种）及一键整理已有下载目录。
- **USB 小尾巴高精音频通路（Hi-Res / Bit-Perfect）**
  - ExoPlayer `DefaultAudioSink` 配置为 32-bit 浮点零软件重采样管线（空 DSP 处理链）。
  - Android 14+ 自动探测外置 USB DAC 支持的 `AudioMixerAttributes`，优先协商 `MIXER_BEHAVIOR_BIT_PERFECT` 绕过原生 SRC 直出；并在播放页提供实时「信号路径诊断面板」，如实展示音源规格、协商采样率与系统 HAL 支持状态。
  - 支持「固定 100% 数字音量」选项，方便配合带独立硬件音量键的 USB DAC 使用。
- **按设备独立记忆音量**
  - 按输出设备（具体型号的 USB DAC、蓝牙耳机、有线耳机、本机扬声器）独立记录并自动恢复媒体音量。
  - 首次接入未记录过的 USB DAC 时自动启用 25% 防爆音护耳保护。
  - 在「设置」与「信号路径诊断面板」中均可直接调节当前设备与已保存设备的音量。

## 项目结构

```text
.
├── music-engine/   # 纯 Kotlin JVM 音乐搜索、加解密、歌词、标签写入与 Range 下载引擎（移植/改编自 LenoMusic）
└── app/            # Android 应用（Jetpack Compose UI、Media3 播放服务、USB Hi-Res 与本地曲库管理）
```

## 本地构建

### 环境要求
- **JDK 17**（需包含完整 `jlink`，推荐 Eclipse Temurin 17）
- **Android SDK**（Compile / Target SDK 36，Min SDK 26）

### 编译与测试

```bash
# 运行核心引擎与 App 单元测试
./gradlew :music-engine:test :app:testDebugUnitTest

# 构建 Debug APK
./gradlew :app:assembleDebug
```

构建产物位于：`app/build/outputs/apk/debug/app-debug.apk`。

## 开源许可与免责声明

- 本项目采用 [Apache License 2.0](./LICENSE) 开源，请保留原作者版权与 [NOTICE](./NOTICE) 声明。
- 本项目仅用于个人技术学习、Android 音频开发研究与交流，请支持正版音乐，切勿用于任何商业或侵权用途。
