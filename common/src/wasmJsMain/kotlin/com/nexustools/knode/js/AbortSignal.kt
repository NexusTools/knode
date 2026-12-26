@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import com.nexustools.knode.exception.KNodeAbortError
import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

@JsFun("(s) => Boolean(s.aborted)")
private external fun wSigAborted(s: JsAny): Boolean

@JsFun("(s) => s.reason")
private external fun wSigReason(s: JsAny): JsAny?

@JsFun("(s, fn) => { s.onabort = fn; }")
private external fun wSigSetOnAbort(s: JsAny, fn: JsAny?)

@JsFun("(cb) => (e) => cb(e)")
private external fun wWrapAbortEventCb(cb: (JsAny) -> Unit): JsAny

@JsFun("() => globalThis.AbortSignal.abort()")
private external fun wSigAbort0(): JsAny

@JsFun("(r) => globalThis.AbortSignal.abort(r)")
private external fun wSigAbort1(r: JsAny): JsAny

@JsFun("(ms) => globalThis.AbortSignal.timeout(ms)")
private external fun wSigTimeout(ms: Double): JsAny

@JsFun("(arr) => globalThis.AbortSignal.any(arr)")
private external fun wSigAny(arr: JsAny): JsAny

actual class AbortSignal internal constructor(
    internal val rawSignal: JsAny
) : EventTarget(rawSignal) {
    private var storedOnAbort: ((Event) -> Unit)? = null

    actual val aborted: Boolean get() = wSigAborted(rawSignal)

    actual val reason: Any?
        get() {
            val r = wSigReason(rawSignal) ?: return null
            return when (KNodeJsInterop.typeOf(r)) {
                "string" -> KNodeJsInterop.asString(r)
                "boolean" -> KNodeJsInterop.asBoolean(r)
                "number" -> KNodeJsInterop.asDouble(r)
                else -> {
                    val msg = KNodeJsInterop.asString(KNodeJsInterop.getProp(r, "message"))
                        ?: KNodeJsInterop.asString(r)
                        ?: "Aborted"
                    KNodeAbortError(reason = msg, message = msg)
                }
            }
        }

    actual var onabort: ((Event) -> Unit)?
        get() = storedOnAbort
        set(value) {
            storedOnAbort = value
            val jsFn = value?.let { fn ->
                wWrapAbortEventCb { rawEv -> fn(Event.wrapRaw(rawEv)) }
            }
            wSigSetOnAbort(rawSignal, jsFn)
        }

    actual fun throwIfAborted() {
        if (!aborted) return
        val r = reason
        if (r is Throwable) throw r
        throw KNodeAbortError(reason = r)
    }

    actual companion object {
        actual fun abort(reason: Any?): AbortSignal {
            val sig = if (reason == null) wSigAbort0() else wSigAbort1(JsValueInteropSupport.toJsForJson(reason)!!)
            return AbortSignal(sig)
        }

        actual fun timeout(delayMs: Long): AbortSignal =
            AbortSignal(wSigTimeout(delayMs.coerceAtLeast(0L).toDouble()))

        actual fun any(signals: List<AbortSignal>): AbortSignal {
            val arr = KNodeJsInterop.newArray()
            for (s in signals) {
                KNodeJsInterop.arrayPushSentinel(arr, s.rawSignal)
            }
            return AbortSignal(wSigAny(arr))
        }
    }
}
