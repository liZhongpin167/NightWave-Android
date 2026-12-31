package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.R
import androidx.core.net.toUri
import androidx.core.content.edit
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.sp
import io.github.lizhongpin167.nightwave.cloud.*
import io.github.lizhongpin167.nightwave.data.*
import kotlinx.coroutines.*

@Composable internal fun CloudSettings(cloud:CloudLibrary) {
    PreferenceGroup("私人服务器") {
        val rates=linkedMapOf(0 to "原始音质",320 to "320 kbps",192 to "192 kbps",128 to "128 kbps",64 to "64 kbps")
        var menu by remember { mutableStateOf("") }
        for ((key,title) in listOf("server_wifi" to "Wi-Fi","server_mobile" to "移动网络")) {
            var rate by remember(key){ mutableIntStateOf(cloud.prefs.getInt(key,0)) }
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(displayLabel(title),Modifier.weight(1f))
                Box {
                    WaveTextButton({menu=key}) { Text(displayLabel(rates[rate]?:"原始音质"));MenuArrow(menu==key) }
                    WaveMenu(menu==key,{menu=""}) {
                        rates.forEach { (n,label) ->
                            MenuChoice({Text(displayLabel(label))},{rate=n;cloud.prefs.edit {putInt(key,n)};menu=""},checked=rate==n)
                        }
                    }
                }
            }
        }
        Text(word(R.string.transcode_note),fontSize=13.sp)
        Text(word(R.string.file_source_note),fontSize=13.sp)
    }
    PreferenceGroup("音乐插件音质") {
        var menu by remember { mutableStateOf<String?>(null) }
        for ((key,title) in listOf("wifi" to "Wi-Fi","mobile" to "移动网络")) {
            var selected by remember(key) { mutableStateOf(cloud.prefs.getString(key,if(key=="wifi") "auto" else "standard")) }
            val open = menu == key
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(displayLabel(title),Modifier.weight(1f))
                Box {
                    WaveTextButton({menu=key}) { Text(displayLabel(qualities[selected].orEmpty())); MenuArrow(open) }
                    WaveMenu(open,{menu=null}) {
                        qualities.forEach { (id,label) ->
                            MenuChoice({Text(displayLabel(label))},{
                                selected=id
                                cloud.prefs.edit { putString(key,id) }
                                menu=null
                            }, checked = id == selected)
                        }
                    }
                }
            }
        }
        Text(word(R.string.quality_note),fontSize=12.sp)
    }
}

@Composable internal fun PluginPanel(model:PlayerModel) {
    val cloud=model.app.cloud
    val plugins by cloud.plugins.collectAsState()
    val updates by cloud.updates.collectAsState()
    val feeds by cloud.feeds.collectAsState()
    var dialog by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<Plugin?>(null) }
    var remove by remember { mutableStateOf<Plugin?>(null) }
    var entries by remember { mutableStateOf(emptyList<String>()) }
    val scope=rememberCoroutineScope()
    fun task(block:suspend ()->Unit) {
        if(busy) return
        busy=true
        status=""
        scope.launch {
            try { block() }
            catch(e:CancellationException) { throw e }
            catch(e:Exception) {
                status=if(!androidx.javascriptengine.JavaScriptSandbox.isSupported()) "请更新系统 WebView 以使用插件"
                    else "操作失败，请检查 HTTPS 地址、插件格式和网络权限"
            } finally { busy=false }
        }
    }
    fun load(link:String,feed:Boolean=false) = task {
        val body=withContext(Dispatchers.IO) { CloudHttp.fetch(link) }
        if(feed) {
            entries=subscription(body)
            cloud.feed(link)
        } else pending=cloud.inspect(body,link)
    }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri!=null) task {
            val code=withContext(Dispatchers.IO) { readScript(requireNotNull(model.app.contentResolver.openInputStream(uri))) }
            pending=cloud.inspect(code,"")
        }
    }
    PreferenceGroup("音乐插件") {
        Row {
            WaveTextButton({picker.launch(arrayOf("*/*"))},enabled=!busy) { Text(word(R.string.local_js)) }
            WaveTextButton({dialog="插件链接";url=""},enabled=!busy) { Text(word(R.string.link)) }
            WaveTextButton({dialog="订阅地址";url=""},enabled=!busy) { Text(word(R.string.subscribe)) }
        }
        if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if(status.isNotBlank()) Text(displayLabel(status),fontSize=13.sp)
        if(plugins.isEmpty()) Text(word(R.string.plugins_tip),fontSize=13.sp)
        feeds.forEach { link ->
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(displayLabel("订阅 · ")+link.toUri().host,Modifier.weight(1f),maxLines=1)
                WaveTextButton({load(link,true)}) { Text(displayLabel("查看")) }
                WaveTextButton({cloud.feed(link,true)}) { Text(word(R.string.unsubscribe)) }
            }
        }
        plugins.forEach { p ->
            HorizontalDivider()
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(p.name+" · "+p.version,Modifier.weight(1f),maxLines=2)
                WaveSwitch(p.enabled,{model.manage(p.copy(enabled=it))})
            }
            Row {
                WaveTextButton({pending=p}) { Text(word(R.string.permissions)) }
                if(p.url.isNotEmpty()) WaveTextButton({load(p.url)}) { Text(if(p.id in updates) displayLabel("有更新") else displayLabel("检查版本")) }
                WaveTextButton({remove=p}) { Text(word(R.string.remove)) }
            }
        }
        if(plugins.any { it.url.isNotEmpty() }) {
            Text(word(R.string.update_tip),fontSize=12.sp)
            WaveTextButton({task { cloud.checkUpdates(true);status="检测到 "+cloud.updates.value.size+" 个更新" }}) { Text(word(R.string.check_updates)) }
        }
    }
    if(dialog.isNotEmpty()) VoyageDialog(onDismissRequest={dialog=""},title={Text(displayLabel(dialog))},text={
        OutlinedTextField(url,{url=it},singleLine=true,placeholder={Text("https://…")})
    },confirmButton={WaveTextButton({load(url.trim(),dialog=="订阅地址");dialog=""}){Text(word(if (dialog == "订阅地址") R.string.subscription_load else R.string.plugin_load))}})
    if(entries.isNotEmpty()) VoyageDialog(onDismissRequest={entries=emptyList()},title={Text(displayLabel("选择订阅中的插件"))},text={
        LazyColumn { items(entries) { link -> WaveTextButton({entries=emptyList();load(link)}) { Text(link.substringAfterLast('/').take(80)) } } }
    },confirmButton={WaveTextButton({entries=emptyList()}){Text(word(R.string.close_action))}})
    pending?.let { p ->
        val old=plugins.find { it.id==p.id }
        val declared=Regex("""https://([a-zA-Z0-9.-]+)""").findAll(p.code).map { it.groupValues[1].lowercase() }.take(24).toSet()
        var allowed by remember(p) { mutableStateOf(declared.intersect(old?.hosts.orEmpty())) }
        VoyageDialog(onDismissRequest={pending=null},title={Text(p.name+" · "+p.version)},text={
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if(old!=null && old.code!=p.code) Text(displayLabel("将替换 ")+old.name+" "+old.version+displayLabel("，请重新核对权限。"))
                Text(displayLabel("允许插件向所选 HTTPS 域名发送搜索词及歌曲信息，也用于播放。禁止内网、明文 HTTP 和跨域跳转。"),fontSize=13.sp)
                if(p.code.contains("http://")) Text(displayLabel("含明文请求，部分歌曲可能无法播放。"),color=MaterialTheme.colorScheme.error)
                declared.forEach { host ->
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        WaveCheckbox(host in allowed,{allowed=if(it) allowed+host else allowed-host})
                        Text(host,fontSize=13.sp)
                    }
                }
                if(p.url.isNotEmpty()) Text(displayLabel("更新地址 · ")+p.url,fontSize=12.sp)
            }
        },confirmButton={WaveTextButton({
            model.manage(p.copy(hosts=allowed,enabled=old?.enabled ?: true))
            pending=null
        }){Text(if(old==null) displayLabel("确认安装") else displayLabel("确认保存"))}},dismissButton={WaveTextButton({pending=null}){Text(word(R.string.cancel))}})
    }
    remove?.let { p -> VoyageDialog(onDismissRequest={remove=null},title={Text(language().res.getString(R.string.remove_named, p.name))},
        text={Text(displayLabel("将停止该来源的播放并移出队列，保留已收藏的歌曲信息。"))},
        confirmButton={WaveTextButton({model.manage(p,true);remove=null}){Text(word(R.string.remove))}},
        dismissButton={WaveTextButton({remove=null}){Text(word(R.string.cancel))}}) }
}
