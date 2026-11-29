package com.nexustools.knode.modules.zlib

import com.nexustools.knode.api.KNodeZlibModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.io.KNodeTransform
import com.nexustools.knode.model.KNodeZlibOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

internal class JsDelegatingZlibModule : KNodeZlibModule {
    private fun delegate(): KNodeZlibModule {
        val loaded = KNodeModuleRegistry.getOrLoad(KNodeModuleId.ZLIB)
        if (loaded === KNodeZlib || loaded === this) {
            throw KNodeModuleNotEnabledException(KNodeModuleId.ZLIB)
        }
        return loaded as KNodeZlibModule
    }

    override fun gzip(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> = delegate().gzip(buffer, options)
    override fun gzipSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer = delegate().gzipSync(buffer, options)
    override fun gunzip(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> = delegate().gunzip(buffer, options)
    override fun gunzipSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer = delegate().gunzipSync(buffer, options)
    override fun deflate(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> = delegate().deflate(buffer, options)
    override fun deflateSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer = delegate().deflateSync(buffer, options)
    override fun inflate(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> = delegate().inflate(buffer, options)
    override fun inflateSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer = delegate().inflateSync(buffer, options)
    override fun deflateRaw(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> = delegate().deflateRaw(buffer, options)
    override fun deflateRawSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer = delegate().deflateRawSync(buffer, options)
    override fun inflateRaw(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> = delegate().inflateRaw(buffer, options)
    override fun inflateRawSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer = delegate().inflateRawSync(buffer, options)
    override fun brotliCompress(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> = delegate().brotliCompress(buffer, options)
    override fun brotliCompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer = delegate().brotliCompressSync(buffer, options)
    override fun brotliDecompress(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> = delegate().brotliDecompress(buffer, options)
    override fun brotliDecompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer = delegate().brotliDecompressSync(buffer, options)
    override fun createGzip(options: KNodeZlibOptions): KNodeTransform = delegate().createGzip(options)
    override fun createGunzip(options: KNodeZlibOptions): KNodeTransform = delegate().createGunzip(options)
    override fun createDeflate(options: KNodeZlibOptions): KNodeTransform = delegate().createDeflate(options)
    override fun createInflate(options: KNodeZlibOptions): KNodeTransform = delegate().createInflate(options)
    override fun createDeflateRaw(options: KNodeZlibOptions): KNodeTransform = delegate().createDeflateRaw(options)
    override fun createInflateRaw(options: KNodeZlibOptions): KNodeTransform = delegate().createInflateRaw(options)
    override fun createBrotliCompress(options: KNodeZlibOptions): KNodeTransform = delegate().createBrotliCompress(options)
    override fun createBrotliDecompress(options: KNodeZlibOptions): KNodeTransform = delegate().createBrotliDecompress(options)
}
