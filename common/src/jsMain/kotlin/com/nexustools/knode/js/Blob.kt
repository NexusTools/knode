@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import org.khronos.webgl.ArrayBuffer
import org.khronos.webgl.Int8Array
import org.khronos.webgl.Uint8Array
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.Promise
import kotlin.js.unsafeCast

@JsName("Blob")
private external class JsNativeBlob(parts: dynamic, options: dynamic) {
    val size: Double
    val type: String
    fun slice(start: Double, end: Double, contentType: String): JsNativeBlob
    fun text(): Promise<String>
    fun arrayBuffer(): Promise<ArrayBuffer>
}

actual class Blob private constructor(
    internal val raw: JsAny
) {
    private val native: JsNativeBlob = raw.unsafeCast<JsNativeBlob>()

    actual constructor(parts: List<Any>, type: String) : this(createRaw(parts, type))

    actual val size: Long get() = native.size.toLong()
    actual val type: String get() = native.type

    actual fun slice(start: Long, end: Long, contentType: String): Blob =
        Blob((native.slice(start.toDouble(), end.toDouble(), contentType) as Any).unsafeCast<JsAny>())

    actual fun text(): KNodePromise<String> {
        val resolvers = KNodePromise.withResolvers<String>(activeLoop())
        native.text().then(
            onFulfilled = { resolvers.resolve(it) },
            onRejected = { err -> resolvers.reject(toThrowable(err)) }
        )
        return resolvers.promise
    }

    actual fun arrayBuffer(): KNodePromise<KNodeBuffer> {
        val resolvers = KNodePromise.withResolvers<KNodeBuffer>(activeLoop())
        native.arrayBuffer().then(
            onFulfilled = { ab ->
                val u8 = Uint8Array(ab)
                val i8 = Int8Array(u8.buffer, u8.byteOffset, u8.byteLength)
                resolvers.resolve(KNodeBuffer.wrap(i8.unsafeCast<ByteArray>()))
            },
            onRejected = { err -> resolvers.reject(toThrowable(err)) }
        )
        return resolvers.promise
    }

    actual fun bytes(): KNodePromise<ByteArray> {
        val resolvers = KNodePromise.withResolvers<ByteArray>(activeLoop())
        native.arrayBuffer().then(
            onFulfilled = { ab ->
                val u8 = Uint8Array(ab)
                val i8 = Int8Array(u8.buffer, u8.byteOffset, u8.byteLength)
                resolvers.resolve(i8.unsafeCast<ByteArray>().copyOf())
            },
            onRejected = { err -> resolvers.reject(toThrowable(err)) }
        )
        return resolvers.promise
    }

    private fun activeLoop(): KNodeEventLoop? =
        KNodeEventLoop.currentOrNull()?.takeIf { it.isRunning }

    private fun toThrowable(err: Any?): Throwable =
        if (err is Throwable) err else KNodeException(err?.toString() ?: "Blob operation failed")

    internal companion object {
        fun wrapRaw(raw: JsAny): Blob = Blob(raw)

        private fun createRaw(parts: List<Any>, type: String): JsAny {
            val jsParts = KNodeJsInterop.newArray()
            for (part in parts) {
                val jsPart: JsAny = when (part) {
                    is String -> KNodeJsInterop.fromString(part)
                    is ByteArray -> KNodeJsInterop.bytesToUint8Array(part)
                    is KNodeBuffer -> KNodeJsInterop.bufferToUint8Array(part)
                    is Blob -> part.raw
                    else -> KNodeJsInterop.fromString(part.toString())
                }
                KNodeJsInterop.arrayPushSentinel(jsParts, jsPart)
            }
            val opts = js("({})")
            opts.type = type
            return (JsNativeBlob(jsParts, opts) as Any).unsafeCast<JsAny>()
        }
    }
}
