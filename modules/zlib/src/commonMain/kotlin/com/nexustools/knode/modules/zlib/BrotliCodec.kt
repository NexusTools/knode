package com.nexustools.knode.modules.zlib

import com.nexustools.knode.exception.KNodeSystemException

/**
 * Pure Kotlin RFC 7932 Brotli framing codec supporting spec-compliant uncompressed meta-blocks
 * when a system `libbrotlienc` / `libbrotlidec` shared library is not installed.
 */
internal object BrotliCodec {
    fun compressUncompressed(input: ByteArray): ByteArray {
        val writer = BitWriter(input.size + 16)
        // Stream header: WBITS = 16 encoded as single 0 bit
        writer.writeBits(0, 1)

        var offset = 0
        while (offset < input.size) {
            val chunkLen = minOf(1 shl 24, input.size - offset)
            val mlenMinus1 = chunkLen - 1
            // ISLAST = 0 (required so ISUNCOMPRESSED may follow per RFC 7932 Section 9.2)
            writer.writeBits(0, 1)
            val nibbleEncoding = when {
                mlenMinus1 <= 0xFFFF -> 0 // 4 nibbles
                mlenMinus1 <= 0xFFFFF -> 1 // 5 nibbles
                else -> 2 // 6 nibbles
            }
            val nibbleCount = nibbleEncoding + 4
            writer.writeBits(nibbleEncoding, 2)
            writer.writeBits(mlenMinus1, nibbleCount * 4)
            // ISUNCOMPRESSED = 1
            writer.writeBits(1, 1)
            writer.alignToByte()
            writer.writeRawBytes(input, offset, chunkLen)
            offset += chunkLen
        }

        // Terminating empty meta-block: ISLAST = 1, ISEMPTY = 1
        writer.writeBits(1, 1)
        writer.writeBits(1, 1)
        writer.alignToByte()
        return writer.toByteArray()
    }

    fun decompress(input: ByteArray): ByteArray {
        if (input.isEmpty()) {
            throw KNodeSystemException(
                code = "ERR_ZLIB_CORRUPT",
                errno = -5,
                syscall = "brotliDecompress",
                message = "Truncated Brotli stream"
            )
        }
        val reader = BitReader(input)
        // Decode WBITS per RFC 7932 Section 9.1
        readWindowBits(reader)
        val out = ByteArrayBuilder()
        while (true) {
            val isLast = reader.readBits(1)
            if (isLast == 1) {
                val isEmpty = reader.readBits(1)
                if (isEmpty == 1) {
                    break
                }
            }
            val mnibblesEnc = reader.readBits(2)
            if (mnibblesEnc == 3) {
                val reserved = reader.readBits(1)
                if (reserved != 0) {
                    throw brotliError("Invalid reserved bit in Brotli metadata block")
                }
                val mskipbytes = reader.readBits(2)
                if (mskipbytes > 0) {
                    val skipLen = reader.readBits(mskipbytes * 8) + 1
                    reader.alignToByte()
                    reader.skipBytes(skipLen)
                } else {
                    reader.alignToByte()
                }
                if (isLast == 1) break
                continue
            }
            val nibbleCount = mnibblesEnc + 4
            val mlen = reader.readBits(nibbleCount * 4) + 1
            if (isLast == 0) {
                val isUncompressed = reader.readBits(1)
                if (isUncompressed == 1) {
                    reader.alignToByte()
                    out.append(reader.readRawBytes(mlen))
                    continue
                }
            }
            throw brotliError("Compressed Brotli meta-block requires native libbrotlidec on this host")
        }
        return out.toByteArray()
    }

    private fun readWindowBits(reader: BitReader): Int {
        if (reader.readBits(1) == 0) return 16
        val n = reader.readBits(3)
        if (n != 0) return 17 + n
        val m = reader.readBits(3)
        return when (m) {
            0 -> 17
            1 -> throw brotliError("Reserved Brotli WBITS encoding")
            else -> 8 + m
        }
    }

    private fun brotliError(message: String): KNodeSystemException =
        KNodeSystemException(code = "ERR_ZLIB_CORRUPT", errno = -5, syscall = "brotliDecompress", message = message)

    private class BitWriter(initialCapacity: Int) {
        private var buf = ByteArray(maxOf(16, initialCapacity))
        private var bytePos = 0
        private var bitBuf = 0
        private var bitCount = 0

        fun writeBits(value: Int, count: Int) {
            var v = value
            var rem = count
            while (rem > 0) {
                val take = minOf(rem, 8 - bitCount)
                val mask = (1 shl take) - 1
                bitBuf = bitBuf or ((v and mask) shl bitCount)
                bitCount += take
                v = v ushr take
                rem -= take
                if (bitCount == 8) {
                    ensureCapacity(1)
                    buf[bytePos++] = bitBuf.toByte()
                    bitBuf = 0
                    bitCount = 0
                }
            }
        }

        fun alignToByte() {
            if (bitCount > 0) {
                ensureCapacity(1)
                buf[bytePos++] = bitBuf.toByte()
                bitBuf = 0
                bitCount = 0
            }
        }

        fun writeRawBytes(src: ByteArray, offset: Int, length: Int) {
            ensureCapacity(length)
            src.copyInto(buf, bytePos, offset, offset + length)
            bytePos += length
        }

        fun toByteArray(): ByteArray = buf.copyOf(bytePos)

        private fun ensureCapacity(extra: Int) {
            val needed = bytePos + extra
            if (needed <= buf.size) return
            val next = maxOf(buf.size * 2, needed + 64)
            buf = buf.copyOf(next)
        }
    }

    private class BitReader(private val data: ByteArray) {
        private var bytePos = 0
        private var bitOffset = 0

        fun readBits(count: Int): Int {
            var result = 0
            var shift = 0
            var rem = count
            while (rem > 0) {
                if (bytePos >= data.size) {
                    throw brotliError("Unexpected end of Brotli input")
                }
                val avail = 8 - bitOffset
                val take = minOf(rem, avail)
                val mask = (1 shl take) - 1
                val cur = ((data[bytePos].toInt() and 0xFF) ushr bitOffset) and mask
                result = result or (cur shl shift)
                shift += take
                rem -= take
                bitOffset += take
                if (bitOffset == 8) {
                    bitOffset = 0
                    bytePos++
                }
            }
            return result
        }

        fun alignToByte() {
            if (bitOffset > 0) {
                val padding = (data[bytePos].toInt() and 0xFF) ushr bitOffset
                if (padding != 0) {
                    throw brotliError("Non-zero padding bits before uncompressed Brotli block")
                }
                bitOffset = 0
                bytePos++
            }
        }

        fun skipBytes(count: Int) {
            if (bytePos + count > data.size) throw brotliError("Unexpected end of Brotli metadata")
            bytePos += count
        }

        fun readRawBytes(count: Int): ByteArray {
            if (bytePos + count > data.size) throw brotliError("Unexpected end of Brotli payload")
            val out = data.copyOfRange(bytePos, bytePos + count)
            bytePos += count
            return out
        }
    }

    private class ByteArrayBuilder {
        private var buf = ByteArray(64)
        private var size = 0

        fun append(bytes: ByteArray) {
            if (bytes.isEmpty()) return
            val needed = size + bytes.size
            if (needed > buf.size) {
                buf = buf.copyOf(maxOf(buf.size * 2, needed))
            }
            bytes.copyInto(buf, size)
            size += bytes.size
        }

        fun toByteArray(): ByteArray = buf.copyOf(size)
    }
}
