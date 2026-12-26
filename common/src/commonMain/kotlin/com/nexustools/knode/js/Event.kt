package com.nexustools.knode.js

/**
 * WHATWG DOM `Event` built-in class.
 */
expect open class Event(
    type: String,
    bubbles: Boolean = false,
    cancelable: Boolean = false,
    composed: Boolean = false
) {
    val type: String
    val bubbles: Boolean
    val cancelable: Boolean
    val composed: Boolean
    val defaultPrevented: Boolean
    val timeStamp: Double

    fun preventDefault()
    fun stopPropagation()
    fun stopImmediatePropagation()
}
