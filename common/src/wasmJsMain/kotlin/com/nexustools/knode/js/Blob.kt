@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

@JsFun("(parts, type) => new globalThis.Blob(parts, { type })")
private external fun wNewBlob(parts: JsAny, type: String): JsAny

@JsFun("(b) => b.size")
private external fun wBlobSize(b: JsAny): Double

@JsFun("(b) => b.type")
private external fun wBlobType(b: JsAny): String

@JsFun("(b, s, e, t) => b.slice(s, e, t)")
private external fun wBlobSlice(b: JsAny, s: Double, e: Double, t: String): JsAny

@JsFun("(b) => b.text()")
private external fun wBlobText(b: JsAny): JsAny

@JsFun("(b) => b.arrayBuffer()")
private external fun wBlobArrayBuffer(b: JsAny): JsAny

@JsFun("(ab) => new Uint8Array(ab)")
private external fun wWrapArrayBufferAsUint8(ab: JsAny): JsAny

@JsFun("(p, ok, err) => p.then((v) => ok(v), (e) => err(e))")
private external fun wPromiseThen(p: JsAny, ok: (JsAny?) -> Unit, err: (JsAny?) -> Unit)

actual class Blob private constructor(
    internal val raw: JsAny
) {
    actual constructor(parts: List<Any>, type: String) : this(createRaw(parts, type))

    actual val size: Long get() = wBlobSize(raw).toLong()
    actual val type: String get() = wBlobType(raw)

    actual fun slice(start: Long, end: Long, contentType: String): Blob =
        Blob(wBlobSlice(raw, start.toDouble(), end.toDouble(), contentType))

    actual fun text(): KNodePromise<String> {
        val resolvers = KNodePromise.withResolvers<String>(activeLoop())
        wPromiseThen(
            p = wBlobText(raw),
            ok = { v -> resolvers.resolve(KNodeJsInterop.asString(v) ?: "") },
            err = { e -> resolvers.reject(mapRawError(e)) }
        )
        return resolvers.promise
    }

    actual fun arrayBuffer(): KNodePromise<KNodeBuffer> {
        val resolvers = KNodePromise.withResolvers<KNodeBuffer>(activeLoop())
        wPromiseThen(
            p = wBlobArrayBuffer(raw),
            ok = { ab -> resolvers.resolve(KNodeJsInterop.uint8ArrayToBuffer(wWrapArrayBufferAsUint8(ab!!))) },
            err = { e -> resolvers.reject(mapRawError(e)) }
        )
        return resolvers.promise
    }

    actual fun bytes(): KNodePromise<ByteArray> {
        val resolvers = KNodePromise.withResolvers<ByteArray>(activeLoop())
        wPromiseThen(
            p = wBlobArrayBuffer(raw),
            ok = { ab -> resolvers.resolve(KNodeJsInterop.uint8ArrayToBytes(wWrapArrayBufferAsUint8(ab!!))) },
            err = { e -> resolvers.reject(mapRawError(e)) }
        )
        return resolvers.promise
    }

    private fun activeLoop(): KNodeEventLoop? =
        KNodeEventLoop.currentOrNull()?.takeIf { it.isRunning }

    private fun mapRawError(err: JsAny?): Throwable =
        JsError(KNodeJsInterop.asString(err) ?: "Blob operation failed")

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
            return wNewBlob(jsParts, type)
        }
    }
}
