@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.unsafeCast

@JsName("RegExp")
private external class JsNativeRegExp(pattern: String, flags: String) {
    val source: String
    val flags: String
    val global: Boolean
    val ignoreCase: Boolean
    val multiline: Boolean
    val dotAll: Boolean
    val unicode: Boolean
    val sticky: Boolean
    var lastIndex: Int

    fun test(str: String): Boolean
    fun exec(str: String): dynamic
    override fun toString(): String
}

actual class RegExp private constructor(
    internal val raw: JsAny
) {
    private val native: JsNativeRegExp = raw.unsafeCast<JsNativeRegExp>()

    actual constructor(pattern: String, flags: String) : this(createRaw(pattern, flags))

    actual val source: String get() = native.source
    actual val flags: String get() = native.flags
    actual val global: Boolean get() = native.global
    actual val ignoreCase: Boolean get() = native.ignoreCase
    actual val multiline: Boolean get() = native.multiline
    actual val dotAll: Boolean get() = native.dotAll
    actual val unicode: Boolean get() = native.unicode
    actual val sticky: Boolean get() = native.sticky

    actual var lastIndex: Int
        get() = native.lastIndex
        set(value) {
            native.lastIndex = value
        }

    actual fun test(str: String): Boolean = native.test(str)

    actual fun exec(str: String): RegExpMatch? {
        val m: dynamic = native.exec(str)
        return if (m == null || m === undefined) null else RegExpMatch((m as Any).unsafeCast<JsAny>())
    }

    actual override fun toString(): String = native.toString()

    internal companion object {
        fun wrapRaw(raw: JsAny): RegExp = RegExp(raw)

        private fun createRaw(pattern: String, flags: String): JsAny {
            try {
                return (JsNativeRegExp(pattern, flags) as Any).unsafeCast<JsAny>()
            } catch (t: Throwable) {
                throw SyntaxError(t.message ?: "Invalid regular expression", cause = t)
            }
        }
    }
}
