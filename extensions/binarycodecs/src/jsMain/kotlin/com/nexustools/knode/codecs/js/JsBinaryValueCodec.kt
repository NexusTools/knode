@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.codecs.js

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.codecs.BinaryCodecRegistry
import com.nexustools.knode.codecs.BinarySerializableObject
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.codecs.BinaryValueKind
import com.nexustools.knode.codecs.classifyNumberToBinaryValue
import org.khronos.webgl.ArrayBuffer
import org.khronos.webgl.Uint8Array
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

@JsExport
@JsName("BinaryValueCodec")
class JsBinaryValueCodec private constructor() {
    companion object {
        @JsStatic
        fun fromJs(value: dynamic): JsBinaryValue =
            JsBinaryValue(toBinaryValue(value))

        @JsStatic
        fun toJs(value: JsBinaryValue): dynamic =
            fromBinaryValue(value.raw)

        @JsExport.Ignore
        fun toBinaryValue(value: dynamic): BinaryValue {
            if (value == null || value === undefined) return BinaryValue.Null
            if (value is BinaryValue) return value as BinaryValue
            if (value is JsBinaryValue) return (value as JsBinaryValue).raw

            val jsType = JsBinaryCodecsBridge.jsTypeOf(value)
            when (jsType) {
                "boolean" -> return BinaryValue.ofBoolean(value as Boolean)
                "string" -> return BinaryValue.ofString(value as String)
                "number" -> return classifyNumberToBinaryValue(value as Double)
                "bigint" -> {
                    val text = value.toString() as String
                    text.toLongOrNull()?.let { return BinaryValue.ofInt64(it) }
                    text.toULongOrNull()?.let { return BinaryValue.ofUInt64(it) }
                    return BinaryValue.ofFloat64(js("Number(value)") as Double)
                }
                "symbol", "function" -> return BinaryValue.ofString(value.toString() as String)
            }

            return when {
                value is Long -> BinaryValue.ofInt64(value as Long)
                value is ULong -> BinaryValue.ofUInt64(value as ULong)
                value is UInt -> BinaryValue.ofInt64((value as UInt).toLong())
                value is UShort -> BinaryValue.ofInt32((value as UShort).toInt())
                value is UByte -> BinaryValue.ofInt16((value as UByte).toShort())
                value is Char -> BinaryValue.ofString((value as Char).toString())
                value is Enum<*> -> BinaryValue.ofString((value as Enum<*>).name)
                value is ByteArray -> BinaryValue.ofBytes(value as ByteArray)
                value is KNodeBuffer -> BinaryValue.ofBuffer(value as KNodeBuffer)
                JsBinaryCodecsBridge.jsIsDate(value) -> BinaryValue.ofDate((value.getTime() as Double).toLong())
                JsBinaryCodecsBridge.jsIsUint8Array(value) ->
                    BinaryValue.ofBytes(JsBinaryCodecsBridge.uint8ArrayToByteArray(value.unsafeCast<Uint8Array>()))
                JsBinaryCodecsBridge.jsIsArrayBuffer(value) ->
                    BinaryValue.ofBytes(JsBinaryCodecsBridge.uint8ArrayToByteArray(Uint8Array(value.unsafeCast<ArrayBuffer>())))
                JsBinaryCodecsBridge.jsIsArrayBufferView(value) -> {
                    val u8 = Uint8Array(
                        value.buffer.unsafeCast<ArrayBuffer>(),
                        value.byteOffset as Int,
                        value.byteLength as Int
                    )
                    BinaryValue.ofBytes(JsBinaryCodecsBridge.uint8ArrayToByteArray(u8))
                }
                JsBinaryCodecsBridge.jsIsArray(value) -> {
                    val len = value.length as Int
                    val list = ArrayList<BinaryValue>(len)
                    for (i in 0 until len) {
                        list.add(toBinaryValue(value[i]))
                    }
                    BinaryValue.ofArray(list)
                }
                value is Iterable<*> -> BinaryValue.ofArray((value as Iterable<*>).map { item -> toBinaryValue(item) })
                value is Array<*> -> BinaryValue.ofArray((value as Array<*>).map { item -> toBinaryValue(item) })
                value is ShortArray -> BinaryValue.ofArray((value as ShortArray).map { item -> BinaryValue.ofInt16(item) })
                value is IntArray -> BinaryValue.ofArray((value as IntArray).map { item -> BinaryValue.ofInt32(item) })
                value is LongArray -> BinaryValue.ofArray((value as LongArray).map { item -> BinaryValue.ofInt64(item) })
                value is FloatArray -> BinaryValue.ofArray((value as FloatArray).map { item -> BinaryValue.ofFloat32(item) })
                value is DoubleArray -> BinaryValue.ofArray((value as DoubleArray).map { item -> BinaryValue.ofFloat64(item) })
                value is BooleanArray -> BinaryValue.ofArray((value as BooleanArray).map { item -> BinaryValue.ofBoolean(item) })
                value is CharArray -> BinaryValue.ofString((value as CharArray).concatToString())
                value is Map<*, *> -> {
                    val map = value as Map<*, *>
                    val entries = LinkedHashMap<String, BinaryValue>(map.size)
                    for ((k, v) in map) {
                        if (k != null) {
                            entries[k.toString()] = toBinaryValue(v)
                        }
                    }
                    BinaryValue.ofMap(entries)
                }
                JsBinaryCodecsBridge.jsIsJsMap(value) -> {
                    val entries = LinkedHashMap<String, BinaryValue>()
                    value.forEach { v: dynamic, k: dynamic ->
                        if (k != null && k !== undefined) {
                            entries[k.toString()] = toBinaryValue(v)
                        }
                    }
                    BinaryValue.ofMap(entries)
                }
                JsBinaryCodecsBridge.jsIsJsSet(value) -> {
                    val list = ArrayList<BinaryValue>()
                    value.forEach { v: dynamic ->
                        list.add(toBinaryValue(v))
                    }
                    BinaryValue.ofArray(list)
                }
                value is BinarySerializableObject -> {
                    val map = (value as BinarySerializableObject).toBinaryMap()
                    val fields = LinkedHashMap<String, BinaryValue>(map.size)
                    for ((k, v) in map) {
                        fields[k] = toBinaryValue(v)
                    }
                    BinaryValue.ofObject(fields)
                }
                value is JsBinarySerializableObject -> {
                    val rawMap = (value as JsBinarySerializableObject).toBinaryMap()
                    toBinaryValue(rawMap).let { bv ->
                        if (bv.isMap || bv.isObject) BinaryValue.ofObject(bv.mapEntries) else bv
                    }
                }
                JsBinaryCodecsBridge.jsHasFunction(value, "toBinaryMap") -> {
                    val rawMap = value.toBinaryMap()
                    toBinaryValue(rawMap).let { bv ->
                        if (bv.isMap || bv.isObject) BinaryValue.ofObject(bv.mapEntries) else bv
                    }
                }
                else -> {
                    BinaryCodecRegistry.encode(value as Any)?.let { return it }
                    val keys = JsBinaryCodecsBridge.jsObjectKeys(value)
                    val fields = LinkedHashMap<String, BinaryValue>(keys.size)
                    for (k in keys) {
                        fields[k] = toBinaryValue(value[k])
                    }
                    BinaryValue.ofObject(fields)
                }
            }
        }

        @JsExport.Ignore
        fun fromBinaryValue(value: BinaryValue): dynamic = when (value.kind) {
            BinaryValueKind.NULL -> null
            BinaryValueKind.BOOLEAN -> value.booleanValue ?: false
            BinaryValueKind.INT8 -> (value.numberValue?.toByte() ?: 0).toInt()
            BinaryValueKind.INT16 -> (value.numberValue?.toShort() ?: 0).toInt()
            BinaryValueKind.INT32 -> value.numberValue?.toInt() ?: 0
            BinaryValueKind.INT64 -> JsBinaryCodecsBridge.longToJsSafe(value.numberValue?.toLong() ?: 0L)
            BinaryValueKind.UINT64 -> JsBinaryCodecsBridge.ulongToJsSafe(value.unsignedLongValue ?: 0UL)
            BinaryValueKind.FLOAT32 -> value.numberValue?.toFloat()?.toDouble() ?: 0.0
            BinaryValueKind.FLOAT64 -> value.numberValue?.toDouble() ?: 0.0
            BinaryValueKind.STRING -> value.stringValue ?: ""
            BinaryValueKind.BYTES ->
                JsBinaryCodecsBridge.byteArrayToUint8ArrayView(value.bytesOrNull() ?: ByteArray(0))
            BinaryValueKind.DATE ->
                JsBinaryCodecsBridge.jsNewDate((value.dateEpochMillis ?: 0L).toDouble())
            BinaryValueKind.UID -> JsBinaryCodecsBridge.ulongToJsSafe(value.uidValue ?: 0UL)
            BinaryValueKind.ARRAY -> {
                val arr: dynamic = js("([])")
                for (elem in value.arrayElements) {
                    arr.push(fromBinaryValue(elem))
                }
                arr
            }
            BinaryValueKind.MAP, BinaryValueKind.OBJECT -> {
                val obj: dynamic = js("({})")
                for ((k, v) in value.mapEntries) {
                    JsBinaryCodecsBridge.jsSetSafeProp(obj, k, fromBinaryValue(v))
                }
                obj
            }
        }
    }
}
