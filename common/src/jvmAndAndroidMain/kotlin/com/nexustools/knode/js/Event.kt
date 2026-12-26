package com.nexustools.knode.js

import com.nexustools.knode.events.KNodeEvent

actual open class Event internal constructor(
    internal val delegate: KNodeEvent
) {
    actual constructor(
        type: String,
        bubbles: Boolean,
        cancelable: Boolean,
        composed: Boolean
    ) : this(KNodeEvent(type, bubbles, cancelable, composed))

    actual val type: String get() = delegate.type
    actual val bubbles: Boolean get() = delegate.bubbles
    actual val cancelable: Boolean get() = delegate.cancelable
    actual val composed: Boolean get() = delegate.composed
    actual val defaultPrevented: Boolean get() = delegate.defaultPrevented
    actual val timeStamp: Double get() = delegate.timeStamp.toDouble()

    actual fun preventDefault() = delegate.preventDefault()
    actual fun stopPropagation() = delegate.stopPropagation()
    actual fun stopImmediatePropagation() = delegate.stopImmediatePropagation()
}
