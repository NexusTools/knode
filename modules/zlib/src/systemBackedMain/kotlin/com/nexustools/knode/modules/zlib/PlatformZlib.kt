package com.nexustools.knode.modules.zlib

import com.nexustools.knode.model.KNodeZlibOptions

internal expect object PlatformZlib {
    fun gzipSync(input: ByteArray, options: KNodeZlibOptions): ByteArray
    fun gunzipSync(input: ByteArray, options: KNodeZlibOptions): ByteArray
    fun deflateSync(input: ByteArray, options: KNodeZlibOptions): ByteArray
    fun inflateSync(input: ByteArray, options: KNodeZlibOptions): ByteArray
    fun deflateRawSync(input: ByteArray, options: KNodeZlibOptions): ByteArray
    fun inflateRawSync(input: ByteArray, options: KNodeZlibOptions): ByteArray
    fun brotliCompressSync(input: ByteArray, options: KNodeZlibOptions): ByteArray
    fun brotliDecompressSync(input: ByteArray, options: KNodeZlibOptions): ByteArray
    fun zstdCompressSync(input: ByteArray, options: KNodeZlibOptions): ByteArray
    fun zstdDecompressSync(input: ByteArray, options: KNodeZlibOptions): ByteArray
    fun createStreamSession(kind: ZlibStreamKind, options: KNodeZlibOptions): ZlibStreamSession
}
