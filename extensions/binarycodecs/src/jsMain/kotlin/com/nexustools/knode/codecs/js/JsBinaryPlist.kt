@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.codecs.js

import com.nexustools.knode.codecs.BinaryPlist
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
@JsName("BinaryPlist")
class JsBinaryPlist private constructor() {
    companion object {
        @JsStatic
        val MAGIC_HEADER: String = BinaryPlist.MAGIC_HEADER

        @JsStatic
        fun isBinaryPlist(bytesOrBuffer: dynamic): Boolean =
            BinaryPlist.isBinaryPlist(JsBinaryCodecsBridge.coerceToByteBuffer(bytesOrBuffer, ByteOrder.BIG_ENDIAN))

        @JsStatic
        fun isXmlPlist(input: dynamic): Boolean = when {
            JsBinaryCodecsBridge.jsTypeOf(input) == "string" -> BinaryPlist.isXmlPlist(input as String)
            else -> BinaryPlist.isXmlPlist(JsBinaryCodecsBridge.coerceToByteArray(input))
        }

        @JsStatic
        fun encodeValue(value: JsBinaryValue): Uint8Array =
            JsBinaryCodecsBridge.byteArrayToUint8ArrayView(BinaryPlist.encodeValue(value.raw))

        @JsStatic
        fun encodeValueInto(value: JsBinaryValue, out: JsWritableByteBuffer) {
            BinaryPlist.encodeValue(value.raw, out.raw)
        }

        @JsStatic
        fun encodeValueToBuffer(value: JsBinaryValue): JsByteBuffer =
            JsByteBuffer(BinaryPlist.encodeValueToBuffer(value.raw))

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
        fun encodeValueToStream(
            value: JsBinaryValue,
            writable: dynamic,
            endStream: Boolean = false
        ): Promise<Unit> {
            if (writable is KNodeWritable) {
                return JsBinaryCodecsBridge.toJsPromise(
                    BinaryPlist.encodeValuePromise(value.raw, writable as KNodeWritable, endStream)
                ) {}
            }
            return JsBinaryBufferStreamAdapter.writeNodeBytes(writable, BinaryPlist.encodeValue(value.raw), endStream)
        }

        @JsStatic
        fun encodeToStream(
            value: dynamic,
            writable: dynamic,
            endStream: Boolean = false
        ): Promise<Unit> = encodeValueToStream(JsBinaryObjectCodec.toValue(value), writable, endStream)

        @JsStatic
        fun decodeValueOrNull(bytesOrBuffer: dynamic): JsBinaryValue? {
            val buf = JsBinaryCodecsBridge.coerceToByteBuffer(bytesOrBuffer, ByteOrder.BIG_ENDIAN)
            return BinaryPlist.decodeValueOrNull(buf)?.let { JsBinaryValue(it) }
        }

        @JsStatic
        fun decodeValue(bytesOrBuffer: dynamic): JsBinaryValue {
            val buf = JsBinaryCodecsBridge.coerceToByteBuffer(bytesOrBuffer, ByteOrder.BIG_ENDIAN)
            return JsBinaryValue(BinaryPlist.decodeValue(buf))
        }

        @JsStatic
        fun decode(bytesOrBuffer: dynamic): dynamic =
            JsBinaryValueCodec.fromBinaryValue(decodeValue(bytesOrBuffer).raw)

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
                return JsBinaryCodecsBridge.toJsPromise(BinaryPlist.decodeValuePromise(readable as KNodeReadable)) { bv ->
                    JsBinaryValue(bv)
                }
            }
            return JsBinaryBufferStreamAdapter.readAllNodeBytes(readable).then { bytes ->
                JsBinaryValue(BinaryPlist.decodeAuto(bytes))
            }
        }

        @JsStatic
        fun decodeFromStream(readable: dynamic): Promise<dynamic> =
            decodeValueFromStream(readable).then { bv -> JsBinaryValueCodec.fromBinaryValue(bv.raw) }

        @JsStatic
        fun decodeAutoOrNull(bytesOrBuffer: dynamic): JsBinaryValue? =
            BinaryPlist.decodeAutoOrNull(JsBinaryCodecsBridge.coerceToByteArray(bytesOrBuffer))?.let { JsBinaryValue(it) }

        @JsStatic
        fun decodeAuto(bytesOrBuffer: dynamic): JsBinaryValue =
            JsBinaryValue(BinaryPlist.decodeAuto(JsBinaryCodecsBridge.coerceToByteArray(bytesOrBuffer)))

        @JsStatic
        fun encodeXmlValue(value: JsBinaryValue, prettyIndent: Int = 0): String =
            BinaryPlist.encodeXmlValue(value.raw, prettyIndent)

        @JsStatic
        fun encodeXml(value: dynamic, prettyIndent: Int = 2): String =
            BinaryPlist.encodeXmlValue(JsBinaryObjectCodec.toValue(value).raw, prettyIndent)

        @JsStatic
        fun encodeXmlBytes(value: JsBinaryValue, prettyIndent: Int = 2): Uint8Array =
            JsBinaryCodecsBridge.byteArrayToUint8ArrayView(BinaryPlist.encodeXmlBytes(value.raw, prettyIndent))

        @JsStatic
        fun decodeXmlOrNull(xml: String, convertCfUidDict: Boolean = true): JsBinaryValue? =
            BinaryPlist.decodeXmlOrNull(xml, convertCfUidDict)?.let { JsBinaryValue(it) }

        @JsStatic
        fun decodeXml(xml: String, convertCfUidDict: Boolean = true): JsBinaryValue =
            JsBinaryValue(BinaryPlist.decodeXml(xml, convertCfUidDict))
    }
}
