<p align="center"><a href="README.md" lang="zh-CN">简体中文</a>　·　<strong>English</strong></p>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/cover-en.jpg">
    <img width="100%" src="docs/images/cover-en-light.jpg" alt="NightWave · 夜航 | A home for all your music. For Android phones and tablets.">
  </picture>
</p>

<p align="center">With <b>NightWave · 夜航</b>, you can play songs on your phone, albums on your fnOS NAS, and playlists you’ve saved online.<br>Just want to play local music? Tap <b>Scan Device</b>. No sign-in needed.</p>

<p align="center"><sub>For phones and tablets running Android 8.0 or later</sub></p>

<p align="center">
  <a href="https://github.com/liZhongpin167/NightWave-Android/releases"><b>Download NightWave</b></a>
  ·
  <a href="https://github.com/liZhongpin167/NightWave-Android/issues">Report an issue</a>
  ·
  <a href="https://github.com/liZhongpin167/NightWave-Android/releases">Release notes</a>
</p>

<p align="center">
  <a href="#play">Player</a> · <a href="#collection">Library</a> · <a href="#looks">Appearance</a> · <a href="#library">Add music</a> · <a href="#servers">Connect to a NAS</a> · <a href="#updates">Updates</a>
</p>

<a name="play"></a>
<h2 align="center">One song, two screens</h2>

<p align="center">Hold your phone upright and the play button sits below the cover. Turn your tablet sideways and the cover sits on the left, with playback controls on the right.<br>Set either device on your desk in landscape and tap the full-screen button at the top right of the player to turn NightWave into a desk clock.</p>

<p align="center">
  <a href="docs/images/player.jpg"><picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/player.jpg">
    <img width="100%" src="docs/images/player-light.jpg" alt="Tomorrow Tonight on a phone (left), a tablet (top right), and a phone in landscape clock mode (bottom right)">
  </picture></a>
</p>

<p align="center"><a href="docs/images/tilt.png">With motion on, hold the edge of the cover for 3 seconds to pin its angle. Tap once to reset it.</a></p>

<a name="collection"></a>
<h2 align="center">Skip tracks while you browse playlists</h2>

<p align="center">The mini player sits above the navigation bar on your phone and in the left sidebar on your tablet.<br>Switch between My Music, Spotify, and QQ Music at the top of the Library tab.</p>

<p align="center">
  <a href="docs/images/library-en.jpg"><picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/library-en.jpg">
    <img width="100%" src="docs/images/library-en-light.jpg" alt="The library on a phone and a tablet, plus the tablet home screen with NightWave Drift and Recently Played">
  </picture></a>
</p>

<p align="center"><a href="docs/images/browse.jpg">See the tablet home screen and new albums</a></p>

<a name="looks"></a>
<h2 align="center">Let the cover set the colors</h2>

<p align="center">Go to <b>Manage → Appearance &amp; Motion</b> and choose <b>Liquid Glass → Prismatic Glass</b>.<br>Switch from Overwater to VISIONS and the sidebar shifts from deep green to warm orange.</p>

<p align="center">
  <a href="docs/images/color-en.jpg"><picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/color-en.jpg">
    <img width="100%" src="docs/images/color-en-light.jpg" alt="A green library and an orange playlist, with colors drawn from the album covers">
  </picture></a>
</p>

<p align="center">Prefer a solid background? Switch to <b>Miuix</b>, choose black or white, and pick an accent color.<br>You can adjust interface motion, reduced effects, and haptic feedback separately.</p>

<p align="center">
  <a href="docs/images/appearance-en.jpg"><picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/appearance-en.jpg">
    <img width="100%" src="docs/images/appearance-en-light.jpg" alt="Miuix appearance settings and the white player showing Overwater">
  </picture></a>
</p>

<details>
<summary>See the white tablet player and landscape clock</summary>

<p align="center">
  <a href="docs/images/desk.jpg"><picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/desk.jpg">
    <img width="100%" src="docs/images/desk-light.jpg" alt="Overwater on a tablet: the white player on the left and the landscape clock on the right">
  </picture></a>
</p>

</details>

<a name="library"></a>

## Add your music

Select **My Music** at the top of the **Library** tab, then open **Manage → Manage Sources**.

### Play music on your phone

Choose **On This Device → Scan Device**. To scan specific folders or load LRC lyrics stored alongside your tracks, choose **Grant Folder Access**.

<a name="servers"></a>

### Connect to a NAS or music server

Go to **Manage → Manage Sources** and tap **+** in the upper right to open **Choose a Server**.

- **Music Services:** Choose **FN Music**, NightWave Server, Navidrome, or Subsonic.
- **File Services:** For music in a shared folder, choose the protocol your NAS uses: WebDAV, SMB, SFTP, FTP, or FTPS.

<p align="center">
  <a href="docs/images/servers-en.png"><img width="100%" src="docs/images/servers-en.png" alt="Choose a Server in NightWave. Music Services: FN Music, NightWave Server, Navidrome, and Subsonic. File Services: WebDAV, SMB, SFTP, FTP, and FTPS."></a>
</p>

**FN Music:** Enter your **FN address** and sign in with your music account. If your server supports it, you can also select **NAS access** and tap **Authorize with FN**.

**SMB:** For a shared folder such as `\\NAS\Music`, set **Server address** to `NAS` and **Share name** to `Music`. If your phone can’t find `NAS` by name, enter its local IP address instead.

### Download to your phone for offline listening

The first time you download a track from your server, grant NightWave access to `Music/NightWave` in the Android folder picker. NightWave saves the original files by artist and album without transcoding them. Turning off the playback cache won’t delete your downloads.

### Stream music

Open **Manage → Switch Service** and choose QQ Music or Spotify.

<details>
<summary>Requirements for QQ Music, Spotify, and music plugins</summary>

- **QQ Music:** Scan the QR code with QQ or WeChat, or sign in with a mainland Chinese phone number. Available tracks and audio quality depend on the service and your account. Likes and playlist edits sync to your QQ Music account.
- **Spotify:** You’ll need a Premium account. Register `io.nightwave.orbitlab.nw://callback` as a redirect URI in your Spotify app settings. Enter only the Client ID in [NightWave’s Spotify settings](docs/images/spotify-zh.png), then sign in through your browser. Use Spotify Connect to pick up playback on another device.
- **Music plugins:** Import plugins under **My Music → Manage → Manage Sources → Music Plugins**. NightWave ships without third-party source plugins and supports a subset of the MusicFree API. Enabled plugins may receive your search terms, so only import plugins you trust.

</details>

<details>
<summary>FAQ: choosing the next song, loading lyrics, and pinning the cover</summary>

- **What plays next?** Choose **Play next** from a song’s menu or press and hold a track in the queue to move it. Can’t decide? Try **NightWave Drift** on the Home screen for a random pick from your library.
- **How do I load lyrics?** NightWave reads synced and embedded lyrics. You can also import an LRC file. For example, save `Summer.flac` and `Summer.lrc` in the same folder, then grant NightWave access to it.
- **How do I pin the cover angle?** With motion on, hold the edge of the cover for 3 seconds. It stays tilted when you let go, even if you close and reopen the player. Tap once to reset it.

</details>

<a name="updates"></a>

## Update NightWave

By default, NightWave checks for updates but never installs them on its own. Want to finish the song first? Tap **Remind me later**.

When you’re ready, tap **Download update**. Once NightWave verifies the download, tap **Install update** and follow the Android prompts.

Go to **Manage → About NightWave** to **Check for updates**, view **Version history**, or change the **Check automatically** and **Download on Wi-Fi only** settings.

> You can also download the latest APK from [GitHub Releases](https://github.com/liZhongpin167/NightWave-Android/releases).

---

## 💬 Feedback

NightWave is in public beta. If you run into a problem or have an idea for making NightWave easier to use, please share it on [GitHub Issues](https://github.com/liZhongpin167/NightWave-Android/issues)!

When reporting a bug, please include these details to help reproduce the problem in NightWave:

- Phone or tablet model
- Android version
- NightWave version
- What you did, what you expected, and what happened instead
- Relevant screenshots or logs, if available


## 👥 Developers & Acknowledgements

### Developer

- **ZhongLiJan** ([@liZhongpin167](https://github.com/liZhongpin167))

### Beta Testers

Thank you to everyone who’s tried NightWave, reported bugs, and suggested improvements. The issues you spot across different devices help make NightWave better.

### Open Source Credits

Thank you to the contributors behind these open source projects:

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

Thanks also to everyone who contributes their time and energy to the open source community.

## 📄 License

NightWave’s original standalone code is licensed under the MIT License. The combined version that includes GPL-3.0 components is distributed under the GNU General Public License, version 3 (GPL-3.0).

Third-party code, dependencies, fonts, and other assets retain their own copyright and license notices.

- [Original code license (MIT)](LICENSE)
- [Third-party components and license notices](THIRD_PARTY_NOTICES.md)
- [GNU General Public License v3.0](https://www.gnu.org/licenses/gpl-3.0.html)

## ⚠️ Disclaimer

NightWave · 夜航 is a third-party music player I developed independently. It has no official affiliation or partnership with any of the platforms or service providers it connects to.

- NightWave does not supply music or own the rights to music available online.
- Copyright in online music, album artwork, lyrics, and related metadata belongs to the respective rights holders.
- Service availability, playback access, and audio quality depend on each platform’s policies and your account privileges.
- Follow each platform’s terms of service and make sure you have permission to access and use the music you add.
- Third-party developers provide their own music plugins. Check that you trust the source before importing a plugin.
- Third-party services may change because of API updates, regional restrictions, or other factors.

---

<p align="center">I’m a college student who loves music. I built NightWave little by little, whenever I could find a spare moment.</p>

<p align="center">At first, I just wanted to make a music player I’d enjoy using.<br>Later, I wanted to share it with others who love music as much as I do.</p>

<p align="center">NightWave isn’t perfect yet, and I’d love to hear what you think.</p>

<p align="center"><strong>The night is long. May music keep you company on your voyage.</strong></p>
