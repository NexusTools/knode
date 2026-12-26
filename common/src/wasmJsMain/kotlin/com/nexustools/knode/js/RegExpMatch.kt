@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

@JsFun("(m) => m.index | 0")
private external fun wMatchIndex(m: JsAny): Int

@JsFun("(m) => m.input")
private external fun wMatchInput(m: JsAny): String

@JsFun("(m) => m.length | 0")
private external fun wMatchLength(m: JsAny): Int

@JsFun("(m, i) => { const v = m[i]; return v === undefined ? null : v; }")
private external fun wMatchAt(m: JsAny, i: Int): String?

@JsFun("(m, n) => { const g = m.groups; if (!g) return null; const v = g[n]; return v === undefined ? null : v; }")
private external fun wMatchNamed(m: JsAny, n: String): String?

actual class RegExpMatch internal constructor(
    internal val raw: JsAny
) {
    actual val index: Int get() = wMatchIndex(raw)
    actual val input: String get() = wMatchInput(raw)
    actual val length: Int get() = wMatchLength(raw)

    actual fun matchAt(index: Int): String? =
        if (index in 0 until length) wMatchAt(raw, index) else null

    actual fun namedGroup(name: String): String? = wMatchNamed(raw, name)
}
