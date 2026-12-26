package com.nexustools.knode.js

/**
 * WHATWG `AbortSignal` built-in class.
 */
expect class AbortSignal : EventTarget {
    val aborted: Boolean
    val reason: Any?
    var onabort: ((Event) -> Unit)?

    fun throwIfAborted()

    companion object {
        fun abort(reason: Any? = null): AbortSignal
        fun timeout(delayMs: Long): AbortSignal
        fun any(signals: List<AbortSignal>): AbortSignal
    }
}
