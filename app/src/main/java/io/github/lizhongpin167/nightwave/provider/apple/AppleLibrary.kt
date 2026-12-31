package io.github.lizhongpin167.nightwave.provider.apple

import androidx.activity.ComponentActivity
import androidx.compose.ui.viewinterop.AndroidView
import io.github.lizhongpin167.nightwave.BuildConfig
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.ui.*
import io.github.lizhongpin167.nightwave.ui.Text
import kotlinx.coroutines.*

@Composable
internal fun AppleLibrary(appearance: Appearance, host: ComponentActivity) {
    val catalog = remember { AppleCatalog(BuildConfig.MUSIC_TOKEN_ENDPOINT) }
    val port = remember { ApplePort() }
    val scope = rememberCoroutineScope()
    // No tokens in saved instance state, intents sent to a browser, preferences or logs.
    var web by remember { mutableStateOf<AppleWeb?>(null) }
    var session by remember { mutableStateOf<Credentials?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var rows by remember { mutableStateOf(emptyList<Track>()) }
    var next by remember { mutableStateOf<Int?>(null) }
    var expanded by remember { mutableStateOf(false) }
    var effects by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val state by port.state.collectAsState()
    val track = state.metadata
    val art = track?.cover.orEmpty()
    val picker = LocalModePicker.current
    DisposableEffect(port) { onDispose { port.clear(); web?.release() } }
    LaunchedEffect(track, state.buffering, state.playing, state.error) {
        if (track != null && state.error.isBlank()) {
            var remaining = 100
            while (isActive) {
                port.update()
                if (port.state.value.buffering && --remaining <= 0) {
                    port.failed()
                    break
                }
                delay(if (state.playing || state.buffering) 250 else 1000)
            }
        }
    }

    fun disconnect() {
        expanded = false
        if (session == null) web?.release()
        session = null
        web = null
        rows = emptyList()
        next = null
        error = ""
        port.clear(signOut = true)
    }
    fun load(tokens: Credentials, offset: Int) {
        busy = true
        error = ""
        scope.launch {
            try {
                val page = withContext(Dispatchers.IO) { catalog.page(tokens, offset) }
                if (offset == 0) {
                    port.attach(requireNotNull(web))
                    session = tokens
                }
                rows = (rows + page.tracks).distinctBy { it.id }
                next = page.next
            } catch (e: CancellationException) { throw e }
            catch (e: MusicFailure) {
                error = when (e.status) {
                    401, 403 -> { disconnect(); "授权无效，请检查开发者配置、资料库授权和订阅后重新登录。" }
                    429 -> "Apple Music 请求过多，请稍后再试。"
                    else -> "未能读取资料库（HTTP " + e.status + "）"
                }
            } catch (_: Exception) { error = "未能打开 Apple Music 资料库，请检查网络和播放组件。" }
            finally {
                if (session == null) { web?.release(); web = null }
                busy = false
            }
        }
    }
    fun login() {
        if (busy) return
        busy = true
        error = ""
        scope.launch {
            try {
                val developer = withContext(Dispatchers.IO) { catalog.developer() }
                val player = AppleWeb(host) { port.failed() }
                web = player
                val user = player.authorize(developer)
                load(Credentials(developer, user), 0)
                return@launch
            } catch (_: TimeoutCancellationException) {
                error = "Apple Music 授权超时，请重试。"
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                error = if (web == null) "无法取得夜航的开发者令牌，请检查签发服务。"
                    else "Apple Music 授权未完成。请检查网络、开发者令牌与 WebView。"
            }
            web?.release()
            web = null
            busy = false
        }
    }

    NightWaveTheme(appearance, art) { accent, prepared, library ->
        PlayerStage(art, expanded && track != null, appearance, state.playing, true,
            { expanded = false }, prepared, expand = { expanded = true }) { full, links ->
            if (full && track != null) {
                ExpandedPlayer(track, state, appearance, port, accent, links, expanded, null, null) { expanded = false }
            } else if (!full) LibrarySurface(art, appearance, library) {
                Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                    Row(Modifier.fillMaxWidth().then(links.header).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (effects) PlayerButton(WaveIcons.Back, "返回", appearance.motion, { effects = false })
                        Text(if (effects) displayLabel(SOUND_ROUTE) else "Apple Music", Modifier.weight(1f),
                            style = MaterialTheme.typography.titleLarge)
                        if (!effects) WaveTextButton(picker) { Text(displayLabel("音源管理")) }
                    }
                    web?.let { player ->
                        key(player) {
                            AndroidView(factory = { player.root },
                                modifier = if (session == null && !effects) Modifier.fillMaxWidth().height(64.dp)
                                else Modifier.size(1.dp))
                        }
                    }
                    Box(Modifier.weight(1f)) {
                        ArtworkPage(effects, false, !expanded, { effects = false }) { showEffects ->
                            if (showEffects) EffectsPage(appearance) { value ->
                                scope.launch { (host.application as NightWaveApp).preferences.saveEffects(appearance, value) }
                            } else LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp), state = listState,
                                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                item { Panel { EffectsEntry { effects = true } } }
                                if (error.isNotEmpty()) item { Text(displayLabel(error)) }
                                if (state.error.isNotEmpty()) item { Text(displayLabel(state.error)) }
                                val connected = session
                                if (connected == null) item {
                                    Text(displayLabel("授权后，在夜航收听您 Apple Music 资料库里的歌曲。"))
                                    Spacer(Modifier.height(18.dp))
                                    if (web == null) NightButton(::login, Modifier.fillMaxWidth(), enabled = !busy) {
                                        Text(if (busy) displayLabel("正在连接…") else displayLabel("登录 Apple Music"))
                                    }
                                } else {
                                    item {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(displayLabel("资料库 · 歌曲"), Modifier.weight(1f))
                                            WaveTextButton(::disconnect, enabled = !busy) { Text(displayLabel("断开连接")) }
                                        }
                                    }
                                    if (rows.isEmpty() && next == null) item { Text(displayLabel("资料库中还没有歌曲。")) }
                                    items(rows, key = { it.id }) { song ->
                                        val enabled = song.remoteId.isNotBlank()
                                        val tap = if (enabled) Modifier.waveClick { port.select(rows, song) } else Modifier
                                        Row(Modifier.fillMaxWidth().then(tap).padding(vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically) {
                                            Cover(song.cover, Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)))
                                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                                Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text(if (enabled) song.artist else song.artist + displayLabel(" · 无可用曲库版本"),
                                                    style = MaterialTheme.typography.bodySmall)
                                            }
                                        }
                                    }
                                    next?.let { offset -> item {
                                        WaveTextButton({ load(connected, offset) }, enabled = !busy) {
                                            Text(if (busy) displayLabel("正在加载…") else displayLabel("加载更多"))
                                        }
                                    } }
                                }
                            }
                        }
                    }
                    if (track != null) MiniPlayer(track, state, port, appearance,
                        remember { mutableFloatStateOf(0f) }, links, { expanded = true })
                }
            }
        }
    }
}
