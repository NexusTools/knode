package com.nexustools.knode.codecs

import com.nexustools.knode.buffer.KNodeBuffer

/**
 * Dynamically expanding sequential binary writer producing [ByteArray], [ByteBuffer], or zero-copy [KNodeBuffer].
 */
open class WritableByteBuffer(
    initialCapacity: Int = 256,
    var byteOrder: ByteOrder = ByteOrder.LITTLE_ENDIAN
) {
    private var backing: ByteArray = ByteArray(initialCapacity.coerceAtLeast(16))

    var size: Int = 0
        private set

    val capacity: Int
        get() = backing.size

    val isEmpty: Boolean
        get() = size == 0

    val isNotEmpty: Boolean
        get() = size > 0

    val bytesWritten: Long
        get() = size.toLong()

    fun ensureCapacity(requiredCapacity: Int) {
        if (requiredCapacity <= backing.size) return
        var newCap = backing.size.coerceAtLeast(16)
        while (newCap < requiredCapacity) {
            newCap *= 2
        }
        backing = backing.copyOf(newCap)
    }

    fun write(buffer: ByteBuffer): WritableByteBuffer {
        val len = buffer.remaining
        if (len <= 0) return this
        ensureCapacity(size + len)
        buffer.internalArray().copyInto(
            destination = backing,
            destinationOffset = size,
            startIndex = buffer.internalOffset() + buffer.position,
            endIndex = buffer.internalOffset() + buffer.limit
        )
        buffer.position = buffer.limit
        size += len
        return this
    }

    fun write(buffer: KNodeBuffer): WritableByteBuffer {
        val len = buffer.length
        if (len <= 0) return this
        ensureCapacity(size + len)
        buffer.backing.copyInto(
            destination = backing,
            destinationOffset = size,
            startIndex = buffer.byteOffset,
            endIndex = buffer.byteOffset + len
        )
        size += len
        return this
    }

    fun writeBytes(chunk: ByteArray, offset: Int = 0, length: Int = chunk.size - offset): WritableByteBuffer {
        require(offset >= 0 && length >= 0 && offset + length <= chunk.size) {
            "Invalid slice (offset=$offset, length=$length, size=${chunk.size})"
        }
        if (length == 0) return this
        ensureCapacity(size + length)
        chunk.copyInto(
            destination = backing,
            destinationOffset = size,
            startIndex = offset,
            endIndex = offset + length
        )
        size += length
        return this
    }

    fun writeByte(value: Byte): WritableByteBuffer {
        ensureCapacity(size + 1)
        backing[size++] = value
        return this
    }

    fun writeUByte(value: UByte): WritableByteBuffer = writeByte(value.toByte())

    fun writeBoolean(value: Boolean): WritableByteBuffer =
        writeByte(if (value) 1.toByte() else 0.toByte())

    fun writeShort(value: Short, order: ByteOrder = byteOrder): WritableByteBuffer {
        ensureCapacity(size + 2)
        val raw = value.toInt()
        if (order == ByteOrder.LITTLE_ENDIAN) {
            backing[size++] = (raw and 0xFF).toByte()
            backing[size++] = ((raw ushr 8) and 0xFF).toByte()
        } else {
            backing[size++] = ((raw ushr 8) and 0xFF).toByte()
            backing[size++] = (raw and 0xFF).toByte()
        }
        return this
    }

    fun writeUShort(value: UShort, order: ByteOrder = byteOrder): WritableByteBuffer =
        writeShort(value.toShort(), order)

    fun writeInt(value: Int, order: ByteOrder = byteOrder): WritableByteBuffer {
        ensureCapacity(size + 4)
        if (order == ByteOrder.LITTLE_ENDIAN) {
            backing[size++] = (value and 0xFF).toByte()
            backing[size++] = ((value ushr 8) and 0xFF).toByte()
            backing[size++] = ((value ushr 16) and 0xFF).toByte()
            backing[size++] = ((value ushr 24) and 0xFF).toByte()
        } else {
            backing[size++] = ((value ushr 24) and 0xFF).toByte()
            backing[size++] = ((value ushr 16) and 0xFF).toByte()
            backing[size++] = ((value ushr 8) and 0xFF).toByte()
            backing[size++] = (value and 0xFF).toByte()
        }
        return this
    }

    fun writeUInt(value: UInt, order: ByteOrder = byteOrder): WritableByteBuffer =
        writeInt(value.toInt(), order)

    fun writeUnsignedInt(
        value: Int,
        byteCount: Int,
        order: ByteOrder = byteOrder
    ): WritableByteBuffer {
        require(byteCount in 1..4) { "byteCount must be in 1..4, got $byteCount" }
        ensureCapacity(size + byteCount)
        if (order == ByteOrder.BIG_ENDIAN) {
            for (i in (byteCount - 1) downTo 0) {
                backing[size++] = ((value ushr (i * 8)) and 0xFF).toByte()
            }
        } else {
            for (i in 0 until byteCount) {
                backing[size++] = ((value ushr (i * 8)) and 0xFF).toByte()
            }
        }
        return this
    }

    fun writeLong(value: Long, order: ByteOrder = byteOrder): WritableByteBuffer {
        ensureCapacity(size + 8)
        if (order == ByteOrder.LITTLE_ENDIAN) {
            backing[size++] = (value and 0xFFL).toByte()
            backing[size++] = ((value ushr 8) and 0xFFL).toByte()
            backing[size++] = ((value ushr 16) and 0xFFL).toByte()
            backing[size++] = ((value ushr 24) and 0xFFL).toByte()
            backing[size++] = ((value ushr 32) and 0xFFL).toByte()
            backing[size++] = ((value ushr 40) and 0xFFL).toByte()
            backing[size++] = ((value ushr 48) and 0xFFL).toByte()
            backing[size++] = ((value ushr 56) and 0xFFL).toByte()
        } else {
            backing[size++] = ((value ushr 56) and 0xFFL).toByte()
            backing[size++] = ((value ushr 48) and 0xFFL).toByte()
            backing[size++] = ((value ushr 40) and 0xFFL).toByte()
            backing[size++] = ((value ushr 32) and 0xFFL).toByte()
            backing[size++] = ((value ushr 24) and 0xFFL).toByte()
            backing[size++] = ((value ushr 16) and 0xFFL).toByte()
            backing[size++] = ((value ushr 8) and 0xFFL).toByte()
            backing[size++] = (value and 0xFFL).toByte()
        }
        return this
    }

    fun writeULong(value: ULong, order: ByteOrder = byteOrder): WritableByteBuffer =
        writeLong(value.toLong(), order)

    fun writeFloat(value: Float, order: ByteOrder = byteOrder): WritableByteBuffer =
        writeInt(value.toRawBits(), order)

    fun writeDouble(value: Double, order: ByteOrder = byteOrder): WritableByteBuffer =
        writeLong(value.toRawBits(), order)

    fun writeText(text: String, encoding: String = "utf8"): WritableByteBuffer {
        val encoded = ByteBuffer.encodeString(text, encoding)
        return writeBytes(encoded, 0, encoded.size)
    }

    fun writeString(text: String, encoding: String = "utf8"): WritableByteBuffer =
        writeText(text, encoding)

    fun writeLine(line: String, encoding: String = "utf8"): WritableByteBuffer =
        writeText("$line\n", encoding)

    fun clear(): WritableByteBuffer {
        size = 0
        return this
    }

    fun reset(): WritableByteBuffer = clear()

    fun toByteArray(): ByteArray = backing.copyOfRange(0, size)

    fun toByteBuffer(): ByteBuffer =
        ByteBuffer.wrap(toByteArray(), byteOrder = byteOrder)

    /**
     * Returns a zero-copy [ByteBuffer] view over `[0, size)` of this writer's current backing array.
     */
    fun toByteBufferView(): ByteBuffer =
        ByteBuffer.wrap(backing, offset = 0, length = size, byteOrder = byteOrder)

    /**
     * Returns a zero-copy [KNodeBuffer] sharing this writer's backing array over `[0, size)`.
     */
    fun toKNodeBuffer(): KNodeBuffer =
        if (size == 0) KNodeBuffer.EMPTY else KNodeBuffer.wrap(backing, 0, size)

    fun toReadable(): ReadableByteBuffer =
        ReadableByteBuffer(toByteBufferView(), 0, byteOrder)

    fun toString(encoding: String): String =
        toByteBufferView().toString(encoding)

    override fun toString(): String = toString("utf8")
}
