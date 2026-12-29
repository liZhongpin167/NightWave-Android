<p align="center"><a href="README.md" lang="zh-CN">简体中文</a>　·　<strong>English</strong></p>

<p align="center">
  <img width="100%" src="docs/images/cover-masked.png" alt="NightWave · 夜航 | A home for all your music. For Android phones and tablets.">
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

<p align="center">On your phone, the controls sit below the cover. On a tablet, they sit beside it.<br>Set either device on your desk in landscape and tap the full-screen button for a clock with music controls.</p>

<p align="center">
  <a href="docs/images/player.jpg"><picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/player.jpg">
    <img width="100%" src="docs/images/player-light.jpg" alt="Tomorrow Tonight on a phone (left), a tablet (top right), and a phone in clock mode (bottom right)">
  </picture></a>
</p>

<p align="center">With motion on, hold the edge of the cover for three seconds to pin its angle. Tap to reset it.</p>

<a name="collection"></a>
<h2 align="center">Keep the player in reach</h2>

<p align="center">Jump into your playlists from Home. Open Library to browse saved albums and artists you follow, or switch services at the top.<br>The mini player sits above the navigation bar on phones and in the sidebar on tablets.</p>

<p align="center">
  <a href="docs/images/library-masked.png"><img width="100%" src="docs/images/library-masked.png" alt="Phone library on the left, with the tablet library, Home screen, and sidebar player on the right"></a>
</p>

<p align="center"><a href="docs/images/browse.jpg">See the tablet home screen and new albums</a><br><sub>Some screenshots show the public beta. Home and Library have new layouts in 1.1.0.</sub></p>

<a name="looks"></a>
<h2 align="center">Let the artwork set the tone</h2>

<p align="center">Go to <b>Manage → Appearance &amp; Motion</b> and choose <b>Liquid Glass → Prismatic Glass</b>.<br>Play <i>VISIONS</i> and the orange from the cover fills the player.</p>

<p align="center">
  <a href="docs/images/tilt.png"><img width="100%" src="docs/images/tilt.png" alt="The tilted cover of VISIONS against an orange background in landscape mode"></a>
</p>

<p align="center">Prefer a solid background? Switch to <b>Miuix</b>, choose <b>Black</b> or <b>Soft white</b>, and pick an accent color.<br>You can adjust motion, reduced effects, and haptic feedback separately.</p>

<p align="center">
  <a href="docs/images/appearance-en.jpg"><picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/appearance-en.jpg">
    <img width="100%" src="docs/images/appearance-en-light.jpg" alt="Miuix settings and the white player showing Overwater">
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

Choose **On This Device → Scan Device**. To scan only certain folders or load LRC lyrics stored alongside your tracks, choose **Grant Folder Access** instead.

<a name="servers"></a>

### Connect to a NAS or music server

Go to **Manage → Manage Sources** and tap **+** in the upper right to open **Choose a Server**.

- **Music Services:** Choose the service you use to manage your library: **FN Music**, NightWave Server, Navidrome, or Subsonic.
- **File Services:** For a shared folder, choose the protocol your NAS uses: WebDAV, SMB, SFTP, FTP, or FTPS.

<p align="center">
  <a href="docs/images/servers-en.png"><img width="100%" src="docs/images/servers-en.png" alt="Choose a Server in NightWave. Music Services: FN Music, NightWave Server, Navidrome, and Subsonic. File Services: WebDAV, SMB, SFTP, FTP, and FTPS."></a>
</p>

**FN Music:** Enter your **FN address** and sign in with your music account. If your server allows it, you can also select **NAS access** and tap **Authorize with FN**.

**SMB:** If you open `\\NAS\Music` on your computer, enter `NAS` for **Server address** and `Music` for **Share name**. If your phone can’t find `NAS` by name, enter its local IP address instead.

### Listen offline

The first time you download a track from your server, grant NightWave access to `Music/NightWave` in the Android folder picker. NightWave saves the original files by artist and album without transcoding them. Turning off the playback cache won’t delete your downloads.

### Built-in music sources

| Source | Role | Features |
| :--- | :--- | :--- |
| **🐧 / Spotify** | Primary | Home recommendations, search, and playlist sync. Sync on 🐧 can be unreliable. Switch between services in the Library; each has its own playback queue. |
| **Subsonic** | Primary | Connect to a Subsonic server to browse playlists and view lyrics. |
| **Navidrome** | Primary | Connect to a Navidrome server to browse playlists and view lyrics. |
| **FN Music** | Additional | Sign in with your FN Music account or authorize access through your NAS. |
| **NightWave Server** | Additional | Sync playlists and lyrics with your NightWave Server. |
| **WebDAV** | Additional | Browse music on a cloud drive or a self-hosted server. Large-scale testing is still limited. |

<details>
<summary>Requirements for 🐧 Music, Spotify, and music plugins</summary>

- **🐧 Music:** Scan the QR code or sign in with a mainland Chinese phone number linked to your account. Available tracks and audio quality depend on your account privileges. Likes and playlist edits sync to your account.
- **Spotify:** You need Spotify Premium. Register `io.nightwave.orbitlab.nw://callback` as a redirect URI in your Spotify app settings. Enter only the Client ID in [NightWave’s Spotify settings](docs/images/spotify-setup.svg), then authorize access in your browser. Playback uses the Web Playback SDK or Spotify Connect. The Spotify queue is separate from your local library’s queue.
- **Music plugins:** Import a plugin under **My Music → Manage → Manage Sources → Music Plugins**. NightWave doesn’t bundle third-party source plugins and supports only part of the MusicFree API. Enabled plugins can receive your search terms, so only import scripts you trust.

</details>

<details>
<summary>FAQ: rearranging the queue, loading lyrics, and pinning the cover</summary>

- **Pick the next track.** Choose **Play next** from a song’s menu or press and hold a track in the queue to move it. Can’t decide? Try **NightWave Drift** on the Home screen for a random pick from your library.
- **Follow the lyrics.** NightWave reads synced and embedded lyrics. You can also import an LRC file. To load lyrics alongside a track, give both files the same name, such as `Summer.flac` and `Summer.lrc`, then grant access to their folder.
- **Tilt the artwork.** With motion enabled, hold the edge of the cover for three seconds to pin the angle. It stays tilted even if you close and reopen the player. Tap once to reset it.

</details>

<a name="updates"></a>

## Download and install

Look for **1.1.0 (Build 131)** on [GitHub Releases](https://github.com/liZhongpin167/NightWave-Android/releases) and download `NightWave-1.1.0-131-Release.apk`. If this is your first install, open the APK and follow the Android prompts.

### Moving from the 1.0.0 public beta

I couldn’t recover the password for the public beta’s signing keystore, so I’m using a new key starting with 1.1.0. The package name is unchanged, but Android won’t install the new build over the old one. Downloading it again won’t fix a signature mismatch. I’m sorry for the extra work.

1. **Keep the beta installed for now.** Uninstalling clears local playlists, favorites, listening history, source settings, and preferences. There’s no full migration tool in this release.
2. Save a separate record of important track lists and settings, and make sure you can sign back in. If you still need the local data, keep using the public beta.
3. Once you’re ready to clear that data, uninstall the public beta and install the stable APK. Grant access again to rescan music files in shared storage.

The **separate Beta app** has a different package name. It can stay installed alongside the stable release. The two apps don’t share data.

### Future stable updates

Go to **Manage → About NightWave → Check for updates**. NightWave checks GitHub Releases and verifies the downloaded APK. You decide when to install it. You can also adjust **Check automatically** and **Download on Wi-Fi only** here.

---

<p align="center">I’m a college student who loves music. I built NightWave between classes. I’m glad you’re here.<br>May music keep you company tonight.</p>

<p align="center"><a href="https://github.com/liZhongpin167">ZhongLiJan</a></p>

<p align="center"><sub><a href="LICENSE">Original code license</a> · <a href="THIRD_PARTY_NOTICES.md">Third-party notices</a></sub></p>
