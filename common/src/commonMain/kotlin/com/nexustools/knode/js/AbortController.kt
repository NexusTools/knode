package com.nexustools.knode.js

/**
 * WHATWG `AbortController` built-in class.
 */
expect class AbortController() {
    val signal: AbortSignal

    fun abort(reason: Any? = null)
}
