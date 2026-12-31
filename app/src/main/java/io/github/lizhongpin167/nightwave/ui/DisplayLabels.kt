package io.github.lizhongpin167.nightwave.ui

import androidx.compose.runtime.Composable
import io.github.lizhongpin167.nightwave.R

// Compatibility boundary for pre-localization UI keys. Never pass artist, track,
// playlist or user-provided source names here. Never feed the result into navigation.
@Composable internal fun displayLabel(key:String):String = language().label(key)

internal fun UiLanguage.label(key:String):String {
    if (key == "歌词显示") return res.getString(R.string.lyrics_display)
    io.github.lizhongpin167.nightwave.provider.kugou.KgProblem.parse(key)?.let {
        return "$key · " + res.getString(it.label)
    }
    if (current != Language.EN || key.none { it in '一'..'鿿' }) return key
    val id=when(key) {
        "QQ 音乐" -> R.string.qq_title
        "酷狗音乐" -> R.string.kg_title
        "酷狗音乐暂时无法播放这首歌" -> R.string.kg_error_play
        "播放器准备中，请稍后重试" -> R.string.kg_not_ready
        "请先登录酷狗音乐" -> R.string.kg_need_login
        "暂不支持修改酷狗收藏" -> R.string.kg_likes_readonly
        "搜索酷狗曲库" -> R.string.kg_search
        "扫码登录，听收藏和歌单" -> R.string.qq_intro
        "QQ 音乐暂时无法播放这首歌，请检查账号权益或网络" -> R.string.qq_error_play
        "语言" -> R.string.language
        "继续" -> R.string.action_continue
        "上一步" -> R.string.previous
        "跟随系统" -> R.string.follow_system
        "来信" -> R.string.letter_title
        "夜航" -> R.string.app_name
        "返回夜航" -> R.string.return_nw
        "从哪里开始听？" -> R.string.source_question
        "怎样接入？" -> R.string.access
        "音乐存在哪里？" -> R.string.storage_question
        "用哪个平台听歌？" -> R.string.online_question
        "选择服务器" -> R.string.pick_server
        "音乐服务" -> R.string.music_services
        "文件服务" -> R.string.file_services
        "我的音乐" -> R.string.my_music
        "在线听歌" -> R.string.online
        "听本地音乐，或连接您的服务器" -> R.string.my_music_intro
        "发现好歌，重温您的收藏" -> R.string.online_intro
        "本机音乐" -> R.string.device
        "扫描设备中的音乐文件" -> R.string.device_intro
        "连接服务器" -> R.string.server_connect
        "连接您的私人音乐库" -> R.string.private_lib
        "连接您的文件服务器" -> R.string.files_intro
        "连接账号，收听歌单与收藏" -> R.string.spotify_intro
        "选一个您喜欢的界面风格" -> R.string.style_question
        "试试指尖的节奏" -> R.string.feel_question
        "怎么称呼您？" -> R.string.profile_question
        "正在保存…" -> R.string.setting_up
        "完成设置，进入 NightWave" -> R.string.finish
        "音乐可以来自不同的地方" -> R.string.many_sources
        "拖动进度条，看光点跟着指尖走" -> R.string.drag
        "首页问候预览" -> R.string.preview_greeting
        "早上好" -> R.string.morning
        "中午好" -> R.string.noon
        "下午好" -> R.string.afternoon
        "晚上好" -> R.string.evening
        "首页" -> R.string.home
        "音乐库" -> R.string.library
        "管理" -> R.string.manage
        "偏好设置" -> R.string.language_settings
        "外观与动效" -> R.string.appearance_motion
        "首页与内容" -> R.string.home_edit
        "播放队列已变化，请重试" -> R.string.queue_changed
        "请先播放一首歌" -> R.string.queue_empty_first
        "正在播放这首歌" -> R.string.queue_same
        "已安排为下一首" -> R.string.queue_added
        "关于夜航" -> R.string.about
        "管理来源" -> R.string.manage_sources
        "音源管理" -> R.string.source_manager
        "全部来源" -> R.string.all_sources
        "切换音乐平台" -> R.string.switch_provider
        "下载管理" -> R.string.downloads
        "下载目录" -> R.string.download_path
        "播放缓存" -> R.string.cache
        "播放与下载" -> R.string.playback_downloads
        CACHE_DOWNLOAD_ROUTE -> R.string.routes13_cache_downloads
        "音质" -> R.string.quality
        "睡眠定时" -> R.string.sleep_timer
        "夜航漫游" -> R.string.drift
        "挖掘专辑" -> R.string.discover
        "我的收藏" -> R.string.favorites
        "最近播放" -> R.string.recents
        "最近添加" -> R.string.added
        "全部歌曲" -> R.string.songs
        "歌手" -> R.string.artists
        "专辑" -> R.string.albums
        "风格" -> R.string.genres
        "文件夹" -> R.string.folders
        "我的歌单" -> R.string.playlists
        "已下载" -> R.string.downloaded
        "外观" -> R.string.look
        "搜索" -> R.string.search
        "全部" -> R.string.all
        "返回" -> R.string.back
        "液态玻璃" -> R.string.glass
        "流彩玻璃" -> R.string.prism
        "纯黑" -> R.string.black
        "柔白" -> R.string.white
        "主题色" -> R.string.accent
        "界面与背景动效" -> R.string.motion
        "触感反馈" -> R.string.touch
        "预测性返回" -> R.string.predictive
        "播放页动画" -> R.string.player_motion
        "播放进度条" -> R.string.playback_bar
        "播放背景" -> R.string.player_wall
        "跟随封面颜色" -> R.string.cover_color
        "歌词发光" -> R.string.lyric_glow
        "歌词进度条" -> R.string.lyric_bar
        "隐藏专辑封面" -> R.string.hide_art
        "主界面背景" -> R.string.backdrop
        "背景模糊" -> R.string.bg_blur
        "背景亮度" -> R.string.bg_brightness
        "背景不透明度" -> R.string.bg_opacity
        "封面背景模糊" -> R.string.cover_blur
        "轻弹入" -> R.string.pop
        SOUND_ROUTE -> R.string.playback_sound
        LIKE_SYNC_ROUTE -> R.string.like_sync
        MIGRATION_ROUTE -> R.string.migration_title
        "预加载下一首" -> R.string.preload
        "交叉淡化" -> R.string.crossfade
        "淡入淡出" -> R.string.fade
        "音量均衡" -> R.string.volume
        "淡化时长" -> R.string.duration
        "歌词" -> R.string.lyrics
        "低频" -> R.string.low
        "中频" -> R.string.middle
        "高频" -> R.string.high
        "仅 Wi-Fi 下载" -> R.string.wifi_only
        "飞牛音乐" -> R.string.fn_music
        "飞牛地址" -> R.string.fn_address
        "服务器地址" -> R.string.server_address
        "用户名" -> R.string.username
        "用户名（可选）" -> R.string.username_opt
        "密码" -> R.string.password
        "密码（留空保留）" -> R.string.password_opt
        "显示密码" -> R.string.password_show
        "隐藏密码" -> R.string.password_hide
        "连接成功" -> R.string.connected
        "正在连接并验证…" -> R.string.checking
        "音乐账号" -> R.string.music_login
        "NAS 授权" -> R.string.nas_auth
        "前往飞牛授权" -> R.string.fn_auth
        "音乐独立账号" -> R.string.fn_username
        "共享名称" -> R.string.share_name
        "音乐目录（可稍后选择）" -> R.string.music_path
        "私钥口令" -> R.string.private_key
        "端口（默认 22）" -> R.string.port_sftp
        "端口（默认 21）" -> R.string.port_ftp
        "端口（默认 990）" -> R.string.port_ftps
        "端口（默认 445）" -> R.string.port_smb
        "更换并扫描" -> R.string.change_scan
        "查看证书" -> R.string.cert
        "重新核对证书" -> R.string.recheck
        "切换协议" -> R.string.protocol
        "授权音乐文件夹" -> R.string.authorize_folder
        "音乐插件" -> R.string.music_plugin
        "来源设置" -> R.string.source_settings
        "重新扫描" -> R.string.rescan
        "扫描本机" -> R.string.scan
        "读取完成" -> R.string.scan_done
        "目录已索引" -> R.string.indexed
        "尚未扫描" -> R.string.not_scanned
        "正在读取曲目信息" -> R.string.reading
        "正在索引" -> R.string.loading
        "该来源暂时没有歌曲" -> R.string.no_music
        "未找到匹配歌曲" -> R.string.no_match
        "我的曲库" -> R.string.my_lib
        "云端音乐" -> R.string.cloud_music
        "端口范围为 1–65535" -> R.string.wrong_port
        "请检查 IP、端口和协议" -> R.string.bad_address
        "HTTPS 验证失败，请核对证书、域名或端口" -> R.string.tls_error
        "移动网络" -> R.string.mobile
        "歌单" -> R.string.playlist
        "收藏" -> R.string.liked
        "最近" -> R.string.recent
        "综合" -> R.string.general
        "标题" -> R.string.track_title
        "快捷歌单" -> R.string.quick_lists
        "最近常听" -> R.string.top_songs
        "偏爱的歌手" -> R.string.preferred_artists
        "收藏专辑" -> R.string.saved_albums
        "最近收藏" -> R.string.newly_saved
        "半年挚爱" -> R.string.half_year
        "长期偏爱" -> R.string.long_term
        "收藏里的专辑" -> R.string.albums_liked
        "快捷入口" -> R.string.shortcuts
        "私人服务器" -> R.string.private_servers
        "原始音质" -> R.string.original_quality
        "音乐插件音质" -> R.string.plugin_quality
        "编辑歌单" -> R.string.edit_playlist
        "当前来源没有匹配的歌曲" -> R.string.no_results
        "当前来源暂无此类内容" -> R.string.empty_category
        "这份歌单暂无可播放歌曲" -> R.string.playlist_empty
        "下载任务" -> R.string.tasks
        "Spotify 设置" -> R.string.s_settings
        "刷新" -> R.string.s_refresh
        else -> return InterfaceEnglish.get(res).render(key)
    }
    return res.getString(id)
}
