<p align="center"><strong>简体中文</strong>　·　<a href="README.en.md" lang="en">English</a></p>

<p align="center">
  <img width="100%" src="docs/images/cover-masked.png" alt="NightWave · 夜航｜给散落各处的歌一个家。适用于 Android 手机和平板。">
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
  <a href="#play">播放</a> · <a href="#collection">音乐库</a> · <a href="#looks">外观</a> · <a href="#library">添加音乐</a> · <a href="#servers">连接 NAS</a> · <a href="#likes">收藏同步</a> · <a href="#lyrics">歌词</a> · <a href="#updates">更新</a>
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

<p align="center">开启动效后，按住封面边缘 3 秒就能固定角度，轻点一下即可回正。</p>

<a name="collection"></a>
<h2 align="center">边翻歌单，边切歌</h2>

<p align="center">从首页直达个人歌单，到音乐库翻看收藏的专辑和关注的歌手。<br>在音乐库顶部切换平台。迷你播放器在手机底栏上方，到了平板就移到左侧栏。</p>

<p align="center">
  <a href="docs/images/library-masked.png"><img width="100%" src="docs/images/library-masked.png" alt="左侧是手机音乐库，右侧是平板音乐库和首页，播放控件位于侧栏"></a>
</p>

<p align="center"><a href="docs/images/browse.jpg">查看平板首页和新碟列表</a><br><sub>部分截图摄于公测期间，正式版调整了首页和音乐库的布局。</sub></p>

<a name="looks"></a>
<h2 align="center">让界面跟着封面换色</h2>

<p align="center">打开「管理 → 外观与动效」，选「液态玻璃 → 流彩玻璃」。<br>切到《VISIONS》，封面里的橙色就会铺到整个播放页。</p>

<p align="center">
  <a href="docs/images/tilt.png"><img width="100%" src="docs/images/tilt.png" alt="横屏播放《VISIONS》时，倾斜的封面和橙色流彩背景"></a>
</p>

<p align="center">喜欢纯色背景？切到 <b>Miuix</b>，选「纯黑」或「柔白」，再挑一个主题色。<br>界面动效、轻量动效和触感反馈都能单独调整。</p>

<p align="center">
  <a href="docs/images/appearance-zh.jpg"><picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/appearance-zh.jpg">
    <img width="100%" src="docs/images/appearance-zh-light.jpg" alt="正在播放《Overwater》时，液态玻璃和 Miuix 浅色设置页对比">
  </picture></a>
</p>

<details>
<summary>查看平板上的浅色播放页和横屏时钟</summary>

<p align="center">
  <a href="docs/images/desk.jpg"><picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/desk.jpg">
    <img width="100%" src="docs/images/desk-light.jpg" alt="平板播放《Overwater》：左侧是浅色播放页，右侧是横屏时钟">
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

打开 **管理 → 管理来源**，点右上角的 **＋**，进入「选择服务器」。

- **音乐服务**：按曲库类型选 **飞牛音乐**、NightWave Server、Navidrome 或 Subsonic。
- **文件服务**：歌曲放在共享文件夹里？按 NAS 启用的协议选 WebDAV、SMB、SFTP、FTP 或 FTPS。

<p align="center">
  <a href="docs/images/servers-zh.png"><img width="100%" src="docs/images/servers-zh.png" alt="夜航「选择服务器」：音乐服务包括飞牛音乐、NightWave Server、Navidrome 和 Subsonic；文件服务包括 WebDAV、SMB、SFTP、FTP 和 FTPS。"></a>
</p>

**飞牛音乐**：填写「飞牛地址」，用音乐独立账号登录，或切到「NAS 授权」，点「前往飞牛授权」。

**SMB**：以共享路径 `\\NAS\Music` 为例，「服务器地址」填 `NAS`，「共享名称」填 `Music`。如果手机找不到 `NAS`，把「服务器地址」换成这台 NAS 的局域网 IP 地址。

### 下载到手机，离线听

第一次从服务器下载歌曲时，在系统文件选择器里授权夜航访问 `Music/NightWave`。夜航按歌手和专辑保存原文件，不转码。关闭播放缓存不会删除手动下载的歌曲。

### 内置音源一览

| 音源 | 定位 | 说明 |
| :--- | :--- | :--- |
| **🐧 音乐 / Spotify** | 在线音源 | 支持首页推荐、搜索和歌单同步。 |
| **kg音乐** | 在线音源 | 浏览歌单、播放和收藏。跨平台迁移可暂停并保留进度。 |
| **Subsonic** | 主音源 | 连接 Subsonic 服务器，浏览歌单、查看歌词。 |
| **Navidrome** | 主音源 | 连接 Navidrome 服务器，浏览歌单、查看歌词。 |
| **飞牛音乐（FN Music）** | 补充音源 | 可用音乐独立账号登录，也可以通过 NAS 授权。 |
| **NightWave Server** | 补充音源 | 连接 NightWave Server，同步歌单和歌词。 |
| **WebDAV** | 补充音源 | 可浏览网盘或自建目录里的音乐，尚未经过大规模验证。 |

<details>
<summary>🐧 音乐、Spotify、kg音乐和音乐插件的使用条件</summary>

- **🐧 音乐**：可扫码登录，也可以用已绑定的中国大陆手机号登录。可播放的歌曲和音质取决于账号权益。收藏歌曲或编辑歌单时，改动会同步到你的账号。
- **Spotify**：需要 Premium 账号。在 Spotify 应用设置里登记回调地址 `io.nightwave.orbitlab.nw://callback`，在[夜航的 Spotify 设置](docs/images/spotify-setup.svg)中只填 Client ID，再用浏览器完成授权。播放使用 Web Playback SDK 或 Spotify Connect，队列与本机曲库分开。
- **kg音乐** : 浏览歌单、播放和收藏。跨平台迁移可暂停并保留进度。
- **音乐插件**：在「我的音乐 → 管理 → 管理来源 → 音乐插件」导入。夜航不预装第三方音源插件，只支持部分 MusicFree 接口。已启用的插件可以收到搜索词，请只导入你信任的脚本。

</details>

<details>
<summary>常见问题：怎么排下一首、加载歌词、固定封面？</summary>

- **下一首听什么？** 从歌曲菜单选「下一首播放」，也可以在播放队列里长按拖动。没想好就试试首页的「夜航漫游」，让它从曲库里随机挑一首。
- **怎么加载歌词？** 夜航支持同步歌词和内嵌歌词，也可以手动导入 LRC 或 TXT。想让夜航自动找到同名歌词？例如，歌曲叫 `夏夜.flac`，就把歌词命名为 `夏夜.lrc`，放在同一文件夹里，再授权夜航访问该文件夹。
- **如何固定封面角度？** 开启动效后，在封面边缘按住 3 秒，松手后会保持倾角。收起再打开播放页，角度还在。轻点一下就能回正。

</details>

<a name="likes"></a>

## 同步喜欢的歌曲-新功能

在 **管理 → 同步喜欢的歌曲** 里，选好要同步到的平台，打开 **自动同步新收藏**。以后在夜航点红心，夜航就会在已登录的平台查找同一录音，加入那边的「我喜欢」。

比如你收藏的是录音室版，搜索结果却只有现场版，夜航会先跳过。你可以在同步记录里手动选版本。取消收藏时，夜航只尝试撤回这次新加的收藏，保留你之前已收藏的歌曲。

想把以前的收藏也带过去？点 **迁移已有收藏**，选来源和目标，预览后再确认。迁移可以暂停并保留进度，已添加的歌曲不会被夜航撤回。

<a name="lyrics"></a>

## 歌词与翻译

点播放页的专辑封面切换歌词，点队列按钮查看待播歌曲。播放 Spotify 时，开启 **跨平台查找歌词** 可从其他已登录的平台匹配歌词。

- **本地歌词**：在「无歌词」页面选择 **导入本地歌词**，支持 LRC 和 TXT，扩展名不分大小写。夜航会记住本机歌曲导入的歌词。要移除导入副本，播放这首歌时打开 **管理 → 歌词**。
- **密集歌词**：在 **管理 → 歌词** 开启后，可单独调整字号。同一屏能看到更多行，正在唱的那一行会高亮。
- **AI 补译**：夜航支持AI翻译歌词原文。在 **管理 → 歌词 → 翻译服务** 配置服务地址、密钥、模型和目标语言。打开 **有译文时显示翻译**，确认开启自动补译后，查看歌词时夜航会先等平台查找完成。只有正文有原文、整首正文都没有译文时，才会把去重后的歌词发给您的大模型提供商，可能产生费用。导入的歌词也可以使用AI补译。补译失败时点 **补译失败 · 查看原因** 可重试，不影响下一首。

### 把双语歌词写入本机音频

**将 AI 译文写入歌曲标签** 默认关闭。在 **管理 → 歌词** 开启后，选择并授权音乐文件夹。已有读取权限的目录也需要写入授权；其他目录可在 **歌词写入文件夹** 中添加，无需逐首授权。
夜航先显示译文，等歌曲自然播完、播放器释放文件后，才尝试用原文和对应译文替换旧歌词标签。暂停或手动切歌不会触发写入。支持可写的 FLAC、MP3、M4A、OGG 和 OPUS 文件。
**写入会修改原音频文件。** 夜航保留最近一次写入前的原音频备份，有备份时可在 **管理 → 歌词 → 原音频备份** 另存。关闭写入或清除译文缓存不会恢复旧标签。批量使用前，请另行备份音乐库。

<a name="updates"></a>

## 下载与安装

这份源码对应 **1.2.0（Build 133）**。正式发布后，从 [GitHub Releases](https://github.com/liZhongpin167/NightWave-Android/releases) 下载 `NightWave-1.2.0-133-Release.apk`。已安装同签名的 1.1.x 正式版可直接更新，不要先卸载。独立的「正式版测试」与正式版不共用登录、下载记录或迁移进度。

### 从 1.0.0 公测版升级

从 1.1.0 起，正式版更换了签名证书。1.0.0 公测版虽然包名相同，但无法直接覆盖升级。若遇到签名不匹配，重复下载也无法解决。

1. **先保留旧版。** 卸载会清除应用内的本地歌单、收藏、播放记录、音源配置和设置。「迁移已有收藏」只处理平台上的收藏，不会搬迁整套应用数据。
2. 把重要的曲目清单和设置另行记下，确认可以重新登录各平台。如果还需要原来的本地数据，请继续用公测版，先别卸载。
3. 确认可以清除这些数据后，再卸载公测版、安装正式版。共享存储里的音乐文件可以重新授权扫描。

包名不同的**独立 Beta 测试版**可以与正式版共存，不用卸载，数据也不会互通。

### 正式版后续更新

在 **管理 → 关于夜航** 里点 **检查更新**。夜航从 GitHub Releases 获取版本信息；下载并校验安装包后，由你确认安装。这里也可以调整「自动检查更新」和「仅 Wi-Fi 下载」。

---

<p align="center">我是一名爱听歌的大学生，用课余时间做了夜航。很高兴在这里遇见你。<br>夜色很长，愿音乐伴你远航。</p>

<p align="center"><a href="https://github.com/liZhongpin167">ZhongLiJan</a></p>

<p align="center"><sub><a href="LICENSE">原始代码许可</a> · <a href="THIRD_PARTY_NOTICES.md">第三方组件说明</a></sub></p>
