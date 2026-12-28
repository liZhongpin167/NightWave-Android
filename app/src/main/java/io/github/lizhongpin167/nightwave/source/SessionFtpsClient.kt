package io.github.lizhongpin167.nightwave.source

import android.net.ssl.SSLSockets
import android.os.Build
import org.apache.commons.net.ftp.FTPSClient
import java.net.InetAddress
import java.net.Socket
import java.security.SecureRandom
import javax.net.SocketFactory
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLContextSpi
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

internal class SessionFtpsClient private constructor(
    implicit: Boolean,
    private val tls: SSLContext
) : FTPSClient(implicit, tls) {
    constructor(implicit: Boolean, trust: X509TrustManager) : this(
        implicit,
        FtpsTlsContext(SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) })
    )

    fun protectDataChannel() {
        execPROT("P")
        val controlPort = remotePort
        setSocketFactory(object : SocketFactory() {
            // The TCP connect still uses the negotiated passive port. Android's TLS provider
            // asks the wrapped socket for its port when looking up the control session.
            override fun createSocket(): Socket = object : Socket() {
                override fun getPort(): Int = controlPort
            }

            override fun createSocket(host: String, port: Int) = Socket(host, port)
            override fun createSocket(host: InetAddress, port: Int) = Socket(host, port)
            override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int) =
                Socket(host, port, local, localPort)
            override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int) =
                Socket(host, port, local, localPort)
        })
    }

    override fun _openDataConnection_(command: String, arg: String?): Socket? {
        val transport = super._openDataConnection_(command, arg) ?: return null
        var data: SSLSocket? = null
        try {
            val control = (_socket_ as SSLSocket).session
            val secureData = tls.socketFactory.createSocket(
                transport, control.peerHost, control.peerPort, true
            ) as SSLSocket
            data = secureData
            secureData.startHandshake()
            if (secureData.session.peerCertificates.first() != control.peerCertificates.first()) {
                throw SSLException("FTPS 数据连接的证书与控制连接不一致")
            }
            return secureData
        } catch (error: Exception) {
            runCatching { (data ?: transport).close() }
            throw error
        }
    }
}

/** Enable Android session tickets before Commons Net starts either TLS handshake. */
private class FtpsTlsContext(context: SSLContext) :
    SSLContext(FtpsTlsSpi(context), context.provider, context.protocol)

private class FtpsTlsSpi(private val context: SSLContext) : SSLContextSpi() {
    override fun engineGetSocketFactory(): SSLSocketFactory = object : SSLSocketFactory() {
        private val delegate = context.socketFactory

        override fun createSocket(transport: Socket, host: String, port: Int, autoClose: Boolean): Socket {
            val socket = delegate.createSocket(transport, host, port, autoClose) as SSLSocket
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && SSLSockets.isSupportedSocket(socket)) {
                SSLSockets.setUseSessionTickets(socket, true)
            }
            return socket
        }

        override fun getDefaultCipherSuites() = delegate.defaultCipherSuites
        override fun getSupportedCipherSuites() = delegate.supportedCipherSuites
        override fun createSocket() = delegate.createSocket()
        override fun createSocket(host: String, port: Int) = delegate.createSocket(host, port)
        override fun createSocket(host: InetAddress, port: Int) = delegate.createSocket(host, port)
        override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int) =
            delegate.createSocket(host, port, local, localPort)
        override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int) =
            delegate.createSocket(host, port, local, localPort)
    }

    override fun engineInit(keys: Array<out KeyManager>?, trust: Array<out TrustManager>?, random: SecureRandom?) =
        context.init(keys, trust, random)
    override fun engineGetServerSocketFactory() = context.serverSocketFactory
    override fun engineCreateSSLEngine() = context.createSSLEngine()
    override fun engineCreateSSLEngine(host: String, port: Int) = context.createSSLEngine(host, port)
    override fun engineGetServerSessionContext() = context.serverSessionContext
    override fun engineGetClientSessionContext() = context.clientSessionContext
}
