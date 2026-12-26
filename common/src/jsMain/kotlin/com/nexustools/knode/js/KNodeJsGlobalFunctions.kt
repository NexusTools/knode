@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeImmediateHandle
import com.nexustools.knode.loop.KNodeTimerHandle
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.unsafeCast

actual external fun encodeURI(uri: String): String

actual external fun decodeURI(encodedURI: String): String

actual external fun encodeURIComponent(uriComponent: String): String

actual external fun decodeURIComponent(encodedURIComponent: String): String

actual external fun atob(encodedData: String): String

actual external fun btoa(stringToEncode: String): String

actual external fun parseInt(string: String, radix: Int): Double

actual external fun parseFloat(string: String): Double

actual external fun isNaN(number: Double): Boolean

actual external fun isFinite(number: Double): Boolean

actual external fun queueMicrotask(callback: () -> Unit)

actual fun structuredClone(value: Any?): Any? {
    if (value == null || value === Unit) return value
    if (value is Function<*>) {
        throw KNodeException("Function could not be cloned", code = "ERR_DATA_CLONE")
    }
    return try {
        when (value) {
            is ByteArray -> {
                val cloned = js("globalThis.structuredClone")(KNodeJsInterop.bytesToUint8Array(value))
                KNodeJsInterop.uint8ArrayToBytes((cloned as Any).unsafeCast<JsAny>())
            }
            is KNodeBuffer -> {
                val cloned = js("globalThis.structuredClone")(KNodeJsInterop.bufferToUint8Array(value))
                KNodeJsInterop.uint8ArrayToBuffer((cloned as Any).unsafeCast<JsAny>())
            }
            is IntArray -> value.copyOf()
            is LongArray -> value.copyOf()
            is DoubleArray -> value.copyOf()
            is FloatArray -> value.copyOf()
            is ShortArray -> value.copyOf()
            is CharArray -> value.copyOf()
            is BooleanArray -> value.copyOf()
            else -> {
                val jsInput = JsValueInteropSupport.toJsForClone(value)
                val cloned: dynamic = js("globalThis.structuredClone")(jsInput)
                if (cloned == null || cloned === undefined) {
                    null
                } else {
                    val raw = (cloned as Any).unsafeCast<JsAny>()
                    when (value) {
                        is Date -> raw.unsafeCast<Date>()
                        is URL -> URL.wrapRaw(raw)
                        is URLSearchParams -> URLSearchParams.wrapRaw(raw)
                        is RegExp -> RegExp.wrapRaw(raw)
                        is Blob -> Blob.wrapRaw(raw)
                        else -> JsValueInteropSupport.fromJsStructured(raw)
                    }
                }
            }
        }
    } catch (t: Throwable) {
        if (t is KNodeException) throw t
        throw KNodeException(t.message ?: "Value could not be cloned", cause = t, code = "ERR_DATA_CLONE")
    }
}

private var nextTimerId: Long = 1L

actual fun setTimeout(callback: () -> Unit, delayMs: Long): KNodeTimerHandle =
    setTimeout(delayMs, callback)

actual fun setTimeout(delayMs: Long, callback: () -> Unit): KNodeTimerHandle {
    val clean = delayMs.coerceAtLeast(0L)
    return JsNativeTimerHandle(nextTimerId++, clean, isInterval = false, callback = callback).apply { arm() }
}

actual fun clearTimeout(handle: KNodeTimerHandle) {
    handle.cancel()
}

actual fun setInterval(callback: () -> Unit, intervalMs: Long): KNodeTimerHandle =
    setInterval(intervalMs, callback)

actual fun setInterval(intervalMs: Long, callback: () -> Unit): KNodeTimerHandle {
    val clean = intervalMs.coerceAtLeast(1L)
    return JsNativeTimerHandle(nextTimerId++, clean, isInterval = true, callback = callback).apply { arm() }
}

actual fun clearInterval(handle: KNodeTimerHandle) {
    handle.cancel()
}

actual fun setImmediate(callback: () -> Unit): KNodeImmediateHandle {
    val id = nextTimerId++
    if (js("typeof globalThis.setImmediate === 'function'") as Boolean) {
        val handle = JsNativeImmediateHandle(id)
        val raw = js("globalThis.setImmediate")({
            if (!handle.isCancelled) callback()
        })
        handle.rawHandle = (raw as Any).unsafeCast<JsAny>()
        return handle
    }
    val handle = JsFallbackImmediateHandle(id)
    if (js("typeof globalThis.MessageChannel === 'function'") as Boolean) {
        val ch: dynamic = js("new globalThis.MessageChannel()")
        ch.port1.onmessage = {
            ch.port1.close()
            ch.port2.close()
            if (!handle.isCancelled) callback()
        }
        ch.port2.postMessage(null)
        handle.cancelAction = {
            ch.port1.close()
            ch.port2.close()
        }
    } else {
        val raw = js("globalThis.setTimeout")({
            if (!handle.isCancelled) callback()
        }, 0.0)
        handle.cancelAction = { js("globalThis.clearTimeout")(raw) }
    }
    return handle
}

actual fun clearImmediate(handle: KNodeImmediateHandle) {
    handle.cancel()
}

private class JsNativeTimerHandle(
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
        val raw = if (isInterval) {
            js("globalThis.setInterval")({ if (!isCancelled) callback() }, ms)
        } else {
            js("globalThis.setTimeout")({ if (!isCancelled) callback() }, ms)
        }
        rawHandle = (raw as Any).unsafeCast<JsAny>()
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
        if (isInterval) js("globalThis.clearInterval")(h) else js("globalThis.clearTimeout")(h)
    }
}

private class JsNativeImmediateHandle(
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
            js("globalThis.clearImmediate")(h)
        }
    }
}

private class JsFallbackImmediateHandle(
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
