@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.unsafeCast

@JsName("Event")
private external class JsNativeEvent(type: String, options: dynamic) {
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

actual open class Event internal constructor(
    internal val raw: JsAny
) {
    private val native: JsNativeEvent = raw.unsafeCast<JsNativeEvent>()

    actual constructor(
        type: String,
        bubbles: Boolean,
        cancelable: Boolean,
        composed: Boolean
    ) : this(createRaw(type, bubbles, cancelable, composed))

    actual val type: String get() = native.type
    actual val bubbles: Boolean get() = native.bubbles
    actual val cancelable: Boolean get() = native.cancelable
    actual val composed: Boolean get() = native.composed
    actual val defaultPrevented: Boolean get() = native.defaultPrevented
    actual val timeStamp: Double get() = native.timeStamp

    actual fun preventDefault() = native.preventDefault()
    actual fun stopPropagation() = native.stopPropagation()
    actual fun stopImmediatePropagation() = native.stopImmediatePropagation()

    internal companion object {
        fun wrapRaw(raw: JsAny): Event = Event(raw)

        private fun createRaw(
            type: String,
            bubbles: Boolean,
            cancelable: Boolean,
            composed: Boolean
        ): JsAny {
            val opts = js("({})")
            opts.bubbles = bubbles
            opts.cancelable = cancelable
            opts.composed = composed
            return (JsNativeEvent(type, opts) as Any).unsafeCast<JsAny>()
        }
    }
}
