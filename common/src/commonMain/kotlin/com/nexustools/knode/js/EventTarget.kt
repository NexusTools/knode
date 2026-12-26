package com.nexustools.knode.js

/**
 * WHATWG DOM `EventTarget` built-in class.
 */
expect open class EventTarget() {
    fun addEventListener(
        type: String,
        listener: (Event) -> Unit,
        once: Boolean = false,
        signal: AbortSignal? = null
    )

    fun removeEventListener(type: String, listener: (Event) -> Unit)

    fun dispatchEvent(event: Event): Boolean
}
