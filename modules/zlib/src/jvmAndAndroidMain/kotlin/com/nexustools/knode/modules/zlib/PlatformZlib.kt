package com.nexustools.knode.modules.zlib

import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.model.KNodeZlibConstants
import com.nexustools.knode.model.KNodeZlibOptions
import com.nexustools.knode.system.zlib.KNodeZlibCodec
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater

internal actual object PlatformZlib {
    actual fun gzipSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        runSessionSync(ZlibStreamKind.GZIP, input, options)

    actual fun gunzipSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        runSessionSync(ZlibStreamKind.GUNZIP, input, options)

    actual fun deflateSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        runSessionSync(ZlibStreamKind.DEFLATE, input, options)

    actual fun inflateSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        runSessionSync(ZlibStreamKind.INFLATE, input, options)

    actual fun deflateRawSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        runSessionSync(ZlibStreamKind.DEFLATE_RAW, input, options)

    actual fun inflateRawSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        runSessionSync(ZlibStreamKind.INFLATE_RAW, input, options)

    actual fun brotliCompressSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        throw KNodeUnsupportedCapabilityException(
            capability = "brotli",
            message = "Brotli compression is unsupported on JVM/Android without native libbrotli"
        )

    actual fun brotliDecompressSync(input: ByteArray, options: KNodeZlibOptions): ByteArray =
        throw KNodeUnsupportedCapabilityException(
            capability = "brotli",
            message = "Brotli decompression is unsupported on JVM/Android without native libbrotli"
        )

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

    actual fun createStreamSession(kind: ZlibStreamKind, options: KNodeZlibOptions): ZlibStreamSession {
        return when (kind) {
            ZlibStreamKind.GZIP -> JvmDeflaterSession(options, gzip = true, nowrap = true)
            ZlibStreamKind.GUNZIP -> JvmGunzipSession(options)
            ZlibStreamKind.DEFLATE -> JvmDeflaterSession(options, gzip = false, nowrap = false)
            ZlibStreamKind.INFLATE -> JvmInflaterSession(options, nowrap = false, syscall = "inflate")
            ZlibStreamKind.DEFLATE_RAW -> JvmDeflaterSession(options, gzip = false, nowrap = true)
            ZlibStreamKind.INFLATE_RAW -> JvmInflaterSession(options, nowrap = true, syscall = "inflateRaw")
            ZlibStreamKind.ZSTD_COMPRESS -> JvmBufferedZstdSession(compress = true, options = options)
            ZlibStreamKind.ZSTD_DECOMPRESS -> JvmBufferedZstdSession(compress = false, options = options)
            ZlibStreamKind.BROTLI_COMPRESS,
            ZlibStreamKind.BROTLI_DECOMPRESS -> throw KNodeUnsupportedCapabilityException(
                capability = "brotli",
                message = "Brotli streaming is unsupported on JVM/Android without native libbrotli"
            )
        }
    }

    private class JvmBufferedZstdSession(
        private val compress: Boolean,
        private val options: KNodeZlibOptions
    ) : ZlibStreamSession {
        private val buffer = ByteArrayOutputStream(maxOf(64, options.chunkSize))
        private var emittedAny = false
        private var closed = false

        override fun processChunk(chunk: ByteArray, finish: Boolean): ByteArray {
            if (closed) return ByteArray(0)
            if (chunk.isNotEmpty()) {
                buffer.write(chunk)
            }
            if (compress) {
                if (!finish && buffer.size() == 0) {
                    return ByteArray(0)
                }
                if (!finish || buffer.size() > 0 || !emittedAny) {
                    val data = buffer.toByteArray()
                    buffer.reset()
                    emittedAny = true
                    if (finish) closed = true
                    return zstdCompressSync(data, options)
                }
                closed = true
                return ByteArray(0)
            }
            if (!finish) {
                return ByteArray(0)
            }
            val merged = buffer.toByteArray()
            buffer.reset()
            closed = true
            return if (merged.isEmpty()) ByteArray(0) else zstdDecompressSync(merged, options)
        }

        override fun close() {
            closed = true
            buffer.reset()
        }
    }

    private fun runSessionSync(kind: ZlibStreamKind, input: ByteArray, options: KNodeZlibOptions): ByteArray {
        val session = createStreamSession(kind, options)
        return try {
            session.processChunk(input, finish = true)
        } finally {
            session.close()
        }
    }

    private class JvmDeflaterSession(
        options: KNodeZlibOptions,
        private val gzip: Boolean,
        nowrap: Boolean
    ) : ZlibStreamSession {
        private val deflater = Deflater(mapLevel(options.level), nowrap).apply {
            setStrategy(mapStrategy(options.strategy))
            if (!gzip) {
                options.dictionary?.let { setDictionary(it.toByteArray()) }
            }
        }
        private val crc = if (gzip) CRC32() else null
        private val chunkBuf = ByteArray(maxOf(1024, options.chunkSize))
        private var headerWritten = !gzip
        private var totalInputBytes = 0L
        private var closed = false

        override fun processChunk(chunk: ByteArray, finish: Boolean): ByteArray {
            if (closed) return ByteArray(0)
            val out = ByteArrayOutputStream(maxOf(32, chunk.size))
            if (!headerWritten) {
                headerWritten = true
                out.write(GZIP_HEADER)
            }
            if (chunk.isNotEmpty()) {
                crc?.update(chunk)
                totalInputBytes += chunk.size.toLong()
                deflater.setInput(chunk)
            }
            if (finish) {
                deflater.finish()
                while (!deflater.finished()) {
                    val n = deflater.deflate(chunkBuf)
                    if (n > 0) {
                        out.write(chunkBuf, 0, n)
                    } else if (deflater.needsInput()) {
                        break
                    }
                }
                if (gzip) {
                    writeIntLe(out, crc!!.value.toInt())
                    writeIntLe(out, (totalInputBytes and 0xFFFFFFFFL).toInt())
                }
            } else {
                while (!deflater.needsInput()) {
                    val n = deflater.deflate(chunkBuf, 0, chunkBuf.size, Deflater.NO_FLUSH)
                    if (n > 0) out.write(chunkBuf, 0, n) else break
                }
                while (true) {
                    val n = deflater.deflate(chunkBuf, 0, chunkBuf.size, Deflater.SYNC_FLUSH)
                    if (n > 0) {
                        out.write(chunkBuf, 0, n)
                    }
                    if (n < chunkBuf.size) break
                }
            }
            return out.toByteArray()
        }

        override fun close() {
            if (!closed) {
                closed = true
                deflater.end()
            }
        }
    }

    private class JvmInflaterSession(
        private val options: KNodeZlibOptions,
        nowrap: Boolean,
        private val syscall: String
    ) : ZlibStreamSession {
        private val inflater = Inflater(nowrap)
        private val chunkBuf = ByteArray(maxOf(1024, options.chunkSize))
        private var closed = false

        override fun processChunk(chunk: ByteArray, finish: Boolean): ByteArray {
            if (closed) return ByteArray(0)
            if (chunk.isNotEmpty()) {
                inflater.setInput(chunk)
            }
            val out = ByteArrayOutputStream(maxOf(32, chunk.size * 2))
            while (!inflater.finished()) {
                val n = try {
                    inflater.inflate(chunkBuf)
                } catch (err: DataFormatException) {
                    throw KNodeSystemException(
                        code = "Z_DATA_ERROR",
                        errno = -3,
                        syscall = syscall,
                        message = "Z_DATA_ERROR: ${err.message ?: "corrupt deflate stream"}"
                    )
                }
                if (n > 0) {
                    out.write(chunkBuf, 0, n)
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
            if (finish && !inflater.finished()) {
                throw KNodeSystemException(
                    code = "Z_DATA_ERROR",
                    errno = -3,
                    syscall = syscall,
                    message = "Z_DATA_ERROR: unexpected end of file"
                )
            }
            return out.toByteArray()
        }

        override fun close() {
            if (!closed) {
                closed = true
                inflater.end()
            }
        }
    }

    private class JvmGunzipSession(
        options: KNodeZlibOptions
    ) : ZlibStreamSession {
        private enum class Stage {
            HEADER_FIXED,
            HEADER_EXTRA_LEN,
            HEADER_EXTRA_BYTES,
            HEADER_FNAME,
            HEADER_FCOMMENT,
            HEADER_FHCRC,
            PAYLOAD,
            TRAILER,
            DONE
        }

        private val inflater = Inflater(true)
        private val crc = CRC32()
        private val chunkBuf = ByteArray(maxOf(1024, options.chunkSize))
        private val scratch = ByteArray(10)
        private var scratchPos = 0
        private var flags = 0
        private var remainingSkip = 0
        private var stage = Stage.HEADER_FIXED
        private var totalMemberBytes = 0L
        private var closed = false

        override fun processChunk(chunk: ByteArray, finish: Boolean): ByteArray {
            if (closed) return ByteArray(0)
            val out = ByteArrayOutputStream(maxOf(32, chunk.size * 2))
            var pos = 0
            while (pos < chunk.size) {
                when (stage) {
                    Stage.DONE -> {
                        // Support concatenated gzip members per RFC 1952
                        resetForNextMember()
                    }
                    Stage.HEADER_FIXED -> {
                        val take = minOf(10 - scratchPos, chunk.size - pos)
                        chunk.copyInto(scratch, scratchPos, pos, pos + take)
                        scratchPos += take
                        pos += take
                        if (scratchPos == 10) {
                            if ((scratch[0].toInt() and 0xFF) != 0x1F ||
                                (scratch[1].toInt() and 0xFF) != 0x8B ||
                                (scratch[2].toInt() and 0xFF) != 0x08
                            ) {
                                throw corruptGzip("incorrect header check")
                            }
                            flags = scratch[3].toInt() and 0xFF
                            if ((flags and 0xE0) != 0) {
                                throw corruptGzip("unknown header flags set")
                            }
                            scratchPos = 0
                            advanceAfterFixedHeader()
                        }
                    }
                    Stage.HEADER_EXTRA_LEN -> {
                        val take = minOf(2 - scratchPos, chunk.size - pos)
                        chunk.copyInto(scratch, scratchPos, pos, pos + take)
                        scratchPos += take
                        pos += take
                        if (scratchPos == 2) {
                            remainingSkip = (scratch[0].toInt() and 0xFF) or ((scratch[1].toInt() and 0xFF) shl 8)
                            scratchPos = 0
                            stage = Stage.HEADER_EXTRA_BYTES
                            if (remainingSkip == 0) advanceAfterExtra()
                        }
                    }
                    Stage.HEADER_EXTRA_BYTES -> {
                        val take = minOf(remainingSkip, chunk.size - pos)
                        pos += take
                        remainingSkip -= take
                        if (remainingSkip == 0) advanceAfterExtra()
                    }
                    Stage.HEADER_FNAME -> {
                        while (pos < chunk.size) {
                            if (chunk[pos++] == 0.toByte()) {
                                advanceAfterFname()
                                break
                            }
                        }
                    }
                    Stage.HEADER_FCOMMENT -> {
                        while (pos < chunk.size) {
                            if (chunk[pos++] == 0.toByte()) {
                                advanceAfterFcomment()
                                break
                            }
                        }
                    }
                    Stage.HEADER_FHCRC -> {
                        val take = minOf(2 - scratchPos, chunk.size - pos)
                        pos += take
                        scratchPos += take
                        if (scratchPos == 2) {
                            scratchPos = 0
                            stage = Stage.PAYLOAD
                        }
                    }
                    Stage.PAYLOAD -> {
                        val avail = chunk.size - pos
                        inflater.setInput(chunk, pos, avail)
                        while (!inflater.finished()) {
                            val n = try {
                                inflater.inflate(chunkBuf)
                            } catch (err: DataFormatException) {
                                throw corruptGzip(err.message ?: "invalid compressed data")
                            }
                            if (n > 0) {
                                crc.update(chunkBuf, 0, n)
                                totalMemberBytes += n.toLong()
                                out.write(chunkBuf, 0, n)
                            } else if (inflater.needsDictionary()) {
                                throw corruptGzip("unexpected dictionary requirement in gzip stream")
                            } else if (inflater.needsInput()) {
                                break
                            }
                        }
                        val consumed = avail - inflater.remaining
                        pos += consumed
                        if (inflater.finished()) {
                            scratchPos = 0
                            stage = Stage.TRAILER
                        }
                    }
                    Stage.TRAILER -> {
                        val take = minOf(8 - scratchPos, chunk.size - pos)
                        chunk.copyInto(scratch, scratchPos, pos, pos + take)
                        scratchPos += take
                        pos += take
                        if (scratchPos == 8) {
                            val expectedCrc = readIntLe(scratch, 0)
                            val expectedSize = readIntLe(scratch, 4)
                            if (expectedCrc != crc.value.toInt()) {
                                throw corruptGzip("incorrect data check")
                            }
                            if (expectedSize != (totalMemberBytes and 0xFFFFFFFFL).toInt()) {
                                throw corruptGzip("incorrect length check")
                            }
                            scratchPos = 0
                            stage = Stage.DONE
                        }
                    }
                }
            }
            if (finish && stage != Stage.DONE) {
                throw corruptGzip("unexpected end of file")
            }
            return out.toByteArray()
        }

        override fun close() {
            if (!closed) {
                closed = true
                inflater.end()
            }
        }

        private fun resetForNextMember() {
            inflater.reset()
            crc.reset()
            totalMemberBytes = 0L
            scratchPos = 0
            flags = 0
            remainingSkip = 0
            stage = Stage.HEADER_FIXED
        }

        private fun advanceAfterFixedHeader() {
            stage = when {
                (flags and 0x04) != 0 -> Stage.HEADER_EXTRA_LEN
                (flags and 0x08) != 0 -> Stage.HEADER_FNAME
                (flags and 0x10) != 0 -> Stage.HEADER_FCOMMENT
                (flags and 0x02) != 0 -> Stage.HEADER_FHCRC
                else -> Stage.PAYLOAD
            }
        }

        private fun advanceAfterExtra() {
            stage = when {
                (flags and 0x08) != 0 -> Stage.HEADER_FNAME
                (flags and 0x10) != 0 -> Stage.HEADER_FCOMMENT
                (flags and 0x02) != 0 -> Stage.HEADER_FHCRC
                else -> Stage.PAYLOAD
            }
        }

        private fun advanceAfterFname() {
            stage = when {
                (flags and 0x10) != 0 -> Stage.HEADER_FCOMMENT
                (flags and 0x02) != 0 -> Stage.HEADER_FHCRC
                else -> Stage.PAYLOAD
            }
        }

        private fun advanceAfterFcomment() {
            stage = if ((flags and 0x02) != 0) Stage.HEADER_FHCRC else Stage.PAYLOAD
        }

        private fun corruptGzip(detail: String): KNodeSystemException = KNodeSystemException(
            code = "Z_DATA_ERROR",
            errno = -3,
            syscall = "gunzip",
            message = "Z_DATA_ERROR: $detail"
        )
    }

    private val GZIP_HEADER = byteArrayOf(
        0x1F.toByte(),
        0x8B.toByte(),
        0x08,
        0x00,
        0x00,
        0x00,
        0x00,
        0x00,
        0x00,
        0xFF.toByte()
    )

    private fun writeIntLe(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 24) and 0xFF)
    }

    private fun readIntLe(buf: ByteArray, offset: Int): Int =
        (buf[offset].toInt() and 0xFF) or
            ((buf[offset + 1].toInt() and 0xFF) shl 8) or
            ((buf[offset + 2].toInt() and 0xFF) shl 16) or
            ((buf[offset + 3].toInt() and 0xFF) shl 24)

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
