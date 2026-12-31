# Third-party notices

本项目使用 AndroidX / Jetpack Compose / Media3 / Room / WorkManager（Apache-2.0）、Kotlin 与 kotlinx.coroutines（Apache-2.0）、OkHttp 与 Coil（Apache-2.0）、SMBJ（Apache-2.0）、SSHJ（Apache-2.0）、Apache Commons Net（Apache-2.0）、Bouncy Castle（MIT 风格许可）及 SLF4J（MIT）。具体版本以 app/build.gradle.kts 为准，各组件版权属于其原作者。

Ubuntu 字体由 Ubuntu 字体项目提供，采用 Ubuntu Font Licence 1.0。完整许可随应用打包在 app/src/main/assets/licenses/Ubuntu-UFL.txt，字体文件位于 app/src/main/res/font。代码的 MIT 许可不改变字体许可。

音频标签使用 [Android TagLib](https://github.com/Kyant0/taglib)（io.github.kyant0:taglib:1.0.5，封装层 Apache-2.0）。底层 [TagLib](https://github.com/taglib/taglib) 为独立项目，其许可及版权以原生库随附说明为准。

测试封面为程序生成图形，测试音频为合成信号。

## QQ Music preview, Build 103 (2026-12-26)

QQ Music client components under com/lladlam/melox/core are from MiMo Music v1.3.1,
based on MeloX-Android (https://github.com/MeloX-Third/MeloX-Android), GPL-3.0.
Original notices and GPL terms are packaged in app/src/main/assets/licenses/MiMo-*.
Includes QQMusicPhoneAuthClient and its offline tests from the same source.
Changes: recognize nested verification fields and multiple error hints; specify phone authentication method and login type; show only typed status codes and localized sign-in failures, not raw responses; retain a distinct missing-link verification state; moved blocking playlist reads to IO, added missing-page checks;
adapted account metadata, playlists and on-demand text lyrics; kept the in-memory
session model and parser only; added nullable body checks for OkHttp 4; substituted a TLS-only network client and NightWave
Android Keystore storage. No MiMo resources, account data or binaries are shipped.
Phone login in Build 103 adapts Melodia by ShuiGongYU/Melodia contributors
(GPL-3.0), PR #414, QqAuthService.kt, QqCgiClient.kt, QqConfig.kt and QqPhoneAuthTest.kt.
https://github.com/ShuiGongYU/Melodia/commit/aa3f4006ad1ac67ce787aa0df496d932d7860954
NightWave changes, 2026-12-26: numbered Android request and response adapters,
app-local ID, real Android release and NightWave user agent; explicit user confirmation
after verification, one continuation, legacy response support and offline tests.
The GPL-3.0 text is included in assets/licenses/MiMo-GPL-3.0.txt.

This combined preview is distributed under GPL-3.0. The MIT license still applies
to the original standalone NightWave code. No affiliation with Tencent.

## QQ Music preview, Build 104 (2026-12-26)

Further adaptations from ShuiGongYU and the Melodia contributors, GPL-3.0:
https://github.com/ShuiGongYU/Melodia/tree/f4959c756c71b76c359718997880d5f4a23612d4
Reference services: QqAuthService, QqPlaylistService, QqSearchService, QqDiscoverService,
QqArtistService, QqAlbumService, QqLikeService and QqCommentService.
NightWave changes: subset of request and response mappings, account-scoped library,
pagination, membership, on-demand browsing, confirmed edits, read-only comments,
time-tagged text layers and integration with the existing player and shared views.
No Melodia binary, account credentials or music are included in this package.
License text: assets/licenses/MiMo-GPL-3.0.txt.

## Build 107 · Library and audio preferences
NightWave changes: shared library navigation and QQ album artwork size selection,
network-specific playback preferences and rendition reporting. The adapted
QQMusicPlaybackVkeyClient matches playback metadata to the selected rendition.
The official QQ Music handoff uses a public song page, not a media URL.
Existing source attributions and licenses above remain in effect.

## MusicOne · KuGou integration (Build 133)

MusicOne / HGODLK and contributors — GPL-3.0
[Upstream revision](https://github.com/HGODLK/MusicOne/commit/aaac6059fa8ba79783254f6f4959a0df2c173ec8)

NightWave uses the MusicOne source SDK and KuGou data adapter. NightWave handles
the UI, session boundaries and paging. The production build removes the two
KuGou trial logging functions. The full [GPL-3.0 license](app/src/main/assets/licenses/MusicOne-GPL-3.0.txt)
is also packaged in the app.

## ZXing

ZXing Core 3.5.3 (`com.google.zxing:core`), ZXing authors, Apache License 2.0.
See the [Apache 2.0 license](app/src/main/assets/licenses/ZXing-Apache-2.0.txt).
