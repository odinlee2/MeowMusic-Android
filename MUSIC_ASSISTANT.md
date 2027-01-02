# MeowMusic 2.9.0 · Music Assistant 接入

## 连接和播放

1. 在自己的电脑、NAS 或家庭服务器部署 [Music Assistant](https://www.music-assistant.io/)。手机须能访问服务器。没有服务器时，原有五个搜索源、本地播放和两个公共专辑目录仍可使用。
2. 在服务端的音乐设置中添加音源。[QQ 音乐](https://www.music-assistant.io/music-providers/qqmusic/) 用 QQ 音乐 App 扫码。[网易云](https://www.music-assistant.io/music-providers/netease-cloud-music/) 还需要配套的 API 服务。平台账号、登录凭据和会员权限由服务端音源管理，部分曲目可能仅能试听或无法播放。
3. 用能访问目标音源和播放器的普通用户，在服务端个人资料的安全页面创建长期访问令牌。[官方 API 说明](https://www.music-assistant.io/api/)
4. 在 MeowMusic 的「资料库 → 设置 → 音源与搜索 → Music Assistant」填写服务器地址和令牌，点「验证并连接」。优先使用 HTTPS。默认端口常为 8095。局域网示例为 `http://192.168.1.42:8095`，请用实际地址替换。手机上的 localhost 指手机本身。HTTP 需要手动确认，会在网络中明文传输令牌。禁止把令牌附在链接里。
5. 在搜索页打开「聚合曲库」，选择一台在线播放器，输入关键词后点搜索。可勾选「只搜服务端资料库」。加号将内容追加到远端队列，播放键插入并开始播放。没有在线播放器时仍可浏览搜索结果。刷新重新读取设备和账号并清空旧结果。
6. 换账号前可点「断开并清除」。这只删除本机连接，请到服务端安全页面撤销不再使用的令牌。历史专辑核对记录仍保留在本地曲库中。

## 接口和权限

实现依据 [Music Assistant Server 2.9.0](https://github.com/music-assistant/server/tree/9f74fa2ecad67dda0f1d8a295060ff7802a51882)。接入的是服务端控制 API，Android 手机本身不会注册成远端播放器，不接收远端音频，不把会员歌曲地址写进下载队列。手机本地播放与 USB 输出沿用原有流程。

| 功能 | POST /api 命令 | 行为 |
| --- | --- | --- |
| 验证 | auth/me、providers、players/all | 三项均解析成功后保存新连接。仅请求音乐服务和在线播放器。 |
| 搜索 | music/search | 由服务端执行多源检索，按用户可见范围返回结果，每类最多请求 20 项。 |
| 专辑 | music/albums/album_tracks | 用专辑所属服务和项目编号取曲序。 |
| 控制 | player_queues/play_media、player_queues/play_pause、player_queues/next | 只向用户选中的播放器发指令。播放用 play，加队用 add，不发送清空队列操作。 |

[服务端搜索实现](https://github.com/music-assistant/server/blob/9f74fa2ecad67dda0f1d8a295060ff7802a51882/music_assistant/controllers/music.py#L323) 先查资料库，再并发查询符合用户权限的服务。同一流媒体平台默认选择一个实例，多个账号不保证全部并发搜索。手机按媒体 URI 去重，保留服务端返回的来源映射，避免仅按同名曲合并不同版本。播放指令返回成功仅代表服务器受理。实际音质和播放状态依赖账号、服务器和目标设备。

服务器地址和令牌通过 Android Keystore 支持的 AES-GCM 加密保存到不参与备份的文件。令牌不写入搜索历史或浏览器地址。拒绝 HTTP 跳转，不关闭证书验证。重新打开应用后，可从「管理 → 刷新」检验凭据。401 表示需要重新授权，403 表示账号权限不足。请勿通过聊天发送访问令牌。

## 外部专辑核对

详情页点击「⋮」手动发起。Apple 台湾区按艺人检索专辑，再读取曲目。MusicBrainz 按歌手和标题查发行组，优先选同名且日期较早的正式发行版。聚合曲库需要配置服务器。请求涉及歌手、专辑名或发行编号，不上传本地音频。核对结果缓存在应用内，手动锁定顺序优先，不改音频标签。公共目录不提供下载地址。

匹配保留现场版等版本差异，允许伴唱和 Bonus Track 标注差异。Android 10 及以上支持简繁转换。曲名、歌手、专辑、时长、碟号或命中率无法满足校验时，保留原顺序。首次选择公共服务可能需要等待数秒。MusicBrainz 请求至少间隔 1.1 秒，遇到 503 最多再试一次，较长等待要求改由用户稍后重试。

## 复测

- JVM 测试用本地 HTTP 服务验证认证、拒绝跳转、来源映射、远端队列参数、目录匹配和冷却恢复。
- 在专用测试设备安装应用和签名一致的测试包后，运行 `adb shell am instrument -w -e preview assistant com.lenomusic.android.test/com.lenomusic.android.PlaybackSmoke`。该测试会重启应用进程，使用临时模拟服务器响应和独立凭据文件，另向 Apple 和 MusicBrainz 请求《魔杰座》元数据。以返回的各目录匹配数为准。
- 真实环境还需在自有服务器验证账号授权、在线音源、目标播放器以及曲目权限。测试账号无需管理员权限。
