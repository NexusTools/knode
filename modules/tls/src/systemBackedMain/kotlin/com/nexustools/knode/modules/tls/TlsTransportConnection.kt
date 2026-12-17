package com.nexustools.knode.modules.tls

import com.nexustools.knode.model.KNodeTlsPeerCertificate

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
