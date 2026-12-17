package com.nexustools.knode.modules.net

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
