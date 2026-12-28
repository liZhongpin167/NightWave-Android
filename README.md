<p align="center"><strong>简体中文</strong>　·　<a href="README.en.md" lang="en">English</a></p>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/cover-zh.jpg">
    <img width="100%" src="docs/images/cover-zh-light.jpg" alt="NightWave · 夜航｜给散落各处的歌一个家。适用于 Android 手机和平板。">
  </picture>
</p>

<p align="center">手机里的歌、飞牛 NAS 上的专辑、在线收藏的歌单，都能在 <b>NightWave · 夜航</b> 里听。<br>只想听本地音乐？不用登录，点 <b>扫描本机</b> 就好。</p>

<p align="center"><sub>适用于 Android 8.0 及以上版本的手机和平板</sub></p>

<p align="center">
  <a href="https://github.com/liZhongpin167/NightWave-Android/releases"><b>下载夜航</b></a>
  ·
  <a href="https://github.com/liZhongpin167/NightWave-Android/issues">问题反馈</a>
  ·
  <a href="https://github.com/liZhongpin167/NightWave-Android/releases">更新记录</a>
</p>

<p align="center">
  <a href="#play">播放</a> · <a href="#collection">音乐库</a> · <a href="#looks">外观</a> · <a href="#library">添加音乐</a> · <a href="#servers">连接 NAS</a> · <a href="#updates">更新</a>
</p>

<a name="play"></a>
<h2 align="center">同一首歌，两种屏幕</h2>

<p align="center">手机竖屏时，播放键就在封面下方。平板横屏时，封面在左，播放控件在右。<br>把设备横放在桌上，点播放页右上角的全屏按钮，夜航就成了桌面时钟。</p>

<p align="center">
  <a href="docs/images/player.jpg"><picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/player.jpg">
    <img width="100%" src="docs/images/player-light.jpg" alt="《Tomorrow Tonight》：左边是手机播放页，右上是平板播放页，右下是手机横屏时钟">
  </picture></a>
</p>

<p align="center"><a href="docs/images/tilt.png">开启动效后，按住封面边缘 3 秒就能固定角度，轻点一下即可回正。</a></p>

<a name="collection"></a>
<h2 align="center">边翻歌单，边切歌</h2>

<p align="center">手机上的迷你播放器就在底栏上方，平板上则在左侧栏。<br>在音乐库顶部，可以切换「我的音乐」、Spotify 和 QQ 音乐。</p>

<p align="center">
  <a href="docs/images/library.jpg"><picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/library.jpg">
    <img width="100%" src="docs/images/library-light.jpg" alt="手机与平板的音乐库，以及平板首页的夜航漫游和最近播放">
  </picture></a>
</p>

<p align="center"><a href="docs/images/browse.jpg">查看平板首页和新碟列表</a></p>

<a name="looks"></a>
<h2 align="center">让界面跟着封面换色</h2>

<p align="center">在 <b>管理 → 外观与动效</b> 里选 <b>液态玻璃 → 流彩玻璃</b>。<br>从《Overwater》切到《VISIONS》，侧栏也会从深绿变成暖橙。</p>

<p align="center">
  <a href="docs/images/color.jpg"><picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/color.jpg">
    <img width="100%" src="docs/images/color-light.jpg" alt="随专辑封面变色的绿色音乐库和橙色歌单">
  </picture></a>
</p>

<p align="center">喜欢纯色背景？切到 <b>Miuix</b>，选纯黑或纯白，再挑一个主题色。<br>界面动效、轻量动效和触感反馈都能单独调整。</p>

<p align="center">
  <a href="docs/images/appearance-zh.jpg"><picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/appearance-zh.jpg">
    <img width="100%" src="docs/images/appearance-zh-light.jpg" alt="播放《Overwater》时，液态玻璃和 Miuix 纯白设置页的对比">
  </picture></a>
</p>

<details>
<summary>查看平板上的纯白播放页和横屏时钟</summary>

<p align="center">
  <a href="docs/images/desk.jpg"><picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/desk.jpg">
    <img width="100%" src="docs/images/desk-light.jpg" alt="平板播放《Overwater》：左侧是纯白播放页，右侧是横屏时钟">
  </picture></a>
</p>

</details>

<a name="library"></a>

## 添加音乐

在 **音乐库** 顶部选 **我的音乐**，再打开 **管理 → 管理来源**。

### 听手机里的歌

选 **本机音乐 → 扫描本机**。如果只想扫描指定的文件夹，或想读取与歌曲放在同一目录的 LRC 歌词，选 **授权音乐文件夹**。

<a name="servers"></a>

### 连接 NAS 或音乐服务器

打开 **管理 → 管理来源**，点右上角的 **＋**，进入 **选择服务器**。

- **音乐服务**：可以选择 **飞牛音乐**、NightWave Server、Navidrome 或 Subsonic。
- **文件服务**：歌曲放在共享文件夹里？按 NAS 启用的协议选 WebDAV、SMB、SFTP、FTP 或 FTPS。

<p align="center">
  <a href="docs/images/servers-zh.png"><img width="100%" src="docs/images/servers-zh.png" alt="夜航「选择服务器」：音乐服务包括飞牛音乐、NightWave Server、Navidrome 和 Subsonic；文件服务包括 WebDAV、SMB、SFTP、FTP 和 FTPS。"></a>
</p>

**飞牛音乐**：填写 **飞牛地址**，用音乐独立账号登录。如果服务器支持，也可以选 **NAS 授权**，点 **前往飞牛授权**。

**SMB**：以共享路径 `\\NAS\Music` 为例，**服务器地址** 填 `NAS`，**共享名称** 填 `Music`。如果手机找不到 `NAS`，把服务器地址换成这台 NAS 的局域网 IP 地址。

### 下载到手机，离线听

第一次从服务器下载歌曲时，在系统文件选择器里授权夜航访问 `Music/NightWave`。夜航按歌手和专辑保存原文件，不转码。关闭播放缓存不会删除手动下载的歌曲。

### 在线听歌

打开 **管理 → 切换音乐平台**，选择 QQ 音乐或 Spotify。

<details>
<summary>QQ 音乐、Spotify 和音乐插件的使用条件</summary>

- **QQ 音乐**：用 QQ 或微信扫码登录，也可以使用中国大陆手机号登录。可播放的歌曲和音质取决于平台和账号权益。收藏歌曲或编辑歌单时，改动会同步到你的 QQ 音乐账号。
- **Spotify**：需要 Premium 账号。在 Spotify 应用设置里登记回调地址 `io.nightwave.orbitlab.nw://callback`，在[夜航的 Spotify 设置](docs/images/spotify-zh.png)中只填 Client ID，然后通过浏览器登录。夜航支持 Spotify Connect，可在不同设备之间接力播放。
- **音乐插件**：在 **我的音乐 → 管理 → 管理来源 → 音乐插件** 导入。夜航不预装第三方音源，支持部分 MusicFree 接口。已启用的插件可能会收到你的搜索词，请只导入你信任的插件。

</details>

<details>
<summary>常见问题：怎么排下一首、加载歌词、固定封面？</summary>

- **下一首听什么？** 从歌曲菜单选 **下一首播放**，也可以在播放队列里长按歌曲并拖动。没想好就试试首页的 **夜航漫游**，让它从曲库里随机挑一首。
- **怎么加载歌词？** 夜航支持同步歌词和内嵌歌词，也可以手动导入 LRC。比如歌曲叫 `Summer.flac`，就把歌词命名为 `Summer.lrc`，放在同一文件夹里，再授权夜航访问该文件夹。
- **如何固定封面角度？** 开启动效后，在封面边缘按住 3 秒，松手后会保持倾角。收起再打开播放页，角度还在。轻点一下就能回正。

</details>

<a name="updates"></a>

## 更新夜航

夜航默认会自动检查更新，但不会自动安装。想先听完这首歌？点 **稍后提醒** 就好。

准备更新时，点 **下载更新包**。校验通过后，再点 **安装更新**，按系统提示确认。

打开 **管理 → 关于夜航**，可以手动 **检查更新**、查看 **版本更新记录**，也可以调整 **自动检查更新** 和 **仅 Wi-Fi 下载**。

> 也可以在 [GitHub Releases](https://github.com/liZhongpin167/NightWave-Android/releases) 下载最新安装包。

---

## 💬 问题反馈

夜航正在公开测试。如果你碰到了问题，或是有让夜航更好用的点子，欢迎在 [GitHub Issues](https://github.com/liZhongpin167/NightWave-Android/issues) 提出改进！

反馈问题时，下面这些信息能帮夜航复现你遇到的情况：

- 手机或平板型号
- Android 系统版本
- 夜航版本号
- 操作步骤、预期结果和实际发生的情况
- 相关截图或日志（如有）


## 👥 开发者与鸣谢

### 开发者

- **ZhongLiJan**（[@liZhongpin167](https://github.com/liZhongpin167)）

### 测试鸣谢

感谢每一位试用夜航、反馈问题和提出建议的朋友。你们在不同设备上发现的问题，能帮助夜航做得更好。

### 开源项目致谢

感谢以下开源项目及其贡献者：

- Jetpack Compose
- AndroidX Media3 / ExoPlayer
- Kotlin / Kotlin Coroutines
- OkHttp
- Coil
- Room
- Android TagLib
- SMBJ
- SSHJ
- MiMo Music
- MeloX-Android
- Melodia

也感谢每一位为开源社区贡献时间和心力的朋友。

## 📄 开源协议

NightWave · 夜航的原始独立代码采用 MIT 许可证。包含 GPL-3.0 组件的整合版按 GNU 通用公共许可证第 3 版（GPL-3.0）分发。

第三方代码、依赖、字体及其他资源保留各自的版权和许可声明。

- [原始代码许可（MIT）](LICENSE)
- [第三方组件与许可说明](THIRD_PARTY_NOTICES.md)
- [GNU 通用公共许可证第 3 版](https://www.gnu.org/licenses/gpl-3.0.html)

## ⚠️ 免责声明

NightWave · 夜航是由本人独立开发的第三方音乐播放器，与所接入的平台及服务提供商没有官方合作或隶属关系。

- 夜航本身不提供音乐资源，也不拥有在线音乐内容的版权。
- 在线音乐、专辑封面、歌词及相关元数据的版权归各自的权利人所有。
- 在线服务的可用性、播放权限及音质取决于平台规则和你的账号权益。
- 请遵守各平台的服务条款，并确保你有权访问和使用所添加的音乐资源。
- 第三方音乐插件由各自的开发者提供，导入前请确认来源可信。
- 第三方服务可能因接口调整、地区限制或其他原因发生变化。

---

<p align="center">我是一名爱听歌的大学生，夜航是用一点一点课余时间做出来的音乐播放器。</p>

<p align="center">起初，我只是想给自己做一个喜欢的播放器。<br>后来，我也想把它分享给同样热爱音乐的人。</p>

<p align="center">夜航或许还不够完美，但我很期待听到你的声音。</p>

<p align="center"><strong>夜色很长，愿音乐伴你远航。</strong></p>
