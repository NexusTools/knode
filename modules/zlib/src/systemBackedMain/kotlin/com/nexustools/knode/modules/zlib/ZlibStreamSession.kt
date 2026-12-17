package com.nexustools.knode.modules.zlib

internal interface ZlibStreamSession {
    fun processChunk(chunk: ByteArray, finish: Boolean): ByteArray
    fun close()
}
