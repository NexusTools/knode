@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import com.nexustools.knode.buffer.KNodeBuffer
import org.khronos.webgl.Int8Array
import org.khronos.webgl.Uint8Array
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.unsafeCast

internal actual object KNodeJsInterop {
    private val sentinel: JsAny = js("Symbol('knode.js.undefined')").unsafeCast<JsAny>()

    actual fun undefinedSentinel(): JsAny = sentinel

    actual fun isNullOrUndefined(value: JsAny?): Boolean {
        val d: dynamic = value
        return d == null || d === undefined
    }

    actual fun isUndefinedSentinel(value: JsAny?): Boolean =
        value != null && jsStrictEquals(value, sentinel)

    actual fun strictEquals(a: JsAny, b: JsAny): Boolean = jsStrictEquals(a, b)

    actual fun typeOf(value: JsAny?): String {
        val d: dynamic = value
        return jsTypeOfRaw(d)
    }

    actual fun isArray(value: JsAny?): Boolean {
        val d: dynamic = value
        return js("Array.isArray")(d) as Boolean
    }

    actual fun isUint8Array(value: JsAny?): Boolean {
        val d: dynamic = value
        return d != null && d !== undefined && (js("d instanceof Uint8Array") as Boolean)
    }

    actual fun isSet(value: JsAny?): Boolean {
        val d: dynamic = value
        return d != null && d !== undefined && (js("d instanceof Set") as Boolean)
    }

    actual fun hasOwnProperty(target: JsAny, name: String): Boolean =
        jsHasOwnProp(target, name)

    actual fun hasFunction(target: JsAny, name: String): Boolean {
        val d: dynamic = target
        return jsTypeOfRaw(d[name]) == "function"
    }

    actual fun newObject(): JsAny = js("({})").unsafeCast<JsAny>()

    actual fun newArray(): JsAny = js("([])").unsafeCast<JsAny>()

    actual fun newSet(): JsAny = js("new Set()").unsafeCast<JsAny>()

    actual fun setAdd(set: JsAny, item: JsAny?) {
        val s: dynamic = set
        val v: dynamic = if (isUndefinedSentinel(item)) undefined else item
        s.add(v)
    }

    actual fun setToArray(set: JsAny): JsAny {
        val s: dynamic = set
        return (js("Array.from")(s) as Any).unsafeCast<JsAny>()
    }

    actual fun arrayLength(array: JsAny): Int =
        (array.asDynamic().length as Number).toInt()

    actual fun arrayGet(array: JsAny, index: Int): JsAny? {
        val v: dynamic = array.asDynamic()[index]
        return if (v == null || v === undefined) null else (v as Any).unsafeCast<JsAny>()
    }

    actual fun arraySet(array: JsAny, index: Int, item: JsAny?) {
        val v: dynamic = if (isUndefinedSentinel(item)) undefined else item
        array.asDynamic()[index] = v
    }

    actual fun arrayPushSentinel(array: JsAny, item: JsAny?) {
        val v: dynamic = if (isUndefinedSentinel(item)) undefined else item
        array.asDynamic().push(v)
    }

    actual fun arrayInsertAt(array: JsAny, index: Int, item: JsAny?) {
        val v: dynamic = if (isUndefinedSentinel(item)) undefined else item
        array.asDynamic().splice(index, 0, v)
    }

    actual fun arrayRemoveAt(array: JsAny, index: Int): JsAny? {
        val removed: dynamic = array.asDynamic().splice(index, 1)[0]
        return if (removed == null || removed === undefined) null else (removed as Any).unsafeCast<JsAny>()
    }

    actual fun getProp(target: JsAny, name: String): JsAny? {
        val v: dynamic = target.asDynamic()[name]
        return if (v == null || v === undefined) null else (v as Any).unsafeCast<JsAny>()
    }

    actual fun setProp(target: JsAny, name: String, value: JsAny?) {
        target.asDynamic()[name] = value
    }

    actual fun setPropUndefined(target: JsAny, name: String) {
        jsSetPropUndefined(target, name)
    }

    actual fun deleteProp(target: JsAny, name: String) {
        jsDeletePropRaw(target, name)
    }

    actual fun objectKeys(target: JsAny): List<String> {
        val keys: dynamic = js("Object.keys")(target)
        val len = (keys.length as Number).toInt()
        return List(len) { i -> keys[i] as String }
    }

    actual fun objectKeysCount(target: JsAny): Int =
        (js("Object.keys")(target).length as Number).toInt()

    actual fun fromString(value: String): JsAny = (value as Any).unsafeCast<JsAny>()

    actual fun fromInt(value: Int): JsAny = (value as Any).unsafeCast<JsAny>()

    actual fun fromDouble(value: Double): JsAny = (value as Any).unsafeCast<JsAny>()

    actual fun fromBoolean(value: Boolean): JsAny = (value as Any).unsafeCast<JsAny>()

    actual fun asString(value: JsAny?): String? {
        if (isNullOrUndefined(value)) return null
        val d: dynamic = value
        return if (d is String) d else d.toString() as String
    }

    actual fun asDouble(value: JsAny?): Double? {
        if (isNullOrUndefined(value)) return null
        val d: dynamic = value
        return when (d) {
            is Number -> d.toDouble()
            else -> d.toString().toDoubleOrNull()
        }
    }

    actual fun asBoolean(value: JsAny?): Boolean? {
        if (isNullOrUndefined(value)) return null
        val d: dynamic = value
        return if (d is Boolean) d else js("Boolean")(d) as Boolean
    }

    actual fun bytesToUint8Array(bytes: ByteArray, offset: Int, length: Int): JsAny {
        val i8 = bytes.unsafeCast<Int8Array>()
        val u8 = Uint8Array(i8.buffer, i8.byteOffset + offset, length)
        return (u8 as Any).unsafeCast<JsAny>()
    }

    actual fun uint8ArrayToBytes(raw: JsAny): ByteArray {
        val d: dynamic = raw
        val u8: Uint8Array = if (d is Uint8Array) d else jsWrapUint8Array(d).unsafeCast<Uint8Array>()
        val i8 = Int8Array(u8.buffer, u8.byteOffset, u8.byteLength)
        return i8.unsafeCast<ByteArray>().copyOf()
    }

    actual fun bufferToUint8Array(buffer: KNodeBuffer): JsAny =
        bytesToUint8Array(buffer.backing, buffer.byteOffset, buffer.length)

    actual fun uint8ArrayToBuffer(raw: JsAny): KNodeBuffer =
        KNodeBuffer.wrap(uint8ArrayToBytes(raw))

    actual fun fn2RetSentinel(block: (JsAny?, JsAny?) -> JsAny?): JsAny {
        val wrapped = jsWrapFn2Sentinel(
            block = { a, b ->
                val ka = if (a == null) null else if (a === undefined) sentinel else (a as Any).unsafeCast<JsAny>()
                val kb = if (b == null) null else if (b === undefined) sentinel else (b as Any).unsafeCast<JsAny>()
                block(ka, kb)
            },
            sentinel = sentinel
        )
        return (wrapped as Any).unsafeCast<JsAny>()
    }

    actual fun call0(target: JsAny, method: String): JsAny? {
        val t: dynamic = target
        val res: dynamic = t[method]()
        return if (res == null || res === undefined) null else (res as Any).unsafeCast<JsAny>()
    }

    actual fun extractNativeJsObjectOrNull(value: Any?): JsAny? = when (value) {
        null -> null
        is Date -> (value as Any).unsafeCast<JsAny>()
        is RegExp -> value.raw
        is URL -> value.raw
        is URLSearchParams -> value.raw
        is Headers -> value.raw
        is Blob -> value.raw
        is FormData -> value.raw
        is AbortController -> value.raw
        is AbortSignal -> value.rawSignal
        is Event -> value.raw
        is EventTarget -> value.rawTarget
        is TextEncoder -> value.raw
        is TextDecoder -> value.raw
        is Performance -> value.raw
        else -> null
    }
}

private fun jsStrictEquals(a: dynamic, b: dynamic): Boolean = js("a === b") as Boolean
private fun jsTypeOfRaw(v: dynamic): String = js("typeof v") as String
private fun jsHasOwnProp(o: dynamic, k: String): Boolean = js("Object.prototype.hasOwnProperty.call(o, k)") as Boolean
private fun jsSetPropUndefined(o: dynamic, k: String) { js("o[k] = undefined") }
private fun jsDeletePropRaw(o: dynamic, k: String) { js("delete o[k]") }
private fun jsWrapUint8Array(v: dynamic): dynamic = js("new Uint8Array(v)")
private val jsWrapFn2Helper: dynamic =
    js("((block, sentinel) => function(k, v) { const r = block(k, v); return r === sentinel ? undefined : r; })")

private fun jsWrapFn2Sentinel(block: (dynamic, dynamic) -> dynamic, sentinel: dynamic): dynamic =
    jsWrapFn2Helper(block, sentinel)
