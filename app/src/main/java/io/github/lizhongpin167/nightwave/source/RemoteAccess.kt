package io.github.lizhongpin167.nightwave.source

import androidx.core.net.toUri
import android.content.Context
import android.util.Log
import org.apache.commons.net.ProtocolCommandEvent
import org.apache.commons.net.ProtocolCommandListener
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.*
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.share.DiskShare
import io.github.lizhongpin167.nightwave.data.*
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.common.SecurityUtils
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.*
import java.util.EnumSet
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPSClient

class HostKeyConfirmation(val fingerprint: String) : IOException("请确认 SFTP 主机指纹：$fingerprint")

class FtpsCertificateConfirmation(
    val address: String,
    val fingerprint: String,
    val pin: String,
    val changed: Boolean
) : SSLException("请确认 FTPS 服务器证书")

class RemoteAccess(
    private val context: Context,
    private val secrets: Secrets,
    val http: HttpAccess,
    private val credentials: (String) -> org.json.JSONObject = secrets::read,
    private val ftpsTrustManager: () -> X509TrustManager = {
        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(null as java.security.KeyStore?)
        }.trustManagers.filterIsInstance<X509TrustManager>().single()
    }
) {
    // Bind every shared-space HTTP request to the VPN, including after token restoration.
    private fun vpnSockets(host: String): javax.net.SocketFactory? {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return null
        val network = cm.activeNetwork ?: return null
        if (cm.getNetworkCapabilities(network)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) != true) return null
        val links = cm.getLinkProperties(network) ?: return null
        val ip = java.net.InetAddress.getByName(host)
        val route = links.routes.filter { it.matches(ip) }.maxByOrNull { it.destination.prefixLength }
            ?: return null
        // A generic VPN default route alone does not identify a shared-address peer.
        if (route.destination.prefixLength < 10) return null
        if (android.os.Build.VERSION.SDK_INT >= 33 && route.type != android.net.RouteInfo.RTN_UNICAST) return null
        return network.socketFactory
    }

    internal val sonic = SonicClient(::vpnSockets) { secrets.read(it).optString("password") }
    internal val fnMusic = FnMusic(::vpnSockets) { secrets.read(it).optString("musicToken") }

    // A draft must never replace stored credentials before it has authenticated.
    internal suspend fun checkDraft(source: Source, draft: org.json.JSONObject) {
        val access = RemoteAccess(context, secrets, HttpAccess { draft.optString("password") }, { draft }, ftpsTrustManager)
        if (source.kind == "NIGHTWAVE") {
            fun api(path: String) = org.json.JSONObject(String(access.http.bytes(source, source.endpoint.trimEnd('/') + path)))
            require(api("/api/version").optInt("protocolVersion") == 2) { "不是兼容的 NightWave Server（需要协议 2）" }
            require(api("/api/sources").optJSONArray("sources") != null) { "夜航服务未返回曲库列表" }
        } else {
            val path = source.root.ifBlank { if (source.kind == "WEBDAV") source.endpoint else "" }
            access.list(source, path)
        }
    }

    suspend fun list(source: Source, path: String): List<Entry> =
        withDirectoryLister(source) { listDirectory -> listDirectory(path) }

    suspend fun <T> withDirectoryLister(source: Source, scan: suspend ((String) -> List<Entry>) -> T): T =
        when (SourceKind.valueOf(source.kind)) {
        SourceKind.WEBDAV -> scan { path -> webdav(source, path) }
        SourceKind.SMB -> smb(source) { share -> scan { path ->
            share.list(path.replace('/', '\\')).filter { it.fileName !in setOf(".", "..") }.map {
                Entry(if(path.isBlank()) it.fileName else "${path.trimEnd('/')}/${it.fileName}", it.fileName,
                    it.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value != 0L, it.endOfFile,
                    it.lastWriteTime.toEpochMillis())
            }
        } }
        SourceKind.SFTP -> connectSsh(source).use { client -> client.newSFTPClient().use { sftp -> scan { path ->
            sftp.ls(path.ifBlank { "." }).filter { it.name !in setOf(".", "..") }.map {
                Entry(it.path, it.name, it.isDirectory, it.attributes.size, it.attributes.mtime * 1000)
            }
        } } }
        SourceKind.FTP, SourceKind.FTPS, SourceKind.FTPS_IMPLICIT -> ftp(source).let { client ->
            try {
                scan { path ->
                    val entries = try {
                        client.listFiles(path.ifBlank { "/" }).also {
                            if (!org.apache.commons.net.ftp.FTPReply.isPositiveCompletion(client.replyCode)) {
                                throw IOException("${SourceKind.valueOf(source.kind).label} 目录读取失败")
                            }
                            if (client is FTPSClient) Log.i(FTPS_LOG, "stage=directory result=ok entries=${it.size}")
                        }
                    } catch (error: IOException) {
                        if (client is FTPSClient) logFtpsFailure("directory", client, error)
                        throw error
                    }
                    entries.filter { it.name !in setOf(".", "..") && (it.isFile || it.isDirectory) }.map {
                        Entry(path.trimEnd('/') + "/" + it.name, it.name, it.isDirectory, it.size, it.timestamp?.timeInMillis ?: 0)
                    }
                }
            } finally { client.disconnect() }
        }
        else -> scan { emptyList() }
    }
    private fun webdav(source: Source, path: String): List<Entry> {
        val base = source.endpoint.toHttpUrl()
        val url = base.resolve(path.ifBlank { source.root.ifBlank { source.endpoint } }) ?: throw IOException("目录地址无效")
        if(!http.sameOrigin(base, url)) throw IOException("目录必须位于同一个服务器")
        val xml = """<?xml version="1.0"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/><d:getcontentlength/><d:getlastmodified/></d:prop></d:propfind>"""
        val request = xml.toRequestBody("application/xml; charset=utf-8".toMediaType())
        http.request(source, url.toString(), "PROPFIND", request, mapOf("Depth" to "1")).use { response ->
            if(response.code != 207) throw IOException("WebDAV 目录读取失败（HTTP ${response.code}）")
            val parser = XmlPullParserFactory.newInstance().newPullParser()
            parser.setInput(response.body!!.charStream())
            val entries = mutableListOf<Entry>()
            var href = ""; var dir = false; var size = 0L
            while(parser.eventType != XmlPullParser.END_DOCUMENT) {
                if(parser.eventType == XmlPullParser.START_TAG) when(parser.name.substringAfter(':')) {
                    "response" -> { href = ""; dir = false; size = 0 }
                    "href" -> href = parser.nextText()
                    "collection" -> dir = true
                    "getcontentlength" -> size = parser.nextText().toLongOrNull() ?: 0
                }
                if(parser.eventType == XmlPullParser.END_TAG && parser.name.substringAfter(':') == "response") {
                    val child = url.resolve(href)
                    if(child != null && http.sameOrigin(base, child) && child.encodedPath.trimEnd('/') != url.encodedPath.trimEnd('/')) {
                        val parent = url.encodedPath.trimEnd('/') + "/"
                        val relative = child.encodedPath.removePrefix(parent).trimEnd('/')
                        if(child.encodedPath.startsWith(parent) && '/' !in relative && relative.isNotBlank())
                            entries += Entry(child.toString(), child.pathSegments.lastOrNull { it.isNotBlank() } ?: relative, dir, size)
                    }
                }
                parser.next()
                if(entries.size > 10000) throw IOException("目录过大，请选择较小的音乐根目录")
            }
            return entries
        }
    }
    private fun host(source: Source): String {
        val address = if("://" in source.endpoint) source.endpoint else "sftp://${source.endpoint}"
        return java.net.URI(address).host?.removeSurrounding("[", "]") ?: throw IOException("主机地址无效")
    }
    private fun share(source: Source) = java.net.URI(source.endpoint).path.orEmpty().trim('/').also {
        require(it.isNotBlank() && '/' !in it) { "SMB 地址格式：smb://服务器/共享名" }
    }
    private inline fun <T> smb(source: Source, block: (DiskShare) -> T): T = SMBClient().use { client ->
        client.connect(host(source), source.port.takeIf { it > 0 } ?: 445).use { connection ->
            connection.authenticate(AuthenticationContext(source.username, credentials(source.id).optString("password").toCharArray(), "")).use { session ->
                (session.connectShare(share(source)) as DiskShare).use(block)
            }
        }
    }
    private fun connectSsh(source: Source): SSHClient {
        val client = SSHClient()
        client.connectTimeout = 20000; client.timeout = 30000
        var presented = ""
        client.addHostKeyVerifier(object : net.schmizz.sshj.transport.verification.HostKeyVerifier {
            override fun verify(hostname: String, port: Int, key: java.security.PublicKey): Boolean {
                presented = SecurityUtils.getFingerprint(key)
                return source.hostKey.isNotBlank() && presented == source.hostKey
            }
            override fun findExistingAlgorithms(hostname: String, port: Int): List<String> = emptyList()
        })
        try {
            client.connect(host(source), source.port.takeIf { it > 0 } ?: 22)
            val secret = credentials(source.id)
            val keyText = secret.optString("privateKey")
            if(keyText.isBlank()) client.authPassword(source.username, secret.optString("password"))
            else client.authPublickey(source.username, client.loadKeys(keyText, null, secret.optString("passphrase").takeIf { it.isNotBlank() }?.let { net.schmizz.sshj.userauth.password.PasswordUtils.createOneOff(it.toCharArray()) }))
            return client
        } catch(error: Exception) {
            client.close()
            if(presented.isNotBlank() && presented != source.hostKey) throw HostKeyConfirmation(presented)
            throw IOException("SFTP 连接或认证失败，请检查地址与凭据",error)
        }
    }
    private fun ftp(source: Source): FTPClient {
        val kind = SourceKind.valueOf(source.kind)
        val implicit = kind == SourceKind.FTPS_IMPLICIT
        val secure = kind != SourceKind.FTP
        val server = host(source)
        val uriPort = java.net.URI(source.endpoint).port
        val port = source.port.takeIf { it > 0 } ?: uriPort.takeIf { it > 0 } ?: if (implicit) 990 else 21
        val endpoint = "${kind.name}|${server.lowercase(java.util.Locale.ROOT)}|$port"
        val expected = source.hostKey.takeIf { it.startsWith("$endpoint|") }
        val trust = if (secure) FtpsServerTrust(ftpsTrustManager(), endpoint, expected) else null
        val client = if (trust == null) FTPClient() else SessionFtpsClient(implicit, trust).apply {
            setEndpointCheckingEnabled(expected == null)
        }
        if (secure) {
            Log.i(FTPS_LOG, "stage=control result=start mode=${kind.name} port=$port savedCertificate=${expected != null}")
            client.addProtocolCommandListener(FtpsProtocolLog())
        }
        client.connectTimeout = 20000
        client.controlEncoding = "UTF-8"
        client.setDataTimeout(java.time.Duration.ofSeconds(30))
        var controlConnected = false
        var stage = "control"
        try {
            client.defaultTimeout = 30000
            client.connect(server, port)
            controlConnected = true
            if (secure) Log.i(FTPS_LOG, "stage=control result=tls-established")
            stage = "login"
            client.soTimeout = 30000
            if(!client.login(source.username.ifBlank { "anonymous" }, credentials(source.id).optString("password"))) throw IOException("${kind.label} 认证失败")
            if (client is SessionFtpsClient) {
                stage = "data-protection"
                client.execPBSZ(0)
                client.protectDataChannel()
            }
            stage = "binary-mode"
            client.enterLocalPassiveMode()
            if(!client.setFileType(org.apache.commons.net.ftp.FTP.BINARY_FILE_TYPE)) throw IOException("${kind.label} 二进制传输不可用")
            return client
        } catch (error: Exception) {
            if (secure) logFtpsFailure(stage, client, error)
            if (client.isConnected) runCatching { client.disconnect() }
            if (error is SSLException) {
                val fingerprint = trust?.fingerprint
                val identityError = generateSequence(error as Throwable) { it.cause }.any {
                    it is CertificateException || it is SSLPeerUnverifiedException ||
                        it.message.orEmpty().contains("hostname", ignoreCase = true) ||
                        it.message.orEmpty().contains("subject alternative", ignoreCase = true)
                }
                if (!controlConnected && fingerprint != null && (trust.rejected || expected == null && identityError)) {
                    val address = if (':' in server) "[$server]:$port" else "$server:$port"
                    throw FtpsCertificateConfirmation(address, fingerprint, "$endpoint|$fingerprint", expected != null)
                }
                throw error
            }
            throw IOException("${kind.label} 连接失败，请检查地址与认证", error)
        }
    }

    fun reader(source: Source, path: String, size: Long = -1): RandomReader = when(SourceKind.valueOf(source.kind)) {
        SourceKind.NAVIDROME, SourceKind.SUBSONIC -> sonic.reader(source, path, size)
        SourceKind.FNMUSIC -> fnMusic.reader(source, path, size)
        SourceKind.NIGHTWAVE, SourceKind.WEBDAV -> http.reader(source, path, size)
        SourceKind.LOCAL -> {
            val descriptor = context.contentResolver.openFileDescriptor(path.toUri(), "r") ?: throw IOException("音乐文件不可读取")
            val stream = FileInputStream(descriptor.fileDescriptor)
            object : RandomReader {
                override val length = stream.channel.size()
                @Synchronized override fun readAt(position: Long, buffer: ByteArray, offset: Int, count: Int): Int {
                    stream.channel.position(position); return stream.read(buffer, offset, count)
                }
                override fun close() { stream.close(); descriptor.close() }
            }
        }
        SourceKind.SMB -> {
            val client = SMBClient(); val connection = client.connect(host(source), source.port.takeIf { it > 0 } ?: 445)
            try {
                val session = connection.authenticate(AuthenticationContext(source.username, credentials(source.id).optString("password").toCharArray(), ""))
                val disk = session.connectShare(share(source)) as DiskShare
                val file = disk.openFile(path.replace('/', '\\'), EnumSet.of(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_OPEN, EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE))
                object : RandomReader {
                    override val length = size
                    override fun readAt(position: Long, buffer: ByteArray, offset: Int, count: Int) = file.read(buffer, position, offset, count)
                    override fun close() { try { file.close(); disk.close(); session.close() } finally { connection.close(); client.close() } }
                }
            } catch(error: Exception) { connection.close(); client.close(); throw IOException("SMB 音乐读取失败") }
        }
        SourceKind.SFTP -> {
            val client = connectSsh(source)
            try {
                val sftp = client.newSFTPClient(); val file = sftp.open(path)
                object : RandomReader {
                    override val length = size.takeIf { it > 0 } ?: file.length()
                    override fun readAt(position: Long, buffer: ByteArray, offset: Int, count: Int) = file.read(position, buffer, offset, count)
                    override fun close() { try { file.close(); sftp.close() } finally { client.close() } }
                }
            } catch(error: Exception) { client.close(); throw IOException("SFTP 音乐读取失败") }
        }
        SourceKind.FTP, SourceKind.FTPS, SourceKind.FTPS_IMPLICIT -> {
            val client = ftp(source)
            object : RandomReader {
                override val length = size
                private var input: InputStream? = null
                private var cursor = -1L
                @Synchronized override fun readAt(position: Long, buffer: ByteArray, offset: Int, count: Int): Int {
                    if(length > 0 && position >= length) return -1
                    if(cursor != position || input == null) {
                        if(input != null) { input?.close(); client.completePendingCommand() }
                        client.restartOffset = position
                        input = try {
                            client.retrieveFileStream(path) ?: throw IOException("FTP 不支持当前读取位置，请先下载再播放")
                        } catch (error: IOException) {
                            if (client is FTPSClient) logFtpsFailure("open-audio", client, error)
                            throw error
                        }
                        cursor = position
                    }
                    val n = input!!.read(buffer, offset, count)
                    if(n > 0) cursor += n
                    return n
                }
                override fun close() { try { input?.close() } finally { if(client.isConnected) client.disconnect() } }
            }
        }
    }
}

/** Pins the exact leaf only for a source whose user approved it. */
private class FtpsServerTrust(
    private val system: X509TrustManager,
    private val endpoint: String,
    private val expected: String?
) : X509TrustManager {
    var fingerprint: String? = null
        private set
    var rejected = false
        private set

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        val leaf = chain.firstOrNull() ?: throw CertificateException("FTPS 服务器未提供证书")
        leaf.checkValidity()
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
        val presented = digest.joinToString(":") { "%02X".format(java.util.Locale.ROOT, it) }
        fingerprint = presented
        try {
            if (expected == null) system.checkServerTrusted(chain, authType)
            else if (expected != "$endpoint|$presented") throw CertificateException("FTPS 服务器证书似乎发生了变化")
        } catch (error: CertificateException) {
            rejected = true
            throw error
        }
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
        system.checkClientTrusted(chain, authType)
    override fun getAcceptedIssuers(): Array<X509Certificate> = system.acceptedIssuers
}

private const val FTPS_LOG = "NightWaveFTPS"

private fun logFtpsFailure(stage: String, client: FTPClient, error: Throwable) {
    val causes = generateSequence(error) { it.cause }.take(5).joinToString(" -> ") { it.javaClass.simpleName }
    Log.w(FTPS_LOG, "stage=$stage result=failed reply=${client.replyCode} causes=$causes")
}

/** Keep diagnostics to known command names, reply numbers and fixed hints. */
private class FtpsProtocolLog : ProtocolCommandListener {
    private val commands = setOf("AUTH", "USER", "PASS", "PBSZ", "PROT", "TYPE", "FEAT", "SYST",
        "PASV", "EPSV", "LIST", "MLSD", "REST", "RETR", "CWD")
    private var command = "CONNECT"

    override fun protocolCommandSent(event: ProtocolCommandEvent) {
        command = event.command.takeIf(commands::contains) ?: "OTHER"
        Log.d(FTPS_LOG, "command=$command")
    }

    override fun protocolReplyReceived(event: ProtocolCommandEvent) {
        val hint = if (event.replyCode >= 400) {
            val reply = event.message.orEmpty().lowercase(java.util.Locale.ROOT)
            if ("session reuse" in reply || "session resumption" in reply) " hint=tls-session-reuse" else ""
        } else ""
        Log.d(FTPS_LOG, "command=$command reply=${event.replyCode}$hint")
    }
}
