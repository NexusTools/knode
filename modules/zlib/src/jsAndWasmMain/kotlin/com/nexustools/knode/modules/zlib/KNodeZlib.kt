package com.nexustools.knode.modules.zlib

import com.nexustools.knode.api.KNodeZlibModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeTransform
import com.nexustools.knode.model.KNodeZlibOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * Built-in `node:zlib` module delegating to the registered JS/Wasm platform implementation.
 */
actual object KNodeZlib : KNodeZlibModule {
    private inline fun target(): KNodeZlibModule {
        val resolved = KNodeModuleRegistry.getFastOrLoad(KNodeModuleId.ZLIB) as KNodeZlibModule
        if (resolved === this) throw KNodeUnsupportedCapabilityException("zlib")
        return resolved
    }

    override fun gzip(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> = target().gzip(buffer, options)
    override fun gzipSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer = target().gzipSync(buffer, options)
    override fun gunzip(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> = target().gunzip(buffer, options)
    override fun gunzipSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer = target().gunzipSync(buffer, options)
    override fun deflate(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> = target().deflate(buffer, options)
    override fun deflateSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer = target().deflateSync(buffer, options)
    override fun inflate(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> = target().inflate(buffer, options)
    override fun inflateSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer = target().inflateSync(buffer, options)
    override fun deflateRaw(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> = target().deflateRaw(buffer, options)
    override fun deflateRawSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer = target().deflateRawSync(buffer, options)
    override fun inflateRaw(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> = target().inflateRaw(buffer, options)
    override fun inflateRawSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer = target().inflateRawSync(buffer, options)
    override fun brotliCompress(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> = target().brotliCompress(buffer, options)
    override fun brotliCompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer = target().brotliCompressSync(buffer, options)
    override fun brotliDecompress(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> = target().brotliDecompress(buffer, options)
    override fun brotliDecompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer = target().brotliDecompressSync(buffer, options)
    override fun zstdCompress(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> = target().zstdCompress(buffer, options)
    override fun zstdCompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer = target().zstdCompressSync(buffer, options)
    override fun zstdDecompress(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> = target().zstdDecompress(buffer, options)
    override fun zstdDecompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer = target().zstdDecompressSync(buffer, options)
    override fun createGzip(options: KNodeZlibOptions): KNodeTransform = target().createGzip(options)
    override fun createGunzip(options: KNodeZlibOptions): KNodeTransform = target().createGunzip(options)
    override fun createDeflate(options: KNodeZlibOptions): KNodeTransform = target().createDeflate(options)
    override fun createInflate(options: KNodeZlibOptions): KNodeTransform = target().createInflate(options)
    override fun createDeflateRaw(options: KNodeZlibOptions): KNodeTransform = target().createDeflateRaw(options)
    override fun createInflateRaw(options: KNodeZlibOptions): KNodeTransform = target().createInflateRaw(options)
    override fun createBrotliCompress(options: KNodeZlibOptions): KNodeTransform = target().createBrotliCompress(options)
    override fun createBrotliDecompress(options: KNodeZlibOptions): KNodeTransform = target().createBrotliDecompress(options)
    override fun createZstdCompress(options: KNodeZlibOptions): KNodeTransform = target().createZstdCompress(options)
    override fun createZstdDecompress(options: KNodeZlibOptions): KNodeTransform = target().createZstdDecompress(options)
}
