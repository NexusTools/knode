@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

@JsFun("() => new globalThis.EventTarget()")
private external fun wNewEventTarget(): JsAny

@JsFun("(cb) => (e) => cb(e)")
private external fun wWrapEventListener(cb: (JsAny) -> Unit): JsAny

@JsFun("(t, type, fn, once, sig) => { const opts = { once }; if (sig !== null) opts.signal = sig; t.addEventListener(type, fn, opts); }")
private external fun wEtAddListener(t: JsAny, type: String, fn: JsAny, once: Boolean, sig: JsAny?)

@JsFun("(t, type, fn) => { t.removeEventListener(type, fn); }")
private external fun wEtRemoveListener(t: JsAny, type: String, fn: JsAny)

@JsFun("(t, ev) => t.dispatchEvent(ev)")
private external fun wEtDispatchEvent(t: JsAny, ev: JsAny): Boolean

actual open class EventTarget internal constructor(
    internal val rawTarget: JsAny
) {
    private class ListenerRecord(
        val type: String,
        val ktListener: (Event) -> Unit,
        val jsListener: JsAny
    )

    private val records = mutableListOf<ListenerRecord>()

    actual constructor() : this(wNewEventTarget())

    actual fun addEventListener(
        type: String,
        listener: (Event) -> Unit,
        once: Boolean,
        signal: AbortSignal?
    ) {
        if (signal != null && signal.aborted) return
        if (records.any { it.type == type && it.ktListener === listener }) return
        lateinit var record: ListenerRecord
        val jsFn = wWrapEventListener { rawEv ->
            if (once) records.remove(record)
            listener(Event.wrapRaw(rawEv))
        }
        record = ListenerRecord(type, listener, jsFn)
        records.add(record)
        wEtAddListener(rawTarget, type, jsFn, once, signal?.rawSignal)
    }

    actual fun removeEventListener(type: String, listener: (Event) -> Unit) {
        val idx = records.indexOfFirst { it.type == type && it.ktListener === listener }
        if (idx < 0) return
        val record = records.removeAt(idx)
        wEtRemoveListener(rawTarget, type, record.jsListener)
    }

    actual fun dispatchEvent(event: Event): Boolean =
        wEtDispatchEvent(rawTarget, event.raw)
}
