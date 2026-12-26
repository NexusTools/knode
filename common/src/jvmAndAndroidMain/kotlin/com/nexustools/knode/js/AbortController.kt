package com.nexustools.knode.js

import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeAbortError

actual class AbortController actual constructor() {
    private val delegate = KNodeAbortController()

    actual val signal: AbortSignal = AbortSignal(delegate.signal)

    actual fun abort(reason: Any?) {
        val throwable = when (reason) {
            null -> null
            is Throwable -> reason
            else -> KNodeAbortError(reason = reason)
        }
        delegate.abort(throwable)
    }
}
