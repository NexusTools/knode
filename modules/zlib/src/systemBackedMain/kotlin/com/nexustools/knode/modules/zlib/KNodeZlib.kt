package com.nexustools.knode.modules.zlib

import com.nexustools.knode.api.KNodeZlibModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeTransform
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeZlibOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.system.io.KNodeIoDispatcher

/**
 * Built-in `node:zlib` module implementation delegating to the host compression backend.
 */
actual object KNodeZlib : KNodeZlibModule {
    private inline fun submitAsync(crossinline work: () -> KNodeBuffer): KNodePromise<KNodeBuffer> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) { work() }

    override fun gzip(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        submitAsync { gzipSync(buffer, options) }

    override fun gzipSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        KNodeBuffer.wrap(PlatformZlib.gzipSync(buffer.toByteArray(), options))

    override fun gunzip(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        submitAsync { gunzipSync(buffer, options) }

    override fun gunzipSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        KNodeBuffer.wrap(PlatformZlib.gunzipSync(buffer.toByteArray(), options))

    override fun deflate(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        submitAsync { deflateSync(buffer, options) }

    override fun deflateSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        KNodeBuffer.wrap(PlatformZlib.deflateSync(buffer.toByteArray(), options))

    override fun inflate(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        submitAsync { inflateSync(buffer, options) }

    override fun inflateSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        KNodeBuffer.wrap(PlatformZlib.inflateSync(buffer.toByteArray(), options))

    override fun deflateRaw(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        submitAsync { deflateRawSync(buffer, options) }

    override fun deflateRawSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        KNodeBuffer.wrap(PlatformZlib.deflateRawSync(buffer.toByteArray(), options))

    override fun inflateRaw(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        submitAsync { inflateRawSync(buffer, options) }

    override fun inflateRawSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        KNodeBuffer.wrap(PlatformZlib.inflateRawSync(buffer.toByteArray(), options))

    override fun brotliCompress(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        submitAsync { brotliCompressSync(buffer, options) }

    override fun brotliCompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        KNodeBuffer.wrap(PlatformZlib.brotliCompressSync(buffer.toByteArray(), options))

    override fun brotliDecompress(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        submitAsync { brotliDecompressSync(buffer, options) }

    override fun brotliDecompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        KNodeBuffer.wrap(PlatformZlib.brotliDecompressSync(buffer.toByteArray(), options))

    override fun zstdCompress(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        submitAsync { zstdCompressSync(buffer, options) }

    override fun zstdCompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        KNodeBuffer.wrap(PlatformZlib.zstdCompressSync(buffer.toByteArray(), options))

    override fun zstdDecompress(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        submitAsync { zstdDecompressSync(buffer, options) }

    override fun zstdDecompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        KNodeBuffer.wrap(PlatformZlib.zstdDecompressSync(buffer.toByteArray(), options))

    override fun createGzip(options: KNodeZlibOptions): KNodeTransform =
        createTransform(ZlibStreamKind.GZIP, options)

    override fun createGunzip(options: KNodeZlibOptions): KNodeTransform =
        createTransform(ZlibStreamKind.GUNZIP, options)

    override fun createDeflate(options: KNodeZlibOptions): KNodeTransform =
        createTransform(ZlibStreamKind.DEFLATE, options)

    override fun createInflate(options: KNodeZlibOptions): KNodeTransform =
        createTransform(ZlibStreamKind.INFLATE, options)

    override fun createDeflateRaw(options: KNodeZlibOptions): KNodeTransform =
        createTransform(ZlibStreamKind.DEFLATE_RAW, options)

    override fun createInflateRaw(options: KNodeZlibOptions): KNodeTransform =
        createTransform(ZlibStreamKind.INFLATE_RAW, options)

    override fun createBrotliCompress(options: KNodeZlibOptions): KNodeTransform =
        createTransform(ZlibStreamKind.BROTLI_COMPRESS, options)

    override fun createBrotliDecompress(options: KNodeZlibOptions): KNodeTransform =
        createTransform(ZlibStreamKind.BROTLI_DECOMPRESS, options)

    override fun createZstdCompress(options: KNodeZlibOptions): KNodeTransform =
        createTransform(ZlibStreamKind.ZSTD_COMPRESS, options)

    override fun createZstdDecompress(options: KNodeZlibOptions): KNodeTransform =
        createTransform(ZlibStreamKind.ZSTD_DECOMPRESS, options)

    private fun createTransform(kind: ZlibStreamKind, options: KNodeZlibOptions): KNodeTransform {
        val session = PlatformZlib.createStreamSession(kind, options)
        return ZlibTransformStream(
            chunkProcessor = { chunk, finish ->
                submitAsync {
                    val out = session.processChunk(chunk, finish)
                    if (finish) {
                        session.close()
                    }
                    KNodeBuffer.wrap(out)
                }
            },
            onDispose = { session.close() },
            initialHighWaterMark = options.chunkSize
        )
    }
}
