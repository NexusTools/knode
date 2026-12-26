@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.codecs.js

import com.nexustools.knode.codecs.ByteBuffer
import org.khronos.webgl.Uint8Array
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

@JsExport
@JsName("ByteBuffer")
open class JsByteBuffer @JsExport.Ignore constructor(
    @JsExport.Ignore val raw: ByteBuffer
) {
    var byteOrder: JsByteOrder
        get() = JsByteOrder.fromCommon(raw.byteOrder)
        set(value) {
            raw.byteOrder = value.toCommon()
        }

    var position: Int
        get() = raw.position
        set(value) {
            raw.position = value
        }

    var limit: Int
        get() = raw.limit
        set(value) {
            raw.limit = value
        }

    val capacity: Int
        get() = raw.capacity

    val size: Int
        get() = raw.size

    val remaining: Int
        get() = raw.remaining

    val hasRemaining: Boolean
        get() = raw.hasRemaining

    val isEmpty: Boolean
        get() = raw.isEmpty

    fun isNotEmpty(): Boolean = raw.isNotEmpty()

    fun clear(): JsByteBuffer {
        raw.clear()
        return this
    }

    fun flip(): JsByteBuffer {
        raw.flip()
        return this
    }

    fun rewind(): JsByteBuffer {
        raw.rewind()
        return this
    }

    fun compact(): JsByteBuffer {
        raw.compact()
        return this
    }

    fun ensureCapacity(minCapacity: Int) {
        raw.ensureCapacity(minCapacity)
    }

    fun readByte(): Byte = raw.readByte()

    fun readUByte(): Int = raw.readUByte().toInt()

    fun readBoolean(): Boolean = raw.readBoolean()

    fun readShort(order: JsByteOrder = byteOrder): Short =
        raw.readShort(order.toCommon())

    fun readUShort(order: JsByteOrder = byteOrder): Int =
        raw.readUShort(order.toCommon()).toInt()

    fun readInt(order: JsByteOrder = byteOrder): Int =
        raw.readInt(order.toCommon())

    fun readUInt(order: JsByteOrder = byteOrder): Double =
        raw.readUInt(order.toCommon()).toDouble()

    fun readUnsignedInt(byteCount: Int, order: JsByteOrder = byteOrder): Double =
        raw.readUnsignedInt(byteCount, order.toCommon()).toDouble()

    fun readLong(order: JsByteOrder = byteOrder): dynamic =
        JsBinaryCodecsBridge.longToBigInt(raw.readLong(order.toCommon()))

    fun readULong(order: JsByteOrder = byteOrder): dynamic =
        JsBinaryCodecsBridge.ulongToBigInt(raw.readULong(order.toCommon()))

    fun readFloat(order: JsByteOrder = byteOrder): Float =
        raw.readFloat(order.toCommon())

    fun readDouble(order: JsByteOrder = byteOrder): Double =
        raw.readDouble(order.toCommon())

    fun readBytes(count: Int): Uint8Array =
        JsBinaryCodecsBridge.byteArrayToUint8ArrayView(raw.readBytes(count))

    fun readInto(dst: Uint8Array, offset: Int = 0, length: Int = -1): JsByteBuffer {
        val cleanOffset = offset.coerceIn(0, dst.byteLength)
        val resolvedLength = if (length < 0) dst.byteLength - cleanOffset else length
        val dstBytes = JsBinaryCodecsBridge.uint8ArrayToByteArray(dst)
        raw.get(dstBytes, cleanOffset, resolvedLength)
        return this
    }

    fun readByteAt(index: Int): Byte = raw.readByte(index)

    fun readUByteAt(index: Int): Int = raw.readUByte(index).toInt()

    fun readBooleanAt(index: Int): Boolean = raw.readBoolean(index)

    fun readShortAt(index: Int, order: JsByteOrder = byteOrder): Short =
        raw.readShort(index, order.toCommon())

    fun readUShortAt(index: Int, order: JsByteOrder = byteOrder): Int =
        raw.readUShort(index, order.toCommon()).toInt()

    fun readIntAt(index: Int, order: JsByteOrder = byteOrder): Int =
        raw.readInt(index, order.toCommon())

    fun readUIntAt(index: Int, order: JsByteOrder = byteOrder): Double =
        raw.readUInt(index, order.toCommon()).toDouble()

    fun readUnsignedIntAt(index: Int, byteCount: Int, order: JsByteOrder = byteOrder): Double =
        raw.readUnsignedInt(index, byteCount, order.toCommon()).toDouble()

    fun readLongAt(index: Int, order: JsByteOrder = byteOrder): dynamic =
        JsBinaryCodecsBridge.longToBigInt(raw.readLong(index, order.toCommon()))

    fun readULongAt(index: Int, order: JsByteOrder = byteOrder): dynamic =
        JsBinaryCodecsBridge.ulongToBigInt(raw.readULong(index, order.toCommon()))

    fun readFloatAt(index: Int, order: JsByteOrder = byteOrder): Float =
        raw.readFloat(index, order.toCommon())

    fun readDoubleAt(index: Int, order: JsByteOrder = byteOrder): Double =
        raw.readDouble(index, order.toCommon())

    fun writeByte(value: Int): JsByteBuffer {
        raw.writeByte(value.toByte())
        return this
    }

    fun writeUByte(value: Int): JsByteBuffer {
        raw.writeUByte(value.toUByte())
        return this
    }

    fun writeBoolean(value: Boolean): JsByteBuffer {
        raw.writeBoolean(value)
        return this
    }

    fun writeShort(value: Int, order: JsByteOrder = byteOrder): JsByteBuffer {
        raw.writeShort(value.toShort(), order.toCommon())
        return this
    }

    fun writeUShort(value: Int, order: JsByteOrder = byteOrder): JsByteBuffer {
        raw.writeUShort(value.toUShort(), order.toCommon())
        return this
    }

    fun writeInt(value: Int, order: JsByteOrder = byteOrder): JsByteBuffer {
        raw.writeInt(value, order.toCommon())
        return this
    }

    fun writeUInt(value: Double, order: JsByteOrder = byteOrder): JsByteBuffer {
        raw.writeUInt(value.toLong().toUInt(), order.toCommon())
        return this
    }

    fun writeUnsignedInt(value: Double, byteCount: Int, order: JsByteOrder = byteOrder): JsByteBuffer {
        raw.writeUnsignedInt(value.toLong().toInt(), byteCount, order.toCommon())
        return this
    }

    fun writeLong(value: dynamic, order: JsByteOrder = byteOrder): JsByteBuffer {
        raw.writeLong(JsBinaryCodecsBridge.parseLong(value), order.toCommon())
        return this
    }

    fun writeULong(value: dynamic, order: JsByteOrder = byteOrder): JsByteBuffer {
        raw.writeULong(JsBinaryCodecsBridge.parseULong(value), order.toCommon())
        return this
    }

    fun writeFloat(value: Double, order: JsByteOrder = byteOrder): JsByteBuffer {
        raw.writeFloat(value.toFloat(), order.toCommon())
        return this
    }

    fun writeDouble(value: Double, order: JsByteOrder = byteOrder): JsByteBuffer {
        raw.writeDouble(value, order.toCommon())
        return this
    }

    fun writeBytes(src: Uint8Array, offset: Int = 0, length: Int = -1): JsByteBuffer {
        val cleanOffset = offset.coerceIn(0, src.byteLength)
        val resolvedLength = if (length < 0) src.byteLength - cleanOffset else length
        val srcBytes = JsBinaryCodecsBridge.uint8ArrayToByteArray(src)
        raw.put(srcBytes, cleanOffset, resolvedLength)
        return this
    }

    fun writeBuffer(src: JsByteBuffer): JsByteBuffer {
        raw.put(src.raw)
        return this
    }

    fun writeString(text: String, encoding: String = "utf8"): Int =
        raw.writeString(text, encoding)

    fun writeByteAt(index: Int, value: Int): JsByteBuffer {
        raw.writeByte(index, value.toByte())
        return this
    }

    fun writeUByteAt(index: Int, value: Int): JsByteBuffer {
        raw.writeUByte(index, value.toUByte())
        return this
    }

    fun writeBooleanAt(index: Int, value: Boolean): JsByteBuffer {
        raw.writeBoolean(index, value)
        return this
    }

    fun writeShortAt(index: Int, value: Int, order: JsByteOrder = byteOrder): JsByteBuffer {
        raw.writeShort(index, value.toShort(), order.toCommon())
        return this
    }

    fun writeUShortAt(index: Int, value: Int, order: JsByteOrder = byteOrder): JsByteBuffer {
        raw.writeUShort(index, value.toUShort(), order.toCommon())
        return this
    }

    fun writeIntAt(index: Int, value: Int, order: JsByteOrder = byteOrder): JsByteBuffer {
        raw.writeInt(index, value, order.toCommon())
        return this
    }

    fun writeUIntAt(index: Int, value: Double, order: JsByteOrder = byteOrder): JsByteBuffer {
        raw.writeUInt(index, value.toLong().toUInt(), order.toCommon())
        return this
    }

    fun writeUnsignedIntAt(
        index: Int,
        value: Double,
        byteCount: Int,
        order: JsByteOrder = byteOrder
    ): JsByteBuffer {
        raw.writeUnsignedInt(index, value.toLong().toInt(), byteCount, order.toCommon())
        return this
    }

    fun writeLongAt(index: Int, value: dynamic, order: JsByteOrder = byteOrder): JsByteBuffer {
        raw.writeLong(index, JsBinaryCodecsBridge.parseLong(value), order.toCommon())
        return this
    }

    fun writeULongAt(index: Int, value: dynamic, order: JsByteOrder = byteOrder): JsByteBuffer {
        raw.writeULong(index, JsBinaryCodecsBridge.parseULong(value), order.toCommon())
        return this
    }

    fun writeFloatAt(index: Int, value: Double, order: JsByteOrder = byteOrder): JsByteBuffer {
        raw.writeFloat(index, value.toFloat(), order.toCommon())
        return this
    }

    fun writeDoubleAt(index: Int, value: Double, order: JsByteOrder = byteOrder): JsByteBuffer {
        raw.writeDouble(index, value, order.toCommon())
        return this
    }

    fun slice(startIndex: Int = position, endIndex: Int = limit): JsByteBuffer =
        JsByteBuffer(raw.slice(startIndex, endIndex))

    fun duplicate(): JsByteBuffer = JsByteBuffer(raw.duplicate())

    fun copy(): JsByteBuffer = JsByteBuffer(raw.copy())

    fun fill(value: Int, startIndex: Int = 0, endIndex: Int = limit): JsByteBuffer {
        raw.fill(value.toByte(), startIndex, endIndex)
        return this
    }

    fun indexOf(value: Int, fromIndex: Int = position): Int =
        raw.indexOf(value.toByte(), fromIndex)

    fun toUint8Array(startIndex: Int = 0, endIndex: Int = limit): Uint8Array =
        JsBinaryCodecsBridge.byteArrayToUint8ArrayView(raw.toByteArray(startIndex, endIndex))

    fun toUint8ArrayView(startIndex: Int = 0, endIndex: Int = limit): Uint8Array {
        val cleanStart = startIndex.coerceIn(0, raw.limit)
        val cleanEnd = endIndex.coerceIn(cleanStart, raw.limit)
        return JsBinaryCodecsBridge.byteArrayToUint8ArrayView(
            raw.internalArray(),
            raw.internalOffset() + cleanStart,
            cleanEnd - cleanStart
        )
    }

    fun remainingUint8Array(): Uint8Array =
        JsBinaryCodecsBridge.byteArrayToUint8ArrayView(raw.remainingByteArray())

    fun toHexString(startIndex: Int = 0, endIndex: Int = limit): String =
        raw.toHexString(startIndex, endIndex)

    fun toBase64(startIndex: Int = 0, endIndex: Int = limit): String =
        raw.toBase64(startIndex, endIndex)

    fun decodeString(encoding: String = "utf8", startIndex: Int = 0, endIndex: Int = limit): String =
        raw.toString(encoding, startIndex, endIndex)

    override fun toString(): String = raw.toString()

    fun contentEquals(other: JsByteBuffer): Boolean = raw == other.raw

    override fun equals(other: Any?): Boolean =
        this === other || (other is JsByteBuffer && raw == other.raw)

    override fun hashCode(): Int = raw.hashCode()

    companion object {
        @JsStatic
        val EMPTY: JsByteBuffer = JsByteBuffer(ByteBuffer.EMPTY)

        @JsStatic
        fun allocate(capacity: Int, byteOrder: JsByteOrder = JsByteOrder.LITTLE_ENDIAN): JsByteBuffer =
            JsByteBuffer(ByteBuffer.allocate(capacity, byteOrder.toCommon()))

        @JsStatic
        fun wrap(
            bytes: Uint8Array,
            offset: Int = 0,
            length: Int = -1,
            byteOrder: JsByteOrder = JsByteOrder.LITTLE_ENDIAN
        ): JsByteBuffer {
            val cleanOffset = offset.coerceIn(0, bytes.byteLength)
            val resolvedLength = if (length < 0) bytes.byteLength - cleanOffset else length
            return JsByteBuffer(
                ByteBuffer.wrap(
                    JsBinaryCodecsBridge.uint8ArrayToByteArray(bytes),
                    offset = cleanOffset,
                    length = resolvedLength,
                    byteOrder = byteOrder.toCommon()
                )
            )
        }

        @JsStatic
        fun fromString(
            text: String,
            encoding: String = "utf8",
            byteOrder: JsByteOrder = JsByteOrder.LITTLE_ENDIAN
        ): JsByteBuffer = JsByteBuffer(ByteBuffer.fromString(text, encoding, byteOrder.toCommon()))

        @JsStatic
        fun fromHex(hex: String, byteOrder: JsByteOrder = JsByteOrder.LITTLE_ENDIAN): JsByteBuffer =
            JsByteBuffer(ByteBuffer.fromHex(hex, byteOrder.toCommon()))

        @JsStatic
        fun fromBase64(encoded: String, byteOrder: JsByteOrder = JsByteOrder.LITTLE_ENDIAN): JsByteBuffer =
            JsByteBuffer(ByteBuffer.fromBase64(encoded, byteOrder.toCommon()))

        @JsStatic
        fun encodeString(text: String, encoding: String = "utf8"): Uint8Array =
            JsBinaryCodecsBridge.byteArrayToUint8ArrayView(ByteBuffer.encodeString(text, encoding))
    }
}
