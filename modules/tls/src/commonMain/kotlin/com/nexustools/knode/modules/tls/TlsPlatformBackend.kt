package com.nexustools.knode.modules.tls

import com.nexustools.knode.api.KNodeTlsSecureContext
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.model.KNodeTlsPeerCertificate

internal class TlsSecureContext(
    override val options: KNodeTlsOptions
) : KNodeTlsSecureContext {
    override var isDisposed: Boolean = false
        private set

    override fun dispose() {
        isDisposed = true
    }
}

internal interface TlsTransportConnection {
    val localAddress: String?
    val localPort: Int?
    val remoteAddress: String?
    val remotePort: Int?
    val remoteFamily: String?
    val authorized: Boolean
    val authorizationError: String?
    val alpnProtocol: String?
    val protocol: String?
    val cipherName: String?
    fun getPeerCertificate(detailed: Boolean): KNodeTlsPeerCertificate?
    fun readChunk(maxBytes: Int): ByteArray?
    fun writeBytes(data: ByteArray)
    fun shutdownWrite(): Boolean
    fun close()
    fun setNoDelay(noDelay: Boolean)
    fun setKeepAlive(enable: Boolean, initialDelayMs: Long)
}

internal interface TlsTransportListener {
    val boundAddress: KNodeSocketAddress
    fun acceptNext(): TlsTransportConnection?
    fun close()
}

internal interface TlsPlatformBackend {
    fun connectTls(options: KNodeTlsConnectOptions): TlsTransportConnection
    fun listenTls(
        tlsOptions: KNodeTlsOptions,
        host: String,
        port: Int,
        backlog: Int,
        exclusive: Boolean,
        ipv6Only: Boolean
    ): TlsTransportListener
    fun getCiphers(): List<String>
}
