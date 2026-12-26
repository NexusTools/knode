@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

@JsFun("(t, b, c, co) => new globalThis.Event(t, { bubbles: b, cancelable: c, composed: co })")
private external fun wNewEvent(t: String, b: Boolean, c: Boolean, co: Boolean): JsAny

@JsFun("(e) => e.type")
private external fun wEvType(e: JsAny): String

@JsFun("(e) => Boolean(e.bubbles)")
private external fun wEvBubbles(e: JsAny): Boolean

@JsFun("(e) => Boolean(e.cancelable)")
private external fun wEvCancelable(e: JsAny): Boolean

@JsFun("(e) => Boolean(e.composed)")
private external fun wEvComposed(e: JsAny): Boolean

@JsFun("(e) => Boolean(e.defaultPrevented)")
private external fun wEvDefaultPrevented(e: JsAny): Boolean

@JsFun("(e) => Number(e.timeStamp)")
private external fun wEvTimeStamp(e: JsAny): Double

@JsFun("(e) => { e.preventDefault(); }")
private external fun wEvPreventDefault(e: JsAny)

@JsFun("(e) => { e.stopPropagation(); }")
private external fun wEvStopPropagation(e: JsAny)

@JsFun("(e) => { e.stopImmediatePropagation(); }")
private external fun wEvStopImmediatePropagation(e: JsAny)

actual open class Event internal constructor(
    internal val raw: JsAny
) {
    actual constructor(
        type: String,
        bubbles: Boolean,
        cancelable: Boolean,
        composed: Boolean
    ) : this(wNewEvent(type, bubbles, cancelable, composed))

    actual val type: String get() = wEvType(raw)
    actual val bubbles: Boolean get() = wEvBubbles(raw)
    actual val cancelable: Boolean get() = wEvCancelable(raw)
    actual val composed: Boolean get() = wEvComposed(raw)
    actual val defaultPrevented: Boolean get() = wEvDefaultPrevented(raw)
    actual val timeStamp: Double get() = wEvTimeStamp(raw)

    actual fun preventDefault() = wEvPreventDefault(raw)
    actual fun stopPropagation() = wEvStopPropagation(raw)
    actual fun stopImmediatePropagation() = wEvStopImmediatePropagation(raw)

    internal companion object {
        fun wrapRaw(raw: JsAny): Event = Event(raw)
    }
}
