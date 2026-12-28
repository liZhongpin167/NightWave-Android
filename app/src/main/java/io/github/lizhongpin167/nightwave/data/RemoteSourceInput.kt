package io.github.lizhongpin167.nightwave.data

import java.net.URI
import java.util.Locale

// Shared IPv4 space is not proof of VPN membership. Check the actual network at request time.
internal fun isSharedV4(host: String): Boolean {
    val octets = host.split('.').mapNotNull(String::toIntOrNull)
    return octets.size == 4 && octets.all { it in 0..255 } && octets.joinToString(".") == host &&
        octets[0] == 100 && octets[1] in 64..127
}

internal data class RemoteSourceInput(
    val name: String,
    val kind: SourceKind,
    val address: String,
    val username: String,
    val root: String = "",
    val port: Int = 0,
    val share: String = "",
    val password: String? = null,
    val privateKey: String? = null,
    val passphrase: String? = null,
    val nasCode: String? = null,
    val keepLogin: Boolean = false,
    val fnCertificate: String = "",
    val trustedVpnHttp: Boolean = false,
    val acceptedIdentity: String = ""
) {
    fun connection(): RemoteSourceConnection {
        require(name.isNotBlank()) { "请输入来源名称" }
        require(port in 0..65535) { "端口范围为 1–65535" }
        require(kind != SourceKind.LOCAL)
        val defaultScheme = when (kind) {
            SourceKind.NAVIDROME, SourceKind.SUBSONIC, SourceKind.FNMUSIC -> "https"
            SourceKind.NIGHTWAVE, SourceKind.WEBDAV -> "http"
            SourceKind.FTPS, SourceKind.FTPS_IMPLICIT -> "ftps"
            else -> kind.name.lowercase(Locale.ROOT)
        }
        val input = address.trim()
        require(input.isNotEmpty()) { "请输入服务器 IP 或域名" }
        val hasScheme = "://" in input
        val scheme = if (hasScheme) input.substringBefore("://").lowercase(Locale.ROOT) else defaultScheme
        require(scheme == defaultScheme || (kind.sonic || kind == SourceKind.FNMUSIC) && scheme == "http" || defaultScheme == "http" && scheme == "https") {
            "地址协议与所选连接类型不匹配"
        }
        val authorityAndPath = input.substringAfter("://", input)
        val authority = authorityAndPath.substringBefore('/')
        val hostAndPath = if (':' in authority && authority.count { it == ':' } > 1 && !authority.startsWith('[')) {
            "[$authority]" + authorityAndPath.removePrefix(authority)
        } else authorityAndPath
        val uri = try {
            URI("$scheme://$hostAndPath")
        } catch (_: java.net.URISyntaxException) {
            throw IllegalArgumentException("服务器地址或目录格式不正确")
        }
        require(!uri.host.isNullOrBlank() && uri.rawUserInfo == null && uri.rawFragment == null &&
            (defaultScheme == "http" || uri.rawQuery == null) && (uri.port == -1 || uri.port in 1..65535)
        ) { "请填写有效的服务器地址，账号和密码单独填写" }
        if (kind == SourceKind.SFTP) require(username.isNotBlank()) { "请输入 SFTP 用户名" }
        val path = uri.path.orEmpty().trim('/')
        if (kind.sonic) {
            require(username.isNotBlank()) { "请输入用户名" }
            if (scheme == "http") {
                val ip = uri.host.split('.').mapNotNull(String::toIntOrNull)
                require(ip.size == 4 && ip.all { it in 0..255 } && ip.joinToString(".") == uri.host &&
                    (ip[0] == 10 || ip[0] == 192 && ip[1] == 168 || ip[0] == 172 && ip[1] in 16..31 ||
                        isSharedV4(uri.host) && trustedVpnHttp)) { "HTTP 仅用于私有 IPv4 或确认的 VPN 地址，其他地址请用 HTTPS" }
            }
            val base = uri.toASCIIString().trimEnd('/').removeSuffix("/rest")
            return RemoteSourceConnection(base, "", 0)
        }
        if (kind == SourceKind.FNMUSIC) {
            require(username.isNotBlank()) { "请输入飞牛账号" }
            require(path == "" || path == "music") { "只需填写飞牛 IP:端口，不要填写音乐目录" }
            require(port == 0 || uri.port == -1 || port == uri.port) { "两处端口不一致" }
            if (scheme == "http" && isSharedV4(uri.host)) {
                require(nasCode == null && trustedVpnHttp) { "请使用音乐独立账号，确认此地址属于你的可信 VPN" }
            } else if (scheme == "http") {
                val ip = uri.host.split('.').mapNotNull(String::toIntOrNull)
                require(ip.size == 4 && ip.all { it in 0..255 } && ip.joinToString(".") == uri.host &&
                    (ip[0] == 10 || ip[0] == 192 && ip[1] == 168 || ip[0] == 172 && ip[1] in 16..31)) {
                    "HTTP 仅支持私有 IPv4 或已确认的 VPN 共享地址，其他地址请用 HTTPS"
                }
            }
            val selectedPort = port.takeIf { it > 0 } ?: uri.port
            return RemoteSourceConnection(URI(scheme, null, uri.host, selectedPort, null, null, null)
                .toASCIIString(), "", 0)
        }
        val musicRoot = root.trim()
        val endpoint = when (kind) {
            SourceKind.SMB -> {
                val shareName = share.trim().ifEmpty { path.substringBefore('/') }
                require(shareName.isNotEmpty() && '/' !in shareName && '\\' !in shareName) { "请输入 SMB 共享名" }
                URI(scheme, null, uri.host, -1, "/$shareName", null, null).toASCIIString()
            }
            SourceKind.NIGHTWAVE, SourceKind.WEBDAV -> uri.toASCIIString().trimEnd('/')
            else -> URI(scheme, null, uri.host, -1, null, null, null).toASCIIString()
        }
        val directory = musicRoot.ifEmpty {
            when (kind) {
                SourceKind.SMB -> path.substringAfter('/', "")
                SourceKind.FTP, SourceKind.FTPS, SourceKind.FTPS_IMPLICIT -> uri.path.orEmpty()
                else -> ""
            }
        }
        val effectivePort = if (defaultScheme == "http") 0 else port.takeIf { it > 0 } ?: uri.port.coerceAtLeast(0)
        return RemoteSourceConnection(endpoint, directory, effectivePort)
    }
}

internal data class RemoteSourceConnection(val endpoint: String, val root: String, val port: Int)

internal fun RemoteSourceConnection.matches(source: Source, kind: SourceKind, username: String): Boolean {
    if (source.kind != kind.name || source.username != username.trim()) return false
    val old = runCatching {
        RemoteSourceInput(source.name, kind, source.endpoint, source.username, source.root, source.port,
            trustedVpnHttp = true).connection()
    }.getOrNull() ?: return false
    return endpoint == old.endpoint && port == old.port
}
