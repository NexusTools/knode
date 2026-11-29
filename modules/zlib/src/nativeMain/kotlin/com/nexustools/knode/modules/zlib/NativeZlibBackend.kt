package com.nexustools.knode.modules.zlib

import com.nexustools.knode.api.KNodeZlibModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeZlibOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.system.io.KNodeIoDispatcher
import com.nexustools.knode.system.zlib.KNodeZlibCodec

internal actual fun createPlatformZlibModule(): KNodeZlibModule =
    BaseSystemZlibModule(NativeZlibBackend())

internal expect object NativeBrotliHook {
    fun compress(input: ByteArray): ByteArray?
    fun decompress(input: ByteArray): ByteArray?
}

internal class NativeZlibBackend : ZlibBackend {
    override fun gzipSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        KNodeZlibCodec.gzip(input, level = options.level)

    override fun gunzipSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        KNodeZlibCodec.gunzip(input)

    override fun deflateSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        KNodeZlibCodec.deflate(input, level = options.level)

    override fun inflateSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        KNodeZlibCodec.inflate(input)

    override fun deflateRawSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        KNodeZlibCodec.deflateRaw(input, level = options.level)

    override fun inflateRawSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        KNodeZlibCodec.inflateRaw(input)

    override fun brotliCompressSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        NativeBrotliHook.compress(input) ?: BrotliCodec.compressUncompressed(input)

    override fun brotliDecompressSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        NativeBrotliHook.decompress(input) ?: BrotliCodec.decompress(input)

    override fun submitAsync(work: () -> KNodeBuffer): KNodePromise<KNodeBuffer> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current(), work)
}
