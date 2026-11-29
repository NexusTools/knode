package com.nexustools.knode.websockets.common

import com.nexustools.knode.model.KNodeZlibOptions

internal expect class WsDeflateStreamEngine(
    options: KNodeZlibOptions,
    maxWindowBits: Int
) {
    fun deflateSyncFlush(input: ByteArray, noContextTakeover: Boolean): ByteArray
    fun inflateSyncFlush(input: ByteArray, maxOutputBytes: Long, noContextTakeover: Boolean): ByteArray
    fun resetDeflater()
    fun resetInflater()
    fun close()
}
