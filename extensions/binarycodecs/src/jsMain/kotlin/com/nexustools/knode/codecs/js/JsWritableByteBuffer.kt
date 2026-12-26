package com.nexustools.knode.codecs.js

import com.nexustools.knode.codecs.WritableByteBuffer
import org.khronos.webgl.Uint8Array
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@OptIn(ExperimentalJsExport::class)
@JsExport
@JsName("WritableByteBuffer")
open class JsWritableByteBuffer(
    initialCapacity: Int = 256,
    byteOrder: JsByteOrder = JsByteOrder.LITTLE_ENDIAN
) {
    @JsExport.Ignore
    var raw: WritableByteBuffer = WritableByteBuffer(initialCapacity, byteOrder.toCommon())
        private set

    @JsExport.Ignore
    constructor(existing: WritableByteBuffer) : this(
        existing.capacity,
        JsByteOrder.fromCommon(existing.byteOrder)
    ) {
        raw = existing
    }

    var byteOrder: JsByteOrder
        get() = JsByteOrder.fromCommon(raw.byteOrder)
        set(value) {
            raw.byteOrder = value.toCommon()
        }

    val size: Int
        get() = raw.size

    val capacity: Int
        get() = raw.capacity

    val isEmpty: Boolean
        get() = raw.isEmpty

    val isNotEmpty: Boolean
        get() = raw.isNotEmpty

    val bytesWritten: Double
        get() = raw.bytesWritten.toDouble()

    fun ensureCapacity(requiredCapacity: Int) {
        raw.ensureCapacity(requiredCapacity)
    }

    fun writeBuffer(buffer: JsByteBuffer): JsWritableByteBuffer {
        raw.write(buffer.raw)
        return this
    }

    fun writeBytes(chunk: Uint8Array, offset: Int = 0, length: Int = -1): JsWritableByteBuffer {
        val resolvedLength = if (length < 0) chunk.byteLength - offset.coerceIn(0, chunk.byteLength) else length
        val bytes = JsBinaryCodecsBridge.uint8ArrayToByteArray(chunk)
        raw.writeBytes(bytes, offset, resolvedLength)
        return this
    }

    fun writeByte(value: Int): JsWritableByteBuffer {
        raw.writeByte(value.toByte())
        return this
    }

    fun writeUByte(value: Int): JsWritableByteBuffer {
        raw.writeUByte(value.toUByte())
        return this
    }

    fun writeBoolean(value: Boolean): JsWritableByteBuffer {
        raw.writeBoolean(value)
        return this
    }

    fun writeShort(value: Int, order: JsByteOrder = byteOrder): JsWritableByteBuffer {
        raw.writeShort(value.toShort(), order.toCommon())
        return this
    }

    fun writeUShort(value: Int, order: JsByteOrder = byteOrder): JsWritableByteBuffer {
        raw.writeUShort(value.toUShort(), order.toCommon())
        return this
    }

    fun writeInt(value: Int, order: JsByteOrder = byteOrder): JsWritableByteBuffer {
        raw.writeInt(value, order.toCommon())
        return this
    }

    fun writeUInt(value: Double, order: JsByteOrder = byteOrder): JsWritableByteBuffer {
        raw.writeUInt(value.toLong().toUInt(), order.toCommon())
        return this
    }

    fun writeUnsignedInt(
        value: Double,
        byteCount: Int,
        order: JsByteOrder = byteOrder
    ): JsWritableByteBuffer {
        raw.writeUnsignedInt(value.toLong().toInt(), byteCount, order.toCommon())
        return this
    }

    fun writeLong(value: dynamic, order: JsByteOrder = byteOrder): JsWritableByteBuffer {
        raw.writeLong(JsBinaryCodecsBridge.parseLong(value), order.toCommon())
        return this
    }

    fun writeULong(value: dynamic, order: JsByteOrder = byteOrder): JsWritableByteBuffer {
        raw.writeULong(JsBinaryCodecsBridge.parseULong(value), order.toCommon())
        return this
    }

    fun writeFloat(value: Double, order: JsByteOrder = byteOrder): JsWritableByteBuffer {
        raw.writeFloat(value.toFloat(), order.toCommon())
        return this
    }

    fun writeDouble(value: Double, order: JsByteOrder = byteOrder): JsWritableByteBuffer {
        raw.writeDouble(value, order.toCommon())
        return this
    }

    fun writeText(text: String, encoding: String = "utf8"): JsWritableByteBuffer {
        raw.writeText(text, encoding)
        return this
    }

    fun writeString(text: String, encoding: String = "utf8"): JsWritableByteBuffer {
        raw.writeString(text, encoding)
        return this
    }

    fun writeLine(line: String, encoding: String = "utf8"): JsWritableByteBuffer {
        raw.writeLine(line, encoding)
        return this
    }

    fun clear(): JsWritableByteBuffer {
        raw.clear()
        return this
    }

    fun reset(): JsWritableByteBuffer {
        raw.reset()
        return this
    }

    fun toUint8Array(): Uint8Array =
        JsBinaryCodecsBridge.byteArrayToUint8ArrayView(raw.toByteArray())

    fun toByteBuffer(): JsByteBuffer = JsByteBuffer(raw.toByteBuffer())

    fun toByteBufferView(): JsByteBuffer = JsByteBuffer(raw.toByteBufferView())

    fun toReadable(): JsReadableByteBuffer = JsReadableByteBuffer(raw.toReadable())

    fun decodeString(encoding: String = "utf8"): String = raw.toString(encoding)

    override fun toString(): String = raw.toString()
}
