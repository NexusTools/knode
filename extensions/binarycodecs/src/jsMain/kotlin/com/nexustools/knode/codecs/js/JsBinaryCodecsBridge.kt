package com.nexustools.knode.codecs.js

import com.nexustools.knode.codecs.ByteBuffer
import com.nexustools.knode.codecs.ByteOrder
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.promise.KNodePromise
import org.khronos.webgl.ArrayBuffer
import org.khronos.webgl.Int8Array
import org.khronos.webgl.Uint8Array
import kotlin.js.Promise

internal object JsBinaryCodecsBridge {
    private const val MAX_SAFE_JS_INT_LONG = 9007199254740991L
    private const val MIN_SAFE_JS_INT_LONG = -9007199254740991L
    private const val MAX_SAFE_JS_INT_ULONG = 9007199254740991UL

    fun byteArrayToUint8ArrayView(
        bytes: ByteArray,
        offset: Int = 0,
        length: Int = bytes.size - offset
    ): Uint8Array {
        val cleanOffset = offset.coerceIn(0, bytes.size)
        val cleanLength = length.coerceIn(0, bytes.size - cleanOffset)
        val i8 = bytes.unsafeCast<Int8Array>()
        return Uint8Array(i8.buffer, i8.byteOffset + cleanOffset, cleanLength)
    }

    fun byteArrayToUint8ArrayCopy(
        bytes: ByteArray,
        offset: Int = 0,
        length: Int = bytes.size - offset
    ): Uint8Array {
        val view = byteArrayToUint8ArrayView(bytes, offset, length)
        return view.asDynamic().slice().unsafeCast<Uint8Array>()
    }

    fun uint8ArrayToByteArray(u8: Uint8Array): ByteArray =
        Int8Array(u8.buffer, u8.byteOffset, u8.byteLength).unsafeCast<ByteArray>()

    fun coerceToByteArray(raw: dynamic): ByteArray {
        if (raw == null || raw === undefined) {
            throw IllegalArgumentException("Expected Uint8Array, ArrayBuffer, or ByteBuffer, got null/undefined")
        }
        return when {
            raw is ByteArray -> raw as ByteArray
            raw is JsByteBuffer -> (raw as JsByteBuffer).raw.toByteArray()
            raw is ByteBuffer -> (raw as ByteBuffer).toByteArray()
            jsIsUint8Array(raw) -> uint8ArrayToByteArray(raw.unsafeCast<Uint8Array>())
            jsIsArrayBuffer(raw) -> uint8ArrayToByteArray(Uint8Array(raw.unsafeCast<ArrayBuffer>()))
            jsIsArrayBufferView(raw) -> {
                val u8 = Uint8Array(
                    raw.buffer.unsafeCast<ArrayBuffer>(),
                    raw.byteOffset as Int,
                    raw.byteLength as Int
                )
                uint8ArrayToByteArray(u8)
            }
            else -> throw IllegalArgumentException("Expected Uint8Array, ArrayBuffer, ArrayBufferView, or ByteBuffer")
        }
    }

    fun coerceToByteBuffer(raw: dynamic, defaultOrder: ByteOrder = ByteOrder.BIG_ENDIAN): ByteBuffer {
        if (raw is JsByteBuffer) return (raw as JsByteBuffer).raw
        if (raw is ByteBuffer) return raw as ByteBuffer
        return ByteBuffer.wrap(coerceToByteArray(raw), byteOrder = defaultOrder)
    }

    fun parseLong(value: dynamic): Long {
        if (value is Long) return value as Long
        if (value is ULong) return (value as ULong).toLong()
        if (jsTypeOf(value) == "bigint") {
            val text = value.toString() as String
            return text.toLongOrNull() ?: throw IllegalArgumentException("Int64 out of range: $text")
        }
        if (jsTypeOf(value) == "number") {
            val d = value as Double
            if (!d.isFinite()) throw IllegalArgumentException("Int64 must be finite: $d")
            return d.toLong()
        }
        if (jsTypeOf(value) == "string") {
            val text = (value as String).trim()
            return text.toLongOrNull() ?: throw IllegalArgumentException("Invalid Int64 string: $text")
        }
        throw IllegalArgumentException("Expected number, bigint, or decimal string for Int64")
    }

    fun parseULong(value: dynamic): ULong {
        if (value is ULong) return value as ULong
        if (value is Long) {
            val l = value as Long
            if (l < 0L) throw IllegalArgumentException("UInt64 must be non-negative: $l")
            return l.toULong()
        }
        if (jsTypeOf(value) == "bigint") {
            val text = value.toString() as String
            return text.toULongOrNull() ?: throw IllegalArgumentException("UInt64 out of range: $text")
        }
        if (jsTypeOf(value) == "number") {
            val d = value as Double
            if (!d.isFinite() || d < 0.0) throw IllegalArgumentException("UInt64 must be finite non-negative: $d")
            return d.toULong()
        }
        if (jsTypeOf(value) == "string") {
            val text = (value as String).trim()
            return text.toULongOrNull() ?: throw IllegalArgumentException("Invalid UInt64 string: $text")
        }
        throw IllegalArgumentException("Expected number, bigint, or decimal string for UInt64")
    }

    fun longToBigInt(value: Long): dynamic = jsBigInt(value.toString())

    fun ulongToBigInt(value: ULong): dynamic = jsBigInt(value.toString())

    fun longToJsSafe(value: Long): dynamic =
        if (value in MIN_SAFE_JS_INT_LONG..MAX_SAFE_JS_INT_LONG) {
            value.toDouble()
        } else {
            jsBigInt(value.toString())
        }

    fun ulongToJsSafe(value: ULong): dynamic =
        if (value <= MAX_SAFE_JS_INT_ULONG) {
            value.toDouble()
        } else {
            jsBigInt(value.toString())
        }

    fun <T, R> toJsPromise(promise: KNodePromise<T>, mapper: (T) -> R): Promise<R> =
        Promise { resolve, reject ->
            promise.then(
                onFulfilled = { value -> resolve(mapper(value)) },
                onRejected = { err -> reject(err) }
            )
        }

    fun loadNodeStreamModule(): dynamic {
        val mod = js(
            """
            (globalThis.process && typeof globalThis.process.getBuiltinModule === 'function')
                ? globalThis.process.getBuiltinModule('stream')
                : (typeof require === 'function' ? require('stream') : null)
            """
        )
        if (mod == null || mod === undefined) {
            throw KNodeUnsupportedCapabilityException(
                capability = "stream",
                message = "Node.js built-in 'stream' module is not available in this runtime"
            )
        }
        return mod
    }

    fun jsTypeOf(value: dynamic): String = js("typeof value") as String
    fun jsIsArray(value: dynamic): Boolean = js("Array.isArray(value)") as Boolean
    fun jsIsDate(value: dynamic): Boolean = js("value instanceof Date") as Boolean
    fun jsIsUint8Array(value: dynamic): Boolean = js("value instanceof Uint8Array") as Boolean
    fun jsIsArrayBuffer(value: dynamic): Boolean = js("value instanceof ArrayBuffer") as Boolean
    fun jsIsArrayBufferView(value: dynamic): Boolean = js("ArrayBuffer.isView(value)") as Boolean
    fun jsIsJsMap(value: dynamic): Boolean = js("value instanceof Map") as Boolean
    fun jsIsJsSet(value: dynamic): Boolean = js("value instanceof Set") as Boolean
    fun jsObjectKeys(obj: dynamic): Array<String> = js("Object.keys(obj)").unsafeCast<Array<String>>()
    fun jsHasFunction(target: dynamic, name: String): Boolean =
        target != null &&
            target !== undefined &&
            js("(typeof target === 'object' || typeof target === 'function') && typeof target[name] === 'function'") as Boolean

    fun jsBigInt(decimalString: String): dynamic = js("BigInt(decimalString)")
    fun jsNewDate(epochMillis: Double): dynamic = js("new Date(epochMillis)")

    fun jsSetSafeProp(obj: dynamic, key: String, value: dynamic) {
        if (key == "__proto__") {
            js("Object.defineProperty(obj, key, { value: value, writable: true, enumerable: true, configurable: true })")
        } else {
            obj[key] = value
        }
    }
}
