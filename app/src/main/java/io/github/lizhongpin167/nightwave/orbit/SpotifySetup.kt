package io.github.lizhongpin167.nightwave.orbit

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Row as Line
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material3.*
import io.github.lizhongpin167.nightwave.provider.ProviderAccount
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.ui.*
import io.github.lizhongpin167.nightwave.ui.Text

@Composable internal fun SpotifySetup(
    c: OrbitController, account: ProviderAccount, open: (String) -> Unit, signOut: () -> Unit
) {
    var replacing by remember(c.client) { mutableStateOf(false) }
    val editing = replacing || c.client.isBlank()
    val state = when {
        !c.enabled -> "已停用"
        c.connected -> "已连接"
        c.pending -> "等待授权"
        c.busy -> "连接中"
        c.hasGrant -> "连接中断"
        else -> "未连接"
    }
    BoxWithConstraints(Modifier.fillMaxSize().testTag("spotify-setup").navigationBarsPadding(), contentAlignment = Alignment.TopCenter) {
        val wide = maxWidth >= 740.dp
        val gap = Arrangement.spacedBy(14.dp)
        val form: @Composable () -> Unit = {
            DeveloperId(c.client, c.hasGrant, c.canConfigure, editing, c::saveClient) { replacing = it }
            if (!editing || c.hasGrant || c.pending) Connection(c, account, signOut)
            if (!wide) SetupGuide(false)
            if (!c.connected) {
                WaveTextButton(LocalModePicker.current, Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.SwapHoriz, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(word(R.string.switch_provider))
                }
                Panel {
                    TodayListeningEntry()
                    Rule()
                    EffectsEntry { open(SOUND_ROUTE) }
                    Rule()
                    LikeSyncEntry { open(LIKE_SYNC_ROUTE) }
                }
            }
        }
        val scroll = rememberScrollState()
        Column(Modifier.widthIn(max = if (wide) 980.dp else 510.dp).fillMaxWidth().padding(horizontal = 16.dp)) {
            val area = Modifier.fillMaxWidth().verticalScroll(scroll).padding(vertical = 12.dp)
            if (wide) {
                Line(area, horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = gap) {
                        SpotifyHeader(state, true)
                        SetupGuide(true)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = gap) { form() }
                }
            } else {
                Column(area, verticalArrangement = gap) {
                    SpotifyHeader(state, false)
                    form()
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }
}

private val Mint = Color(0xff64f0ab)

@Composable private fun SpotifyHeader(state: String, wide: Boolean) {
    // One continuous wave, cached with the panel size; no perpetual rendering loop.
    Line(Modifier.fillMaxWidth().heightIn(min = if (wide) 162.dp else 122.dp)
        .clip(RoundedCornerShape(26.dp))
        .background(Brush.linearGradient(listOf(Color(0xff0a483d), Color(0xff092726), Color(0xff136443))))
        .drawWithCache {
            val w = size.width
            val h = size.height
            val ribbons = List(12) { i ->
                val f = i / 11f
                Path().apply {
                    moveTo(0f, h * (.78f + f * .21f))
                    cubicTo(w * .47f, h * (1.25f - f * .44f), w * .53f, h * (.28f + f), w * 1.08f, h * (-.13f + f * .78f))
                }
            }
            val glint = Brush.horizontalGradient(listOf(Color.Transparent, Mint.copy(alpha = .07f), Mint.copy(alpha = .48f)))
            val stroke = Stroke(width = .85.dp.toPx())
            val light = Brush.radialGradient(listOf(Mint.copy(alpha = .16f), Color.Transparent),
                center = Offset(w * .16f, h * .5f), radius = h * .65f)
            onDrawBehind {
                drawRect(light)
                ribbons.forEach { drawPath(it, glint, style = stroke) }
            }
        }.padding(horizontal = 16.dp, vertical = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(R.drawable.spotify_icon), null, Modifier.size(if (wide) 88.dp else 74.dp))
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text("Spotify", color = Color.White, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold)
            Text(displayLabel(state), color = Color(0xffc0edda), fontSize = 14.sp, lineHeight = 20.sp)
        }
    }
}

// First launch has no OrbitController yet. Use the same field and vault, without
// starting a browser or player. Replay never reads or changes the real account.
@Composable internal fun SpotifyVoyage(preview: Boolean, next: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val vault = remember(preview) { if (preview) null else Vault(context) }
    var client by remember(vault) { mutableStateOf(vault?.id.orEmpty()) }
    val hasGrant = vault?.has == true
    var replacing by remember(client) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        Column(Modifier.widthIn(max = 510.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            SpotifyHeader(word(R.string.s_settings), false)
            DeveloperId(client, hasGrant, !preview && !hasGrant, replacing || client.isBlank(), { value ->
                if (vault != null && !vault.has && validClientId(value)) {
                    vault.configureClient(value)
                    client = vault.id
                }
            }) { replacing = it }
            SetupGuide(false)
            if (preview || client.isNotBlank()) {
                NightButton(next, Modifier.fillMaxWidth().heightIn(min = 50.dp), accent = Mint) {
                    Text(word(R.string.action_continue))
                }
            } else WaveTextButton(next, Modifier.fillMaxWidth()) { Text(word(R.string.setup_later)) }
        }
    }
}

@Composable private fun DeveloperId(
    client: String, hasGrant: Boolean, editable: Boolean, editing: Boolean,
    saveClient: (String) -> Unit, replace: (Boolean) -> Unit
) {
    var reveal by remember(editing, client) { mutableStateOf(false) }
    var draft by remember(editing, client) { mutableStateOf("") }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { reveal = false }
    val focus = LocalFocusManager.current
    val valid = validClientId(draft)
    val invalid = editing && draft.isNotEmpty() && !valid
    val save: () -> Unit = {
        if (editable && valid) {
            focus.clearFocus()
            saveClient(draft)
            replace(false)
        }
    }
    Panel {
        Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Line(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Key, null, Modifier.size(21.dp), tint = Accent)
                Text("Client ID", Modifier.weight(1f).padding(start = 8.dp), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                if (editing) {
                    if (valid) Icon(Icons.Outlined.CheckCircle, word(R.string.spotify_valid),
                        Modifier.size(20.dp), tint = Accent)
                    else Text("${draft.length} / 32", fontSize = 12.sp,
                        color = if (invalid) MaterialTheme.colorScheme.error else LocalContentColor.current.copy(alpha = .65f))
                }
            }
            OutlinedTextField(
                value = when { editing -> draft; reveal -> client; else -> "•".repeat(16) },
                onValueChange = { if (editing && editable) draft = it.trim() },
                readOnly = !editing || !editable, singleLine = true,
                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                placeholder = { Text(word(R.string.spotify_enter), fontSize = 14.sp) },
                isError = invalid,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (valid) save() else focus.clearFocus() }),
                visualTransformation = if (editing && !reveal) PasswordVisualTransformation() else VisualTransformation.None,
                trailingIcon = {
                    WaveFieldAction({ reveal = !reveal }) {
                        Icon(if (reveal) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,if (reveal) displayLabel("隐藏 Client ID") else displayLabel("显示 Client ID"))
                    }
                })
            Hint(when {
                hasGrant -> "已保存在本机。如需更换 Client ID，请先退出 Spotify 登录。"
                !editing -> "Client ID 已保存在本机。"
                invalid -> word(R.string.spotify_id_format)
                else -> "只填写 Client ID。"
            })
            if (editing) {
                NightButton(save, Modifier.fillMaxWidth().heightIn(min = 50.dp), enabled = editable && valid, accent = Mint) {
                    Text(word(R.string.s_save))
                }
                if (client.isNotBlank()) WaveTextButton({ replace(false) }) { Text(displayLabel("取消修改")) }
            } else if (!hasGrant) {
                WaveTextButton({ replace(true) }, enabled = editable) { Text(word(R.string.s_client)) }
            }
        }
    }
}

@Composable private fun SetupGuide(wide: Boolean) {
    val uri = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current
    var failure by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    var open by rememberSaveable { mutableStateOf(false) }
    val motion = LocalNightMotion.current
    val angle = animateFloatAsState(if (open) 180f else 0f, motion.transition(210), label = "guide")
    LaunchedEffect(copied) {
        if (copied) { kotlinx.coroutines.delay(1800); copied = false }
    }
    Panel {
        Line(Modifier.fillMaxWidth().then(if (wide) Modifier else Modifier.waveClick { open = !open })
            .heightIn(min = 58.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.AutoMirrored.Outlined.HelpOutline, null, Modifier.size(21.dp), tint = Accent)
            Text(word(R.string.spotify_guide), Modifier.weight(1f).padding(horizontal = 9.dp),
                fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold)
            if (!wide) Icon(Icons.Outlined.ExpandMore, null, Modifier.graphicsLayer { rotationZ = angle.value })
        }
        AnimatedVisibility(visible = wide || open, enter = expandVertically(animationSpec = motion.transition(260)),
            exit = shrinkVertically(animationSpec = motion.transition(210))) {
            Column(Modifier.fillMaxWidth().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HorizontalDivider(color = LocalContentColor.current.copy(alpha = .12f))
                Hint(word(R.string.spotify_guide_create))
                WaveTextButton({
                    failure = runCatching { uri.openUri("https://developer.spotify.com/dashboard") }.isFailure
                }, modifier = Modifier.widthIn(min = 208.dp),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)) {
                    Text(word(R.string.s_dev), modifier = Modifier.weight(1f, fill = false), textAlign = TextAlign.Center)
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.padding(start = 6.dp).size(17.dp))
                }
                if (failure) Hint("未找到浏览器，请访问 developer.spotify.com/dashboard")
                Hint(word(R.string.spotify_guide_redirect))
                Line(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(LocalContentColor.current.copy(alpha = .07f))
                    .waveClick("复制回调地址") {
                        clipboard.setText(AnnotatedString(REDIRECT))
                        copied = true
                    }.heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(if (copied) displayLabel("回调地址已复制") else REDIRECT, Modifier.weight(1f),
                        fontSize = 13.sp, lineHeight = 18.sp)
                    Icon(if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                        displayLabel("复制回调地址"), Modifier.padding(start = 8.dp).size(19.dp), tint = Accent)
                }
                Hint(word(R.string.spotify_guide_return))
                Hint(word(R.string.spotify_guide_note))
            }
        }
    }
}

@Composable private fun Hint(message: String) {
    Text(displayLabel(message), fontSize = 13.sp, lineHeight = 20.sp, color = LocalContentColor.current.copy(alpha = .76f))
}

@Composable private fun Connection(c: OrbitController, account: ProviderAccount, signOut: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    Panel {
        Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(word(R.string.s_link), fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            // An offline restart may fail before a Spotify session is available.
            // Show the last local identity without implying a live connection.
            if (!c.connected && c.hasGrant && !c.busy && !c.pending) {
                val owner = c.portraitOwner
                val cached by produceState<Row?>(null, c, owner) {
                    value = null
                    val snapshot = c.readCached("profile")
                    if (snapshot != null && owner == "spotify:${snapshot.generation}" && c.portraitOwner == owner)
                        value = snapshot.shelf.rows.singleOrNull()
                }
                cached?.let { row ->
                    Line(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        AccountPortrait(owner, row.image, Modifier.size(40.dp))
                        Text(row.subtitle.ifBlank { displayLabel("我的账号") },
                            Modifier.weight(1f).padding(start = 10.dp), maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                }
            }
            Hint(when {
                !c.enabled -> "已保留授权和曲库缓存，重新启用即可尝试连接。"
                c.connected && c.local && c.track?.playing == true -> "请先暂停本机播放，再停用 Spotify。"
                c.connected -> "已连接 Spotify。停用后保留本机授权和曲库缓存。"
                c.pending -> "请在浏览器中完成授权并返回夜航。"
                else -> "使用 Spotify 账号授权夜航，连接成功后自动启用。"
            })
            if (!c.connected && c.enabled) {
                if (c.status.isNotBlank()) Hint(c.status)
                if (c.hasGrant && !c.pending) {
                    NightButton(c::connect, Modifier.fillMaxWidth(), enabled = !c.busy) { Text(word(R.string.s_retry_connect)) }
                }
                account.authorize?.let { login ->
                    NightButton(login, Modifier.fillMaxWidth().heightIn(min = 50.dp), accent = Mint,
                        enabled = c.pending || (!c.busy && validClientId(c.client))) {
                        Text(displayLabel(when { c.pending -> "取消授权请求"; c.hasGrant -> "重新授权"; else -> "连接 Spotify" }))
                    }
                }
            }
            if (c.hasGrant) Line(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(word(R.string.s_enable), Modifier.weight(1f))
                val checked = c.enabled
                if (c.canStopProvider) {
                    WaveSwitch(checked, { if (it) c.setProviderEnabled(true) else confirm = true })
                } else Switch(checked, onCheckedChange = null, enabled = false)
            }
            if (c.hasGrant) WaveTextButton(signOut, enabled = account.canSignOut) { Text(word(R.string.s_end)) }
        }
    }
    if (confirm) VoyageDialog(onDismissRequest = { confirm = false },
        title = { Text(word(R.string.s_disable_ask)) },
        text = { Text(word(R.string.s_help)) },
        confirmButton = { WaveTextButton({ confirm = false; c.setProviderEnabled(false) },
            enabled = c.canStopProvider) { Text(word(R.string.s_disable)) } },
        dismissButton = { WaveTextButton({ confirm = false }) { Text(word(R.string.cancel)) } })
}
