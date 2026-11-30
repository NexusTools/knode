package com.nexustools.knode.modules.zlib

import com.nexustools.knode.api.KNodeZlibModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeZlibConstants
import com.nexustools.knode.model.KNodeZlibOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.system.io.KNodeIoDispatcher
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.Inflater

internal actual fun createPlatformZlibModule(): KNodeZlibModule = BaseSystemZlibModule(JvmZlibBackend())

internal class JvmZlibBackend : ZlibBackend {
    override fun gzipSync(input: ByteArray, options: KNodeZlibOptions): ByteArray {
        val baos = ByteArrayOutputStream(maxOf(32, input.size / 2 + 18))
        val level = mapLevel(options.level)
        val out = object : GZIPOutputStream(baos) {
            init {
                def.setLevel(level)
                def.setStrategy(mapStrategy(options.strategy))
            }
        }
        out.write(input)
        out.finish()
        out.close()
        return baos.toByteArray()
    }

    override fun gunzipSync(input: ByteArray, options: KNodeZlibOptions): ByteArray {
        return try {
            GZIPInputStream(ByteArrayInputStream(input)).use { it.readBytes() }
        } catch (err: IOException) {
            throw KNodeSystemException(
                code = "Z_DATA_ERROR",
                errno = -3,
                syscall = "gunzip",
                message = "Z_DATA_ERROR: ${err.message ?: "invalid gzip stream"}"
            )
        }
    }

    override fun deflateSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        runDeflater(input, options, nowrap = false)

    override fun inflateSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        runInflater(input, options, nowrap = false, syscall = "inflate")

    override fun deflateRawSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        runDeflater(input, options, nowrap = true)

    override fun inflateRawSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        runInflater(input, options, nowrap = true, syscall = "inflateRaw")

    override fun brotliCompressSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        BrotliCodec.compressUncompressed(input)

    override fun brotliDecompressSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        BrotliCodec.decompress(input)

    override fun submitAsync(work: () -> KNodeBuffer): KNodePromise<KNodeBuffer> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current(), work)

    private fun runDeflater(input: ByteArray, options: KNodeZlibOptions, nowrap: Boolean): ByteArray {
        val deflater = Deflater(mapLevel(options.level), nowrap)
        try {
            deflater.setStrategy(mapStrategy(options.strategy))
            options.dictionary?.let { deflater.setDictionary(it.toByteArray()) }
            deflater.setInput(input)
            deflater.finish()
            val out = ByteArrayOutputStream(maxOf(32, input.size))
            val chunk = ByteArray(maxOf(1024, options.chunkSize))
            while (!deflater.finished()) {
                val n = deflater.deflate(chunk)
                if (n == 0 && deflater.needsInput()) break
                if (n > 0) out.write(chunk, 0, n)
            }
            return out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun runInflater(
        input: ByteArray,
        options: KNodeZlibOptions,
        nowrap: Boolean,
        syscall: String
    ): ByteArray {
        val inflater = Inflater(nowrap)
        try {
            inflater.setInput(input)
            val out = ByteArrayOutputStream(maxOf(32, input.size * 2))
            val chunk = ByteArray(maxOf(1024, options.chunkSize))
            while (!inflater.finished()) {
                val n = try {
                    inflater.inflate(chunk)
                } catch (err: DataFormatException) {
                    throw KNodeSystemException(
                        code = "Z_DATA_ERROR",
                        errno = -3,
                        syscall = syscall,
                        message = "Z_DATA_ERROR: ${err.message ?: "corrupt deflate stream"}"
                    )
                }
                if (n > 0) {
                    out.write(chunk, 0, n)
                } else if (inflater.needsDictionary()) {
                    val dict = options.dictionary?.toByteArray()
                        ?: throw KNodeSystemException(
                            code = "Z_NEED_DICT",
                            errno = 2,
                            syscall = syscall,
                            message = "Z_NEED_DICT: preset dictionary required"
                        )
                    inflater.setDictionary(dict)
                } else if (inflater.needsInput()) {
                    break
                }
            }
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    private fun mapLevel(level: Int): Int = when {
        level == KNodeZlibConstants.Z_DEFAULT_COMPRESSION -> Deflater.DEFAULT_COMPRESSION
        level <= 0 -> Deflater.NO_COMPRESSION
        level >= 9 -> Deflater.BEST_COMPRESSION
        else -> level
    }

    private fun mapStrategy(strategy: Int): Int = when (strategy) {
        KNodeZlibConstants.Z_FILTERED -> Deflater.FILTERED
        KNodeZlibConstants.Z_HUFFMAN_ONLY -> Deflater.HUFFMAN_ONLY
        else -> Deflater.DEFAULT_STRATEGY
    }
}
