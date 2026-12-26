@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.unsafeCast

@JsName("AbortController")
private external class JsNativeAbortController {
    val signal: dynamic
    fun abort()
    fun abort(reason: dynamic)
}

actual class AbortController private constructor(
    internal val raw: JsAny
) {
    private val native: JsNativeAbortController = raw.unsafeCast<JsNativeAbortController>()

    actual constructor() : this((JsNativeAbortController() as Any).unsafeCast<JsAny>())

    actual val signal: AbortSignal = AbortSignal((native.signal as Any).unsafeCast<JsAny>())

    actual fun abort(reason: Any?) {
        if (reason == null) native.abort() else native.abort(reason)
    }
}
