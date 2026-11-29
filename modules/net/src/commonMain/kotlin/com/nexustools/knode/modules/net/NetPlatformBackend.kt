package com.nexustools.knode.modules.net

import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeSocketAddress

internal interface NetTransportConnection {
    val localAddress: String?
    val localPort: Int?
    val remoteAddress: String?
    val remotePort: Int?
    val remoteFamily: String?

    fun readChunk(maxBytes: Int): ByteArray?
    fun writeBytes(data: ByteArray)
    fun shutdownWrite()
    fun close()
    fun setNoDelay(noDelay: Boolean)
    fun setKeepAlive(enable: Boolean, initialDelayMs: Long)
}

internal interface NetTransportListener {
    val boundAddress: KNodeSocketAddress
    fun acceptNext(): NetTransportConnection?
    fun close()
}

internal interface NetPlatformBackend {
    fun connectTcp(host: String, port: Int, options: KNodeNetConnectOptions): NetTransportConnection
    fun connectIpc(path: String): NetTransportConnection
    fun listenTcp(options: KNodeNetListenOptions): NetTransportListener
    fun listenIpc(path: String, backlog: Int): NetTransportListener
    fun formatIpFromBytes(raw: ByteArray, ipv6: Boolean): String
}
