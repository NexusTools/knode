package com.nexustools.knode.events

import com.nexustools.knode.loop.KNodeEventLoop

/**
 * Standard event payload dispatched by [KNodeEventTarget].
 */
open class KNodeEvent(
    val type: String,
    val bubbles: Boolean = false,
    val cancelable: Boolean = false,
    val composed: Boolean = false
) {
    var defaultPrevented: Boolean = false
        private set

    var propagationStopped: Boolean = false
        internal set

    var immediatePropagationStopped: Boolean = false
        internal set

    var target: KNodeEventTarget? = null
        internal set

    var currentTarget: KNodeEventTarget? = null
        internal set

    val timeStamp: Long = KNodeEventLoop.current().hook.currentTimeMillis()

    fun preventDefault() {
        if (cancelable) {
            defaultPrevented = true
        }
    }

    fun stopPropagation() {
        propagationStopped = true
    }

    fun stopImmediatePropagation() {
        propagationStopped = true
        immediatePropagationStopped = true
    }
}
