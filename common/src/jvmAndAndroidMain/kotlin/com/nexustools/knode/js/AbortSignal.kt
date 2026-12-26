package com.nexustools.knode.js

import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.loop.KNodeEventLoop

actual class AbortSignal internal constructor(
    internal val signalDelegate: KNodeAbortSignal,
    private val rawReasonOverride: Any? = null
) : EventTarget(signalDelegate) {
    actual val aborted: Boolean get() = signalDelegate.aborted

    actual val reason: Any?
        get() {
            if (!signalDelegate.aborted) return null
            if (rawReasonOverride != null) return rawReasonOverride
            val r = signalDelegate.reason
            return if (r is KNodeAbortError && r.reason != null) r.reason else r
        }

    actual var onabort: ((Event) -> Unit)? = null
        set(value) {
            field = value
            signalDelegate.onabort = value?.let { fn ->
                { kEvent -> fn(Event(kEvent)) }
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
            val throwable = when (reason) {
                null -> KNodeAbortError()
                is Throwable -> reason
                else -> KNodeAbortError(reason = reason)
            }
            return AbortSignal(KNodeAbortSignal.abort(throwable), reason)
        }

        actual fun timeout(delayMs: Long): AbortSignal =
            AbortSignal(KNodeAbortSignal.timeout(delayMs, KNodeEventLoop.current()))

        actual fun any(signals: List<AbortSignal>): AbortSignal =
            AbortSignal(KNodeAbortSignal.any(signals.map { it.signalDelegate }))
    }
}
