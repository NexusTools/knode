@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.codecs.js

import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.codecs.BinaryValueKind
import org.khronos.webgl.Uint8Array
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

@JsExport
@JsName("BinaryValue")
class JsBinaryValue @JsExport.Ignore constructor(
    @JsExport.Ignore val raw: BinaryValue
) {
    val kind: JsBinaryValueKind
        get() = JsBinaryValueKind.fromCommon(raw.kind)

    val isNull: Boolean
        get() = raw.isNull

    val isBoolean: Boolean
        get() = raw.isBoolean

    val isNumber: Boolean
        get() = raw.isNumber

    val isInteger: Boolean
        get() = raw.isInteger

    val isFloatingPoint: Boolean
        get() = raw.isFloatingPoint

    val isString: Boolean
        get() = raw.isString

    val isBytes: Boolean
        get() = raw.isBytes

    val isDate: Boolean
        get() = raw.isDate

    val isUid: Boolean
        get() = raw.isUid

    val isArray: Boolean
        get() = raw.isArray

    val isMap: Boolean
        get() = raw.isMap

    val isObject: Boolean
        get() = raw.isObject

    fun asBoolean(defaultValue: Boolean = false): Boolean = raw.asBoolean(defaultValue)

    fun asByte(defaultValue: Int = 0): Byte = raw.asByte(defaultValue.toByte())

    fun asShort(defaultValue: Int = 0): Short = raw.asShort(defaultValue.toShort())

    fun asInt(defaultValue: Int = 0): Int = raw.asInt(defaultValue)

    fun asNumber(defaultValue: Double = 0.0): Double = raw.asDouble(defaultValue)

    fun asLong(defaultValue: dynamic = 0): dynamic {
        val fallback = if (defaultValue == null || defaultValue === undefined) 0L else JsBinaryCodecsBridge.parseLong(defaultValue)
        return JsBinaryCodecsBridge.longToJsSafe(raw.asLong(fallback))
    }

    fun asBigInt(defaultValue: dynamic = 0): dynamic {
        if (raw.kind == BinaryValueKind.UINT64) {
            return JsBinaryCodecsBridge.ulongToBigInt(raw.unsignedLongValue ?: 0UL)
        }
        val fallback = if (defaultValue == null || defaultValue === undefined) 0L else JsBinaryCodecsBridge.parseLong(defaultValue)
        return JsBinaryCodecsBridge.longToBigInt(raw.asLong(fallback))
    }

    fun asULong(defaultValue: dynamic = 0): dynamic {
        val fallback = if (defaultValue == null || defaultValue === undefined) 0UL else JsBinaryCodecsBridge.parseULong(defaultValue)
        return JsBinaryCodecsBridge.ulongToJsSafe(raw.asULong(fallback))
    }

    fun asFloat(defaultValue: Double = 0.0): Float = raw.asFloat(defaultValue.toFloat())

    fun asDouble(defaultValue: Double = 0.0): Double = raw.asDouble(defaultValue)

    fun asString(defaultValue: String? = null): String? = raw.asString(defaultValue)

    fun asDateEpochMillisOrNull(): Double? = raw.asDateEpochMillisOrNull()?.toDouble()

    fun asDateOrNull(): dynamic =
        raw.asDateEpochMillisOrNull()?.let { JsBinaryCodecsBridge.jsNewDate(it.toDouble()) }

    fun asUidOrNull(): dynamic =
        raw.asUidOrNull()?.let { JsBinaryCodecsBridge.ulongToJsSafe(it) }

    fun bytesOrNull(): Uint8Array? =
        raw.bytesOrNull()?.let { JsBinaryCodecsBridge.byteArrayToUint8ArrayView(it) }

    fun asBytes(defaultValue: Uint8Array? = null): Uint8Array {
        val fallback = defaultValue?.let { JsBinaryCodecsBridge.uint8ArrayToByteArray(it) } ?: ByteArray(0)
        return JsBinaryCodecsBridge.byteArrayToUint8ArrayView(raw.asBytes(fallback))
    }

    fun get(key: String): JsBinaryValue? = raw[key]?.let { JsBinaryValue(it) }

    fun getAt(index: Int): JsBinaryValue? = raw[index]?.let { JsBinaryValue(it) }

    fun toArray(): Array<JsBinaryValue> =
        raw.arrayElements.map { JsBinaryValue(it) }.toTypedArray()

    fun keys(): Array<String> =
        raw.mapEntries.keys.toTypedArray()

    fun toMap(): dynamic {
        val obj: dynamic = js("({})")
        for ((k, v) in raw.mapEntries) {
            JsBinaryCodecsBridge.jsSetSafeProp(obj, k, JsBinaryValue(v))
        }
        return obj
    }

    fun toPlainValue(): dynamic = JsBinaryValueCodec.fromBinaryValue(raw)

    fun toJson(): String = raw.toString()

    fun equalsValue(other: JsBinaryValue?): Boolean =
        other != null && raw == other.raw

    override fun equals(other: Any?): Boolean =
        this === other || (other is JsBinaryValue && raw == other.raw)

    override fun hashCode(): Int = raw.hashCode()

    override fun toString(): String = raw.toString()

    companion object {
        @JsStatic
        val APPLE_COREDATA_EPOCH_MILLIS: Double = BinaryValue.APPLE_COREDATA_EPOCH_MILLIS.toDouble()

        @JsStatic
        val Null: JsBinaryValue = JsBinaryValue(BinaryValue.Null)

        @JsStatic
        fun ofBoolean(value: Boolean): JsBinaryValue = JsBinaryValue(BinaryValue.ofBoolean(value))

        @JsStatic
        fun ofByte(value: Int): JsBinaryValue = JsBinaryValue(BinaryValue.ofByte(value.toByte()))

        @JsStatic
        fun ofInt8(value: Int): JsBinaryValue = JsBinaryValue(BinaryValue.ofInt8(value.toByte()))

        @JsStatic
        fun ofShort(value: Int): JsBinaryValue = JsBinaryValue(BinaryValue.ofShort(value.toShort()))

        @JsStatic
        fun ofInt16(value: Int): JsBinaryValue = JsBinaryValue(BinaryValue.ofInt16(value.toShort()))

        @JsStatic
        fun ofInt(value: Int): JsBinaryValue = JsBinaryValue(BinaryValue.ofInt(value))

        @JsStatic
        fun ofInt32(value: Int): JsBinaryValue = JsBinaryValue(BinaryValue.ofInt32(value))

        @JsStatic
        fun ofLong(value: dynamic): JsBinaryValue =
            JsBinaryValue(BinaryValue.ofLong(JsBinaryCodecsBridge.parseLong(value)))

        @JsStatic
        fun ofInt64(value: dynamic): JsBinaryValue =
            JsBinaryValue(BinaryValue.ofInt64(JsBinaryCodecsBridge.parseLong(value)))

        @JsStatic
        fun ofULong(value: dynamic): JsBinaryValue =
            JsBinaryValue(BinaryValue.ofULong(JsBinaryCodecsBridge.parseULong(value)))

        @JsStatic
        fun ofUInt64(value: dynamic): JsBinaryValue =
            JsBinaryValue(BinaryValue.ofUInt64(JsBinaryCodecsBridge.parseULong(value)))

        @JsStatic
        fun ofFloat(value: Double): JsBinaryValue = JsBinaryValue(BinaryValue.ofFloat(value.toFloat()))

        @JsStatic
        fun ofFloat32(value: Double): JsBinaryValue = JsBinaryValue(BinaryValue.ofFloat32(value.toFloat()))

        @JsStatic
        fun ofDouble(value: Double): JsBinaryValue = JsBinaryValue(BinaryValue.ofDouble(value))

        @JsStatic
        fun ofFloat64(value: Double): JsBinaryValue = JsBinaryValue(BinaryValue.ofFloat64(value))

        @JsStatic
        fun ofNumber(value: Double): JsBinaryValue = JsBinaryValue(BinaryValue.ofNumber(value))

        @JsStatic
        fun ofString(value: String): JsBinaryValue = JsBinaryValue(BinaryValue.ofString(value))

        @JsStatic
        fun ofBytes(value: Uint8Array): JsBinaryValue =
            JsBinaryValue(BinaryValue.ofBytes(JsBinaryCodecsBridge.uint8ArrayToByteArray(value)))

        @JsStatic
        fun ofDate(epochMillis: Double): JsBinaryValue =
            JsBinaryValue(BinaryValue.ofDate(epochMillis.toLong()))

        @JsStatic
        fun ofCoreDataSeconds(secondsSince2001: Double): JsBinaryValue =
            JsBinaryValue(BinaryValue.ofCoreDataSeconds(secondsSince2001))

        @JsStatic
        fun ofUid(uid: dynamic): JsBinaryValue =
            JsBinaryValue(BinaryValue.ofUid(JsBinaryCodecsBridge.parseULong(uid)))

        @JsStatic
        fun ofArray(elements: Array<JsBinaryValue>): JsBinaryValue =
            JsBinaryValue(BinaryValue.ofArray(elements.map { it.raw }))

        @JsStatic
        fun ofMap(entries: dynamic): JsBinaryValue {
            val map = LinkedHashMap<String, BinaryValue>()
            populateEntries(entries, map)
            return JsBinaryValue(BinaryValue.ofMap(map))
        }

        @JsStatic
        fun ofObject(fields: dynamic): JsBinaryValue {
            val map = LinkedHashMap<String, BinaryValue>()
            populateEntries(fields, map)
            return JsBinaryValue(BinaryValue.ofObject(map))
        }

        @JsStatic
        fun fromAny(value: dynamic): JsBinaryValue =
            JsBinaryValue(JsBinaryValueCodec.toBinaryValue(value))

        private fun populateEntries(source: dynamic, dest: MutableMap<String, BinaryValue>) {
            if (source == null || source === undefined) return
            if (source is Map<*, *>) {
                val map = source as Map<*, *>
                for ((k, v) in map) {
                    if (k != null) {
                        dest[k.toString()] = JsBinaryValueCodec.toBinaryValue(v)
                    }
                }
                return
            }
            if (JsBinaryCodecsBridge.jsIsJsMap(source)) {
                source.forEach { v: dynamic, k: dynamic ->
                    if (k != null && k !== undefined) {
                        dest[k.toString()] = JsBinaryValueCodec.toBinaryValue(v)
                    }
                }
                return
            }
            val keys = JsBinaryCodecsBridge.jsObjectKeys(source)
            for (k in keys) {
                dest[k] = JsBinaryValueCodec.toBinaryValue(source[k])
            }
        }
    }
}
