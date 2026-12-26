@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

@JsFun("() => new globalThis.AbortController()")
private external fun wNewAbortController(): JsAny

@JsFun("(ac) => ac.signal")
private external fun wAcSignal(ac: JsAny): JsAny

@JsFun("(ac) => { ac.abort(); }")
private external fun wAcAbort0(ac: JsAny)

@JsFun("(ac, r) => { ac.abort(r); }")
private external fun wAcAbort1(ac: JsAny, r: JsAny)

actual class AbortController private constructor(
    internal val raw: JsAny
) {
    actual constructor() : this(wNewAbortController())

    actual val signal: AbortSignal = AbortSignal(wAcSignal(raw))

    actual fun abort(reason: Any?) {
        if (reason == null) {
            wAcAbort0(raw)
        } else {
            val jsReason = if (reason is Throwable) {
                KNodeJsInterop.fromString(reason.message ?: reason.toString())
            } else {
                JsValueInteropSupport.toJsForJson(reason)!!
            }
            wAcAbort1(raw, jsReason)
        }
    }
}
