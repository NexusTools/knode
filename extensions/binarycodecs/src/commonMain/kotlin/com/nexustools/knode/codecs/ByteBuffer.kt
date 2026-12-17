package com.nexustools.knode.codecs

import com.nexustools.knode.buffer.KNodeBuffer

/**
 * Cross-platform binary byte buffer with cursor tracking (`position`, `limit`, `capacity`, `byteOrder`),
 * indexed and sequential primitive I/O, encoding conversions, and zero-copy sharing with [KNodeBuffer].
 */
open class ByteBuffer(
    protected var backing: ByteArray,
    backingOffset: Int = 0,
    position: Int = 0,
    limit: Int = backing.size - backingOffset.coerceIn(0, backing.size),
    var byteOrder: ByteOrder = ByteOrder.LITTLE_ENDIAN
) {
    internal var backingOffset: Int = backingOffset.coerceIn(0, backing.size)
        private set

    private val availableCapacity: Int
        get() = (backing.size - this.backingOffset).coerceAtLeast(0)

    var position: Int = position.coerceIn(0, availableCapacity)
        set(value) {
            field = value.coerceIn(0, this.limit)
        }

    var limit: Int = limit.coerceIn(0, availableCapacity)
        set(value) {
            field = value.coerceIn(0, availableCapacity)
            if (position > field) {
                position = field
            }
        }

    init {
        if (this.position > this.limit) {
            this.position = this.limit
        }
    }

    val capacity: Int
        get() = availableCapacity

    val size: Int
        get() = limit

    val remaining: Int
        get() = (limit - position).coerceAtLeast(0)

    val hasRemaining: Boolean
        get() = position < limit

    val isEmpty: Boolean
        get() = limit == 0

    fun isNotEmpty(): Boolean = limit > 0

    internal fun internalArray(): ByteArray = backing

    internal fun internalOffset(): Int = backingOffset

    open fun clear(): ByteBuffer {
        position = 0
        limit = availableCapacity
        return this
    }

    open fun flip(): ByteBuffer {
        limit = position
        position = 0
        return this
    }

    open fun rewind(): ByteBuffer {
        position = 0
        return this
    }

    open fun compact(): ByteBuffer {
        val rem = remaining
        if (rem > 0 && position > 0) {
            backing.copyInto(
                destination = backing,
                destinationOffset = backingOffset,
                startIndex = backingOffset + position,
                endIndex = backingOffset + limit
            )
        }
        position = rem
        limit = availableCapacity
        return this
    }

    open fun ensureCapacity(minCapacity: Int) {
        if (minCapacity <= availableCapacity) return
        var newCap = maxOf(availableCapacity, 16)
        while (newCap < minCapacity) {
            newCap *= 2
        }
        val next = ByteArray(newCap)
        if (limit > 0) {
            backing.copyInto(
                destination = next,
                destinationOffset = 0,
                startIndex = backingOffset,
                endIndex = backingOffset + limit
            )
        }
        backing = next
        backingOffset = 0
    }

    operator fun get(index: Int): Byte = readByte(index)

    operator fun set(index: Int, value: Byte) {
        writeByte(index, value)
    }

    open fun get(): Byte {
        if (position >= limit) {
            throw IndexOutOfBoundsException("Buffer underflow at $position / $limit")
        }
        return backing[backingOffset + position++]
    }

    open fun get(dst: ByteArray, offset: Int = 0, length: Int = dst.size - offset): ByteBuffer {
        val cleanOffset = offset.coerceIn(0, dst.size)
        val cleanLen = length.coerceIn(0, dst.size - cleanOffset)
        if (cleanLen > remaining) {
            throw IndexOutOfBoundsException("Requested $cleanLen bytes, only $remaining remaining")
        }
        backing.copyInto(
            destination = dst,
            destinationOffset = cleanOffset,
            startIndex = backingOffset + position,
            endIndex = backingOffset + position + cleanLen
        )
        position += cleanLen
        return this
    }

    open fun put(value: Byte): ByteBuffer {
        if (position >= limit) {
            throw IndexOutOfBoundsException("Buffer overflow at $position / $limit")
        }
        backing[backingOffset + position++] = value
        return this
    }

    open fun put(src: ByteArray, offset: Int = 0, length: Int = src.size - offset): ByteBuffer {
        val cleanOffset = offset.coerceIn(0, src.size)
        val cleanLen = length.coerceIn(0, src.size - cleanOffset)
        if (cleanLen > remaining) {
            throw IndexOutOfBoundsException("Writing $cleanLen bytes exceeds remaining $remaining")
        }
        src.copyInto(
            destination = backing,
            destinationOffset = backingOffset + position,
            startIndex = cleanOffset,
            endIndex = cleanOffset + cleanLen
        )
        position += cleanLen
        return this
    }

    open fun put(src: ByteBuffer): ByteBuffer {
        val count = src.remaining
        if (count > remaining) {
            throw IndexOutOfBoundsException("Writing $count bytes exceeds remaining $remaining")
        }
        if (count > 0) {
            src.backing.copyInto(
                destination = backing,
                destinationOffset = backingOffset + position,
                startIndex = src.backingOffset + src.position,
                endIndex = src.backingOffset + src.limit
            )
            src.position += count
            position += count
        }
        return this
    }

    open fun readByte(): Byte = get()

    open fun readUByte(): UByte = readByte().toUByte()

    open fun readBoolean(): Boolean = readByte() != 0.toByte()

    open fun readShort(order: ByteOrder = byteOrder): Short {
        val v = readShort(position, order)
        position += 2
        return v
    }

    open fun readUShort(order: ByteOrder = byteOrder): UShort = readShort(order).toUShort()

    open fun readInt(order: ByteOrder = byteOrder): Int {
        val v = readInt(position, order)
        position += 4
        return v
    }

    open fun readUInt(order: ByteOrder = byteOrder): UInt = readInt(order).toUInt()

    open fun readUnsignedInt(byteCount: Int, order: ByteOrder = byteOrder): UInt {
        val v = readUnsignedInt(position, byteCount, order)
        position += byteCount
        return v
    }

    open fun readLong(order: ByteOrder = byteOrder): Long {
        val v = readLong(position, order)
        position += 8
        return v
    }

    open fun readULong(order: ByteOrder = byteOrder): ULong = readLong(order).toULong()

    open fun readFloat(order: ByteOrder = byteOrder): Float = Float.fromBits(readInt(order))

    open fun readDouble(order: ByteOrder = byteOrder): Double = Double.fromBits(readLong(order))

    open fun readBytes(count: Int): ByteArray {
        require(count >= 0) { "count must be non-negative: $count" }
        val out = ByteArray(count)
        if (count > 0) {
            get(out, 0, count)
        }
        return out
    }

    open fun writeByte(value: Byte): ByteBuffer = put(value)

    open fun writeUByte(value: UByte): ByteBuffer = put(value.toByte())

    open fun writeBoolean(value: Boolean): ByteBuffer = put(if (value) 1.toByte() else 0.toByte())

    open fun writeShort(value: Short, order: ByteOrder = byteOrder): ByteBuffer {
        writeShort(position, value, order)
        position += 2
        return this
    }

    open fun writeUShort(value: UShort, order: ByteOrder = byteOrder): ByteBuffer =
        writeShort(value.toShort(), order)

    open fun writeInt(value: Int, order: ByteOrder = byteOrder): ByteBuffer {
        writeInt(position, value, order)
        position += 4
        return this
    }

    open fun writeUInt(value: UInt, order: ByteOrder = byteOrder): ByteBuffer =
        writeInt(value.toInt(), order)

    open fun writeUnsignedInt(value: Int, byteCount: Int, order: ByteOrder = byteOrder): ByteBuffer {
        writeUnsignedInt(position, value, byteCount, order)
        position += byteCount
        return this
    }

    open fun writeLong(value: Long, order: ByteOrder = byteOrder): ByteBuffer {
        writeLong(position, value, order)
        position += 8
        return this
    }

    open fun writeULong(value: ULong, order: ByteOrder = byteOrder): ByteBuffer =
        writeLong(value.toLong(), order)

    open fun writeFloat(value: Float, order: ByteOrder = byteOrder): ByteBuffer =
        writeInt(value.toRawBits(), order)

    open fun writeDouble(value: Double, order: ByteOrder = byteOrder): ByteBuffer =
        writeLong(value.toRawBits(), order)

    open fun writeString(text: String, encoding: String = "utf8"): Int {
        val bytes = encodeString(text, encoding)
        put(bytes, 0, bytes.size)
        return bytes.size
    }

    open fun readByte(index: Int): Byte {
        checkBounds(index, 1)
        return backing[backingOffset + index]
    }

    open fun readUByte(index: Int): UByte = readByte(index).toUByte()

    open fun readBoolean(index: Int): Boolean = readByte(index) != 0.toByte()

    open fun readShort(index: Int, order: ByteOrder = byteOrder): Short {
        checkBounds(index, 2)
        val b = backing
        val base = backingOffset + index
        val v = if (order == ByteOrder.LITTLE_ENDIAN) {
            (b[base].toInt() and 0xFF) or ((b[base + 1].toInt() and 0xFF) shl 8)
        } else {
            ((b[base].toInt() and 0xFF) shl 8) or (b[base + 1].toInt() and 0xFF)
        }
        return v.toShort()
    }

    open fun readUShort(index: Int, order: ByteOrder = byteOrder): UShort =
        readShort(index, order).toUShort()

    open fun readInt(index: Int, order: ByteOrder = byteOrder): Int {
        checkBounds(index, 4)
        val b = backing
        val base = backingOffset + index
        return if (order == ByteOrder.LITTLE_ENDIAN) {
            (b[base].toInt() and 0xFF) or
                ((b[base + 1].toInt() and 0xFF) shl 8) or
                ((b[base + 2].toInt() and 0xFF) shl 16) or
                ((b[base + 3].toInt() and 0xFF) shl 24)
        } else {
            ((b[base].toInt() and 0xFF) shl 24) or
                ((b[base + 1].toInt() and 0xFF) shl 16) or
                ((b[base + 2].toInt() and 0xFF) shl 8) or
                (b[base + 3].toInt() and 0xFF)
        }
    }

    open fun readUInt(index: Int, order: ByteOrder = byteOrder): UInt =
        readInt(index, order).toUInt()

    open fun readUnsignedInt(index: Int, byteCount: Int, order: ByteOrder = byteOrder): UInt {
        require(byteCount in 1..4) { "byteCount must be in 1..4, got $byteCount" }
        checkBounds(index, byteCount)
        val base = backingOffset + index
        var result = 0L
        if (order == ByteOrder.BIG_ENDIAN) {
            for (i in 0 until byteCount) {
                result = (result shl 8) or (backing[base + i].toLong() and 0xFFL)
            }
        } else {
            for (i in (byteCount - 1) downTo 0) {
                result = (result shl 8) or (backing[base + i].toLong() and 0xFFL)
            }
        }
        return result.toUInt()
    }

    open fun readLong(index: Int, order: ByteOrder = byteOrder): Long {
        checkBounds(index, 8)
        val b = backing
        val base = backingOffset + index
        return if (order == ByteOrder.LITTLE_ENDIAN) {
            (b[base].toLong() and 0xFFL) or
                ((b[base + 1].toLong() and 0xFFL) shl 8) or
                ((b[base + 2].toLong() and 0xFFL) shl 16) or
                ((b[base + 3].toLong() and 0xFFL) shl 24) or
                ((b[base + 4].toLong() and 0xFFL) shl 32) or
                ((b[base + 5].toLong() and 0xFFL) shl 40) or
                ((b[base + 6].toLong() and 0xFFL) shl 48) or
                ((b[base + 7].toLong() and 0xFFL) shl 56)
        } else {
            ((b[base].toLong() and 0xFFL) shl 56) or
                ((b[base + 1].toLong() and 0xFFL) shl 48) or
                ((b[base + 2].toLong() and 0xFFL) shl 40) or
                ((b[base + 3].toLong() and 0xFFL) shl 32) or
                ((b[base + 4].toLong() and 0xFFL) shl 24) or
                ((b[base + 5].toLong() and 0xFFL) shl 16) or
                ((b[base + 6].toLong() and 0xFFL) shl 8) or
                (b[base + 7].toLong() and 0xFFL)
        }
    }

    open fun readULong(index: Int, order: ByteOrder = byteOrder): ULong =
        readLong(index, order).toULong()

    open fun readFloat(index: Int, order: ByteOrder = byteOrder): Float =
        Float.fromBits(readInt(index, order))

    open fun readDouble(index: Int, order: ByteOrder = byteOrder): Double =
        Double.fromBits(readLong(index, order))

    open fun writeByte(index: Int, value: Byte): ByteBuffer {
        checkBounds(index, 1)
        backing[backingOffset + index] = value
        return this
    }

    open fun writeUByte(index: Int, value: UByte): ByteBuffer = writeByte(index, value.toByte())

    open fun writeBoolean(index: Int, value: Boolean): ByteBuffer =
        writeByte(index, if (value) 1.toByte() else 0.toByte())

    open fun writeShort(index: Int, value: Short, order: ByteOrder = byteOrder): ByteBuffer {
        checkBounds(index, 2)
        val raw = value.toInt()
        val base = backingOffset + index
        if (order == ByteOrder.LITTLE_ENDIAN) {
            backing[base] = (raw and 0xFF).toByte()
            backing[base + 1] = ((raw ushr 8) and 0xFF).toByte()
        } else {
            backing[base] = ((raw ushr 8) and 0xFF).toByte()
            backing[base + 1] = (raw and 0xFF).toByte()
        }
        return this
    }

    open fun writeUShort(index: Int, value: UShort, order: ByteOrder = byteOrder): ByteBuffer =
        writeShort(index, value.toShort(), order)

    open fun writeInt(index: Int, value: Int, order: ByteOrder = byteOrder): ByteBuffer {
        checkBounds(index, 4)
        val base = backingOffset + index
        if (order == ByteOrder.LITTLE_ENDIAN) {
            backing[base] = (value and 0xFF).toByte()
            backing[base + 1] = ((value ushr 8) and 0xFF).toByte()
            backing[base + 2] = ((value ushr 16) and 0xFF).toByte()
            backing[base + 3] = ((value ushr 24) and 0xFF).toByte()
        } else {
            backing[base] = ((value ushr 24) and 0xFF).toByte()
            backing[base + 1] = ((value ushr 16) and 0xFF).toByte()
            backing[base + 2] = ((value ushr 8) and 0xFF).toByte()
            backing[base + 3] = (value and 0xFF).toByte()
        }
        return this
    }

    open fun writeUInt(index: Int, value: UInt, order: ByteOrder = byteOrder): ByteBuffer =
        writeInt(index, value.toInt(), order)

    open fun writeUnsignedInt(
        index: Int,
        value: Int,
        byteCount: Int,
        order: ByteOrder = byteOrder
    ): ByteBuffer {
        require(byteCount in 1..4) { "byteCount must be in 1..4, got $byteCount" }
        checkBounds(index, byteCount)
        val base = backingOffset + index
        if (order == ByteOrder.BIG_ENDIAN) {
            for (i in 0 until byteCount) {
                val shift = (byteCount - 1 - i) * 8
                backing[base + i] = ((value ushr shift) and 0xFF).toByte()
            }
        } else {
            for (i in 0 until byteCount) {
                val shift = i * 8
                backing[base + i] = ((value ushr shift) and 0xFF).toByte()
            }
        }
        return this
    }

    open fun writeLong(index: Int, value: Long, order: ByteOrder = byteOrder): ByteBuffer {
        checkBounds(index, 8)
        val base = backingOffset + index
        if (order == ByteOrder.LITTLE_ENDIAN) {
            backing[base] = (value and 0xFFL).toByte()
            backing[base + 1] = ((value ushr 8) and 0xFFL).toByte()
            backing[base + 2] = ((value ushr 16) and 0xFFL).toByte()
            backing[base + 3] = ((value ushr 24) and 0xFFL).toByte()
            backing[base + 4] = ((value ushr 32) and 0xFFL).toByte()
            backing[base + 5] = ((value ushr 40) and 0xFFL).toByte()
            backing[base + 6] = ((value ushr 48) and 0xFFL).toByte()
            backing[base + 7] = ((value ushr 56) and 0xFFL).toByte()
        } else {
            backing[base] = ((value ushr 56) and 0xFFL).toByte()
            backing[base + 1] = ((value ushr 48) and 0xFFL).toByte()
            backing[base + 2] = ((value ushr 40) and 0xFFL).toByte()
            backing[base + 3] = ((value ushr 32) and 0xFFL).toByte()
            backing[base + 4] = ((value ushr 24) and 0xFFL).toByte()
            backing[base + 5] = ((value ushr 16) and 0xFFL).toByte()
            backing[base + 6] = ((value ushr 8) and 0xFFL).toByte()
            backing[base + 7] = (value and 0xFFL).toByte()
        }
        return this
    }

    open fun writeULong(index: Int, value: ULong, order: ByteOrder = byteOrder): ByteBuffer =
        writeLong(index, value.toLong(), order)

    open fun writeFloat(index: Int, value: Float, order: ByteOrder = byteOrder): ByteBuffer =
        writeInt(index, value.toRawBits(), order)

    open fun writeDouble(index: Int, value: Double, order: ByteOrder = byteOrder): ByteBuffer =
        writeLong(index, value.toRawBits(), order)

    open fun slice(): ByteBuffer =
        ByteBuffer(
            backing = backing,
            backingOffset = backingOffset + position,
            position = 0,
            limit = remaining,
            byteOrder = byteOrder
        )

    open fun slice(startIndex: Int, endIndex: Int = limit): ByteBuffer {
        val cleanStart = startIndex.coerceIn(0, limit)
        val cleanEnd = endIndex.coerceIn(cleanStart, limit)
        return ByteBuffer(
            backing = backing,
            backingOffset = backingOffset + cleanStart,
            position = 0,
            limit = cleanEnd - cleanStart,
            byteOrder = byteOrder
        )
    }

    open fun duplicate(): ByteBuffer =
        ByteBuffer(
            backing = backing,
            backingOffset = backingOffset,
            position = position,
            limit = limit,
            byteOrder = byteOrder
        )

    open fun copy(): ByteBuffer {
        val copied = toByteArray()
        return ByteBuffer(copied, backingOffset = 0, position = 0, limit = copied.size, byteOrder = byteOrder)
    }

    open fun fill(value: Byte, startIndex: Int = 0, endIndex: Int = limit): ByteBuffer {
        val cleanStart = startIndex.coerceIn(0, limit)
        val cleanEnd = endIndex.coerceIn(cleanStart, limit)
        backing.fill(value, backingOffset + cleanStart, backingOffset + cleanEnd)
        return this
    }

    open fun indexOf(value: Byte, fromIndex: Int = position): Int {
        for (i in fromIndex.coerceAtLeast(0) until limit) {
            if (backing[backingOffset + i] == value) return i
        }
        return -1
    }

    open fun toByteArray(): ByteArray = toByteArray(0, limit)

    open fun toByteArray(startIndex: Int, endIndex: Int): ByteArray {
        val cleanStart = startIndex.coerceIn(0, limit)
        val cleanEnd = endIndex.coerceIn(cleanStart, limit)
        return backing.copyOfRange(backingOffset + cleanStart, backingOffset + cleanEnd)
    }

    open fun remainingByteArray(): ByteArray = toByteArray(position, limit)

    /**
     * Returns a zero-copy [KNodeBuffer] sharing this buffer's underlying [ByteArray] over `[0, limit)`.
     */
    fun toKNodeBuffer(): KNodeBuffer =
        if (limit == 0) KNodeBuffer.EMPTY else KNodeBuffer.wrap(backing, backingOffset, limit)

    /**
     * Returns a zero-copy [KNodeBuffer] sharing this buffer's underlying [ByteArray] over `[position, limit)`.
     */
    fun remainingToKNodeBuffer(): KNodeBuffer =
        if (remaining == 0) KNodeBuffer.EMPTY else KNodeBuffer.wrap(backing, backingOffset + position, remaining)

    fun toHexString(startIndex: Int = 0, endIndex: Int = limit): String {
        val cleanStart = startIndex.coerceIn(0, limit)
        val cleanEnd = endIndex.coerceIn(cleanStart, limit)
        val hex = "0123456789abcdef"
        val sb = StringBuilder((cleanEnd - cleanStart) * 2)
        for (i in cleanStart until cleanEnd) {
            val v = backing[backingOffset + i].toInt() and 0xFF
            sb.append(hex[v ushr 4])
            sb.append(hex[v and 0x0F])
        }
        return sb.toString()
    }

    fun toBase64(startIndex: Int = 0, endIndex: Int = limit): String {
        val cleanStart = startIndex.coerceIn(0, limit)
        val cleanEnd = endIndex.coerceIn(cleanStart, limit)
        return encodeBase64(backing, backingOffset + cleanStart, backingOffset + cleanEnd)
    }

    fun toString(encoding: String, startIndex: Int = 0, endIndex: Int = limit): String {
        val cleanStart = startIndex.coerceIn(0, limit)
        val cleanEnd = endIndex.coerceIn(cleanStart, limit)
        val absStart = backingOffset + cleanStart
        val absEnd = backingOffset + cleanEnd
        if (encoding == "utf8" || encoding == "utf-8") {
            return backing.decodeToString(absStart, absEnd)
        }
        return when (encoding.trim().lowercase()) {
            "utf8", "utf-8" -> backing.decodeToString(absStart, absEnd)
            "ascii", "us-ascii" -> {
                val sb = StringBuilder(cleanEnd - cleanStart)
                for (i in absStart until absEnd) {
                    sb.append((backing[i].toInt() and 0x7F).toChar())
                }
                sb.toString()
            }
            "latin1", "iso-8859-1" -> {
                val sb = StringBuilder(cleanEnd - cleanStart)
                for (i in absStart until absEnd) {
                    sb.append((backing[i].toInt() and 0xFF).toChar())
                }
                sb.toString()
            }
            "utf16le", "utf-16le" -> {
                val count = (cleanEnd - cleanStart) / 2
                val sb = StringBuilder(count)
                for (i in 0 until count) {
                    val idx = absStart + i * 2
                    val lo = backing[idx].toInt() and 0xFF
                    val hi = backing[idx + 1].toInt() and 0xFF
                    sb.append(((hi shl 8) or lo).toChar())
                }
                sb.toString()
            }
            "utf16be", "utf-16be", "utf16", "utf-16" -> {
                val count = (cleanEnd - cleanStart) / 2
                val sb = StringBuilder(count)
                for (i in 0 until count) {
                    val idx = absStart + i * 2
                    val hi = backing[idx].toInt() and 0xFF
                    val lo = backing[idx + 1].toInt() and 0xFF
                    sb.append(((hi shl 8) or lo).toChar())
                }
                sb.toString()
            }
            "hex" -> toHexString(cleanStart, cleanEnd)
            "base64" -> encodeBase64(backing, absStart, absEnd)
            else -> backing.decodeToString(absStart, absEnd)
        }
    }

    override fun toString(): String = toString("utf8")

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ByteBuffer) return false
        if (limit != other.limit) return false
        for (i in 0 until limit) {
            if (backing[backingOffset + i] != other.backing[other.backingOffset + i]) return false
        }
        return true
    }

    override fun hashCode(): Int {
        var result = 1
        for (i in 0 until limit) {
            result = 31 * result + backing[backingOffset + i]
        }
        return result
    }

    private fun checkBounds(index: Int, byteCount: Int) {
        if (index < 0 || index > availableCapacity - byteCount) {
            throw IndexOutOfBoundsException(
                "Index $index (+$byteCount) out of bounds for capacity $availableCapacity"
            )
        }
    }

    companion object {
        val EMPTY: ByteBuffer = ByteBuffer(ByteArray(0))

        fun allocate(capacity: Int, byteOrder: ByteOrder = ByteOrder.LITTLE_ENDIAN): ByteBuffer {
            val safeCap = capacity.coerceAtLeast(0)
            return ByteBuffer(ByteArray(safeCap), backingOffset = 0, position = 0, limit = safeCap, byteOrder = byteOrder)
        }

        fun wrap(
            bytes: ByteArray,
            offset: Int = 0,
            length: Int = bytes.size - offset.coerceIn(0, bytes.size),
            byteOrder: ByteOrder = ByteOrder.LITTLE_ENDIAN
        ): ByteBuffer {
            val cleanOffset = offset.coerceIn(0, bytes.size)
            val cleanLength = length.coerceIn(0, bytes.size - cleanOffset)
            return ByteBuffer(
                backing = bytes,
                backingOffset = cleanOffset,
                position = 0,
                limit = cleanLength,
                byteOrder = byteOrder
            )
        }

        /**
         * Wraps a [KNodeBuffer] directly in a zero-copy [ByteBuffer] view sharing the same backing array.
         */
        fun wrap(
            buffer: KNodeBuffer,
            byteOrder: ByteOrder = ByteOrder.LITTLE_ENDIAN
        ): ByteBuffer = ByteBuffer(
            backing = buffer.backing,
            backingOffset = buffer.byteOffset,
            position = 0,
            limit = buffer.length,
            byteOrder = byteOrder
        )

        /**
         * Encodes [text] into a new [ByteBuffer] using [encoding].
         */
        fun fromString(
            text: String,
            encoding: String = "utf8",
            byteOrder: ByteOrder = ByteOrder.LITTLE_ENDIAN
        ): ByteBuffer = wrap(encodeString(text, encoding), byteOrder = byteOrder)

        /**
         * Decodes hexadecimal text into a [ByteBuffer].
         */
        fun fromHex(hex: String, byteOrder: ByteOrder = ByteOrder.LITTLE_ENDIAN): ByteBuffer =
            wrap(decodeHex(hex), byteOrder = byteOrder)

        /**
         * Decodes Base64/Base64URL text into a [ByteBuffer].
         */
        fun fromBase64(encoded: String, byteOrder: ByteOrder = ByteOrder.LITTLE_ENDIAN): ByteBuffer =
            wrap(decodeBase64(encoded), byteOrder = byteOrder)

        fun encodeString(text: String, encoding: String = "utf8"): ByteArray =
            when (encoding.trim().lowercase()) {
                "utf8", "utf-8" -> text.encodeToByteArray()
                "ascii", "us-ascii" -> ByteArray(text.length) { i -> (text[i].code and 0x7F).toByte() }
                "latin1", "iso-8859-1" -> ByteArray(text.length) { i -> (text[i].code and 0xFF).toByte() }
                "utf16le", "utf-16le" -> {
                    val out = ByteArray(text.length * 2)
                    for (i in text.indices) {
                        val code = text[i].code
                        out[i * 2] = (code and 0xFF).toByte()
                        out[i * 2 + 1] = ((code ushr 8) and 0xFF).toByte()
                    }
                    out
                }
                "utf16be", "utf-16be", "utf16", "utf-16" -> {
                    val out = ByteArray(text.length * 2)
                    for (i in text.indices) {
                        val code = text[i].code
                        out[i * 2] = ((code ushr 8) and 0xFF).toByte()
                        out[i * 2 + 1] = (code and 0xFF).toByte()
                    }
                    out
                }
                "hex" -> decodeHex(text)
                "base64", "base64url" -> decodeBase64(text)
                else -> text.encodeToByteArray()
            }

        private fun encodeBase64(bytes: ByteArray, startIndex: Int, endIndex: Int): String {
            val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
            val length = endIndex - startIndex
            if (length <= 0) return ""
            val sb = StringBuilder(((length + 2) / 3) * 4)
            var i = startIndex
            while (i < endIndex) {
                val b0 = bytes[i++].toInt() and 0xFF
                val hasB1 = i < endIndex
                val b1 = if (hasB1) (bytes[i++].toInt() and 0xFF) else 0
                val hasB2 = i < endIndex
                val b2 = if (hasB2) (bytes[i++].toInt() and 0xFF) else 0

                val triple = (b0 shl 16) or (b1 shl 8) or b2
                sb.append(chars[(triple ushr 18) and 0x3F])
                sb.append(chars[(triple ushr 12) and 0x3F])
                sb.append(if (hasB1) chars[(triple ushr 6) and 0x3F] else '=')
                sb.append(if (hasB2) chars[triple and 0x3F] else '=')
            }
            return sb.toString()
        }

        private fun decodeBase64(encoded: String): ByteArray {
            val clean = encoded.filter { !it.isWhitespace() }
            if (clean.isEmpty()) return ByteArray(0)
            val table = IntArray(128) { -1 }
            val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
            for (idx in chars.indices) {
                table[chars[idx].code] = idx
            }
            table['-'.code] = 62
            table['_'.code] = 63
            val out = ArrayList<Byte>((clean.length * 3) / 4)
            var i = 0
            while (i + 1 < clean.length) {
                val c0 = clean[i].code.let { if (it < 128) table[it] else -1 }
                val c1 = clean[i + 1].code.let { if (it < 128) table[it] else -1 }
                val c2 = if (i + 2 >= clean.length || clean[i + 2] == '=') -2 else {
                    clean[i + 2].code.let { if (it < 128) table[it] else -1 }
                }
                val c3 = if (i + 3 >= clean.length || clean[i + 3] == '=') -2 else {
                    clean[i + 3].code.let { if (it < 128) table[it] else -1 }
                }
                if (c0 < 0 || c1 < 0) break
                val b0 = (c0 shl 2) or (c1 ushr 4)
                out.add((b0 and 0xFF).toByte())
                if (c2 >= 0) {
                    val b1 = ((c1 and 0x0F) shl 4) or (c2 ushr 2)
                    out.add((b1 and 0xFF).toByte())
                    if (c3 >= 0) {
                        val b2 = ((c2 and 0x03) shl 6) or c3
                        out.add((b2 and 0xFF).toByte())
                    }
                }
                i += 4
            }
            return out.toByteArray()
        }

        private fun decodeHex(hex: String): ByteArray {
            val clean = hex.filter { !it.isWhitespace() }
            val len = clean.length / 2
            val out = ByteArray(len)
            for (i in 0 until len) {
                val hi = hexDigitValue(clean[i * 2])
                val lo = hexDigitValue(clean[i * 2 + 1])
                out[i] = ((hi shl 4) or lo).toByte()
            }
            return out
        }

        private fun hexDigitValue(ch: Char): Int = when (ch) {
            in '0'..'9' -> ch - '0'
            in 'a'..'f' -> ch - 'a' + 10
            in 'A'..'F' -> ch - 'A' + 10
            else -> 0
        }
    }
}
