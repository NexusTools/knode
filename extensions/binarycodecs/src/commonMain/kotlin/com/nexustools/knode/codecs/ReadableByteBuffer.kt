package com.nexustools.knode.codecs

import com.nexustools.knode.buffer.KNodeBuffer

/**
 * Sequential position-tracking cursor reader over a [ByteBuffer].
 */
open class ReadableByteBuffer(
    val buffer: ByteBuffer,
    position: Int = 0,
    var byteOrder: ByteOrder = buffer.byteOrder
) {
    constructor(
        bytes: ByteArray,
        byteOrder: ByteOrder = ByteOrder.LITTLE_ENDIAN
    ) : this(ByteBuffer.wrap(bytes, byteOrder = byteOrder), 0, byteOrder)

    constructor(
        buffer: KNodeBuffer,
        byteOrder: ByteOrder = ByteOrder.LITTLE_ENDIAN
    ) : this(ByteBuffer.wrap(buffer, byteOrder = byteOrder), 0, byteOrder)

    private var totalBytesRead: Long = 0L

    var position: Int = position.coerceIn(0, buffer.size)
        set(value) {
            field = value.coerceIn(0, buffer.size)
        }

    val remaining: Int
        get() = (buffer.size - position).coerceAtLeast(0)

    val hasRemaining: Boolean
        get() = position < buffer.size

    val bytesRead: Long
        get() = totalBytesRead

    fun rewind(): ReadableByteBuffer {
        position = 0
        return this
    }

    fun skip(byteCount: Int): ReadableByteBuffer {
        require(byteCount >= 0) { "byteCount must be non-negative: $byteCount" }
        val skipped = minOf(byteCount, remaining)
        position += skipped
        totalBytesRead += skipped
        return this
    }

    fun nextByte(): Byte {
        val value = buffer.readByte(position)
        position += 1
        totalBytesRead += 1
        return value
    }

    fun nextByteOrNull(): Byte? =
        if (remaining < 1) null else nextByte()

    fun nextUByte(): UByte {
        val value = buffer.readUByte(position)
        position += 1
        totalBytesRead += 1
        return value
    }

    fun nextBoolean(): Boolean {
        val value = buffer.readBoolean(position)
        position += 1
        totalBytesRead += 1
        return value
    }

    fun nextShort(order: ByteOrder = byteOrder): Short {
        val value = buffer.readShort(position, order)
        position += 2
        totalBytesRead += 2
        return value
    }

    fun nextUShort(order: ByteOrder = byteOrder): UShort = nextShort(order).toUShort()

    fun nextInt(order: ByteOrder = byteOrder): Int {
        val value = buffer.readInt(position, order)
        position += 4
        totalBytesRead += 4
        return value
    }

    fun nextUInt(order: ByteOrder = byteOrder): UInt = nextInt(order).toUInt()

    fun nextUnsignedInt(byteCount: Int, order: ByteOrder = byteOrder): UInt {
        val value = buffer.readUnsignedInt(position, byteCount, order)
        position += byteCount
        totalBytesRead += byteCount
        return value
    }

    fun nextLong(order: ByteOrder = byteOrder): Long {
        val value = buffer.readLong(position, order)
        position += 8
        totalBytesRead += 8
        return value
    }

    fun nextULong(order: ByteOrder = byteOrder): ULong = nextLong(order).toULong()

    fun nextFloat(order: ByteOrder = byteOrder): Float = Float.fromBits(nextInt(order))

    fun nextDouble(order: ByteOrder = byteOrder): Double = Double.fromBits(nextLong(order))

    fun nextBytes(length: Int): ByteArray {
        require(length >= 0) { "length must be non-negative: $length" }
        if (length == 0) return ByteArray(0)
        if (length > remaining) {
            throw IndexOutOfBoundsException("Requested $length bytes, only $remaining remaining")
        }
        val out = buffer.toByteArray(position, position + length)
        position += length
        totalBytesRead += length
        return out
    }

    fun nextBuffer(length: Int): ByteBuffer {
        require(length >= 0) { "length must be non-negative: $length" }
        if (length > remaining) {
            throw IndexOutOfBoundsException("Requested $length bytes, only $remaining remaining")
        }
        val slice = buffer.slice(position, position + length)
        slice.byteOrder = byteOrder
        position += length
        totalBytesRead += length
        return slice
    }

    fun nextKNodeBuffer(length: Int): KNodeBuffer {
        require(length >= 0) { "length must be non-negative: $length" }
        if (length > remaining) {
            throw IndexOutOfBoundsException("Requested $length bytes, only $remaining remaining")
        }
        val view = if (length == 0) {
            KNodeBuffer.EMPTY
        } else {
            KNodeBuffer.wrap(buffer.internalArray(), buffer.internalOffset() + position, length)
        }
        position += length
        totalBytesRead += length
        return view
    }

    fun nextString(byteLength: Int, encoding: String = "utf8"): String {
        require(byteLength >= 0) { "byteLength must be non-negative: $byteLength" }
        if (byteLength == 0) return ""
        if (byteLength > remaining) {
            throw IndexOutOfBoundsException("Requested $byteLength bytes, only $remaining remaining")
        }
        val text = buffer.toString(encoding, position, position + byteLength)
        position += byteLength
        totalBytesRead += byteLength
        return text
    }

    fun tryReadFully(byteCount: Int): ByteBuffer? {
        require(byteCount >= 0) { "byteCount must be non-negative: $byteCount" }
        if (byteCount > remaining) return null
        return nextBuffer(byteCount)
    }

    fun readFully(byteCount: Int): ByteBuffer =
        tryReadFully(byteCount)
            ?: throw IndexOutOfBoundsException("EOF before reading $byteCount bytes ($remaining remaining)")

    fun readAllBytes(): ByteArray = nextBytes(remaining)

    fun readAllBuffer(): ByteBuffer = nextBuffer(remaining)

    fun toKNodeBuffer(): KNodeBuffer =
        if (remaining == 0) {
            KNodeBuffer.EMPTY
        } else {
            KNodeBuffer.wrap(buffer.internalArray(), buffer.internalOffset() + position, remaining)
        }
}
