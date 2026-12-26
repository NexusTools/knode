package com.nexustools.knode.modules.zlib

import com.nexustools.knode.model.KNodeZlibOptions
import com.nexustools.knode.system.zlib.KNodeZlibCodec

internal actual object PlatformZlib {
    actual fun gzipSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        KNodeZlibCodec.gzip(input, level = options.level)

    actual fun gunzipSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        KNodeZlibCodec.gunzip(input)

    actual fun deflateSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        KNodeZlibCodec.deflate(input, level = options.level, dictionary = options.dictionary?.toByteArray())

    actual fun inflateSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        KNodeZlibCodec.inflate(input, dictionary = options.dictionary?.toByteArray())

    actual fun deflateRawSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        KNodeZlibCodec.deflateRaw(input, level = options.level)

    actual fun inflateRawSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        KNodeZlibCodec.inflateRaw(input)

    actual fun brotliCompressSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        NativeBrotliHook.compress(input, options)

    actual fun brotliDecompressSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        NativeBrotliHook.decompress(input, options)

    actual fun zstdCompressSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        KNodeZlibCodec.zstdCompress(
            input = input,
            level = options.level,
            dictionary = options.dictionary?.toByteArray(),
            params = options.params
        )

    actual fun zstdDecompressSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        KNodeZlibCodec.zstdDecompress(
            input = input,
            dictionary = options.dictionary?.toByteArray(),
            params = options.params,
            maxOutputLength = options.maxOutputLength
        )

    actual fun createStreamSession(kind: ZlibStreamKind, options: KNodeZlibOptions): ZlibStreamSession =
        when (kind) {
            ZlibStreamKind.BROTLI_COMPRESS -> NativeBrotliHook.createCompressSession(options)
            ZlibStreamKind.BROTLI_DECOMPRESS -> NativeBrotliHook.createDecompressSession(options)
            ZlibStreamKind.GZIP,
            ZlibStreamKind.GUNZIP,
            ZlibStreamKind.DEFLATE,
            ZlibStreamKind.INFLATE,
            ZlibStreamKind.DEFLATE_RAW,
            ZlibStreamKind.INFLATE_RAW,
            ZlibStreamKind.ZSTD_COMPRESS,
            ZlibStreamKind.ZSTD_DECOMPRESS -> NativeBufferedZlibSession(kind, options)
        }

    private class NativeBufferedZlibSession(
        private val kind: ZlibStreamKind,
        private val options: KNodeZlibOptions
    ) : ZlibStreamSession {
        private val chunks = mutableListOf<ByteArray>()
        private var emittedAny = false
        private var closed = false

        override fun processChunk(chunk: ByteArray, finish: Boolean): ByteArray {
            if (closed) return ByteArray(0)
            if (chunk.isNotEmpty()) {
                chunks.add(chunk)
            }
            if (kind == ZlibStreamKind.ZSTD_COMPRESS) {
                if (!finish && chunks.isEmpty()) {
                    return ByteArray(0)
                }
                if (!finish || chunks.isNotEmpty() || !emittedAny) {
                    val merged = mergeChunks()
                    emittedAny = true
                    if (finish) closed = true
                    return zstdCompressSync(merged, options)
                }
                closed = true
                return ByteArray(0)
            }
            if (!finish) {
                return ByteArray(0)
            }
            val merged = mergeChunks()
            closed = true
            return when (kind) {
                ZlibStreamKind.GZIP -> gzipSync(merged, options)
                ZlibStreamKind.GUNZIP -> gunzipSync(merged, options)
                ZlibStreamKind.DEFLATE -> deflateSync(merged, options)
                ZlibStreamKind.INFLATE -> inflateSync(merged, options)
                ZlibStreamKind.DEFLATE_RAW -> deflateRawSync(merged, options)
                ZlibStreamKind.INFLATE_RAW -> inflateRawSync(merged, options)
                ZlibStreamKind.ZSTD_DECOMPRESS -> if (merged.isEmpty()) ByteArray(0) else zstdDecompressSync(merged, options)
                ZlibStreamKind.ZSTD_COMPRESS,
                ZlibStreamKind.BROTLI_COMPRESS,
                ZlibStreamKind.BROTLI_DECOMPRESS -> ByteArray(0)
            }
        }

        private fun mergeChunks(): ByteArray {
            val total = chunks.sumOf { it.size }
            val merged = ByteArray(total)
            var off = 0
            for (c in chunks) {
                c.copyInto(merged, off)
                off += c.size
            }
            chunks.clear()
            return merged
        }

        override fun close() {
            closed = true
            chunks.clear()
        }
    }
}
