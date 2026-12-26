@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.JsException

@JsFun("(p, f) => new globalThis.RegExp(p, f)")
private external fun wNewRegExp(p: String, f: String): JsAny

@JsFun("(r) => r.source")
private external fun wReSource(r: JsAny): String

@JsFun("(r) => r.flags")
private external fun wReFlags(r: JsAny): String

@JsFun("(r) => Boolean(r.global)")
private external fun wReGlobal(r: JsAny): Boolean

@JsFun("(r) => Boolean(r.ignoreCase)")
private external fun wReIgnoreCase(r: JsAny): Boolean

@JsFun("(r) => Boolean(r.multiline)")
private external fun wReMultiline(r: JsAny): Boolean

@JsFun("(r) => Boolean(r.dotAll)")
private external fun wReDotAll(r: JsAny): Boolean

@JsFun("(r) => Boolean(r.unicode)")
private external fun wReUnicode(r: JsAny): Boolean

@JsFun("(r) => Boolean(r.sticky)")
private external fun wReSticky(r: JsAny): Boolean

@JsFun("(r) => r.lastIndex | 0")
private external fun wReGetLastIndex(r: JsAny): Int

@JsFun("(r, v) => { r.lastIndex = v; }")
private external fun wReSetLastIndex(r: JsAny, v: Int)

@JsFun("(r, s) => r.test(s)")
private external fun wReTest(r: JsAny, s: String): Boolean

@JsFun("(r, s) => r.exec(s)")
private external fun wReExec(r: JsAny, s: String): JsAny?

@JsFun("(r) => r.toString()")
private external fun wReToString(r: JsAny): String

actual class RegExp private constructor(
    internal val raw: JsAny
) {
    actual constructor(pattern: String, flags: String) : this(createRaw(pattern, flags))

    actual val source: String get() = wReSource(raw)
    actual val flags: String get() = wReFlags(raw)
    actual val global: Boolean get() = wReGlobal(raw)
    actual val ignoreCase: Boolean get() = wReIgnoreCase(raw)
    actual val multiline: Boolean get() = wReMultiline(raw)
    actual val dotAll: Boolean get() = wReDotAll(raw)
    actual val unicode: Boolean get() = wReUnicode(raw)
    actual val sticky: Boolean get() = wReSticky(raw)

    actual var lastIndex: Int
        get() = wReGetLastIndex(raw)
        set(value) {
            wReSetLastIndex(raw, value)
        }

    actual fun test(str: String): Boolean = wReTest(raw, str)

    actual fun exec(str: String): RegExpMatch? = wReExec(raw, str)?.let { RegExpMatch(it) }

    actual override fun toString(): String = wReToString(raw)

    internal companion object {
        fun wrapRaw(raw: JsAny): RegExp = RegExp(raw)

        private fun createRaw(pattern: String, flags: String): JsAny =
            try {
                wNewRegExp(pattern, flags)
            } catch (ex: JsException) {
                throw KNodeJsInterop.mapJsException(ex, "ERR_SYNTAX_ERROR")
            }
    }
}
