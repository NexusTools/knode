@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeImmediateHandle
import com.nexustools.knode.loop.KNodeTimerHandle
import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.JsException

@JsFun("(s) => globalThis.encodeURI(s)")
private external fun wEncodeURI(s: String): String

@JsFun("(s) => globalThis.decodeURI(s)")
private external fun wDecodeURI(s: String): String

@JsFun("(s) => globalThis.encodeURIComponent(s)")
private external fun wEncodeURIComponent(s: String): String

@JsFun("(s) => globalThis.decodeURIComponent(s)")
private external fun wDecodeURIComponent(s: String): String

@JsFun("(s) => globalThis.atob(s)")
private external fun wAtob(s: String): String

@JsFun("(s) => globalThis.btoa(s)")
private external fun wBtoa(s: String): String

@JsFun("(s, r) => globalThis.parseInt(s, r)")
private external fun wParseInt(s: String, r: Int): Double

@JsFun("(s) => globalThis.parseFloat(s)")
private external fun wParseFloat(s: String): Double

@JsFun("(v) => globalThis.isNaN(v)")
private external fun wIsNaN(v: Double): Boolean

@JsFun("(v) => globalThis.isFinite(v)")
private external fun wIsFinite(v: Double): Boolean

@JsFun("(cb) => { globalThis.queueMicrotask(cb); }")
private external fun wQueueMicrotask(cb: () -> Unit)

@JsFun("(val, sentinel) => globalThis.structuredClone(val === sentinel ? undefined : val)")
private external fun wStructuredClone(valOrSentinel: JsAny?, sentinel: JsAny): JsAny?

@JsFun("(cb, ms) => globalThis.setTimeout(cb, ms)")
private external fun wSetTimeout(cb: () -> Unit, ms: Double): JsAny

@JsFun("(h) => { globalThis.clearTimeout(h); }")
private external fun wClearTimeout(h: JsAny)

@JsFun("(cb, ms) => globalThis.setInterval(cb, ms)")
private external fun wSetInterval(cb: () -> Unit, ms: Double): JsAny

@JsFun("(h) => { globalThis.clearInterval(h); }")
private external fun wClearInterval(h: JsAny)

@JsFun("() => typeof globalThis.setImmediate === 'function'")
private external fun wHasSetImmediate(): Boolean

@JsFun("(cb) => globalThis.setImmediate(cb)")
private external fun wSetImmediate(cb: () -> Unit): JsAny

@JsFun("(h) => { globalThis.clearImmediate(h); }")
private external fun wClearImmediate(h: JsAny)

@JsFun("() => typeof globalThis.MessageChannel === 'function'")
private external fun wHasMessageChannel(): Boolean

@JsFun("(cb) => { const ch = new globalThis.MessageChannel(); ch.port1.onmessage = () => { ch.port1.close(); ch.port2.close(); cb(); }; ch.port2.postMessage(null); return ch; }")
private external fun wScheduleMessageChannel(cb: () -> Unit): JsAny

@JsFun("(ch) => { ch.port1.close(); ch.port2.close(); }")
private external fun wCloseMessageChannel(ch: JsAny)

private inline fun <R> wrapGlobalCall(fallbackCode: String, block: () -> R): R =
    try {
        block()
    } catch (ex: JsException) {
        throw KNodeJsInterop.mapJsException(ex, fallbackCode)
    }

actual fun encodeURI(uri: String): String =
    wrapGlobalCall("ERR_URI_MALFORMED") { wEncodeURI(uri) }

actual fun decodeURI(encodedURI: String): String =
    wrapGlobalCall("ERR_URI_MALFORMED") { wDecodeURI(encodedURI) }

actual fun encodeURIComponent(uriComponent: String): String =
    wrapGlobalCall("ERR_URI_MALFORMED") { wEncodeURIComponent(uriComponent) }

actual fun decodeURIComponent(encodedURIComponent: String): String =
    wrapGlobalCall("ERR_URI_MALFORMED") { wDecodeURIComponent(encodedURIComponent) }

actual fun atob(encodedData: String): String =
    wrapGlobalCall("ERR_INVALID_CHAR") { wAtob(encodedData) }

actual fun btoa(stringToEncode: String): String =
    wrapGlobalCall("ERR_INVALID_CHAR") { wBtoa(stringToEncode) }

actual fun parseInt(string: String, radix: Int): Double = wParseInt(string, radix)

actual fun parseFloat(string: String): Double = wParseFloat(string)

actual fun isNaN(number: Double): Boolean = wIsNaN(number)

actual fun isFinite(number: Double): Boolean = wIsFinite(number)

actual fun queueMicrotask(callback: () -> Unit) {
    wQueueMicrotask(callback)
}

actual fun structuredClone(value: Any?): Any? {
    if (value == null || value === Unit) return value
    if (value is Function<*>) {
        throw KNodeException("Function could not be cloned", code = "ERR_DATA_CLONE")
    }
    return wrapGlobalCall("ERR_DATA_CLONE") {
        when (value) {
            is ByteArray -> {
                val cloned = wStructuredClone(KNodeJsInterop.bytesToUint8Array(value), KNodeJsInterop.undefinedSentinel())
                KNodeJsInterop.uint8ArrayToBytes(cloned!!)
            }
            is KNodeBuffer -> {
                val cloned = wStructuredClone(KNodeJsInterop.bufferToUint8Array(value), KNodeJsInterop.undefinedSentinel())
                KNodeJsInterop.uint8ArrayToBuffer(cloned!!)
            }
            is IntArray -> value.copyOf()
            is LongArray -> value.copyOf()
            is DoubleArray -> value.copyOf()
            is FloatArray -> value.copyOf()
            is ShortArray -> value.copyOf()
            is CharArray -> value.copyOf()
            is BooleanArray -> value.copyOf()
            else -> {
                val cloned = wStructuredClone(JsValueInteropSupport.toJsForClone(value), KNodeJsInterop.undefinedSentinel())
                if (cloned == null) {
                    null
                } else {
                    when (value) {
                        is Date -> Date.wrapRaw(cloned)
                        is URL -> URL.wrapRaw(cloned)
                        is URLSearchParams -> URLSearchParams.wrapRaw(cloned)
                        is RegExp -> RegExp.wrapRaw(cloned)
                        is Blob -> Blob.wrapRaw(cloned)
                        else -> JsValueInteropSupport.fromJsStructured(cloned)
                    }
                }
            }
        }
    }
}

private var nextWasmTimerId: Long = 1L

actual fun setTimeout(callback: () -> Unit, delayMs: Long): KNodeTimerHandle =
    setTimeout(delayMs, callback)

actual fun setTimeout(delayMs: Long, callback: () -> Unit): KNodeTimerHandle {
    val clean = delayMs.coerceAtLeast(0L)
    return WasmNativeTimerHandle(nextWasmTimerId++, clean, isInterval = false, callback = callback).apply { arm() }
}

actual fun clearTimeout(handle: KNodeTimerHandle) {
    handle.cancel()
}

actual fun setInterval(callback: () -> Unit, intervalMs: Long): KNodeTimerHandle =
    setInterval(intervalMs, callback)

actual fun setInterval(intervalMs: Long, callback: () -> Unit): KNodeTimerHandle {
    val clean = intervalMs.coerceAtLeast(1L)
    return WasmNativeTimerHandle(nextWasmTimerId++, clean, isInterval = true, callback = callback).apply { arm() }
}

actual fun clearInterval(handle: KNodeTimerHandle) {
    handle.cancel()
}

actual fun setImmediate(callback: () -> Unit): KNodeImmediateHandle {
    val id = nextWasmTimerId++
    if (wHasSetImmediate()) {
        val handle = WasmNativeImmediateHandle(id)
        handle.rawHandle = wSetImmediate {
            if (!handle.isCancelled) callback()
        }
        return handle
    }
    val handle = WasmFallbackImmediateHandle(id)
    if (wHasMessageChannel()) {
        val ch = wScheduleMessageChannel {
            if (!handle.isCancelled) callback()
        }
        handle.cancelAction = { wCloseMessageChannel(ch) }
    } else {
        val raw = wSetTimeout({
            if (!handle.isCancelled) callback()
        }, 0.0)
        handle.cancelAction = { wClearTimeout(raw) }
    }
    return handle
}

actual fun clearImmediate(handle: KNodeImmediateHandle) {
    handle.cancel()
}

private class WasmNativeTimerHandle(
    override val id: Long,
    override val delayMs: Long,
    override val isInterval: Boolean,
    private val callback: () -> Unit
) : KNodeTimerHandle {
    private var rawHandle: JsAny? = null
    override var isRef: Boolean = true
        private set
    override var isCancelled: Boolean = false
        private set

    fun arm() {
        if (isCancelled) return
        val ms = delayMs.toDouble()
        rawHandle = if (isInterval) {
            wSetInterval({ if (!isCancelled) callback() }, ms)
        } else {
            wSetTimeout({ if (!isCancelled) callback() }, ms)
        }
    }

    override fun ref(): KNodeTimerHandle {
        isRef = true
        rawHandle?.let { h ->
            if (KNodeJsInterop.hasFunction(h, "ref")) KNodeJsInterop.call0(h, "ref")
        }
        return this
    }

    override fun unref(): KNodeTimerHandle {
        isRef = false
        rawHandle?.let { h ->
            if (KNodeJsInterop.hasFunction(h, "unref")) KNodeJsInterop.call0(h, "unref")
        }
        return this
    }

    override fun refresh(): KNodeTimerHandle {
        if (!isCancelled) {
            val h = rawHandle
            if (h != null && KNodeJsInterop.hasFunction(h, "refresh")) {
                KNodeJsInterop.call0(h, "refresh")
            } else {
                clearRaw()
                arm()
            }
        }
        return this
    }

    override fun cancel() {
        if (!isCancelled) {
            isCancelled = true
            clearRaw()
        }
    }

    private fun clearRaw() {
        val h = rawHandle ?: return
        rawHandle = null
        if (isInterval) wClearInterval(h) else wClearTimeout(h)
    }
}

private class WasmNativeImmediateHandle(
    override val id: Long
) : KNodeImmediateHandle {
    var rawHandle: JsAny? = null
    override var isRef: Boolean = true
        private set
    override var isCancelled: Boolean = false
        private set

    override fun ref(): KNodeImmediateHandle {
        isRef = true
        rawHandle?.let { h ->
            if (KNodeJsInterop.hasFunction(h, "ref")) KNodeJsInterop.call0(h, "ref")
        }
        return this
    }

    override fun unref(): KNodeImmediateHandle {
        isRef = false
        rawHandle?.let { h ->
            if (KNodeJsInterop.hasFunction(h, "unref")) KNodeJsInterop.call0(h, "unref")
        }
        return this
    }

    override fun cancel() {
        if (!isCancelled) {
            isCancelled = true
            val h = rawHandle ?: return
            rawHandle = null
            wClearImmediate(h)
        }
    }
}

private class WasmFallbackImmediateHandle(
    override val id: Long
) : KNodeImmediateHandle {
    var cancelAction: (() -> Unit)? = null
    override var isRef: Boolean = true
        private set
    override var isCancelled: Boolean = false
        private set

    override fun ref(): KNodeImmediateHandle {
        isRef = true
        return this
    }

    override fun unref(): KNodeImmediateHandle {
        isRef = false
        return this
    }

    override fun cancel() {
        if (!isCancelled) {
            isCancelled = true
            cancelAction?.invoke()
        }
    }
}
