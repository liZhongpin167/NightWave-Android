@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.R
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.animation.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lizhongpin167.nightwave.data.*
import io.github.lizhongpin167.nightwave.source.FtpsCertificateConfirmation
import io.github.lizhongpin167.nightwave.source.HostKeyConfirmation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun SourcesPage(
    sources: List<Source>, tracks:List<Track>, model: PlayerModel, edit: (Source) -> Unit,
    folder: () -> Unit, scanPhone:()->Unit, openLibrary:(String)->Unit
) {
    val scanning by model.scanning.collectAsStateWithLifecycle()
    var removing by remember { mutableStateOf<Source?>(null) }
    var indexDetails by remember { mutableStateOf<String?>(null) }
    var browse by remember {mutableStateOf<Source?>(null)};var service by remember {mutableStateOf<Source?>(null)}
    val scope by model.libraryScope.collectAsStateWithLifecycle()
    var plugins by rememberSaveable { mutableStateOf(false) }
    SourceDeck(sources,tracks,scope,model::chooseLibrary,openLibrary,folder,actions={ source ->
        Panel {
            Column(Modifier.fillMaxWidth().padding(vertical=12.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text(displayLabel(if(source.id=="local") "本机音乐" else "来源设置"),Modifier.weight(1f),fontWeight=FontWeight.SemiBold)
                    if(source.id in scanning) WaveTextButton({model.cancelScan(source.id)}){Text(word(R.string.stop_scan))}
                    else NightButton({if(source.id=="local") scanPhone() else model.scan(source)},
                        contentPadding=PaddingValues(horizontal=18.dp,vertical=8.dp)) {
                        Icon(Icons.Default.Refresh,null,Modifier.size(18.dp))
                        Text(displayLabel(if(source.id=="local") "扫描本机" else "重新扫描"),Modifier.padding(start=6.dp))
                    }
                }
                if(source.id=="local") Text(word(R.string.skip_recordings),fontSize=12.sp,color=LocalContentColor.current.copy(alpha=.72f))
                if(source.root.isNotBlank()) Text(source.root,Modifier.padding(vertical=6.dp),maxLines=2,fontSize=12.sp)
                if(source.id!="local") {
                    Rule()
                    FlowRow {
                        if(source.kind!="LOCAL"){
                            WaveTextButton({edit(source)}){Text(word(R.string.edit))}
                            WaveTextButton({indexDetails=source.id}){Text(word(R.string.index_details))}
                        }
                        if(source.indexFailed>0 && !source.status.startsWith("正在"))
                            WaveTextButton({MetadataWorker.enqueue(model.repo.context,source,failedOnly=true)}){Text(word(R.string.retry))}
                        if(source.kind in setOf("WEBDAV","SMB","SFTP","FTP","FTPS","FTPS_IMPLICIT"))
                            WaveTextButton({browse=source}){Text(word(R.string.choose_folder))}
                        if(source.kind=="NIGHTWAVE") WaveTextButton({service=source}){Text(word(R.string.service_lib))}
                        WaveTextButton({removing=source}){Text(word(R.string.remove),color=MaterialTheme.colorScheme.error)}
                    }
                }
            }
        }
    }) {
        Column {
            Panel {
                val angle by androidx.compose.animation.core.animateFloatAsState(if(plugins)180f else 0f,
                    LocalNightMotion.current.transition(260),label="plugins")
                Row(Modifier.fillMaxWidth().waveClick {plugins=!plugins}.heightIn(min=54.dp),verticalAlignment=Alignment.CenterVertically) {
                    Icon(Icons.Default.Extension,null,tint=Accent)
                    Text(word(R.string.music_plugin),Modifier.weight(1f).padding(start=12.dp))
                    Icon(Icons.Default.ExpandMore,word(if (plugins) R.string.close else R.string.expand),Modifier.rotate(angle))
                }
            }
            PortalReveal(plugins) { Spacer(Modifier.height(10.dp));PluginPanel(model) }
        }
    }
    indexDetails?.let { id ->
        val selected = sources.firstOrNull { it.id == id }
        if (selected != null) {
            val failures = remember(tracks, id) {
                tracks.filter { it.sourceId == id && it.indexFailure.isNotBlank() }
            }
            WaveSheet(close = { indexDetails = null }) {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 540.dp),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        Text(shownSource(listOf(selected),selected), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        Text(displayLabel(selected.status))
                        if (selected.directoryMs > 0) Text(displayLabel("本轮目录扫描 ${selected.directoryMs / 1000} 秒"))
                        if (selected.metadataMs > 0) Text(displayLabel("本轮曲目信息读取 ${selected.metadataMs / 1000} 秒"))
                    }
                    items(failures, key = Track::id) { track ->
                        Column {
                            Text(MetadataCache.displayTitle(track.title), fontWeight = FontWeight.Medium)
                            Text(displayLabel(track.indexFailureReason.ifBlank { "此前读取失败，可重新读取" }), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
    removing?.let { source ->
        var deleteFiles by remember(source.id) { mutableStateOf(false) }
        VoyageDialog(onDismissRequest = { removing = null }, title = { Text(language().res.getString(R.string.remove_named, source.name)) },
            text = { Column {
                Text(word(R.string.forget_tip))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    WaveCheckbox(checked = deleteFiles, onCheckedChange = { deleteFiles = it })
                    Text(word(R.string.forget_all))
                }
            } }, confirmButton = {
                WaveTextButton(onClick = { model.removeSource(source, deleteFiles); removing = null }) { Text(word(R.string.remove)) }
            }, dismissButton = { WaveTextButton(onClick = { removing = null }) { Text(word(R.string.cancel)) } })
    }
    browse?.let { source -> DirectoryDialog(source,model,{browse=null}) { path -> model.reindex(source.copy(root=path));browse=null } }
    service?.let { source ->
        var rows by remember {mutableStateOf<List<Pair<String,String>>>(emptyList())};var error by remember {mutableStateOf("")}
        LaunchedEffect(source.id){runCatching {model.repo.serverSources(source)}.onSuccess {rows=it}.onFailure {error="无法读取曲库，请检查夜航地址与认证"}}
        VoyageDialog(onDismissRequest={service=null},title={Text(word(R.string.choose_nightwave))},text={Column {
            if(error.isNotBlank())Text(displayLabel(error))
            rows.forEach {(id,name)->WaveTextButton(onClick={model.reindex(source.copy(serviceSource=id));service=null}){Text(name)}}
        }},confirmButton={WaveTextButton(onClick={service=null}){Text(word(R.string.back))}})
    }
}

@Composable private fun DirectoryDialog(source: Source, model: PlayerModel, close: ()->Unit, selected: (String)->Unit) {
    var path by remember {mutableStateOf(source.root.ifBlank {if(source.kind=="WEBDAV")source.endpoint else if(source.kind=="SFTP")"." else if(source.kind in setOf("FTP", "FTPS", "FTPS_IMPLICIT"))"/" else ""})}
    val parents=remember {mutableStateListOf<String>()}
    var rows by remember {mutableStateOf<List<Entry>>(emptyList())};var error by remember {mutableStateOf("")};var loading by remember {mutableStateOf(false)}
    LaunchedEffect(path){ loading=true;error="";runCatching {model.repo.browse(source,path)}.onSuccess {rows=it}.onFailure {
        rows = emptyList()
        when (it) {
            is HostKeyConfirmation -> { model.confirmation.value = source to it.fingerprint; close() }
            is FtpsCertificateConfirmation -> { model.ftpsConfirmation.value = source to it; close() }
            else -> error = "目录不可读取，请先核对连接或扫描来源"
        }
    };loading=false }
    VoyageDialog(onDismissRequest=close,title={Text(word(R.string.music_dir))},text={Column {
        Text(path.ifBlank {displayLabel("共享根目录")},fontSize=12.sp,maxLines=3)
        if(parents.isNotEmpty())WaveTextButton(onClick={path=parents.removeAt(parents.lastIndex)}){Text(word(R.string.up_folder))}
        if(loading)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(error.isNotBlank())Text(displayLabel(error))
        LazyColumn(Modifier.heightIn(max=300.dp)){items(rows.filter(Entry::directory),key=Entry::path){entry->WaveTextButton(onClick={parents.add(path);path=entry.path}){Icon(Icons.Default.Folder,null);Text(entry.name,Modifier.padding(start=8.dp))}}}
    }},confirmButton={WaveTextButton(onClick={selected(path)},enabled=!loading&&error.isBlank()){Text(word(R.string.use_directory))}},dismissButton={WaveTextButton(onClick=close){Text(word(R.string.cancel))}})
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun LoginForm(model: PlayerModel, editing: Source?, kindChoice: SourceKind,
    replay: Boolean, back: ()->Unit, complete: ()->Unit) {
    var success by rememberSaveable { mutableStateOf(false) }
    var confirmReplay by remember { mutableStateOf(false) }
    var advanced by rememberSaveable { mutableStateOf(editing != null) }
    var identity by remember { mutableStateOf<Triple<String,String,RemoteSourceInput>?>(null) }
    val originalAddress = editing?.endpoint.orEmpty()
    val smb = editing?.kind == SourceKind.SMB.name
    var kind by rememberSaveable { mutableStateOf(kindChoice) }
    var name by rememberSaveable { mutableStateOf(editing?.name.orEmpty()) }
    var endpoint by rememberSaveable { mutableStateOf(if (smb) originalAddress.substringAfter("://").substringBefore('/') else originalAddress) }
    var share by rememberSaveable { mutableStateOf(if (smb) runCatching { java.net.URI(originalAddress).path.orEmpty().trim('/') }.getOrDefault("") else "") }
    var username by rememberSaveable { mutableStateOf(editing?.username.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var root by rememberSaveable { mutableStateOf(editing?.root.orEmpty()) }
    var port by rememberSaveable { mutableStateOf(editing?.port?.takeIf { it > 0 }?.toString().orEmpty()) }
    var key by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var keepLogin by rememberSaveable { mutableStateOf(editing?.fnKeep == true) }
    var nas by rememberSaveable { mutableStateOf(editing?.fnNas == true) }
    var authorization by remember { mutableStateOf<Pair<okhttp3.HttpUrl, RemoteSourceInput>?>(null) }
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf("") }
    val context = LocalContext.current
    val keyPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)model.action {
        val text=context.contentResolver.openInputStream(uri)?.use {it.readBytesLimited(256*1024).toString(Charsets.UTF_8)}.orEmpty()
        withContext(Dispatchers.Main){key=text;password=""}
    }}
    val http = kind == SourceKind.NIGHTWAVE || kind == SourceKind.WEBDAV
    val fn = kind == SourceKind.FNMUSIC
    val useNas = fn && nas
    val plain = endpoint.trim().startsWith("http://", ignoreCase = true)
    val vpnHttp = (fn || kind.sonic) && plain && runCatching {
        isSharedV4(java.net.URI(endpoint.trim()).host.orEmpty())
    }.getOrDefault(false)
    var trustedVpn by remember(endpoint, port, kind, useNas) { mutableStateOf(false) }
    var pin by remember(endpoint, kind, useNas) {
        mutableStateOf(if (fn && !useNas && !plain && editing?.endpoint == endpoint) editing.hostKey else "")
    }
    var certificate by remember(endpoint, kind, useNas) { mutableStateOf<Pair<String, String>?>(null) }
    val inspectCertificate = fn && !useNas && !plain
    val input = RemoteSourceInput(name.ifBlank { kind.label }, kind, endpoint, if (useNas) "fnOS" else username, root, port.toIntOrNull() ?: 0, share,
        keepLogin = fn && keepLogin,
        trustedVpnHttp = vpnHttp && !useNas && trustedVpn,
        fnCertificate = if (inspectCertificate) pin else "",
        password = password.takeIf { !useNas && it.isNotEmpty() },
        privateKey = if (kind==SourceKind.SFTP && password.isNotEmpty()) "" else key.takeIf { it.isNotBlank() },
        passphrase = passphrase.takeIf { key.isNotBlank() || it.isNotBlank() })
    val replacesConnection = editing != null && runCatching {
        editing.fnNas != useNas || !input.connection().matches(editing, kind, input.username)
    }.getOrDefault(false)
    fun save(pending: RemoteSourceInput) {
        model.saveSource(pending, editing, { success=true; saving=false },
            { fingerprint, pinValue -> identity=Triple(fingerprint,pinValue,pending); saving=false }) {
            error=it; saving=false
        }
    }
    identity?.let { (fingerprint, accepted, draft) ->
        VoyageDialog(onDismissRequest={identity=null},title={Text(word(if (kind == SourceKind.SFTP) R.string.confirm_key else R.string.confirm_cert))},
            text={Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(displayLabel(kind.label) + " · " + draft.address + if(draft.port>0 && !draft.address.endsWith(":"+draft.port)) ":"+draft.port else "")
                Text(word(if (editing?.hostKey.isNullOrBlank()) R.string.checked else R.string.changed))
                Text(fingerprint,fontSize=13.sp)
            }}, confirmButton={WaveTextButton({identity=null;saving=true;save(draft.copy(acceptedIdentity=accepted))}){Text(word(R.string.confirm_connect))}},
            dismissButton={WaveTextButton({identity=null}){Text(word(R.string.cancel))}})
    }
    certificate?.let { (server, fingerprint) ->
        VoyageDialog(onDismissRequest = { certificate = null }, title = { Text(word(R.string.trust_fn)) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(server)
                Text(word(R.string.check_cert))
                Text(fingerprint, fontSize = 13.sp, modifier = Modifier.padding(vertical = 12.dp))
            }
        }, confirmButton = { WaveTextButton(onClick = {
            pin = "$server|$fingerprint"
            certificate = null
            error = ""
        }) { Text(word(R.string.connect_anyway)) } }, dismissButton = {
            WaveTextButton(onClick = { certificate = null }) { Text(word(R.string.cancel)) }
        })
    }
    if (authorization != null) {
        val (url, pending) = authorization!!
        FnNasSignIn(url, model.app.remote.fnMusic, cancel = {
            authorization = null
            saving = false
            error = it
        }) { code ->
            authorization = null
            save(pending.copy(nasCode = code))
        }
        return
    }
    val allowed = !saving && (!vpnHttp || (!nas && trustedVpn))
    fun connect() {
        if(!allowed || success) return
        if (port.isNotBlank() && (port.toIntOrNull() ?: -1) !in 1..65535) {
            error = "端口范围为 1–65535"
        } else {
            saving = true
            error = ""
            if (!useNas) save(input) else scope.launch {
                try {
                    val server = input.connection().endpoint
                    val url = withContext(Dispatchers.IO) { model.app.remote.fnMusic.signInUrl(server) }
                    authorization = url to input
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    saving = false
                    // Only log the failure category, not the input, endpoint or server data.
                    val cause = generateSequence<Throwable>(e) { it.cause }.take(6).last()
                    android.util.Log.w("FnSignIn", "Configuration: " + e.javaClass.simpleName + "/" + cause.javaClass.simpleName)
                    error = when (e) {
                        is java.net.SocketTimeoutException -> "飞牛连接超时，请检查网络和端口"
                        is java.net.UnknownHostException -> "找不到飞牛主机，请检查服务器地址"
                        is java.net.ConnectException, is java.net.NoRouteToHostException -> "无法连接飞牛，请检查网络权限、地址和端口"
                        is java.lang.SecurityException -> "请允许夜航访问当前网络"
                        is java.net.SocketException -> "飞牛网络连接失败，请检查夜航的联网权限"
                        is javax.net.ssl.SSLException -> "HTTPS 验证失败，请核对证书、域名或端口"
                        is IllegalArgumentException -> e.message?.takeIf { "地址" in it || "飞牛" in it || "端口" in it }
                            ?: "请检查 IP、端口和协议"
                        is java.io.IOException -> e.message?.takeIf { it in setOf("飞牛音乐拒绝了请求，请检查权限或服务版本","未收到飞牛音乐数据，请检查端口和服务","飞牛音乐数据格式不匹配","飞牛音乐没有返回数据") }
                            ?: "无法打开飞牛授权，请检查地址、端口和飞牛音乐服务"
                        else -> "无法打开飞牛授权，请检查地址、端口和飞牛音乐服务"
                    }
                }
            }
        }
    }
    fun submit() {
        if(success) complete() else if(replay) confirmReplay=true else connect()
    }
    val latestSubmit = rememberUpdatedState<() -> Unit> { submit() }
    if(confirmReplay) VoyageDialog(onDismissRequest={confirmReplay=false},title={Text(word(R.string.really_add))},
        text={Text(word(R.string.will_save))},
        confirmButton={WaveTextButton({confirmReplay=false;connect()}){Text(word(R.string.verify))}},
        dismissButton={WaveTextButton({confirmReplay=false}){Text(word(R.string.cancel))}})
    val motion=LocalNightMotion.current.enabled
    val shape=RoundedCornerShape(24.dp)
    val panel=Modifier.fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.surface.copy(alpha=.6f))
        .border(1.dp,MaterialTheme.colorScheme.primary.copy(alpha=.26f),shape)
    LoginSurface(kind,saving,success,error,back,if(editing==null && !replay && LocalOnboarding.current) complete else null,
        if(replacesConnection)"更换并扫描" else if(useNas)"前往飞牛授权" else "连接服务器",allowed,{ latestSubmit.value() }) {
        if(fn && editing==null) {
            val focus=androidx.compose.ui.platform.LocalFocusManager.current
            LoginModes(listOf("音乐账号","NAS 授权"),nas,!saving) {
                focus.clearFocus()
                nas=it
                if(it) password=""
                error=""
            }
        }
        Column(Modifier.fillMaxWidth()) {
            Column(panel.padding(vertical=3.dp)) {
                val secure = if(http) endpoint.startsWith("https://",true) else !plain
                val web = fn || kind.sonic || http
                LinkField(endpoint,{endpoint=it;error=""},if(fn)"飞牛地址" else "服务器地址",Icons.Default.Dns,
                    enabled=!saving,invalid=error.contains("地址") || error.contains("端口"),
                    protocol=if(web) (if(secure)"HTTPS" else "HTTP") else null,
                    toggle={endpoint=(if(secure)"http://" else "https://")+endpoint.trim().substringAfter("://");error=""})
                if(kind==SourceKind.SMB) {
                    FieldRule()
                    LinkField(share,{share=it;error=""},"共享名称",Icons.Default.Folder,enabled=!saving)
                }
                PortalReveal(!useNas) {
                    FieldRule()
                    LinkField(username,{username=it;error=""},when {
                        fn -> "音乐独立账号"
                        kind.sonic || kind==SourceKind.SFTP -> "用户名"
                        else -> "用户名（可选）"
                    },Icons.Default.Person,enabled=!saving && !useNas)
                    FieldRule()
                    LinkField(password,{password=it;error="";if(it.isNotEmpty()) {key="";passphrase=""}},
                        if(!fn && editing!=null && !replacesConnection)"密码（留空保留）" else "密码",
                        Icons.Default.Lock,secret=true,enabled=!saving && !useNas,invalid=error.contains("密码") || error.contains("登录"),
                        done={ if(allowed) latestSubmit.value() })
                }
            }
            val warn=((kind.sonic || fn) && plain) || (http && !endpoint.startsWith("https://",true)) || kind==SourceKind.FTP
            if(fn || kind.sonic || http || kind==SourceKind.FTP) PortalReveal(warn) {
                Text(word(R.string.plain),Modifier.padding(top=14.dp),fontSize=13.sp,color=MaterialTheme.colorScheme.error)
            }
            if(fn) Row(Modifier.padding(top=14.dp),verticalAlignment=Alignment.CenterVertically) {
                WaveCheckbox(checked=keepLogin,onCheckedChange={keepLogin=it},enabled=!saving)
                Text(word(R.string.stay_signed_in))
            }
            if(fn || kind.sonic) PortalReveal(vpnHttp && !nas) {
                Row(Modifier.padding(top=14.dp),verticalAlignment=Alignment.CenterVertically) {
                    WaveCheckbox(checked=trustedVpn,onCheckedChange={ trustedVpn=it;error="" },enabled=!saving && vpnHttp && !nas)
                    Text(displayLabel("信任此 VPN 地址：") + endpoint.trim().substringAfter("://"))
                }
            }
        }
        Column(panel) {
            Row(Modifier.fillMaxWidth().clickable(enabled=!saving){advanced=!advanced}.padding(horizontal=18.dp,vertical=15.dp),
                verticalAlignment=Alignment.CenterVertically) {
                Text(word(R.string.advanced),Modifier.weight(1f))
                val angle by androidx.compose.animation.core.animateFloatAsState(if(advanced)180f else 0f,
                    androidx.compose.animation.core.tween(if(motion)240 else 0),label="details")
                Icon(Icons.Default.ExpandMore,null,Modifier.rotate(angle))
            }
            PortalReveal(advanced) {
                Column(Modifier.fillMaxWidth().padding(vertical=8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    if(!fn) Text(word(R.string.secure_storage),Modifier.padding(horizontal=18.dp),fontSize=13.sp,color=LocalContentColor.current.copy(alpha=.72f))
                    LinkField(name,{name=it},language().res.getString(R.string.source_name,displayLabel(kind.label)),Icons.Default.Edit,enabled=!saving)
                    if(!fn && !kind.sonic && kind!=SourceKind.NIGHTWAVE)
                        LinkField(root,{root=it},"音乐目录（可稍后选择）",Icons.Default.Folder,enabled=!saving)
                    if(fn) PortalReveal(inspectCertificate) {
                        FlowRow {
                            WaveTextButton(enabled = !saving && inspectCertificate, onClick = {
                                saving = true
                                error = ""
                                scope.launch {
                                    try {
                                        val server = input.connection().endpoint
                                        val fingerprint = withContext(Dispatchers.IO) {
                                            io.github.lizhongpin167.nightwave.source.FnCertificate.inspect(server)
                                        }
                                        certificate = server to fingerprint
                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        error = "无法读取有效证书，请检查地址、端口和有效期"
                                    } finally { saving = false }
                                }
                            }) { Text(displayLabel(if (pin.isBlank()) "查看证书" else "重新核对证书")) }
                            if (pin.isNotEmpty()) WaveTextButton(enabled = !saving && inspectCertificate, onClick = { pin = "" }) { Text(word(R.string.cert_reset)) }
                        }
                    }
                    if (kind == SourceKind.FTPS || kind == SourceKind.FTPS_IMPLICIT) {
                        Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center) {
                            LoginModes(listOf("显式 TLS","隐式 TLS"),kind==SourceKind.FTPS_IMPLICIT,!saving) {
                                kind=if(it) SourceKind.FTPS_IMPLICIT else SourceKind.FTPS
                                port=""
                            }
                        }
                    }
                    if(kind in setOf(SourceKind.SMB,SourceKind.SFTP,SourceKind.FTP,SourceKind.FTPS,SourceKind.FTPS_IMPLICIT))LinkField(port,{port=it.filter(Char::isDigit)},when(kind){SourceKind.SFTP->"端口（默认 22）";SourceKind.FTP,SourceKind.FTPS->"端口（默认 21）";SourceKind.FTPS_IMPLICIT->"端口（默认 990）";else->"端口（默认 445）"},Icons.Default.Settings,enabled=!saving)
                    if (kind == SourceKind.SFTP) {
                        WaveTextButton(onClick = { keyPicker.launch(arrayOf("*/*")) }) {
                            Text(word(if (key.isBlank()) R.string.import_key else R.string.imported))
                        }
                        LinkField(passphrase, { passphrase = it }, "私钥口令", Icons.Default.Lock,
                            secret = true, enabled = !saving)
                    }
                }
            }
        }
        if(replacesConnection) Text(word(R.string.replace_warning))
    }
}


@Composable private fun FieldRule() {
    HorizontalDivider(Modifier.padding(start=52.dp,end=18.dp),color=LocalContentColor.current.copy(alpha=.12f))
}
