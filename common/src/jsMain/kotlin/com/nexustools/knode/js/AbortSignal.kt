@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import com.nexustools.knode.exception.KNodeAbortError
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.unsafeCast

@JsName("AbortSignal")
private external class JsNativeAbortSignal {
    val aborted: Boolean
    val reason: dynamic
    var onabort: dynamic
    fun throwIfAborted()

    companion object {
        fun abort(): JsNativeAbortSignal
        fun abort(reason: dynamic): JsNativeAbortSignal
        fun timeout(delayMs: Double): JsNativeAbortSignal
        fun any(signals: JsAny): JsNativeAbortSignal
    }
}

actual class AbortSignal internal constructor(
    internal val rawSignal: JsAny
) : EventTarget(rawSignal) {
    private val native: JsNativeAbortSignal = rawSignal.unsafeCast<JsNativeAbortSignal>()
    private var storedOnAbort: ((Event) -> Unit)? = null

    actual val aborted: Boolean get() = native.aborted

    actual val reason: Any?
        get() {
            val r: dynamic = native.reason
            return if (r === undefined || r == null) null else r
        }

    actual var onabort: ((Event) -> Unit)?
        get() = storedOnAbort
        set(value) {
            storedOnAbort = value
            native.onabort = value?.let { fn ->
                val jsFn: (dynamic) -> Unit = { rawEv ->
                    fn(Event.wrapRaw((rawEv as Any).unsafeCast<JsAny>()))
                }
                jsFn
            }
        }

    actual fun throwIfAborted() {
        if (!aborted) return
        val r = reason
        if (r is Throwable) throw r
        throw KNodeAbortError(reason = r)
    }

    actual companion object {
        actual fun abort(reason: Any?): AbortSignal {
            val sig = if (reason == null) JsNativeAbortSignal.abort() else JsNativeAbortSignal.abort(reason)
            return AbortSignal((sig as Any).unsafeCast<JsAny>())
        }

        actual fun timeout(delayMs: Long): AbortSignal {
            val sig = JsNativeAbortSignal.timeout(delayMs.coerceAtLeast(0L).toDouble())
            return AbortSignal((sig as Any).unsafeCast<JsAny>())
        }

        actual fun any(signals: List<AbortSignal>): AbortSignal {
            val arr = KNodeJsInterop.newArray()
            for (i in 0 until signals.size) {
                KNodeJsInterop.arrayPushSentinel(arr, signals[i].rawSignal)
            }
            val sig = JsNativeAbortSignal.any(arr)
            return AbortSignal((sig as Any).unsafeCast<JsAny>())
        }
    }
}
