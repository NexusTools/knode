package com.nexustools.knode.codecs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.promise.KNodePromise
import kotlin.reflect.KClass

/**
 * Cross-platform binary JSON encoder and decoder (`BinaryJson`) implementing GenericUI's
 * 13-tag big-endian binary format (`0x00`..`0x0C`) as well as framed `BTF1` envelopes (`0x0D`..`0x0F`
 * for `UInt64`, `Date`, and `Uid` preservation).
 */
object BinaryJson {

    const val TYPE_NULL: Byte = 0x00
    const val TYPE_BOOLEAN: Byte = 0x01
    const val TYPE_BYTE: Byte = 0x02
    const val TYPE_SHORT: Byte = 0x03
    const val TYPE_INT: Byte = 0x04
    const val TYPE_LONG: Byte = 0x05
    const val TYPE_FLOAT: Byte = 0x06
    const val TYPE_DOUBLE: Byte = 0x07
    const val TYPE_STRING: Byte = 0x08
    const val TYPE_ARRAY: Byte = 0x09
    const val TYPE_MAP: Byte = 0x0A
    const val TYPE_OBJECT: Byte = 0x0B
    const val TYPE_BYTES: Byte = 0x0C

    /** Extended tags emitted only inside `BTF1` envelopes. */
    const val TYPE_UINT64: Byte = 0x0D
    const val TYPE_DATE: Byte = 0x0E
    const val TYPE_UID: Byte = 0x0F

    val BTF1_MAGIC: ByteArray = byteArrayOf(0x42, 0x54, 0x46, 0x31) // "BTF1"

    private const val MAX_DECODE_DEPTH = 512

    fun encodeValue(value: BinaryValue, out: WritableByteBuffer) {
        writeValue(out, value, extendedTags = false)
    }

    fun encode(value: Any?, out: WritableByteBuffer) {
        encodeValue(BinaryObjectCodec.toValue(value), out)
    }

    fun encodeValue(value: BinaryValue): ByteArray =
        WritableByteBuffer(initialCapacity = 256, byteOrder = ByteOrder.BIG_ENDIAN)
            .also { encodeValue(value, it) }
            .toByteArray()

    fun encodeValueToBuffer(value: BinaryValue): ByteBuffer =
        WritableByteBuffer(initialCapacity = 256, byteOrder = ByteOrder.BIG_ENDIAN)
            .also { encodeValue(value, it) }
            .toByteBuffer()

    fun encodeValueToKNodeBuffer(value: BinaryValue): KNodeBuffer =
        WritableByteBuffer(initialCapacity = 256, byteOrder = ByteOrder.BIG_ENDIAN)
            .also { encodeValue(value, it) }
            .toKNodeBuffer()

    fun encode(value: Any?): ByteArray =
        encodeValue(BinaryObjectCodec.toValue(value))

    fun encodeToBuffer(value: Any?): ByteBuffer =
        encodeValueToBuffer(BinaryObjectCodec.toValue(value))

    fun encodeToKNodeBuffer(value: Any?): KNodeBuffer =
        encodeValueToKNodeBuffer(BinaryObjectCodec.toValue(value))

    /**
     * Encodes [value] with a 4-byte `"BTF1"` magic header and full extended tag support
     * (`UINT64`, `DATE`, `UID` preserved losslessly).
     */
    fun encodeBtf1Value(value: BinaryValue): ByteArray =
        WritableByteBuffer(initialCapacity = 256, byteOrder = ByteOrder.BIG_ENDIAN)
            .also { out ->
                out.writeBytes(BTF1_MAGIC)
                writeValue(out, value, extendedTags = true)
            }
            .toByteArray()

    fun encodeBtf1(value: Any?): ByteArray =
        encodeBtf1Value(BinaryObjectCodec.toValue(value))

    fun encodeValuePromise(
        value: BinaryValue,
        writable: KNodeWritable,
        endStream: Boolean = false
    ): KNodePromise<Unit> {
        val buf = encodeValueToKNodeBuffer(value)
        return if (endStream) {
            writable.end(buf)
        } else {
            writable.write(buf)
            writable.flush()
        }
    }

    fun encodePromise(
        value: Any?,
        writable: KNodeWritable,
        endStream: Boolean = false
    ): KNodePromise<Unit> = encodeValuePromise(BinaryObjectCodec.toValue(value), writable, endStream)

    suspend fun encodeValueAsync(
        value: BinaryValue,
        writable: KNodeWritable,
        endStream: Boolean = false
    ) {
        encodeValuePromise(value, writable, endStream).await()
    }

    suspend fun encodeAsync(
        value: Any?,
        writable: KNodeWritable,
        endStream: Boolean = false
    ) {
        encodePromise(value, writable, endStream).await()
    }

    fun <T : Any> encodeDataClass(value: T, targetClass: KClass<T>): ByteArray {
        val bv = BinaryCodecRegistry.encode(value, targetClass)
            ?: BinaryObjectCodec.toValue(value)
        return encodeValue(bv)
    }

    inline fun <reified T : Any> encodeDataClass(value: T): ByteArray =
        encodeDataClass(value, T::class)

    fun <T : Any> decodeDataClass(bytes: ByteArray, targetClass: KClass<T>): T? {
        val bv = decodeValueOrNull(bytes) ?: return null
        if (bv.isNull) return null
        return BinaryObjectCodec.fromValue(bv, targetClass, defaultValue = null)
    }

    inline fun <reified T : Any> decodeDataClass(bytes: ByteArray): T? =
        decodeDataClass(bytes, T::class)

    fun isBinaryJson(bytes: ByteArray): Boolean = decodeValueOrNull(bytes) != null

    fun isBinaryJson(buffer: ByteBuffer): Boolean {
        if (!buffer.hasRemaining) return false
        val savedPos = buffer.position
        val ok = decodeValueOrNull(buffer) != null
        buffer.position = savedPos
        return ok
    }

    fun isBinaryJson(buffer: KNodeBuffer): Boolean =
        isBinaryJson(ByteBuffer.wrap(buffer, ByteOrder.BIG_ENDIAN))

    fun isBtf1(bytes: ByteArray): Boolean {
        if (bytes.size < 5) return false
        for (i in 0 until 4) {
            if (bytes[i] != BTF1_MAGIC[i]) return false
        }
        return decodeBtf1OrNull(bytes) != null
    }

    fun decodeValueOrNull(bytes: ByteArray): BinaryValue? {
        if (bytes.isEmpty()) return null
        return decodeValueOrNull(ByteBuffer.wrap(bytes, byteOrder = ByteOrder.BIG_ENDIAN))
    }

    fun decodeValueOrNull(buffer: KNodeBuffer): BinaryValue? {
        if (buffer.length == 0) return null
        return decodeValueOrNull(ByteBuffer.wrap(buffer, ByteOrder.BIG_ENDIAN))
    }

    fun decodeValueOrNull(buffer: ByteBuffer): BinaryValue? {
        if (!buffer.hasRemaining) return null
        val cursor = StrictReadCursor(buffer, buffer.position, buffer.limit)
        val decoded = readValueStrictOrNull(cursor, depth = 0, allowExtended = false) ?: return null
        if (cursor.position != buffer.limit) return null
        buffer.position = cursor.position
        return decoded
    }

    fun decodeBtf1OrNull(bytes: ByteArray): BinaryValue? {
        if (bytes.size < 5) return null
        for (i in 0 until 4) {
            if (bytes[i] != BTF1_MAGIC[i]) return null
        }
        val buf = ByteBuffer.wrap(bytes, offset = 4, length = bytes.size - 4, byteOrder = ByteOrder.BIG_ENDIAN)
        val cursor = StrictReadCursor(buf, 0, buf.limit)
        val decoded = readValueStrictOrNull(cursor, depth = 0, allowExtended = true) ?: return null
        return if (cursor.position == buf.limit) decoded else null
    }

    fun decodeValue(bytes: ByteArray): BinaryValue {
        if (bytes.isEmpty()) return BinaryValue.Null
        return decodeValue(ByteBuffer.wrap(bytes, byteOrder = ByteOrder.BIG_ENDIAN))
    }

    fun decodeValue(buffer: KNodeBuffer): BinaryValue {
        if (buffer.length == 0) return BinaryValue.Null
        return decodeValue(ByteBuffer.wrap(buffer, ByteOrder.BIG_ENDIAN))
    }

    fun decodeValue(buffer: ByteBuffer): BinaryValue {
        if (!buffer.hasRemaining) return BinaryValue.Null
        val reader = ReadableByteBuffer(buffer, buffer.position, ByteOrder.BIG_ENDIAN)
        val result = decodeValue(reader)
        buffer.position = reader.position.coerceIn(0, buffer.limit)
        return result
    }

    fun decodeValue(reader: ReadableByteBuffer): BinaryValue =
        readLenientFromReader(reader, depth = 0)

    fun decode(bytes: ByteArray): Any? = decodeValue(bytes).toPlainValue()

    fun decode(buffer: ByteBuffer): Any? = decodeValue(buffer).toPlainValue()

    fun decode(buffer: KNodeBuffer): Any? = decodeValue(buffer).toPlainValue()

    fun decodeBtf1(bytes: ByteArray): BinaryValue =
        decodeBtf1OrNull(bytes) ?: BinaryValue.Null

    fun decodeAnyOrNull(bytes: ByteArray): BinaryValue? =
        if (bytes.size >= 5 && bytes[0] == BTF1_MAGIC[0] && bytes[1] == BTF1_MAGIC[1] &&
            bytes[2] == BTF1_MAGIC[2] && bytes[3] == BTF1_MAGIC[3]
        ) {
            decodeBtf1OrNull(bytes)
        } else {
            decodeValueOrNull(bytes)
        }

    fun <T : Any> decodeAs(
        bytes: ByteArray,
        targetClass: KClass<T>,
        defaultValue: T? = null
    ): T? {
        val bv = decodeValueOrNull(bytes) ?: return defaultValue
        return BinaryObjectCodec.fromValue(bv, targetClass, defaultValue)
    }

    fun <T : Any> decodeAs(
        buffer: ByteBuffer,
        targetClass: KClass<T>,
        defaultValue: T? = null
    ): T? {
        val bv = decodeValueOrNull(buffer) ?: return defaultValue
        return BinaryObjectCodec.fromValue(bv, targetClass, defaultValue)
    }

    inline fun <reified T : Any> decodeAs(
        bytes: ByteArray,
        defaultValue: T? = null
    ): T? = decodeAs(bytes, T::class, defaultValue)

    inline fun <reified T : Any> decodeAs(
        buffer: ByteBuffer,
        defaultValue: T? = null
    ): T? = decodeAs(buffer, T::class, defaultValue)

    fun decodeValuePromise(readable: KNodeReadable): KNodePromise<BinaryValue> =
        readable.readAll().then { buf ->
            decodeAnyOrNull(buf.toByteArray()) ?: decodeValue(buf)
        }

    fun decodePromise(readable: KNodeReadable): KNodePromise<Any?> =
        decodeValuePromise(readable).then { it.toPlainValue() }

    suspend fun decodeValue(readable: KNodeReadable): BinaryValue =
        decodeValuePromise(readable).await()

    suspend fun decode(readable: KNodeReadable): Any? =
        decodeValue(readable).toPlainValue()

    suspend fun <T : Any> decodeAs(
        readable: KNodeReadable,
        targetClass: KClass<T>,
        defaultValue: T? = null
    ): T? {
        val buf = readable.readAll().await()
        val bv = decodeAnyOrNull(buf.toByteArray()) ?: return defaultValue
        if (bv.isNull) return defaultValue
        return BinaryObjectCodec.fromValue(bv, targetClass, defaultValue)
    }

    suspend inline fun <reified T : Any> decodeAs(
        readable: KNodeReadable,
        defaultValue: T? = null
    ): T? = decodeAs(readable, T::class, defaultValue)

    private fun writeValue(out: WritableByteBuffer, value: BinaryValue, extendedTags: Boolean) {
        when (value.kind) {
            BinaryValueKind.NULL -> out.writeByte(TYPE_NULL)
            BinaryValueKind.BOOLEAN -> {
                out.writeByte(TYPE_BOOLEAN)
                out.writeBoolean(value.booleanValue == true)
            }
            BinaryValueKind.INT8 -> {
                out.writeByte(TYPE_BYTE)
                out.writeByte(value.asByte())
            }
            BinaryValueKind.INT16 -> {
                out.writeByte(TYPE_SHORT)
                out.writeShort(value.asShort(), ByteOrder.BIG_ENDIAN)
            }
            BinaryValueKind.INT32 -> {
                out.writeByte(TYPE_INT)
                out.writeInt(value.asInt(), ByteOrder.BIG_ENDIAN)
            }
            BinaryValueKind.INT64 -> {
                out.writeByte(TYPE_LONG)
                out.writeLong(value.asLong(), ByteOrder.BIG_ENDIAN)
            }
            BinaryValueKind.UINT64 -> {
                out.writeByte(if (extendedTags) TYPE_UINT64 else TYPE_LONG)
                out.writeULong(value.unsignedLongValue ?: 0UL, ByteOrder.BIG_ENDIAN)
            }
            BinaryValueKind.DATE -> {
                out.writeByte(if (extendedTags) TYPE_DATE else TYPE_LONG)
                out.writeLong(value.dateEpochMillis ?: 0L, ByteOrder.BIG_ENDIAN)
            }
            BinaryValueKind.UID -> {
                out.writeByte(if (extendedTags) TYPE_UID else TYPE_LONG)
                out.writeULong(value.uidValue ?: 0UL, ByteOrder.BIG_ENDIAN)
            }
            BinaryValueKind.FLOAT32 -> {
                out.writeByte(TYPE_FLOAT)
                out.writeFloat(value.asFloat(), ByteOrder.BIG_ENDIAN)
            }
            BinaryValueKind.FLOAT64 -> {
                out.writeByte(TYPE_DOUBLE)
                out.writeDouble(value.asDouble(), ByteOrder.BIG_ENDIAN)
            }
            BinaryValueKind.STRING -> {
                out.writeByte(TYPE_STRING)
                writeUtf8(out, value.stringValue ?: "")
            }
            BinaryValueKind.BYTES -> {
                out.writeByte(TYPE_BYTES)
                writeLengthPrefixedBytes(out, value.bytesOrNull() ?: ByteArray(0))
            }
            BinaryValueKind.ARRAY -> {
                out.writeByte(TYPE_ARRAY)
                out.writeInt(value.arrayElements.size, ByteOrder.BIG_ENDIAN)
                for (item in value.arrayElements) {
                    writeValue(out, item, extendedTags)
                }
            }
            BinaryValueKind.MAP -> {
                out.writeByte(TYPE_MAP)
                out.writeInt(value.mapEntries.size, ByteOrder.BIG_ENDIAN)
                for ((k, v) in value.mapEntries) {
                    writeUtf8(out, k)
                    writeValue(out, v, extendedTags)
                }
            }
            BinaryValueKind.OBJECT -> {
                out.writeByte(TYPE_OBJECT)
                out.writeInt(value.mapEntries.size, ByteOrder.BIG_ENDIAN)
                for ((k, v) in value.mapEntries) {
                    writeUtf8(out, k)
                    writeValue(out, v, extendedTags)
                }
            }
        }
    }

    private fun writeUtf8(out: WritableByteBuffer, text: String) {
        writeLengthPrefixedBytes(out, text.encodeToByteArray())
    }

    private fun writeLengthPrefixedBytes(out: WritableByteBuffer, bytes: ByteArray) {
        out.writeInt(bytes.size, ByteOrder.BIG_ENDIAN)
        if (bytes.isNotEmpty()) {
            out.writeBytes(bytes, 0, bytes.size)
        }
    }

    private fun readLenientFromReader(reader: ReadableByteBuffer, depth: Int): BinaryValue {
        if (depth > MAX_DECODE_DEPTH) return BinaryValue.Null
        val tag = reader.nextByteOrNull() ?: return BinaryValue.Null
        return when (tag) {
            TYPE_NULL -> BinaryValue.Null
            TYPE_BOOLEAN -> BinaryValue.ofBoolean((reader.nextByteOrNull() ?: 0.toByte()) != 0.toByte())
            TYPE_BYTE -> BinaryValue.ofInt8(reader.nextByteOrNull() ?: 0)
            TYPE_SHORT -> {
                val buf = reader.tryReadFully(2) ?: return BinaryValue.ofInt16(0)
                BinaryValue.ofInt16(buf.readShort(0, ByteOrder.BIG_ENDIAN))
            }
            TYPE_INT -> {
                val buf = reader.tryReadFully(4) ?: return BinaryValue.ofInt32(0)
                BinaryValue.ofInt32(buf.readInt(0, ByteOrder.BIG_ENDIAN))
            }
            TYPE_LONG -> {
                val buf = reader.tryReadFully(8) ?: return BinaryValue.ofInt64(0L)
                BinaryValue.ofInt64(buf.readLong(0, ByteOrder.BIG_ENDIAN))
            }
            TYPE_UINT64 -> {
                val buf = reader.tryReadFully(8) ?: return BinaryValue.ofUInt64(0UL)
                BinaryValue.ofUInt64(buf.readULong(0, ByteOrder.BIG_ENDIAN))
            }
            TYPE_DATE -> {
                val buf = reader.tryReadFully(8) ?: return BinaryValue.ofDate(0L)
                BinaryValue.ofDate(buf.readLong(0, ByteOrder.BIG_ENDIAN))
            }
            TYPE_UID -> {
                val buf = reader.tryReadFully(8) ?: return BinaryValue.ofUid(0UL)
                BinaryValue.ofUid(buf.readULong(0, ByteOrder.BIG_ENDIAN))
            }
            TYPE_FLOAT -> {
                val buf = reader.tryReadFully(4) ?: return BinaryValue.ofFloat32(0f)
                BinaryValue.ofFloat32(buf.readFloat(0, ByteOrder.BIG_ENDIAN))
            }
            TYPE_DOUBLE -> {
                val buf = reader.tryReadFully(8) ?: return BinaryValue.ofFloat64(0.0)
                BinaryValue.ofFloat64(buf.readDouble(0, ByteOrder.BIG_ENDIAN))
            }
            TYPE_STRING -> BinaryValue.ofString(readLenientUtf8(reader))
            TYPE_BYTES -> BinaryValue.ofBytes(readLenientLengthPrefixedBytes(reader))
            TYPE_ARRAY -> {
                val countBuf = reader.tryReadFully(4) ?: return BinaryValue.ofArray(emptyList())
                val count = countBuf.readInt(0, ByteOrder.BIG_ENDIAN)
                if (count <= 0 || count > reader.remaining) return BinaryValue.ofArray(emptyList())
                val list = ArrayList<BinaryValue>(minOf(count, 256))
                for (i in 0 until count) {
                    if (!reader.hasRemaining) break
                    list.add(readLenientFromReader(reader, depth + 1))
                }
                BinaryValue.ofArray(list)
            }
            TYPE_MAP, TYPE_OBJECT -> {
                val emptyVal = if (tag == TYPE_MAP) BinaryValue.ofMap(emptyMap()) else BinaryValue.ofObject(emptyMap())
                val countBuf = reader.tryReadFully(4) ?: return emptyVal
                val count = countBuf.readInt(0, ByteOrder.BIG_ENDIAN)
                if (count <= 0 || count.toLong() * 5L > reader.remaining.toLong()) return emptyVal
                val entries = LinkedHashMap<String, BinaryValue>(minOf(count, 256))
                for (i in 0 until count) {
                    if (!reader.hasRemaining) break
                    val key = readLenientUtf8(reader)
                    val value = readLenientFromReader(reader, depth + 1)
                    entries[key] = value
                }
                if (tag == TYPE_MAP) BinaryValue.ofMap(entries) else BinaryValue.ofObject(entries)
            }
            else -> BinaryValue.Null
        }
    }

    private fun readLenientUtf8(reader: ReadableByteBuffer): String =
        readLenientLengthPrefixedBytes(reader).decodeToString()

    private fun readLenientLengthPrefixedBytes(reader: ReadableByteBuffer): ByteArray {
        val lenBuf = reader.tryReadFully(4) ?: return ByteArray(0)
        val len = lenBuf.readInt(0, ByteOrder.BIG_ENDIAN)
        if (len <= 0 || len > reader.remaining) return ByteArray(0)
        val payload = reader.tryReadFully(len) ?: return ByteArray(0)
        return payload.toByteArray()
    }

    private fun readValueStrictOrNull(
        cursor: StrictReadCursor,
        depth: Int,
        allowExtended: Boolean
    ): BinaryValue? {
        if (depth > MAX_DECODE_DEPTH) return null
        val tag = cursor.readByteOrNull() ?: return null
        return when (tag) {
            TYPE_NULL -> BinaryValue.Null
            TYPE_BOOLEAN -> {
                val b = cursor.readByteOrNull() ?: return null
                BinaryValue.ofBoolean(b != 0.toByte())
            }
            TYPE_BYTE -> {
                val b = cursor.readByteOrNull() ?: return null
                BinaryValue.ofInt8(b)
            }
            TYPE_SHORT -> {
                val v = cursor.readShortBEOrNull() ?: return null
                BinaryValue.ofInt16(v)
            }
            TYPE_INT -> {
                val v = cursor.readIntBEOrNull() ?: return null
                BinaryValue.ofInt32(v)
            }
            TYPE_LONG -> {
                val v = cursor.readLongBEOrNull() ?: return null
                BinaryValue.ofInt64(v)
            }
            TYPE_UINT64 -> {
                if (!allowExtended) return null
                val v = cursor.readLongBEOrNull() ?: return null
                BinaryValue.ofUInt64(v.toULong())
            }
            TYPE_DATE -> {
                if (!allowExtended) return null
                val v = cursor.readLongBEOrNull() ?: return null
                BinaryValue.ofDate(v)
            }
            TYPE_UID -> {
                if (!allowExtended) return null
                val v = cursor.readLongBEOrNull() ?: return null
                BinaryValue.ofUid(v.toULong())
            }
            TYPE_FLOAT -> {
                val v = cursor.readFloatBEOrNull() ?: return null
                BinaryValue.ofFloat32(v)
            }
            TYPE_DOUBLE -> {
                val v = cursor.readDoubleBEOrNull() ?: return null
                BinaryValue.ofFloat64(v)
            }
            TYPE_STRING -> {
                val str = cursor.readUtf8StrictOrNull() ?: return null
                BinaryValue.ofString(str)
            }
            TYPE_BYTES -> {
                val bytes = cursor.readBytesStrictOrNull() ?: return null
                BinaryValue.ofBytes(bytes)
            }
            TYPE_ARRAY -> {
                val count = cursor.readIntBEOrNull() ?: return null
                if (count < 0 || count > cursor.remaining) return null
                val list = ArrayList<BinaryValue>(count)
                for (i in 0 until count) {
                    val elem = readValueStrictOrNull(cursor, depth + 1, allowExtended) ?: return null
                    list.add(elem)
                }
                BinaryValue.ofArray(list)
            }
            TYPE_MAP, TYPE_OBJECT -> {
                val count = cursor.readIntBEOrNull() ?: return null
                if (count < 0 || count.toLong() * 5L > cursor.remaining.toLong()) return null
                val map = LinkedHashMap<String, BinaryValue>(count)
                for (i in 0 until count) {
                    val key = cursor.readUtf8StrictOrNull() ?: return null
                    val value = readValueStrictOrNull(cursor, depth + 1, allowExtended) ?: return null
                    map[key] = value
                }
                if (tag == TYPE_MAP) BinaryValue.ofMap(map) else BinaryValue.ofObject(map)
            }
            else -> null
        }
    }

    private class StrictReadCursor(
        private val buffer: ByteBuffer,
        var position: Int,
        val limit: Int
    ) {
        val remaining: Int
            get() = limit - position

        fun readByteOrNull(): Byte? {
            if (position >= limit) return null
            return buffer.readByte(position++)
        }

        fun readShortBEOrNull(): Short? {
            if (remaining < 2) return null
            val v = buffer.readShort(position, ByteOrder.BIG_ENDIAN)
            position += 2
            return v
        }

        fun readIntBEOrNull(): Int? {
            if (remaining < 4) return null
            val v = buffer.readInt(position, ByteOrder.BIG_ENDIAN)
            position += 4
            return v
        }

        fun readLongBEOrNull(): Long? {
            if (remaining < 8) return null
            val v = buffer.readLong(position, ByteOrder.BIG_ENDIAN)
            position += 8
            return v
        }

        fun readFloatBEOrNull(): Float? {
            if (remaining < 4) return null
            val v = buffer.readFloat(position, ByteOrder.BIG_ENDIAN)
            position += 4
            return v
        }

        fun readDoubleBEOrNull(): Double? {
            if (remaining < 8) return null
            val v = buffer.readDouble(position, ByteOrder.BIG_ENDIAN)
            position += 8
            return v
        }

        fun readUtf8StrictOrNull(): String? {
            val len = readIntBEOrNull() ?: return null
            if (len < 0 || len > remaining) return null
            if (len == 0) return ""
            val str = buffer.toString("utf8", position, position + len)
            position += len
            return str
        }

        fun readBytesStrictOrNull(): ByteArray? {
            val len = readIntBEOrNull() ?: return null
            if (len < 0 || len > remaining) return null
            if (len == 0) return ByteArray(0)
            val bytes = buffer.toByteArray(position, position + len)
            position += len
            return bytes
        }
    }
}
