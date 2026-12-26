@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.JsException

@JsFun("() => Symbol('knode.wasm.undefined')")
private external fun wUndefinedSentinel(): JsAny

@JsFun("(v) => v === null || v === undefined")
private external fun wIsNullOrUndefined(v: JsAny?): Boolean

@JsFun("(a, b) => a === b")
private external fun wStrictEquals(a: JsAny, b: JsAny): Boolean

@JsFun("(v) => typeof v")
private external fun wTypeOf(v: JsAny?): String

@JsFun("(v) => Array.isArray(v)")
private external fun wIsArray(v: JsAny?): Boolean

@JsFun("(v) => v instanceof Uint8Array")
private external fun wIsUint8Array(v: JsAny?): Boolean

@JsFun("(v) => v instanceof Set")
private external fun wIsSet(v: JsAny?): Boolean

@JsFun("(o, k) => Object.prototype.hasOwnProperty.call(o, k)")
private external fun wHasOwnProperty(o: JsAny, k: String): Boolean

@JsFun("(o, k) => typeof o[k] === 'function'")
private external fun wHasFunction(o: JsAny, k: String): Boolean

@JsFun("() => ({})")
private external fun wNewObject(): JsAny

@JsFun("() => []")
private external fun wNewArray(): JsAny

@JsFun("() => new Set()")
private external fun wNewSet(): JsAny

@JsFun("(s, v, sentinel) => { s.add(v === sentinel ? undefined : v); }")
private external fun wSetAdd(s: JsAny, v: JsAny?, sentinel: JsAny)

@JsFun("(s) => Array.from(s)")
private external fun wSetToArray(s: JsAny): JsAny

@JsFun("(a) => a.length | 0")
private external fun wArrayLength(a: JsAny): Int

@JsFun("(a, i) => a[i]")
private external fun wArrayGet(a: JsAny, i: Int): JsAny?

@JsFun("(a, i, v, sentinel) => { a[i] = v === sentinel ? undefined : v; }")
private external fun wArraySet(a: JsAny, i: Int, v: JsAny?, sentinel: JsAny)

@JsFun("(a, v, sentinel) => { a.push(v === sentinel ? undefined : v); }")
private external fun wArrayPushSentinel(a: JsAny, v: JsAny?, sentinel: JsAny)

@JsFun("(a, i, v, sentinel) => { a.splice(i, 0, v === sentinel ? undefined : v); }")
private external fun wArrayInsertAt(a: JsAny, i: Int, v: JsAny?, sentinel: JsAny)

@JsFun("(a, i) => a.splice(i, 1)[0]")
private external fun wArrayRemoveAt(a: JsAny, i: Int): JsAny?

@JsFun("(o, k) => o[k]")
private external fun wGetProp(o: JsAny, k: String): JsAny?

@JsFun("(o, k, v) => { o[k] = v; }")
private external fun wSetProp(o: JsAny, k: String, v: JsAny?)

@JsFun("(o, k) => { o[k] = undefined; }")
private external fun wSetPropUndefined(o: JsAny, k: String)

@JsFun("(o, k) => { delete o[k]; }")
private external fun wDeleteProp(o: JsAny, k: String)

@JsFun("(o) => Object.keys(o)")
private external fun wObjectKeys(o: JsAny): JsAny

@JsFun("(o) => Object.keys(o).length | 0")
private external fun wObjectKeysCount(o: JsAny): Int

@JsFun("(s) => s")
private external fun wFromString(s: String): JsAny

@JsFun("(n) => n")
private external fun wFromInt(n: Int): JsAny

@JsFun("(n) => n")
private external fun wFromDouble(n: Double): JsAny

@JsFun("(b) => b")
private external fun wFromBoolean(b: Boolean): JsAny

@JsFun("(v) => (v === null || v === undefined) ? null : String(v)")
private external fun wAsString(v: JsAny?): String?

@JsFun("(v) => typeof v === 'number' ? v : Number(v)")
private external fun wAsDoubleRaw(v: JsAny): Double

@JsFun("(v) => Boolean(v)")
private external fun wAsBooleanRaw(v: JsAny): Boolean

@JsFun("(len) => new Uint8Array(len)")
private external fun wNewUint8Array(len: Int): JsAny

@JsFun("(str) => { const len = str.length; const u8 = new Uint8Array(len); for (let i = 0; i < len; i++) { u8[i] = str.charCodeAt(i); } return u8; }")
private external fun wPackedStringToUint8Array(str: String): JsAny

@JsFun("(u8, off, str) => { const len = str.length; for (let i = 0; i < len; i++) { u8[off + i] = str.charCodeAt(i); } }")
private external fun wWritePackedStringToUint8Array(u8: JsAny, off: Int, str: String)

@JsFun("(u8) => u8.length | 0")
private external fun wUint8Length(u8: JsAny): Int

@JsFun("(u8, off, len) => { if (len <= 0) return ''; const end = off + len; if (len <= 8192) return String.fromCharCode.apply(null, u8.subarray(off, end)); const parts = []; for (let i = off; i < end; i += 8192) { const chunkEnd = i + 8192 < end ? i + 8192 : end; parts.push(String.fromCharCode.apply(null, u8.subarray(i, chunkEnd))); } return parts.join(''); }")
private external fun wUint8RangeToPackedString(u8: JsAny, off: Int, len: Int): String

@JsFun("(cb, sentinel) => function(k, v) { const kv = (v === undefined) ? sentinel : v; const r = cb(String(k), kv); return r === sentinel ? undefined : r; }")
private external fun wFn2RetSentinel(cb: (JsAny?, JsAny?) -> JsAny?, sentinel: JsAny): JsAny

@JsFun("(t, m) => t[m]()")
private external fun wCall0(t: JsAny, m: String): JsAny?

internal actual object KNodeJsInterop {
    private const val PACK_CHUNK_SIZE = 65536
    private val sentinel: JsAny = wUndefinedSentinel()

    actual fun undefinedSentinel(): JsAny = sentinel
    actual fun isNullOrUndefined(value: JsAny?): Boolean = wIsNullOrUndefined(value)
    actual fun isUndefinedSentinel(value: JsAny?): Boolean = value != null && wStrictEquals(value, sentinel)
    actual fun strictEquals(a: JsAny, b: JsAny): Boolean = wStrictEquals(a, b)
    actual fun typeOf(value: JsAny?): String = wTypeOf(value)
    actual fun isArray(value: JsAny?): Boolean = wIsArray(value)
    actual fun isUint8Array(value: JsAny?): Boolean = !wIsNullOrUndefined(value) && wIsUint8Array(value)
    actual fun isSet(value: JsAny?): Boolean = !wIsNullOrUndefined(value) && wIsSet(value)
    actual fun hasOwnProperty(target: JsAny, name: String): Boolean = wHasOwnProperty(target, name)
    actual fun hasFunction(target: JsAny, name: String): Boolean = wHasFunction(target, name)

    actual fun newObject(): JsAny = wNewObject()
    actual fun newArray(): JsAny = wNewArray()
    actual fun newSet(): JsAny = wNewSet()
    actual fun setAdd(set: JsAny, item: JsAny?) = wSetAdd(set, item, sentinel)
    actual fun setToArray(set: JsAny): JsAny = wSetToArray(set)
    actual fun arrayLength(array: JsAny): Int = wArrayLength(array)
    actual fun arrayGet(array: JsAny, index: Int): JsAny? = wArrayGet(array, index)
    actual fun arraySet(array: JsAny, index: Int, item: JsAny?) = wArraySet(array, index, item, sentinel)
    actual fun arrayPushSentinel(array: JsAny, item: JsAny?) = wArrayPushSentinel(array, item, sentinel)
    actual fun arrayInsertAt(array: JsAny, index: Int, item: JsAny?) = wArrayInsertAt(array, index, item, sentinel)
    actual fun arrayRemoveAt(array: JsAny, index: Int): JsAny? = wArrayRemoveAt(array, index)

    actual fun getProp(target: JsAny, name: String): JsAny? = wGetProp(target, name)
    actual fun setProp(target: JsAny, name: String, value: JsAny?) = wSetProp(target, name, value)
    actual fun setPropUndefined(target: JsAny, name: String) = wSetPropUndefined(target, name)
    actual fun deleteProp(target: JsAny, name: String) = wDeleteProp(target, name)

    actual fun objectKeys(target: JsAny): List<String> {
        val arr = wObjectKeys(target)
        val len = wArrayLength(arr)
        return List(len) { i -> wAsString(wArrayGet(arr, i)) ?: "" }
    }

    actual fun objectKeysCount(target: JsAny): Int = wObjectKeysCount(target)

    actual fun fromString(value: String): JsAny = wFromString(value)
    actual fun fromInt(value: Int): JsAny = wFromInt(value)
    actual fun fromDouble(value: Double): JsAny = wFromDouble(value)
    actual fun fromBoolean(value: Boolean): JsAny = wFromBoolean(value)
    actual fun asString(value: JsAny?): String? = wAsString(value)

    actual fun asDouble(value: JsAny?): Double? {
        if (value == null || wIsNullOrUndefined(value)) return null
        return if (wTypeOf(value) == "number") wAsDoubleRaw(value) else wAsString(value)?.toDoubleOrNull()
    }

    actual fun asBoolean(value: JsAny?): Boolean? {
        if (value == null || wIsNullOrUndefined(value)) return null
        return wAsBooleanRaw(value)
    }

    actual fun bytesToUint8Array(bytes: ByteArray, offset: Int, length: Int): JsAny {
        if (length <= 0) return wNewUint8Array(0)
        if (length <= PACK_CHUNK_SIZE) {
            return wPackedStringToUint8Array(packBytesToSingleByteString(bytes, offset, length))
        }
        val u8 = wNewUint8Array(length)
        val scratch = CharArray(PACK_CHUNK_SIZE)
        var pos = 0
        while (pos < length) {
            val chunk = minOf(PACK_CHUNK_SIZE, length - pos)
            for (i in 0 until chunk) {
                scratch[i] = Char(bytes[offset + pos + i].toInt() and 0xFF)
            }
            wWritePackedStringToUint8Array(u8, pos, scratch.concatToString(0, chunk))
            pos += chunk
        }
        return u8
    }

    actual fun uint8ArrayToBytes(raw: JsAny): ByteArray {
        val len = wUint8Length(raw)
        if (len == 0) return ByteArray(0)
        val out = ByteArray(len)
        var pos = 0
        while (pos < len) {
            val chunk = minOf(PACK_CHUNK_SIZE, len - pos)
            val packed = wUint8RangeToPackedString(raw, pos, chunk)
            for (i in 0 until chunk) {
                out[pos + i] = packed[i].code.toByte()
            }
            pos += chunk
        }
        return out
    }

    actual fun bufferToUint8Array(buffer: KNodeBuffer): JsAny =
        bytesToUint8Array(buffer.backing, buffer.byteOffset, buffer.length)

    actual fun uint8ArrayToBuffer(raw: JsAny): KNodeBuffer {
        val bytes = uint8ArrayToBytes(raw)
        return if (bytes.isEmpty()) KNodeBuffer.EMPTY else KNodeBuffer.wrap(bytes)
    }

    actual fun fn2RetSentinel(block: (JsAny?, JsAny?) -> JsAny?): JsAny =
        wFn2RetSentinel(block, sentinel)

    actual fun call0(target: JsAny, method: String): JsAny? = wCall0(target, method)

    actual fun extractNativeJsObjectOrNull(value: Any?): JsAny? = when (value) {
        null -> null
        is Date -> value.raw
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

    private fun packBytesToSingleByteString(bytes: ByteArray, offset: Int, length: Int): String {
        val chars = CharArray(length)
        for (i in 0 until length) {
            chars[i] = Char(bytes[offset + i].toInt() and 0xFF)
        }
        return chars.concatToString()
    }

    fun mapJsException(ex: JsException, fallbackCode: String): Throwable {
        val raw = ex.thrownValue
        val name = if (raw != null && !wIsNullOrUndefined(raw)) wAsString(wGetProp(raw, "name")) ?: "" else ""
        val message = if (raw != null && !wIsNullOrUndefined(raw)) {
            wAsString(wGetProp(raw, "message")) ?: wAsString(raw) ?: ex.message ?: "JavaScript error"
        } else {
            ex.message ?: "JavaScript error"
        }
        return when (name) {
            "SyntaxError" -> SyntaxError(message, cause = ex)
            "RangeError" -> RangeError(message, cause = ex)
            "TypeError" -> TypeError(message, cause = ex)
            "URIError" -> URIError(message, cause = ex)
            "ReferenceError" -> ReferenceError(message, cause = ex)
            "InvalidCharacterError" -> KNodeException(message, cause = ex, code = "ERR_INVALID_CHAR")
            "DataCloneError" -> KNodeException(message, cause = ex, code = "ERR_DATA_CLONE")
            else -> KNodeException(message, cause = ex, code = fallbackCode)
        }
    }
}
