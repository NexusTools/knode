package com.nexustools.knode.modules.childprocess

internal interface ChildProcessIpcTransport {
    fun writeAll(data: ByteArray): Boolean
    fun readChunk(maxBytes: Int): ByteArray?
    fun close()
}
