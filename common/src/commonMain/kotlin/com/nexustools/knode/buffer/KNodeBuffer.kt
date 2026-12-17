package com.nexustools.knode.buffer

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.runtime.KNodeInternalNativeSpi

/**
 * Node.js-compatible binary buffer supporting zero-copy views (`subarray`/`slice`),
 * unrolled LE/BE signed/unsigned integers, floats, doubles, 64-bit integers,
 * `utf8`, `ascii`, `latin1`, `utf16le`, `hex`, `base64`, and `base64url` codecs,
 * and lazy JS-handle backing for zero-copy WasmJs/JS interop.
 */
class KNodeBuffer private constructor(
    private var backingBytes: ByteArray?,
    val byteOffset: Int,
    val length: Int,
    private var jsRawHandle: Any? = null,
    private var jsRawLength: Int = 0,
    private var jsMaterializer: ((Any) -> ByteArray)? = null
) {
    internal val backing: ByteArray
        get() = backingBytes ?: materializeJsBacking()

    private fun materializeJsBacking(): ByteArray {
        backingBytes?.let { return it }
        val handle = jsRawHandle
        val mat = jsMaterializer
        val bytes = if (handle != null && mat != null) mat(handle) else ByteArray(0)
        backingBytes = bytes
        return bytes
    }

    private fun mutableBacking(): ByteArray {
        val bytes = backing
        jsRawHandle = null
        jsRawLength = 0
        jsMaterializer = null
        return bytes
    }

    @KNodeInternalNativeSpi
    fun rawJsHandleOrNull(): Any? =
        if (jsRawHandle != null && byteOffset == 0 && length == jsRawLength) jsRawHandle else null

    operator fun get(index: Int): Byte {
        checkIndexRange(index, 1)
        return backing[byteOffset + index]
    }

    operator fun set(index: Int, value: Byte) {
        checkIndexRange(index, 1)
        mutableBacking()[byteOffset + index] = value
    }

    operator fun set(index: Int, value: Int) {
        checkIndexRange(index, 1)
        mutableBacking()[byteOffset + index] = value.toByte()
    }

    fun readInt8(offset: Int = 0): Int {
        checkIndexRange(offset, 1)
        return backing[byteOffset + offset].toInt()
    }

    fun readUInt8(offset: Int = 0): Int {
        checkIndexRange(offset, 1)
        return backing[byteOffset + offset].toInt() and 0xFF
    }

    fun writeInt8(value: Int, offset: Int = 0): Int {
        checkSignedRange(value.toLong(), -128L, 127L, "value")
        checkIndexRange(offset, 1)
        mutableBacking()[byteOffset + offset] = value.toByte()
        return offset + 1
    }

    fun writeUInt8(value: Int, offset: Int = 0): Int {
        checkSignedRange(value.toLong(), 0L, 255L, "value")
        checkIndexRange(offset, 1)
        mutableBacking()[byteOffset + offset] = value.toByte()
        return offset + 1
    }

    fun readInt16LE(offset: Int = 0): Int {
        checkIndexRange(offset, 2)
        val b = backing
        val p = byteOffset + offset
        return (b[p + 1].toInt() shl 8) or (b[p].toInt() and 0xFF)
    }

    fun readInt16BE(offset: Int = 0): Int {
        checkIndexRange(offset, 2)
        val b = backing
        val p = byteOffset + offset
        return (b[p].toInt() shl 8) or (b[p + 1].toInt() and 0xFF)
    }

    fun readUInt16LE(offset: Int = 0): Int {
        checkIndexRange(offset, 2)
        val b = backing
        val p = byteOffset + offset
        return (b[p].toInt() and 0xFF) or ((b[p + 1].toInt() and 0xFF) shl 8)
    }

    fun readUInt16BE(offset: Int = 0): Int {
        checkIndexRange(offset, 2)
        val b = backing
        val p = byteOffset + offset
        return ((b[p].toInt() and 0xFF) shl 8) or (b[p + 1].toInt() and 0xFF)
    }

    fun writeInt16LE(value: Int, offset: Int = 0): Int {
        checkSignedRange(value.toLong(), -32768L, 32767L, "value")
        return writeRaw16LE(value, offset)
    }

    fun writeInt16BE(value: Int, offset: Int = 0): Int {
        checkSignedRange(value.toLong(), -32768L, 32767L, "value")
        return writeRaw16BE(value, offset)
    }

    fun writeUInt16LE(value: Int, offset: Int = 0): Int {
        checkSignedRange(value.toLong(), 0L, 65535L, "value")
        return writeRaw16LE(value, offset)
    }

    fun writeUInt16BE(value: Int, offset: Int = 0): Int {
        checkSignedRange(value.toLong(), 0L, 65535L, "value")
        return writeRaw16BE(value, offset)
    }

    fun readInt32LE(offset: Int = 0): Int {
        checkIndexRange(offset, 4)
        val b = backing
        val p = byteOffset + offset
        return (b[p].toInt() and 0xFF) or
            ((b[p + 1].toInt() and 0xFF) shl 8) or
            ((b[p + 2].toInt() and 0xFF) shl 16) or
            ((b[p + 3].toInt() and 0xFF) shl 24)
    }

    fun readInt32BE(offset: Int = 0): Int {
        checkIndexRange(offset, 4)
        val b = backing
        val p = byteOffset + offset
        return ((b[p].toInt() and 0xFF) shl 24) or
            ((b[p + 1].toInt() and 0xFF) shl 16) or
            ((b[p + 2].toInt() and 0xFF) shl 8) or
            (b[p + 3].toInt() and 0xFF)
    }

    fun readUInt32LE(offset: Int = 0): Long =
        readInt32LE(offset).toLong() and 0xFFFF_FFFFL

    fun readUInt32BE(offset: Int = 0): Long =
        readInt32BE(offset).toLong() and 0xFFFF_FFFFL

    fun writeInt32LE(value: Int, offset: Int = 0): Int = writeRaw32LE(value, offset)

    fun writeInt32BE(value: Int, offset: Int = 0): Int = writeRaw32BE(value, offset)

    fun writeUInt32LE(value: Long, offset: Int = 0): Int {
        checkSignedRange(value, 0L, 0xFFFF_FFFFL, "value")
        return writeRaw32LE(value.toInt(), offset)
    }

    fun writeUInt32BE(value: Long, offset: Int = 0): Int {
        checkSignedRange(value, 0L, 0xFFFF_FFFFL, "value")
        return writeRaw32BE(value.toInt(), offset)
    }

    fun readIntLE(offset: Int, byteLength: Int): Long {
        checkByteLengthRange(byteLength)
        return readVariableSigned(offset, byteLength, KNodeByteOrder.LITTLE_ENDIAN)
    }

    fun readIntBE(offset: Int, byteLength: Int): Long {
        checkByteLengthRange(byteLength)
        return readVariableSigned(offset, byteLength, KNodeByteOrder.BIG_ENDIAN)
    }

    fun readUIntLE(offset: Int, byteLength: Int): Long {
        checkByteLengthRange(byteLength)
        return readVariableUnsigned(offset, byteLength, KNodeByteOrder.LITTLE_ENDIAN)
    }

    fun readUIntBE(offset: Int, byteLength: Int): Long {
        checkByteLengthRange(byteLength)
        return readVariableUnsigned(offset, byteLength, KNodeByteOrder.BIG_ENDIAN)
    }

    fun writeIntLE(value: Long, offset: Int, byteLength: Int): Int {
        checkByteLengthRange(byteLength)
        val bits = byteLength * 8
        val min = -(1L shl (bits - 1))
        val max = (1L shl (bits - 1)) - 1L
        checkSignedRange(value, min, max, "value")
        return writeVariableOrder(value, offset, byteLength, KNodeByteOrder.LITTLE_ENDIAN)
    }

    fun writeIntBE(value: Long, offset: Int, byteLength: Int): Int {
        checkByteLengthRange(byteLength)
        val bits = byteLength * 8
        val min = -(1L shl (bits - 1))
        val max = (1L shl (bits - 1)) - 1L
        checkSignedRange(value, min, max, "value")
        return writeVariableOrder(value, offset, byteLength, KNodeByteOrder.BIG_ENDIAN)
    }

    fun writeUIntLE(value: Long, offset: Int, byteLength: Int): Int {
        checkByteLengthRange(byteLength)
        val max = (1L shl (byteLength * 8)) - 1L
        checkSignedRange(value, 0L, max, "value")
        return writeVariableOrder(value, offset, byteLength, KNodeByteOrder.LITTLE_ENDIAN)
    }

    fun writeUIntBE(value: Long, offset: Int, byteLength: Int): Int {
        checkByteLengthRange(byteLength)
        val max = (1L shl (byteLength * 8)) - 1L
        checkSignedRange(value, 0L, max, "value")
        return writeVariableOrder(value, offset, byteLength, KNodeByteOrder.BIG_ENDIAN)
    }

    fun readBigInt64LE(offset: Int = 0): Long = readRaw64LE(offset)

    fun readBigInt64BE(offset: Int = 0): Long = readRaw64BE(offset)

    fun readBigUInt64LE(offset: Int = 0): ULong = readRaw64LE(offset).toULong()

    fun readBigUInt64BE(offset: Int = 0): ULong = readRaw64BE(offset).toULong()

    fun writeBigInt64LE(value: Long, offset: Int = 0): Int = writeRaw64LE(value, offset)

    fun writeBigInt64BE(value: Long, offset: Int = 0): Int = writeRaw64BE(value, offset)

    fun writeBigUInt64LE(value: ULong, offset: Int = 0): Int = writeRaw64LE(value.toLong(), offset)

    fun writeBigUInt64BE(value: ULong, offset: Int = 0): Int = writeRaw64BE(value.toLong(), offset)

    fun readFloatLE(offset: Int = 0): Float = Float.fromBits(readInt32LE(offset))

    fun readFloatBE(offset: Int = 0): Float = Float.fromBits(readInt32BE(offset))

    fun writeFloatLE(value: Float, offset: Int = 0): Int = writeRaw32LE(value.toRawBits(), offset)

    fun writeFloatBE(value: Float, offset: Int = 0): Int = writeRaw32BE(value.toRawBits(), offset)

    fun readDoubleLE(offset: Int = 0): Double = Double.fromBits(readRaw64LE(offset))

    fun readDoubleBE(offset: Int = 0): Double = Double.fromBits(readRaw64BE(offset))

    fun writeDoubleLE(value: Double, offset: Int = 0): Int = writeRaw64LE(value.toRawBits(), offset)

    fun writeDoubleBE(value: Double, offset: Int = 0): Int = writeRaw64BE(value.toRawBits(), offset)

    fun readInt(offset: Int, byteLength: Int, order: KNodeByteOrder): Long {
        if (byteLength == 8) {
            return if (order == KNodeByteOrder.LITTLE_ENDIAN) readRaw64LE(offset) else readRaw64BE(offset)
        }
        checkByteLengthRange(byteLength)
        return readVariableSigned(offset, byteLength, order)
    }

    fun readUInt(offset: Int, byteLength: Int, order: KNodeByteOrder): Long {
        checkByteLengthRange(byteLength)
        return readVariableUnsigned(offset, byteLength, order)
    }

    fun subarray(start: Int = 0, end: Int = length): KNodeBuffer = viewRange(start, end)

    fun slice(start: Int = 0, end: Int = length): KNodeBuffer = viewRange(start, end)

    fun copy(
        target: KNodeBuffer,
        targetStart: Int = 0,
        sourceStart: Int = 0,
        sourceEnd: Int = length
    ): Int {
        if (targetStart < 0 || sourceStart < 0 || sourceEnd < 0) {
            throw KNodeException(
                message = "Index out of range for copy",
                code = "ERR_OUT_OF_RANGE"
            )
        }
        val clampedSrcStart = minOf(sourceStart, length)
        val clampedSrcEnd = minOf(maxOf(sourceEnd, clampedSrcStart), length)
        val clampedTargetStart = minOf(targetStart, target.length)
        val count = minOf(clampedSrcEnd - clampedSrcStart, target.length - clampedTargetStart)
        if (count <= 0) return 0
        backing.copyInto(
            destination = target.mutableBacking(),
            destinationOffset = target.byteOffset + clampedTargetStart,
            startIndex = byteOffset + clampedSrcStart,
            endIndex = byteOffset + clampedSrcStart + count
        )
        return count
    }

    fun fill(value: Int, offset: Int = 0, end: Int = length): KNodeBuffer {
        checkFillBounds(offset, end)
        if (end <= offset) return this
        mutableBacking().fill(value.toByte(), byteOffset + offset, byteOffset + end)
        return this
    }

    fun fill(value: Byte, offset: Int = 0, end: Int = length): KNodeBuffer =
        fill(value.toInt(), offset, end)

    fun fill(
        value: String,
        offset: Int = 0,
        end: Int = length,
        encoding: KNodeBufferEncoding = KNodeBufferEncoding.UTF8
    ): KNodeBuffer {
        val bytes = encodeBytes(value, encoding)
        return fillPattern(bytes, 0, bytes.size, offset, end)
    }

    fun fill(value: KNodeBuffer, offset: Int = 0, end: Int = length): KNodeBuffer =
        fillPattern(value.backing, value.byteOffset, value.length, offset, end)

    fun write(
        string: String,
        offset: Int = 0,
        maxLength: Int = length - offset,
        encoding: KNodeBufferEncoding = KNodeBufferEncoding.UTF8
    ): Int {
        if (offset < 0 || offset > length || maxLength < 0) {
            throw KNodeException(
                message = "Write offset/length out of range: offset=$offset, maxLength=$maxLength, length=$length",
                code = "ERR_OUT_OF_RANGE"
            )
        }
        val available = minOf(maxLength, length - offset)
        if (available == 0 || string.isEmpty()) return 0
        val dest = mutableBacking()
        return when (encoding) {
            KNodeBufferEncoding.UTF8 -> writeUtf8Prefix(dest, string, offset, available)
            KNodeBufferEncoding.ASCII -> {
                val count = minOf(string.length, available)
                for (i in 0 until count) {
                    dest[byteOffset + offset + i] = (string[i].code and 0x7F).toByte()
                }
                count
            }
            KNodeBufferEncoding.LATIN1 -> {
                val count = minOf(string.length, available)
                for (i in 0 until count) {
                    dest[byteOffset + offset + i] = (string[i].code and 0xFF).toByte()
                }
                count
            }
            KNodeBufferEncoding.UTF16LE -> {
                val codeUnits = minOf(string.length, available / 2)
                for (i in 0 until codeUnits) {
                    val code = string[i].code
                    val pos = byteOffset + offset + i * 2
                    dest[pos] = (code and 0xFF).toByte()
                    dest[pos + 1] = ((code ushr 8) and 0xFF).toByte()
                }
                codeUnits * 2
            }
            KNodeBufferEncoding.HEX,
            KNodeBufferEncoding.BASE64,
            KNodeBufferEncoding.BASE64URL -> {
                val encoded = encodeBytes(string, encoding)
                val count = minOf(encoded.size, available)
                encoded.copyInto(
                    destination = dest,
                    destinationOffset = byteOffset + offset,
                    startIndex = 0,
                    endIndex = count
                )
                count
            }
        }
    }

    fun indexOf(value: Byte, byteOffset: Int = 0): Int {
        val start = normalizeSearchStart(byteOffset)
        val b = backing
        for (i in start until length) {
            if (b[this.byteOffset + i] == value) return i
        }
        return -1
    }

    fun indexOf(value: Int, byteOffset: Int = 0): Int = indexOf(value.toByte(), byteOffset)

    fun indexOf(value: KNodeBuffer, byteOffset: Int = 0): Int =
        indexOfBytes(value.backing, value.byteOffset, value.length, byteOffset)

    fun indexOf(
        value: String,
        byteOffset: Int = 0,
        encoding: KNodeBufferEncoding = KNodeBufferEncoding.UTF8
    ): Int {
        val needle = encodeBytes(value, encoding)
        return indexOfBytes(needle, 0, needle.size, byteOffset)
    }

    fun lastIndexOf(value: Byte, byteOffset: Int = length - 1): Int {
        if (length == 0) return -1
        val start = normalizeLastSearchStart(byteOffset)
        if (start < 0) return -1
        val b = backing
        for (i in start downTo 0) {
            if (b[this.byteOffset + i] == value) return i
        }
        return -1
    }

    fun lastIndexOf(value: Int, byteOffset: Int = length - 1): Int = lastIndexOf(value.toByte(), byteOffset)

    fun lastIndexOf(value: KNodeBuffer, byteOffset: Int = length - 1): Int =
        lastIndexOfBytes(value.backing, value.byteOffset, value.length, byteOffset)

    fun lastIndexOf(
        value: String,
        byteOffset: Int = length - 1,
        encoding: KNodeBufferEncoding = KNodeBufferEncoding.UTF8
    ): Int {
        val needle = encodeBytes(value, encoding)
        return lastIndexOfBytes(needle, 0, needle.size, byteOffset)
    }

    fun includes(value: Byte, byteOffset: Int = 0): Boolean = indexOf(value, byteOffset) >= 0

    fun includes(value: Int, byteOffset: Int = 0): Boolean = indexOf(value, byteOffset) >= 0

    fun includes(value: KNodeBuffer, byteOffset: Int = 0): Boolean = indexOf(value, byteOffset) >= 0

    fun includes(
        value: String,
        byteOffset: Int = 0,
        encoding: KNodeBufferEncoding = KNodeBufferEncoding.UTF8
    ): Boolean = indexOf(value, byteOffset, encoding) >= 0

    fun swap16(): KNodeBuffer = swapElementBytes(2, "16-bits")

    fun swap32(): KNodeBuffer = swapElementBytes(4, "32-bits")

    fun swap64(): KNodeBuffer = swapElementBytes(8, "64-bits")

    fun compare(
        target: KNodeBuffer,
        targetStart: Int = 0,
        targetEnd: Int = target.length,
        sourceStart: Int = 0,
        sourceEnd: Int = length
    ): Int {
        if (targetStart < 0 || targetEnd < targetStart || targetEnd > target.length ||
            sourceStart < 0 || sourceEnd < sourceStart || sourceEnd > length
        ) {
            throw KNodeException(
                message = "Index out of range for compare",
                code = "ERR_OUT_OF_RANGE"
            )
        }
        val srcLen = sourceEnd - sourceStart
        val dstLen = targetEnd - targetStart
        val minLen = minOf(srcLen, dstLen)
        val srcBytes = backing
        val dstBytes = target.backing
        for (i in 0 until minLen) {
            val a = srcBytes[byteOffset + sourceStart + i].toInt() and 0xFF
            val b = dstBytes[target.byteOffset + targetStart + i].toInt() and 0xFF
            if (a != b) return if (a < b) -1 else 1
        }
        return when {
            srcLen < dstLen -> -1
            srcLen > dstLen -> 1
            else -> 0
        }
    }

    fun toByteArray(): ByteArray =
        if (length == 0) ByteArray(0) else backing.copyOfRange(byteOffset, byteOffset + length)

    fun toString(
        encoding: KNodeBufferEncoding,
        start: Int = 0,
        end: Int = length
    ): String {
        val s = start.coerceIn(0, length)
        val e = end.coerceIn(s, length)
        if (s >= e) return ""
        val absStart = byteOffset + s
        val absEnd = byteOffset + e
        val b = backing
        return when (encoding) {
            KNodeBufferEncoding.UTF8 -> b.decodeToString(startIndex = absStart, endIndex = absEnd)
            KNodeBufferEncoding.ASCII -> buildString(e - s) {
                for (i in absStart until absEnd) {
                    append((b[i].toInt() and 0x7F).toChar())
                }
            }
            KNodeBufferEncoding.LATIN1 -> buildString(e - s) {
                for (i in absStart until absEnd) {
                    append((b[i].toInt() and 0xFF).toChar())
                }
            }
            KNodeBufferEncoding.UTF16LE -> buildString((e - s) / 2) {
                var i = absStart
                while (i + 1 < absEnd) {
                    val lo = b[i].toInt() and 0xFF
                    val hi = b[i + 1].toInt() and 0xFF
                    append(((hi shl 8) or lo).toChar())
                    i += 2
                }
            }
            KNodeBufferEncoding.HEX -> buildString((e - s) * 2) {
                for (i in absStart until absEnd) {
                    val v = b[i].toInt() and 0xFF
                    append(HEX_DIGITS[v ushr 4])
                    append(HEX_DIGITS[v and 0x0F])
                }
            }
            KNodeBufferEncoding.BASE64 -> encodeBase64(b, absStart, absEnd, urlSafe = false)
            KNodeBufferEncoding.BASE64URL -> encodeBase64(b, absStart, absEnd, urlSafe = true)
        }
    }

    override fun toString(): String = toString(KNodeBufferEncoding.UTF8)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is KNodeBuffer) return false
        return compare(other) == 0
    }

    override fun hashCode(): Int {
        val b = backing
        var result = 1
        for (i in 0 until length) {
            result = 31 * result + b[byteOffset + i]
        }
        return result
    }

    private fun writeRaw16LE(value: Int, offset: Int): Int {
        checkIndexRange(offset, 2)
        val b = mutableBacking()
        val p = byteOffset + offset
        b[p] = (value and 0xFF).toByte()
        b[p + 1] = ((value ushr 8) and 0xFF).toByte()
        return offset + 2
    }

    private fun writeRaw16BE(value: Int, offset: Int): Int {
        checkIndexRange(offset, 2)
        val b = mutableBacking()
        val p = byteOffset + offset
        b[p] = ((value ushr 8) and 0xFF).toByte()
        b[p + 1] = (value and 0xFF).toByte()
        return offset + 2
    }

    private fun writeRaw32LE(value: Int, offset: Int): Int {
        checkIndexRange(offset, 4)
        val b = mutableBacking()
        val p = byteOffset + offset
        b[p] = (value and 0xFF).toByte()
        b[p + 1] = ((value ushr 8) and 0xFF).toByte()
        b[p + 2] = ((value ushr 16) and 0xFF).toByte()
        b[p + 3] = ((value ushr 24) and 0xFF).toByte()
        return offset + 4
    }

    private fun writeRaw32BE(value: Int, offset: Int): Int {
        checkIndexRange(offset, 4)
        val b = mutableBacking()
        val p = byteOffset + offset
        b[p] = ((value ushr 24) and 0xFF).toByte()
        b[p + 1] = ((value ushr 16) and 0xFF).toByte()
        b[p + 2] = ((value ushr 8) and 0xFF).toByte()
        b[p + 3] = (value and 0xFF).toByte()
        return offset + 4
    }

    private fun readRaw64LE(offset: Int): Long {
        checkIndexRange(offset, 8)
        val b = backing
        val p = byteOffset + offset
        return (b[p].toLong() and 0xFFL) or
            ((b[p + 1].toLong() and 0xFFL) shl 8) or
            ((b[p + 2].toLong() and 0xFFL) shl 16) or
            ((b[p + 3].toLong() and 0xFFL) shl 24) or
            ((b[p + 4].toLong() and 0xFFL) shl 32) or
            ((b[p + 5].toLong() and 0xFFL) shl 40) or
            ((b[p + 6].toLong() and 0xFFL) shl 48) or
            ((b[p + 7].toLong() and 0xFFL) shl 56)
    }

    private fun readRaw64BE(offset: Int): Long {
        checkIndexRange(offset, 8)
        val b = backing
        val p = byteOffset + offset
        return ((b[p].toLong() and 0xFFL) shl 56) or
            ((b[p + 1].toLong() and 0xFFL) shl 48) or
            ((b[p + 2].toLong() and 0xFFL) shl 40) or
            ((b[p + 3].toLong() and 0xFFL) shl 32) or
            ((b[p + 4].toLong() and 0xFFL) shl 24) or
            ((b[p + 5].toLong() and 0xFFL) shl 16) or
            ((b[p + 6].toLong() and 0xFFL) shl 8) or
            (b[p + 7].toLong() and 0xFFL)
    }

    private fun writeRaw64LE(value: Long, offset: Int): Int {
        checkIndexRange(offset, 8)
        val b = mutableBacking()
        val p = byteOffset + offset
        b[p] = (value and 0xFFL).toByte()
        b[p + 1] = ((value ushr 8) and 0xFFL).toByte()
        b[p + 2] = ((value ushr 16) and 0xFFL).toByte()
        b[p + 3] = ((value ushr 24) and 0xFFL).toByte()
        b[p + 4] = ((value ushr 32) and 0xFFL).toByte()
        b[p + 5] = ((value ushr 40) and 0xFFL).toByte()
        b[p + 6] = ((value ushr 48) and 0xFFL).toByte()
        b[p + 7] = ((value ushr 56) and 0xFFL).toByte()
        return offset + 8
    }

    private fun writeRaw64BE(value: Long, offset: Int): Int {
        checkIndexRange(offset, 8)
        val b = mutableBacking()
        val p = byteOffset + offset
        b[p] = ((value ushr 56) and 0xFFL).toByte()
        b[p + 1] = ((value ushr 48) and 0xFFL).toByte()
        b[p + 2] = ((value ushr 40) and 0xFFL).toByte()
        b[p + 3] = ((value ushr 32) and 0xFFL).toByte()
        b[p + 4] = ((value ushr 24) and 0xFFL).toByte()
        b[p + 5] = ((value ushr 16) and 0xFFL).toByte()
        b[p + 6] = ((value ushr 8) and 0xFFL).toByte()
        b[p + 7] = (value and 0xFFL).toByte()
        return offset + 8
    }

    private fun readVariableSigned(offset: Int, byteCount: Int, order: KNodeByteOrder): Long {
        val unsigned = readVariableUnsigned(offset, byteCount, order)
        val shift = 64 - byteCount * 8
        return (unsigned shl shift) shr shift
    }

    private fun readVariableUnsigned(offset: Int, byteCount: Int, order: KNodeByteOrder): Long {
        checkIndexRange(offset, byteCount)
        val b = backing
        val base = byteOffset + offset
        var result = 0L
        if (order == KNodeByteOrder.BIG_ENDIAN) {
            for (i in 0 until byteCount) {
                result = (result shl 8) or (b[base + i].toLong() and 0xFFL)
            }
        } else {
            for (i in byteCount - 1 downTo 0) {
                result = (result shl 8) or (b[base + i].toLong() and 0xFFL)
            }
        }
        return result
    }

    private fun writeVariableOrder(value: Long, offset: Int, byteCount: Int, order: KNodeByteOrder): Int {
        checkIndexRange(offset, byteCount)
        val b = mutableBacking()
        val base = byteOffset + offset
        if (order == KNodeByteOrder.BIG_ENDIAN) {
            for (i in 0 until byteCount) {
                val shift = (byteCount - 1 - i) * 8
                b[base + i] = ((value ushr shift) and 0xFFL).toByte()
            }
        } else {
            for (i in 0 until byteCount) {
                b[base + i] = ((value ushr (i * 8)) and 0xFFL).toByte()
            }
        }
        return offset + byteCount
    }

    private fun viewRange(start: Int, end: Int): KNodeBuffer {
        val s = normalizeBound(start)
        val e = normalizeBound(end)
        if (e <= s) return KNodeBuffer(ByteArray(0), 0, 0)
        return KNodeBuffer(mutableBacking(), byteOffset + s, e - s)
    }

    private fun normalizeBound(index: Int): Int =
        if (index < 0) maxOf(0, length + index) else minOf(index, length)

    private fun checkFillBounds(offset: Int, end: Int) {
        if (offset < 0 || end < 0 || offset > length || end > length) {
            throw KNodeException(
                message = "Fill bounds out of range: offset=$offset, end=$end, length=$length",
                code = "ERR_OUT_OF_RANGE"
            )
        }
    }

    private fun fillPattern(
        pattern: ByteArray,
        patternOffset: Int,
        patternLen: Int,
        offset: Int,
        end: Int
    ): KNodeBuffer {
        checkFillBounds(offset, end)
        if (end <= offset) return this
        val dest = mutableBacking()
        if (patternLen == 0) {
            dest.fill(0, byteOffset + offset, byteOffset + end)
            return this
        }
        var pIdx = 0
        for (i in offset until end) {
            dest[byteOffset + i] = pattern[patternOffset + pIdx]
            pIdx++
            if (pIdx == patternLen) pIdx = 0
        }
        return this
    }

    private fun writeUtf8Prefix(dest: ByteArray, text: String, offset: Int, maxBytes: Int): Int {
        var pos = 0
        var idx = 0
        while (idx < text.length) {
            val ch = text[idx]
            val codePoint: Int
            val charAdvance: Int
            if (ch.isHighSurrogate() && idx + 1 < text.length && text[idx + 1].isLowSurrogate()) {
                val hi = ch.code
                val lo = text[idx + 1].code
                codePoint = 0x10000 + (((hi - 0xD800) shl 10) or (lo - 0xDC00))
                charAdvance = 2
            } else if (ch.isSurrogate()) {
                codePoint = 0xFFFD
                charAdvance = 1
            } else {
                codePoint = ch.code
                charAdvance = 1
            }
            val needed = when {
                codePoint <= 0x7F -> 1
                codePoint <= 0x7FF -> 2
                codePoint <= 0xFFFF -> 3
                else -> 4
            }
            if (pos + needed > maxBytes) break
            val abs = byteOffset + offset + pos
            when (needed) {
                1 -> dest[abs] = codePoint.toByte()
                2 -> {
                    dest[abs] = (0xC0 or (codePoint ushr 6)).toByte()
                    dest[abs + 1] = (0x80 or (codePoint and 0x3F)).toByte()
                }
                3 -> {
                    dest[abs] = (0xE0 or (codePoint ushr 12)).toByte()
                    dest[abs + 1] = (0x80 or ((codePoint ushr 6) and 0x3F)).toByte()
                    dest[abs + 2] = (0x80 or (codePoint and 0x3F)).toByte()
                }
                else -> {
                    dest[abs] = (0xF0 or (codePoint ushr 18)).toByte()
                    dest[abs + 1] = (0x80 or ((codePoint ushr 12) and 0x3F)).toByte()
                    dest[abs + 2] = (0x80 or ((codePoint ushr 6) and 0x3F)).toByte()
                    dest[abs + 3] = (0x80 or (codePoint and 0x3F)).toByte()
                }
            }
            pos += needed
            idx += charAdvance
        }
        return pos
    }

    private fun normalizeSearchStart(byteOffset: Int): Int =
        if (byteOffset < 0) maxOf(0, length + byteOffset) else minOf(byteOffset, length)

    private fun normalizeLastSearchStart(byteOffset: Int): Int =
        if (byteOffset < 0) length + byteOffset else minOf(byteOffset, length - 1)

    private fun indexOfBytes(
        needle: ByteArray,
        needleOffset: Int,
        needleLen: Int,
        startOffset: Int
    ): Int {
        val start = normalizeSearchStart(startOffset)
        if (needleLen == 0) return start
        if (needleLen > length - start) return -1
        val b = backing
        val limit = length - needleLen
        for (i in start..limit) {
            if (matchesAt(b, i, needle, needleOffset, needleLen)) return i
        }
        return -1
    }

    private fun lastIndexOfBytes(
        needle: ByteArray,
        needleOffset: Int,
        needleLen: Int,
        startOffset: Int
    ): Int {
        if (needleLen == 0) {
            val raw = if (startOffset < 0) length + startOffset else minOf(startOffset, length)
            return if (raw < 0) -1 else raw
        }
        if (needleLen > length) return -1
        val b = backing
        val maxStart = length - needleLen
        val raw = if (startOffset < 0) length + startOffset else minOf(startOffset, maxStart)
        val start = minOf(raw, maxStart)
        if (start < 0) return -1
        for (i in start downTo 0) {
            if (matchesAt(b, i, needle, needleOffset, needleLen)) return i
        }
        return -1
    }

    private fun matchesAt(
        haystack: ByteArray,
        offset: Int,
        needle: ByteArray,
        needleOffset: Int,
        needleLen: Int
    ): Boolean {
        val base = byteOffset + offset
        for (j in 0 until needleLen) {
            if (haystack[base + j] != needle[needleOffset + j]) return false
        }
        return true
    }

    private fun swapElementBytes(stride: Int, label: String): KNodeBuffer {
        if (length % stride != 0) {
            throw KNodeException(
                message = "Buffer size must be a multiple of $label",
                code = "ERR_INVALID_BUFFER_SIZE"
            )
        }
        val b = mutableBacking()
        var i = 0
        while (i < length) {
            val base = byteOffset + i
            for (k in 0 until stride / 2) {
                val left = base + k
                val right = base + stride - 1 - k
                val tmp = b[left]
                b[left] = b[right]
                b[right] = tmp
            }
            i += stride
        }
        return this
    }

    private fun checkIndexRange(offset: Int, byteCount: Int) {
        if (offset < 0 || byteCount < 0 || offset.toLong() + byteCount.toLong() > length.toLong()) {
            throw KNodeException(
                message = "Attempt to access memory outside buffer bounds: offset=$offset, byteCount=$byteCount, length=$length",
                code = "ERR_OUT_OF_RANGE"
            )
        }
    }

    private fun checkByteLengthRange(byteLength: Int) {
        if (byteLength !in 1..6) {
            throw KNodeException(
                message = "The value of \"byteLength\" is out of range. It must be >= 1 and <= 6. Received $byteLength",
                code = "ERR_OUT_OF_RANGE"
            )
        }
    }

    private fun checkSignedRange(value: Long, min: Long, max: Long, name: String) {
        if (value < min || value > max) {
            throw KNodeException(
                message = "The value of \"$name\" is out of range. It must be >= $min and <= $max. Received $value",
                code = "ERR_OUT_OF_RANGE"
            )
        }
    }

    companion object {
        private const val HEX_DIGITS = "0123456789abcdef"
        private const val BASE64_STD = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        private const val BASE64_URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

        val EMPTY: KNodeBuffer = KNodeBuffer(ByteArray(0), 0, 0)

        fun alloc(size: Int): KNodeBuffer {
            checkAllocSize(size)
            return KNodeBuffer(ByteArray(size), 0, size)
        }

        fun alloc(size: Int, fill: Byte): KNodeBuffer = alloc(size).fill(fill)

        fun alloc(size: Int, fill: Int): KNodeBuffer = alloc(size).fill(fill)

        fun alloc(
            size: Int,
            fill: String,
            encoding: KNodeBufferEncoding = KNodeBufferEncoding.UTF8
        ): KNodeBuffer = alloc(size).fill(fill, 0, size, encoding)

        fun alloc(size: Int, fill: KNodeBuffer): KNodeBuffer = alloc(size).fill(fill)

        fun allocUnsafe(size: Int): KNodeBuffer {
            checkAllocSize(size)
            return KNodeBuffer(ByteArray(size), 0, size)
        }

        fun allocUnsafeSlow(size: Int): KNodeBuffer = allocUnsafe(size)

        fun from(bytes: ByteArray): KNodeBuffer =
            if (bytes.isEmpty()) EMPTY else KNodeBuffer(bytes.copyOf(), 0, bytes.size)

        fun from(bytes: List<Int>): KNodeBuffer {
            if (bytes.isEmpty()) return EMPTY
            val arr = ByteArray(bytes.size) { i -> (bytes[i] and 0xFF).toByte() }
            return KNodeBuffer(arr, 0, arr.size)
        }

        fun from(buffer: KNodeBuffer): KNodeBuffer =
            if (buffer.length == 0) EMPTY else KNodeBuffer(buffer.toByteArray(), 0, buffer.length)

        fun from(
            text: String,
            encoding: KNodeBufferEncoding = KNodeBufferEncoding.UTF8
        ): KNodeBuffer {
            val encoded = encodeBytes(text, encoding)
            return KNodeBuffer(encoded, 0, encoded.size)
        }

        fun wrap(
            backing: ByteArray,
            byteOffset: Int = 0,
            length: Int = backing.size - byteOffset
        ): KNodeBuffer {
            if (byteOffset < 0 || length < 0 || byteOffset.toLong() + length.toLong() > backing.size.toLong()) {
                throw KNodeException(
                    message = "Wrap bounds out of range: byteOffset=$byteOffset, length=$length, backingSize=${backing.size}",
                    code = "ERR_OUT_OF_RANGE"
                )
            }
            return KNodeBuffer(backing, byteOffset, length)
        }

        @KNodeInternalNativeSpi
        fun wrapJsHandle(
            handle: Any,
            byteLength: Int,
            materializer: (Any) -> ByteArray
        ): KNodeBuffer {
            checkAllocSize(byteLength)
            return KNodeBuffer(
                backingBytes = null,
                byteOffset = 0,
                length = byteLength,
                jsRawHandle = handle,
                jsRawLength = byteLength,
                jsMaterializer = materializer
            )
        }

        fun concat(list: List<KNodeBuffer>, totalLength: Int? = null): KNodeBuffer {
            if (list.isEmpty()) {
                val targetLen = totalLength ?: 0
                checkAllocSize(targetLen)
                return alloc(targetLen)
            }
            val computed = if (totalLength != null) {
                checkAllocSize(totalLength)
                totalLength
            } else {
                var sum = 0L
                for (buf in list) {
                    sum += buf.length
                    if (sum > Int.MAX_VALUE) {
                        throw KNodeException(
                            message = "Combined buffer length exceeds Int.MAX_VALUE",
                            code = "ERR_OUT_OF_RANGE"
                        )
                    }
                }
                sum.toInt()
            }
            if (computed == 0) return EMPTY
            val out = ByteArray(computed)
            var pos = 0
            for (buf in list) {
                if (pos >= computed) break
                val toCopy = minOf(buf.length, computed - pos)
                if (toCopy > 0) {
                    buf.backing.copyInto(
                        destination = out,
                        destinationOffset = pos,
                        startIndex = buf.byteOffset,
                        endIndex = buf.byteOffset + toCopy
                    )
                    pos += toCopy
                }
            }
            return KNodeBuffer(out, 0, computed)
        }

        fun compare(buf1: KNodeBuffer, buf2: KNodeBuffer): Int = buf1.compare(buf2)

        fun byteLength(
            text: String,
            encoding: KNodeBufferEncoding = KNodeBufferEncoding.UTF8
        ): Int = when (encoding) {
            KNodeBufferEncoding.UTF8 -> utf8ByteLength(text)
            KNodeBufferEncoding.ASCII, KNodeBufferEncoding.LATIN1 -> text.length
            KNodeBufferEncoding.UTF16LE -> text.length * 2
            KNodeBufferEncoding.HEX -> text.length ushr 1
            KNodeBufferEncoding.BASE64, KNodeBufferEncoding.BASE64URL -> decodeBase64(text).size
        }

        fun byteLength(buffer: KNodeBuffer): Int = buffer.length

        fun isBuffer(value: Any?): Boolean = value is KNodeBuffer

        fun isEncoding(encoding: String): Boolean = KNodeBufferEncoding.parseOrNull(encoding) != null

        private fun utf8ByteLength(text: String): Int {
            var bytes = 0
            var idx = 0
            val len = text.length
            while (idx < len) {
                val ch = text[idx]
                val code = ch.code
                if (code <= 0x7F) {
                    bytes += 1
                    idx += 1
                } else if (code <= 0x7FF) {
                    bytes += 2
                    idx += 1
                } else if (ch.isHighSurrogate() && idx + 1 < len && text[idx + 1].isLowSurrogate()) {
                    bytes += 4
                    idx += 2
                } else {
                    bytes += 3
                    idx += 1
                }
            }
            return bytes
        }

        private fun checkAllocSize(size: Int) {
            if (size < 0) {
                throw KNodeException(
                    message = "The value of \"size\" is out of range. It must be >= 0. Received $size",
                    code = "ERR_OUT_OF_RANGE"
                )
            }
        }

        private fun encodeBytes(text: String, encoding: KNodeBufferEncoding): ByteArray {
            if (text.isEmpty()) return ByteArray(0)
            return when (encoding) {
                KNodeBufferEncoding.UTF8 -> text.encodeToByteArray()
                KNodeBufferEncoding.ASCII -> ByteArray(text.length) { i -> (text[i].code and 0xFF).toByte() }
                KNodeBufferEncoding.LATIN1 -> ByteArray(text.length) { i -> (text[i].code and 0xFF).toByte() }
                KNodeBufferEncoding.UTF16LE -> {
                    val out = ByteArray(text.length * 2)
                    for (i in text.indices) {
                        val code = text[i].code
                        out[i * 2] = (code and 0xFF).toByte()
                        out[i * 2 + 1] = ((code ushr 8) and 0xFF).toByte()
                    }
                    out
                }
                KNodeBufferEncoding.HEX -> decodeHex(text)
                KNodeBufferEncoding.BASE64, KNodeBufferEncoding.BASE64URL -> decodeBase64(text)
            }
        }

        private fun decodeHex(hex: String): ByteArray {
            val maxBytes = hex.length ushr 1
            if (maxBytes == 0) return ByteArray(0)
            val out = ByteArray(maxBytes)
            var count = 0
            var i = 0
            while (i + 1 < hex.length) {
                val hi = hexDigitValue(hex[i])
                val lo = hexDigitValue(hex[i + 1])
                if (hi < 0 || lo < 0) break
                out[count++] = ((hi shl 4) or lo).toByte()
                i += 2
            }
            return if (count == out.size) out else out.copyOf(count)
        }

        private fun hexDigitValue(ch: Char): Int = when (ch) {
            in '0'..'9' -> ch - '0'
            in 'a'..'f' -> ch - 'a' + 10
            in 'A'..'F' -> ch - 'A' + 10
            else -> -1
        }

        private fun encodeBase64(
            bytes: ByteArray,
            startIndex: Int,
            endIndex: Int,
            urlSafe: Boolean
        ): String {
            val length = endIndex - startIndex
            if (length <= 0) return ""
            val alphabet = if (urlSafe) BASE64_URL else BASE64_STD
            val sb = StringBuilder(((length + 2) / 3) * 4)
            var i = startIndex
            while (i < endIndex) {
                val b0 = bytes[i++].toInt() and 0xFF
                val hasB1 = i < endIndex
                val b1 = if (hasB1) (bytes[i++].toInt() and 0xFF) else 0
                val hasB2 = i < endIndex
                val b2 = if (hasB2) (bytes[i++].toInt() and 0xFF) else 0
                val triple = (b0 shl 16) or (b1 shl 8) or b2
                sb.append(alphabet[(triple ushr 18) and 0x3F])
                sb.append(alphabet[(triple ushr 12) and 0x3F])
                if (hasB1) {
                    sb.append(alphabet[(triple ushr 6) and 0x3F])
                } else if (!urlSafe) {
                    sb.append('=')
                }
                if (hasB2) {
                    sb.append(alphabet[triple and 0x3F])
                } else if (!urlSafe) {
                    sb.append('=')
                }
            }
            return sb.toString()
        }

        private fun decodeBase64(encoded: String): ByteArray {
            val symbols = IntArray(encoded.length)
            var count = 0
            for (ch in encoded) {
                if (ch == '=') break
                val v = base64Value(ch)
                if (v >= 0) {
                    symbols[count++] = v
                }
            }
            if (count < 2) return ByteArray(0)
            val fullGroups = count / 4
            val rem = count % 4
            val totalBytes = fullGroups * 3 + when (rem) {
                2 -> 1
                3 -> 2
                else -> 0
            }
            val out = ByteArray(totalBytes)
            var inIdx = 0
            var outIdx = 0
            for (g in 0 until fullGroups) {
                val c0 = symbols[inIdx++]
                val c1 = symbols[inIdx++]
                val c2 = symbols[inIdx++]
                val c3 = symbols[inIdx++]
                out[outIdx++] = ((c0 shl 2) or (c1 ushr 4)).toByte()
                out[outIdx++] = (((c1 and 0x0F) shl 4) or (c2 ushr 2)).toByte()
                out[outIdx++] = (((c2 and 0x03) shl 6) or c3).toByte()
            }
            if (rem == 2) {
                val c0 = symbols[inIdx]
                val c1 = symbols[inIdx + 1]
                out[outIdx] = ((c0 shl 2) or (c1 ushr 4)).toByte()
            } else if (rem == 3) {
                val c0 = symbols[inIdx]
                val c1 = symbols[inIdx + 1]
                val c2 = symbols[inIdx + 2]
                out[outIdx++] = ((c0 shl 2) or (c1 ushr 4)).toByte()
                out[outIdx] = (((c1 and 0x0F) shl 4) or (c2 ushr 2)).toByte()
            }
            return out
        }

        private fun base64Value(ch: Char): Int = when (ch) {
            in 'A'..'Z' -> ch - 'A'
            in 'a'..'z' -> ch - 'a' + 26
            in '0'..'9' -> ch - '0' + 52
            '+', '-' -> 62
            '/', '_' -> 63
            else -> -1
        }
    }
}
