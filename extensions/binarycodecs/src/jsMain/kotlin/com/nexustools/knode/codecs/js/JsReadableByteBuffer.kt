package com.nexustools.knode.codecs.js

import com.nexustools.knode.codecs.ByteBuffer
import com.nexustools.knode.codecs.ReadableByteBuffer
import org.khronos.webgl.Uint8Array
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@OptIn(ExperimentalJsExport::class)
@JsExport
@JsName("ReadableByteBuffer")
open class JsReadableByteBuffer(
    source: dynamic,
    byteOrder: JsByteOrder = JsByteOrder.LITTLE_ENDIAN
) {
    @JsExport.Ignore
    var raw: ReadableByteBuffer = when (source) {
        is ReadableByteBuffer -> source as ReadableByteBuffer
        is JsReadableByteBuffer -> (source as JsReadableByteBuffer).raw
        is JsByteBuffer -> {
            val b = (source as JsByteBuffer).raw
            ReadableByteBuffer(b, b.position, byteOrder.toCommon())
        }
        is ByteBuffer -> {
            val b = source as ByteBuffer
            ReadableByteBuffer(b, b.position, byteOrder.toCommon())
        }
        else -> ReadableByteBuffer(JsBinaryCodecsBridge.coerceToByteArray(source), byteOrder.toCommon())
    }
        private set

    @JsExport.Ignore
    constructor(existing: ReadableByteBuffer) : this(existing, JsByteOrder.fromCommon(existing.byteOrder)) {
        raw = existing
    }

    val buffer: JsByteBuffer
        get() = JsByteBuffer(raw.buffer)

    var position: Int
        get() = raw.position
        set(value) {
            raw.position = value
        }

    var byteOrder: JsByteOrder
        get() = JsByteOrder.fromCommon(raw.byteOrder)
        set(value) {
            raw.byteOrder = value.toCommon()
        }

    val remaining: Int
        get() = raw.remaining

    val hasRemaining: Boolean
        get() = raw.hasRemaining

    val bytesRead: Double
        get() = raw.bytesRead.toDouble()

    fun rewind(): JsReadableByteBuffer {
        raw.rewind()
        return this
    }

    fun skip(byteCount: Int): JsReadableByteBuffer {
        raw.skip(byteCount)
        return this
    }

    fun nextByte(): Byte = raw.nextByte()

    fun nextByteOrNull(): Byte? = raw.nextByteOrNull()

    fun nextUByte(): Int = raw.nextUByte().toInt()

    fun nextBoolean(): Boolean = raw.nextBoolean()

    fun nextShort(order: JsByteOrder = byteOrder): Short =
        raw.nextShort(order.toCommon())

    fun nextUShort(order: JsByteOrder = byteOrder): Int =
        raw.nextUShort(order.toCommon()).toInt()

    fun nextInt(order: JsByteOrder = byteOrder): Int =
        raw.nextInt(order.toCommon())

    fun nextUInt(order: JsByteOrder = byteOrder): Double =
        raw.nextUInt(order.toCommon()).toDouble()

    fun nextUnsignedInt(byteCount: Int, order: JsByteOrder = byteOrder): Double =
        raw.nextUnsignedInt(byteCount, order.toCommon()).toDouble()

    fun nextLong(order: JsByteOrder = byteOrder): dynamic =
        JsBinaryCodecsBridge.longToBigInt(raw.nextLong(order.toCommon()))

    fun nextULong(order: JsByteOrder = byteOrder): dynamic =
        JsBinaryCodecsBridge.ulongToBigInt(raw.nextULong(order.toCommon()))

    fun nextFloat(order: JsByteOrder = byteOrder): Float =
        raw.nextFloat(order.toCommon())

    fun nextDouble(order: JsByteOrder = byteOrder): Double =
        raw.nextDouble(order.toCommon())

    fun nextBytes(length: Int): Uint8Array =
        JsBinaryCodecsBridge.byteArrayToUint8ArrayView(raw.nextBytes(length))

    fun nextBuffer(length: Int): JsByteBuffer =
        JsByteBuffer(raw.nextBuffer(length))

    fun nextString(byteLength: Int, encoding: String = "utf8"): String =
        raw.nextString(byteLength, encoding)

    fun tryReadFully(byteCount: Int): JsByteBuffer? =
        raw.tryReadFully(byteCount)?.let { JsByteBuffer(it) }

    fun readFully(byteCount: Int): JsByteBuffer =
        JsByteBuffer(raw.readFully(byteCount))

    fun readAllBytes(): Uint8Array =
        JsBinaryCodecsBridge.byteArrayToUint8ArrayView(raw.readAllBytes())

    fun readAllBuffer(): JsByteBuffer =
        JsByteBuffer(raw.readAllBuffer())

    fun toUint8Array(): Uint8Array =
        JsBinaryCodecsBridge.byteArrayToUint8ArrayView(
            raw.buffer.toByteArray(raw.position, raw.buffer.size)
        )
}
