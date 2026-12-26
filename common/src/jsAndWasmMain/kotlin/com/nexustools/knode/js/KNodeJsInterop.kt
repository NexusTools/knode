@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.math.truncate

internal expect object KNodeJsInterop {
    fun undefinedSentinel(): JsAny
    fun isNullOrUndefined(value: JsAny?): Boolean
    fun isUndefinedSentinel(value: JsAny?): Boolean
    fun strictEquals(a: JsAny, b: JsAny): Boolean
    fun typeOf(value: JsAny?): String
    fun isArray(value: JsAny?): Boolean
    fun isUint8Array(value: JsAny?): Boolean
    fun isSet(value: JsAny?): Boolean
    fun hasOwnProperty(target: JsAny, name: String): Boolean
    fun hasFunction(target: JsAny, name: String): Boolean

    fun newObject(): JsAny
    fun newArray(): JsAny
    fun newSet(): JsAny
    fun setAdd(set: JsAny, item: JsAny?)
    fun setToArray(set: JsAny): JsAny
    fun arrayLength(array: JsAny): Int
    fun arrayGet(array: JsAny, index: Int): JsAny?
    fun arraySet(array: JsAny, index: Int, item: JsAny?)
    fun arrayPushSentinel(array: JsAny, item: JsAny?)
    fun arrayInsertAt(array: JsAny, index: Int, item: JsAny?)
    fun arrayRemoveAt(array: JsAny, index: Int): JsAny?

    fun getProp(target: JsAny, name: String): JsAny?
    fun setProp(target: JsAny, name: String, value: JsAny?)
    fun setPropUndefined(target: JsAny, name: String)
    fun deleteProp(target: JsAny, name: String)
    fun objectKeys(target: JsAny): List<String>
    fun objectKeysCount(target: JsAny): Int

    fun fromString(value: String): JsAny
    fun fromInt(value: Int): JsAny
    fun fromDouble(value: Double): JsAny
    fun fromBoolean(value: Boolean): JsAny
    fun asString(value: JsAny?): String?
    fun asDouble(value: JsAny?): Double?
    fun asBoolean(value: JsAny?): Boolean?

    fun bytesToUint8Array(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): JsAny
    fun uint8ArrayToBytes(raw: JsAny): ByteArray
    fun bufferToUint8Array(buffer: KNodeBuffer): JsAny
    fun uint8ArrayToBuffer(raw: JsAny): KNodeBuffer

    fun fn2RetSentinel(block: (JsAny?, JsAny?) -> JsAny?): JsAny
    fun call0(target: JsAny, method: String): JsAny?

    fun extractNativeJsObjectOrNull(value: Any?): JsAny?
}

internal object JsValueInteropSupport {
    internal class IdentityPair(val kt: Any, val js: JsAny)
    internal class JsIdentityPair(val js: JsAny, val kt: Any)

    fun fromJsLazy(raw: JsAny?): Any? {
        if (raw == null || KNodeJsInterop.isNullOrUndefined(raw) || KNodeJsInterop.isUndefinedSentinel(raw)) {
            return null
        }
        return when (KNodeJsInterop.typeOf(raw)) {
            "string" -> KNodeJsInterop.asString(raw)
            "boolean" -> KNodeJsInterop.asBoolean(raw)
            "number" -> jsNumberToKotlin(KNodeJsInterop.asDouble(raw) ?: Double.NaN)
            else -> when {
                KNodeJsInterop.isUint8Array(raw) -> KNodeJsInterop.uint8ArrayToBuffer(raw)
                KNodeJsInterop.isArray(raw) -> JsArrayListView(raw)
                KNodeJsInterop.typeOf(raw) == "object" -> JsObjectMapView(raw)
                else -> KNodeJsInterop.asString(raw)
            }
        }
    }

    fun fromJsStructured(raw: JsAny?, seen: MutableList<JsIdentityPair>? = null): Any? {
        if (raw == null || KNodeJsInterop.isNullOrUndefined(raw) || KNodeJsInterop.isUndefinedSentinel(raw)) {
            return null
        }
        return when (KNodeJsInterop.typeOf(raw)) {
            "string" -> KNodeJsInterop.asString(raw)
            "boolean" -> KNodeJsInterop.asBoolean(raw)
            "number" -> jsNumberToKotlin(KNodeJsInterop.asDouble(raw) ?: Double.NaN)
            else -> when {
                KNodeJsInterop.isUint8Array(raw) -> KNodeJsInterop.uint8ArrayToBuffer(raw)
                KNodeJsInterop.isSet(raw) -> {
                    val activeSeen = seen ?: mutableListOf()
                    for (i in 0 until activeSeen.size) {
                        if (KNodeJsInterop.strictEquals(activeSeen[i].js, raw)) return activeSeen[i].kt
                    }
                    val out = LinkedHashSet<Any?>()
                    activeSeen.add(JsIdentityPair(raw, out))
                    val arr = KNodeJsInterop.setToArray(raw)
                    val len = KNodeJsInterop.arrayLength(arr)
                    for (i in 0 until len) {
                        out.add(fromJsStructured(KNodeJsInterop.arrayGet(arr, i), activeSeen))
                    }
                    out
                }
                KNodeJsInterop.isArray(raw) -> {
                    val activeSeen = seen ?: mutableListOf()
                    for (i in 0 until activeSeen.size) {
                        if (KNodeJsInterop.strictEquals(activeSeen[i].js, raw)) return activeSeen[i].kt
                    }
                    val len = KNodeJsInterop.arrayLength(raw)
                    val out = ArrayList<Any?>(len)
                    activeSeen.add(JsIdentityPair(raw, out))
                    for (i in 0 until len) {
                        out.add(fromJsStructured(KNodeJsInterop.arrayGet(raw, i), activeSeen))
                    }
                    out
                }
                KNodeJsInterop.typeOf(raw) == "object" -> {
                    val activeSeen = seen ?: mutableListOf()
                    for (i in 0 until activeSeen.size) {
                        if (KNodeJsInterop.strictEquals(activeSeen[i].js, raw)) return activeSeen[i].kt
                    }
                    val out = linkedMapOf<String, Any?>()
                    activeSeen.add(JsIdentityPair(raw, out))
                    for (k in KNodeJsInterop.objectKeys(raw)) {
                        out[k] = fromJsStructured(KNodeJsInterop.getProp(raw, k), activeSeen)
                    }
                    out
                }
                else -> KNodeJsInterop.asString(raw)
            }
        }
    }

    fun toJsForJson(value: Any?, seen: MutableList<IdentityPair>? = null): JsAny? {
        if (value == null) return null
        if (value === Unit || value is Function<*>) return KNodeJsInterop.undefinedSentinel()
        if (value is JsObjectMapView) return value.raw
        if (value is JsArrayListView) return value.raw
        KNodeJsInterop.extractNativeJsObjectOrNull(value)?.let { return it }
        return when (value) {
            is String -> KNodeJsInterop.fromString(value)
            is Char -> KNodeJsInterop.fromString(value.toString())
            is Boolean -> KNodeJsInterop.fromBoolean(value)
            is Byte -> KNodeJsInterop.fromInt(value.toInt())
            is Short -> KNodeJsInterop.fromInt(value.toInt())
            is Int -> KNodeJsInterop.fromInt(value)
            is Long -> KNodeJsInterop.fromDouble(value.toDouble())
            is Float -> KNodeJsInterop.fromDouble(value.toDouble())
            is Double -> KNodeJsInterop.fromDouble(value)
            is KNodeBuffer -> KNodeJsInterop.bufferToUint8Array(value)
            is ByteArray -> KNodeJsInterop.bytesToUint8Array(value)
            is List<*> -> {
                val activeSeen = seen ?: mutableListOf()
                for (i in 0 until activeSeen.size) {
                    if (activeSeen[i].kt === value) return activeSeen[i].js
                }
                val arr = KNodeJsInterop.newArray()
                activeSeen.add(IdentityPair(value, arr))
                for (item in value) {
                    KNodeJsInterop.arrayPushSentinel(arr, toJsForJson(item, activeSeen))
                }
                arr
            }
            is Iterable<*> -> {
                val activeSeen = seen ?: mutableListOf()
                for (i in 0 until activeSeen.size) {
                    if (activeSeen[i].kt === value) return activeSeen[i].js
                }
                val arr = KNodeJsInterop.newArray()
                activeSeen.add(IdentityPair(value as Any, arr))
                for (item in value) {
                    KNodeJsInterop.arrayPushSentinel(arr, toJsForJson(item, activeSeen))
                }
                arr
            }
            is Array<*> -> {
                val activeSeen = seen ?: mutableListOf()
                for (i in 0 until activeSeen.size) {
                    if (activeSeen[i].kt === value) return activeSeen[i].js
                }
                val arr = KNodeJsInterop.newArray()
                activeSeen.add(IdentityPair(value, arr))
                for (item in value) {
                    KNodeJsInterop.arrayPushSentinel(arr, toJsForJson(item, activeSeen))
                }
                arr
            }
            is Map<*, *> -> {
                val activeSeen = seen ?: mutableListOf()
                for (i in 0 until activeSeen.size) {
                    if (activeSeen[i].kt === value) return activeSeen[i].js
                }
                val obj = KNodeJsInterop.newObject()
                activeSeen.add(IdentityPair(value, obj))
                for ((k, v) in value.entries) {
                    val key = k.toString()
                    if (v === Unit || v is Function<*>) {
                        KNodeJsInterop.setPropUndefined(obj, key)
                    } else {
                        KNodeJsInterop.setProp(obj, key, toJsForJson(v, activeSeen))
                    }
                }
                obj
            }
            else -> throw TypeError(
                message = "Do not know how to serialize value of type '${value::class.simpleName ?: "unknown"}' to JSON",
                code = "ERR_TYPE_ERROR"
            )
        }
    }

    fun toJsForClone(value: Any?, seen: MutableList<IdentityPair>? = null): JsAny? {
        if (value == null) return null
        if (value === Unit) return KNodeJsInterop.undefinedSentinel()
        if (value is JsObjectMapView) return value.raw
        if (value is JsArrayListView) return value.raw
        KNodeJsInterop.extractNativeJsObjectOrNull(value)?.let { return it }
        return when (value) {
            is String -> KNodeJsInterop.fromString(value)
            is Char -> KNodeJsInterop.fromString(value.toString())
            is Boolean -> KNodeJsInterop.fromBoolean(value)
            is Byte -> KNodeJsInterop.fromInt(value.toInt())
            is Short -> KNodeJsInterop.fromInt(value.toInt())
            is Int -> KNodeJsInterop.fromInt(value)
            is Long -> KNodeJsInterop.fromDouble(value.toDouble())
            is Float -> KNodeJsInterop.fromDouble(value.toDouble())
            is Double -> KNodeJsInterop.fromDouble(value)
            is KNodeBuffer -> KNodeJsInterop.bufferToUint8Array(value)
            is ByteArray -> KNodeJsInterop.bytesToUint8Array(value)
            is Set<*> -> {
                val activeSeen = seen ?: mutableListOf()
                for (i in 0 until activeSeen.size) {
                    if (activeSeen[i].kt === value) return activeSeen[i].js
                }
                val jsSet = KNodeJsInterop.newSet()
                activeSeen.add(IdentityPair(value, jsSet))
                for (item in value) {
                    KNodeJsInterop.setAdd(jsSet, toJsForClone(item, activeSeen))
                }
                jsSet
            }
            is List<*> -> {
                val activeSeen = seen ?: mutableListOf()
                for (i in 0 until activeSeen.size) {
                    if (activeSeen[i].kt === value) return activeSeen[i].js
                }
                val arr = KNodeJsInterop.newArray()
                activeSeen.add(IdentityPair(value, arr))
                for (item in value) {
                    KNodeJsInterop.arrayPushSentinel(arr, toJsForClone(item, activeSeen))
                }
                arr
            }
            is Array<*> -> {
                val activeSeen = seen ?: mutableListOf()
                for (i in 0 until activeSeen.size) {
                    if (activeSeen[i].kt === value) return activeSeen[i].js
                }
                val arr = KNodeJsInterop.newArray()
                activeSeen.add(IdentityPair(value, arr))
                for (item in value) {
                    KNodeJsInterop.arrayPushSentinel(arr, toJsForClone(item, activeSeen))
                }
                arr
            }
            is Map<*, *> -> {
                val activeSeen = seen ?: mutableListOf()
                for (i in 0 until activeSeen.size) {
                    if (activeSeen[i].kt === value) return activeSeen[i].js
                }
                val obj = KNodeJsInterop.newObject()
                activeSeen.add(IdentityPair(value, obj))
                for ((k, v) in value.entries) {
                    val key = k.toString()
                    if (v === Unit) {
                        KNodeJsInterop.setPropUndefined(obj, key)
                    } else {
                        KNodeJsInterop.setProp(obj, key, toJsForClone(v, activeSeen))
                    }
                }
                obj
            }
            else -> throw KNodeException(
                message = "Object of type '${value::class.simpleName ?: "unknown"}' could not be cloned",
                code = "ERR_DATA_CLONE"
            )
        }
    }

    fun coerceJsonInputString(text: Any?): String = when (text) {
        is String -> text
        null -> "null"
        Unit -> "undefined"
        is Double -> if (text == 0.0) "0" else text.toString()
        is Float -> if (text == 0.0f) "0" else text.toString()
        else -> text.toString()
    }

    fun normalizeJsonSpace(space: Any?): String? = when (space) {
        is String -> if (space.isEmpty()) null else if (space.length > 10) space.substring(0, 10) else space
        is Int -> if (space <= 0) null else " ".repeat(minOf(space, 10))
        is Long -> if (space <= 0L) null else " ".repeat(minOf(space, 10L).toInt())
        is Short -> if (space <= 0) null else " ".repeat(minOf(space.toInt(), 10))
        is Byte -> if (space <= 0) null else " ".repeat(minOf(space.toInt(), 10))
        is Double -> {
            if (!space.isFinite()) {
                if (space == Double.POSITIVE_INFINITY) "          " else null
            } else {
                val n = truncate(space).toInt()
                if (n <= 0) null else " ".repeat(minOf(n, 10))
            }
        }
        is Float -> {
            if (!space.isFinite()) {
                if (space == Float.POSITIVE_INFINITY) "          " else null
            } else {
                val n = truncate(space.toDouble()).toInt()
                if (n <= 0) null else " ".repeat(minOf(n, 10))
            }
        }
        else -> null
    }

    fun buildJsonReplacer(replacer: Any?): JsAny? = when (replacer) {
        null, Unit -> null
        is JsArrayListView -> replacer.raw
        is Function2<*, *, *> -> {
            @Suppress("UNCHECKED_CAST")
            val fn = replacer as (String, Any?) -> Any?
            KNodeJsInterop.fn2RetSentinel { rawKey, rawVal ->
                val key = KNodeJsInterop.asString(rawKey) ?: ""
                val ktVal = if (KNodeJsInterop.isUndefinedSentinel(rawVal)) {
                    Unit
                } else {
                    fromJsLazy(rawVal)
                }
                val replaced = fn(key, ktVal)
                if (replaced === Unit || replaced is Function<*>) {
                    KNodeJsInterop.undefinedSentinel()
                } else {
                    toJsForJson(replaced)
                }
            }
        }
        is Iterable<*> -> whitelistToJsArray(replacer)
        is Array<*> -> whitelistToJsArray(replacer.asIterable())
        else -> null
    }

    private fun whitelistToJsArray(items: Iterable<*>): JsAny {
        val arr = KNodeJsInterop.newArray()
        for (item in items) {
            when (item) {
                is String -> KNodeJsInterop.arrayPushSentinel(arr, KNodeJsInterop.fromString(item))
                is Int -> KNodeJsInterop.arrayPushSentinel(arr, KNodeJsInterop.fromInt(item))
                is Long -> KNodeJsInterop.arrayPushSentinel(arr, KNodeJsInterop.fromDouble(item.toDouble()))
                is Short -> KNodeJsInterop.arrayPushSentinel(arr, KNodeJsInterop.fromInt(item.toInt()))
                is Byte -> KNodeJsInterop.arrayPushSentinel(arr, KNodeJsInterop.fromInt(item.toInt()))
                is Double -> KNodeJsInterop.arrayPushSentinel(arr, KNodeJsInterop.fromDouble(item))
                is Float -> KNodeJsInterop.arrayPushSentinel(arr, KNodeJsInterop.fromDouble(item.toDouble()))
            }
        }
        return arr
    }

    private fun jsNumberToKotlin(d: Double): Number {
        if (!d.isFinite()) return d
        if (d == 0.0) {
            return if (1.0 / d > 0.0) 0 else d
        }
        if (d >= Int.MIN_VALUE.toDouble() && d <= Int.MAX_VALUE.toDouble() && truncate(d) == d) {
            return d.toInt()
        }
        return d
    }
}
