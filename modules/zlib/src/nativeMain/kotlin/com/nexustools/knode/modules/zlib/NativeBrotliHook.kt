package com.nexustools.knode.modules.zlib

import com.nexustools.knode.model.KNodeZlibOptions

internal expect object NativeBrotliHook {
    fun compress(input: ByteArray, options: KNodeZlibOptions): ByteArray
    fun decompress(input: ByteArray, options: KNodeZlibOptions): ByteArray
    fun createCompressSession(options: KNodeZlibOptions): ZlibStreamSession
    fun createDecompressSession(options: KNodeZlibOptions): ZlibStreamSession
}
