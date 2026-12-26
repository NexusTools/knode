@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.unsafeCast

@JsName("EventTarget")
private external class JsNativeEventTarget {
    fun addEventListener(type: String, listener: dynamic, options: dynamic)
    fun removeEventListener(type: String, listener: dynamic)
    fun dispatchEvent(event: dynamic): Boolean
}

actual open class EventTarget internal constructor(
    internal val rawTarget: JsAny
) {
    private class ListenerRecord(
        val type: String,
        val ktListener: (Event) -> Unit,
        val jsListener: dynamic
    )

    private val native: JsNativeEventTarget = rawTarget.unsafeCast<JsNativeEventTarget>()
    private val records = mutableListOf<ListenerRecord>()

    actual constructor() : this((JsNativeEventTarget() as Any).unsafeCast<JsAny>())

    actual fun addEventListener(
        type: String,
        listener: (Event) -> Unit,
        once: Boolean,
        signal: AbortSignal?
    ) {
        if (signal != null && signal.aborted) return
        if (records.any { it.type == type && it.ktListener === listener }) return
        lateinit var record: ListenerRecord
        val jsListener: (dynamic) -> Unit = { rawEv ->
            if (once) records.remove(record)
            listener(Event.wrapRaw((rawEv as Any).unsafeCast<JsAny>()))
        }
        record = ListenerRecord(type, listener, jsListener)
        records.add(record)
        val opts = js("({})")
        opts.once = once
        if (signal != null) {
            opts.signal = signal.rawSignal
        }
        native.addEventListener(type, jsListener, opts)
    }

    actual fun removeEventListener(type: String, listener: (Event) -> Unit) {
        val idx = records.indexOfFirst { it.type == type && it.ktListener === listener }
        if (idx < 0) return
        val record = records.removeAt(idx)
        native.removeEventListener(type, record.jsListener)
    }

    actual fun dispatchEvent(event: Event): Boolean =
        native.dispatchEvent(event.raw)
}
