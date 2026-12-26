@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.codecs.js

import com.nexustools.knode.codecs.BinaryJson
import com.nexustools.knode.codecs.ByteOrder
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import org.khronos.webgl.Uint8Array
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise

@JsExport
@JsName("BinaryJson")
class JsBinaryJson private constructor() {
    companion object {
        @JsStatic
        val TYPE_NULL: Byte = BinaryJson.TYPE_NULL
        @JsStatic
        val TYPE_BOOLEAN: Byte = BinaryJson.TYPE_BOOLEAN
        @JsStatic
        val TYPE_BYTE: Byte = BinaryJson.TYPE_BYTE
        @JsStatic
        val TYPE_SHORT: Byte = BinaryJson.TYPE_SHORT
        @JsStatic
        val TYPE_INT: Byte = BinaryJson.TYPE_INT
        @JsStatic
        val TYPE_LONG: Byte = BinaryJson.TYPE_LONG
        @JsStatic
        val TYPE_FLOAT: Byte = BinaryJson.TYPE_FLOAT
        @JsStatic
        val TYPE_DOUBLE: Byte = BinaryJson.TYPE_DOUBLE
        @JsStatic
        val TYPE_STRING: Byte = BinaryJson.TYPE_STRING
        @JsStatic
        val TYPE_ARRAY: Byte = BinaryJson.TYPE_ARRAY
        @JsStatic
        val TYPE_MAP: Byte = BinaryJson.TYPE_MAP
        @JsStatic
        val TYPE_OBJECT: Byte = BinaryJson.TYPE_OBJECT
        @JsStatic
        val TYPE_BYTES: Byte = BinaryJson.TYPE_BYTES
        @JsStatic
        val TYPE_UINT64: Byte = BinaryJson.TYPE_UINT64
        @JsStatic
        val TYPE_DATE: Byte = BinaryJson.TYPE_DATE
        @JsStatic
        val TYPE_UID: Byte = BinaryJson.TYPE_UID

        @JsStatic
        val BTF1_MAGIC: Uint8Array = JsBinaryCodecsBridge.byteArrayToUint8ArrayView(BinaryJson.BTF1_MAGIC)

        @JsStatic
        fun encodeValue(value: JsBinaryValue): Uint8Array =
            JsBinaryCodecsBridge.byteArrayToUint8ArrayView(BinaryJson.encodeValue(value.raw))

        @JsStatic
        fun encodeValueInto(value: JsBinaryValue, out: JsWritableByteBuffer) {
            BinaryJson.encodeValue(value.raw, out.raw)
        }

        @JsStatic
        fun encodeValueToBuffer(value: JsBinaryValue): JsByteBuffer =
            JsByteBuffer(BinaryJson.encodeValueToBuffer(value.raw))

        @JsStatic
        fun encode(value: dynamic): Uint8Array =
            encodeValue(JsBinaryObjectCodec.toValue(value))

        @JsStatic
        fun encodeInto(value: dynamic, out: JsWritableByteBuffer) {
            encodeValueInto(JsBinaryObjectCodec.toValue(value), out)
        }

        @JsStatic
        fun encodeToBuffer(value: dynamic): JsByteBuffer =
            encodeValueToBuffer(JsBinaryObjectCodec.toValue(value))

        @JsStatic
        fun encodeBtf1Value(value: JsBinaryValue): Uint8Array =
            JsBinaryCodecsBridge.byteArrayToUint8ArrayView(BinaryJson.encodeBtf1Value(value.raw))

        @JsStatic
        fun encodeBtf1(value: dynamic): Uint8Array =
            encodeBtf1Value(JsBinaryObjectCodec.toValue(value))

        @JsStatic
        fun encodeValueToStream(
            value: JsBinaryValue,
            writable: dynamic,
            endStream: Boolean = false
        ): Promise<Unit> {
            if (writable is KNodeWritable) {
                return JsBinaryCodecsBridge.toJsPromise(
                    BinaryJson.encodeValuePromise(value.raw, writable as KNodeWritable, endStream)
                ) {}
            }
            return JsBinaryBufferStreamAdapter.writeNodeBytes(writable, BinaryJson.encodeValue(value.raw), endStream)
        }

        @JsStatic
        fun encodeToStream(
            value: dynamic,
            writable: dynamic,
            endStream: Boolean = false
        ): Promise<Unit> = encodeValueToStream(JsBinaryObjectCodec.toValue(value), writable, endStream)

        @JsStatic
        fun isBinaryJson(bytesOrBuffer: dynamic): Boolean =
            BinaryJson.isBinaryJson(JsBinaryCodecsBridge.coerceToByteBuffer(bytesOrBuffer, ByteOrder.BIG_ENDIAN))

        @JsStatic
        fun isBtf1(bytesOrBuffer: dynamic): Boolean =
            BinaryJson.isBtf1(JsBinaryCodecsBridge.coerceToByteArray(bytesOrBuffer))

        @JsStatic
        fun decodeValueOrNull(bytesOrBuffer: dynamic): JsBinaryValue? {
            val buf = JsBinaryCodecsBridge.coerceToByteBuffer(bytesOrBuffer, ByteOrder.BIG_ENDIAN)
            return BinaryJson.decodeValueOrNull(buf)?.let { JsBinaryValue(it) }
        }

        @JsStatic
        fun decodeBtf1OrNull(bytesOrBuffer: dynamic): JsBinaryValue? =
            BinaryJson.decodeBtf1OrNull(JsBinaryCodecsBridge.coerceToByteArray(bytesOrBuffer))?.let { JsBinaryValue(it) }

        @JsStatic
        fun decodeValue(bytesOrBuffer: dynamic): JsBinaryValue {
            if (bytesOrBuffer is JsReadableByteBuffer) {
                return JsBinaryValue(BinaryJson.decodeValue((bytesOrBuffer as JsReadableByteBuffer).raw))
            }
            val buf = JsBinaryCodecsBridge.coerceToByteBuffer(bytesOrBuffer, ByteOrder.BIG_ENDIAN)
            return JsBinaryValue(BinaryJson.decodeValue(buf))
        }

        @JsStatic
        fun decode(bytesOrBuffer: dynamic): dynamic =
            JsBinaryValueCodec.fromBinaryValue(decodeValue(bytesOrBuffer).raw)

        @JsStatic
        fun decodeBtf1(bytesOrBuffer: dynamic): JsBinaryValue =
            JsBinaryValue(BinaryJson.decodeBtf1(JsBinaryCodecsBridge.coerceToByteArray(bytesOrBuffer)))

        @JsStatic
        fun decodeAnyOrNull(bytesOrBuffer: dynamic): JsBinaryValue? =
            BinaryJson.decodeAnyOrNull(JsBinaryCodecsBridge.coerceToByteArray(bytesOrBuffer))?.let { JsBinaryValue(it) }

        @JsStatic
        fun decodeAs(
            bytesOrBuffer: dynamic,
            typeKey: dynamic,
            defaultValue: dynamic = null
        ): dynamic {
            val bv = decodeValueOrNull(bytesOrBuffer) ?: return defaultValue
            return JsBinaryObjectCodec.fromValue(bv, typeKey, defaultValue)
        }

        @JsStatic
        fun decodeValueFromStream(readable: dynamic): Promise<JsBinaryValue> {
            if (readable is KNodeReadable) {
                return JsBinaryCodecsBridge.toJsPromise(BinaryJson.decodeValuePromise(readable as KNodeReadable)) { bv ->
                    JsBinaryValue(bv)
                }
            }
            return JsBinaryBufferStreamAdapter.readAllNodeBytes(readable).then { bytes ->
                val bv = BinaryJson.decodeAnyOrNull(bytes) ?: BinaryJson.decodeValue(bytes)
                JsBinaryValue(bv)
            }
        }

        @JsStatic
        fun decodeFromStream(readable: dynamic): Promise<dynamic> =
            decodeValueFromStream(readable).then { bv -> JsBinaryValueCodec.fromBinaryValue(bv.raw) }
    }
}
