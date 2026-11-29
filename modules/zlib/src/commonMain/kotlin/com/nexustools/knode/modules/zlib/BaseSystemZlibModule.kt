package com.nexustools.knode.modules.zlib

import com.nexustools.knode.api.KNodeZlibModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeTransform
import com.nexustools.knode.model.KNodeZlibOptions
import com.nexustools.knode.promise.KNodePromise

internal interface ZlibBackend {
    fun gzipSync(input: ByteArray, options: KNodeZlibOptions): ByteArray
    fun gunzipSync(input: ByteArray, options: KNodeZlibOptions): ByteArray
    fun deflateSync(input: ByteArray, options: KNodeZlibOptions): ByteArray
    fun inflateSync(input: ByteArray, options: KNodeZlibOptions): ByteArray
    fun deflateRawSync(input: ByteArray, options: KNodeZlibOptions): ByteArray
    fun inflateRawSync(input: ByteArray, options: KNodeZlibOptions): ByteArray
    fun brotliCompressSync(input: ByteArray, options: KNodeZlibOptions): ByteArray
    fun brotliDecompressSync(input: ByteArray, options: KNodeZlibOptions): ByteArray
    fun submitAsync(work: () -> KNodeBuffer): KNodePromise<KNodeBuffer>
}

internal class BaseSystemZlibModule(
    private val backend: ZlibBackend
) : KNodeZlibModule {
    override fun gzip(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        backend.submitAsync { gzipSync(buffer, options) }

    override fun gzipSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        KNodeBuffer.from(backend.gzipSync(buffer.toByteArray(), options))

    override fun gunzip(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        backend.submitAsync { gunzipSync(buffer, options) }

    override fun gunzipSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        KNodeBuffer.from(backend.gunzipSync(buffer.toByteArray(), options))

    override fun deflate(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        backend.submitAsync { deflateSync(buffer, options) }

    override fun deflateSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        KNodeBuffer.from(backend.deflateSync(buffer.toByteArray(), options))

    override fun inflate(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        backend.submitAsync { inflateSync(buffer, options) }

    override fun inflateSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        KNodeBuffer.from(backend.inflateSync(buffer.toByteArray(), options))

    override fun deflateRaw(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        backend.submitAsync { deflateRawSync(buffer, options) }

    override fun deflateRawSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        KNodeBuffer.from(backend.deflateRawSync(buffer.toByteArray(), options))

    override fun inflateRaw(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        backend.submitAsync { inflateRawSync(buffer, options) }

    override fun inflateRawSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        KNodeBuffer.from(backend.inflateRawSync(buffer.toByteArray(), options))

    override fun brotliCompress(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        backend.submitAsync { brotliCompressSync(buffer, options) }

    override fun brotliCompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        KNodeBuffer.from(backend.brotliCompressSync(buffer.toByteArray(), options))

    override fun brotliDecompress(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        backend.submitAsync { brotliDecompressSync(buffer, options) }

    override fun brotliDecompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        KNodeBuffer.from(backend.brotliDecompressSync(buffer.toByteArray(), options))

    override fun createGzip(options: KNodeZlibOptions): KNodeTransform =
        ZlibTransformStream({ gzip(it, options) }, options.chunkSize)

    override fun createGunzip(options: KNodeZlibOptions): KNodeTransform =
        ZlibTransformStream({ gunzip(it, options) }, options.chunkSize)

    override fun createDeflate(options: KNodeZlibOptions): KNodeTransform =
        ZlibTransformStream({ deflate(it, options) }, options.chunkSize)

    override fun createInflate(options: KNodeZlibOptions): KNodeTransform =
        ZlibTransformStream({ inflate(it, options) }, options.chunkSize)

    override fun createDeflateRaw(options: KNodeZlibOptions): KNodeTransform =
        ZlibTransformStream({ deflateRaw(it, options) }, options.chunkSize)

    override fun createInflateRaw(options: KNodeZlibOptions): KNodeTransform =
        ZlibTransformStream({ inflateRaw(it, options) }, options.chunkSize)

    override fun createBrotliCompress(options: KNodeZlibOptions): KNodeTransform =
        ZlibTransformStream({ brotliCompress(it, options) }, options.chunkSize)

    override fun createBrotliDecompress(options: KNodeZlibOptions): KNodeTransform =
        ZlibTransformStream({ brotliDecompress(it, options) }, options.chunkSize)
}
