@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import com.nexustools.knode.api.KNodeFetchHeaders
import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.JsException

@JsFun("() => new globalThis.Headers()")
private external fun wNewHeaders(): JsAny

@JsFun("(h, n, v) => { h.append(n, v); }")
private external fun wHdrAppend(h: JsAny, n: String, v: String)

@JsFun("(h, n) => { h.delete(n); }")
private external fun wHdrDelete(h: JsAny, n: String)

@JsFun("(h, n) => h.get(n)")
private external fun wHdrGet(h: JsAny, n: String): String?

@JsFun("(h, n) => h.has(n)")
private external fun wHdrHas(h: JsAny, n: String): Boolean

@JsFun("(h, n, v) => { h.set(n, v); }")
private external fun wHdrSet(h: JsAny, n: String, v: String)

@JsFun("(h) => Array.from(h.entries())")
private external fun wHdrEntries(h: JsAny): JsAny

@JsFun("(h) => Array.from(h.keys())")
private external fun wHdrKeys(h: JsAny): JsAny

@JsFun("(h) => Array.from(h.values())")
private external fun wHdrValues(h: JsAny): JsAny

@JsFun("(h) => typeof h.getSetCookie === 'function' ? h.getSetCookie() : (h.get('set-cookie') !== null ? [h.get('set-cookie')] : [])")
private external fun wHdrGetSetCookie(h: JsAny): JsAny

actual class Headers private constructor(
    internal val raw: JsAny
) : KNodeFetchHeaders {
    actual constructor() : this(wNewHeaders())

    actual constructor(init: Map<String, String>) : this(wNewHeaders()) {
        for ((k, v) in init) append(k, v)
    }

    actual constructor(init: List<Pair<String, String>>) : this(wNewHeaders()) {
        for ((k, v) in init) append(k, v)
    }

    actual override fun append(name: String, value: String) {
        try {
            wHdrAppend(raw, name, value)
        } catch (ex: JsException) {
            throw KNodeJsInterop.mapJsException(ex, "ERR_TYPE_ERROR")
        }
    }

    actual override fun delete(name: String) = wHdrDelete(raw, name)
    actual override fun get(name: String): String? = wHdrGet(raw, name)
    actual override fun has(name: String): Boolean = wHdrHas(raw, name)

    actual override fun set(name: String, value: String) {
        try {
            wHdrSet(raw, name, value)
        } catch (ex: JsException) {
            throw KNodeJsInterop.mapJsException(ex, "ERR_TYPE_ERROR")
        }
    }

    actual override fun entries(): List<Pair<String, String>> {
        val arr = wHdrEntries(raw)
        val len = KNodeJsInterop.arrayLength(arr)
        return List(len) { i ->
            val pair = KNodeJsInterop.arrayGet(arr, i)!!
            val k = KNodeJsInterop.asString(KNodeJsInterop.arrayGet(pair, 0)) ?: ""
            val v = KNodeJsInterop.asString(KNodeJsInterop.arrayGet(pair, 1)) ?: ""
            k to v
        }
    }

    actual override fun keys(): List<String> {
        val arr = wHdrKeys(raw)
        val len = KNodeJsInterop.arrayLength(arr)
        return List(len) { i -> KNodeJsInterop.asString(KNodeJsInterop.arrayGet(arr, i)) ?: "" }
    }

    actual override fun values(): List<String> {
        val arr = wHdrValues(raw)
        val len = KNodeJsInterop.arrayLength(arr)
        return List(len) { i -> KNodeJsInterop.asString(KNodeJsInterop.arrayGet(arr, i)) ?: "" }
    }

    actual fun getSetCookie(): List<String> {
        val arr = wHdrGetSetCookie(raw)
        val len = KNodeJsInterop.arrayLength(arr)
        return List(len) { i -> KNodeJsInterop.asString(KNodeJsInterop.arrayGet(arr, i)) ?: "" }
    }
}
