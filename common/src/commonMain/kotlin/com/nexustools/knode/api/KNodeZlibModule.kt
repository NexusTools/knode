package com.nexustools.knode.api

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeTransform
import com.nexustools.knode.model.KNodeZlibConstants
import com.nexustools.knode.model.KNodeZlibOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:zlib` module contract for gzip, deflate, raw deflate, brotli, and zstd compression.
 */
interface KNodeZlibModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.ZLIB

    val constants: KNodeZlibConstants
        get() = KNodeZlibConstants

    fun gzip(buffer: KNodeBuffer, options: KNodeZlibOptions = KNodeZlibOptions()): KNodePromise<KNodeBuffer>
    fun gzipSync(buffer: KNodeBuffer, options: KNodeZlibOptions = KNodeZlibOptions()): KNodeBuffer
    fun gunzip(buffer: KNodeBuffer, options: KNodeZlibOptions = KNodeZlibOptions()): KNodePromise<KNodeBuffer>
    fun gunzipSync(buffer: KNodeBuffer, options: KNodeZlibOptions = KNodeZlibOptions()): KNodeBuffer

    fun deflate(buffer: KNodeBuffer, options: KNodeZlibOptions = KNodeZlibOptions()): KNodePromise<KNodeBuffer>
    fun deflateSync(buffer: KNodeBuffer, options: KNodeZlibOptions = KNodeZlibOptions()): KNodeBuffer
    fun inflate(buffer: KNodeBuffer, options: KNodeZlibOptions = KNodeZlibOptions()): KNodePromise<KNodeBuffer>
    fun inflateSync(buffer: KNodeBuffer, options: KNodeZlibOptions = KNodeZlibOptions()): KNodeBuffer

    fun deflateRaw(buffer: KNodeBuffer, options: KNodeZlibOptions = KNodeZlibOptions()): KNodePromise<KNodeBuffer>
    fun deflateRawSync(buffer: KNodeBuffer, options: KNodeZlibOptions = KNodeZlibOptions()): KNodeBuffer
    fun inflateRaw(buffer: KNodeBuffer, options: KNodeZlibOptions = KNodeZlibOptions()): KNodePromise<KNodeBuffer>
    fun inflateRawSync(buffer: KNodeBuffer, options: KNodeZlibOptions = KNodeZlibOptions()): KNodeBuffer

    fun brotliCompress(buffer: KNodeBuffer, options: KNodeZlibOptions = KNodeZlibOptions()): KNodePromise<KNodeBuffer>
    fun brotliCompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions = KNodeZlibOptions()): KNodeBuffer
    fun brotliDecompress(buffer: KNodeBuffer, options: KNodeZlibOptions = KNodeZlibOptions()): KNodePromise<KNodeBuffer>
    fun brotliDecompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions = KNodeZlibOptions()): KNodeBuffer

    fun zstdCompress(buffer: KNodeBuffer, options: KNodeZlibOptions = KNodeZlibOptions()): KNodePromise<KNodeBuffer>
    fun zstdCompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions = KNodeZlibOptions()): KNodeBuffer
    fun zstdDecompress(buffer: KNodeBuffer, options: KNodeZlibOptions = KNodeZlibOptions()): KNodePromise<KNodeBuffer>
    fun zstdDecompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions = KNodeZlibOptions()): KNodeBuffer

    fun createGzip(options: KNodeZlibOptions = KNodeZlibOptions()): KNodeTransform
    fun createGunzip(options: KNodeZlibOptions = KNodeZlibOptions()): KNodeTransform
    fun createDeflate(options: KNodeZlibOptions = KNodeZlibOptions()): KNodeTransform
    fun createInflate(options: KNodeZlibOptions = KNodeZlibOptions()): KNodeTransform
    fun createDeflateRaw(options: KNodeZlibOptions = KNodeZlibOptions()): KNodeTransform
    fun createInflateRaw(options: KNodeZlibOptions = KNodeZlibOptions()): KNodeTransform
    fun createBrotliCompress(options: KNodeZlibOptions = KNodeZlibOptions()): KNodeTransform
    fun createBrotliDecompress(options: KNodeZlibOptions = KNodeZlibOptions()): KNodeTransform
    fun createZstdCompress(options: KNodeZlibOptions = KNodeZlibOptions()): KNodeTransform
    fun createZstdDecompress(options: KNodeZlibOptions = KNodeZlibOptions()): KNodeTransform
}

