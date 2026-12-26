@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import com.nexustools.knode.api.KNodeUrlSearchParams
import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

@JsFun("(s) => new globalThis.URLSearchParams(s)")
private external fun wNewSearchParams(s: String): JsAny

@JsFun("(sp) => sp.size | 0")
private external fun wSpSize(sp: JsAny): Int

@JsFun("(sp, k, v) => { sp.append(k, v); }")
private external fun wSpAppend(sp: JsAny, k: String, v: String)

@JsFun("(sp, k) => { sp.delete(k); }")
private external fun wSpDelete1(sp: JsAny, k: String)

@JsFun("(sp, k, v) => { sp.delete(k, v); }")
private external fun wSpDelete2(sp: JsAny, k: String, v: String)

@JsFun("(sp, k) => sp.get(k)")
private external fun wSpGet(sp: JsAny, k: String): String?

@JsFun("(sp, k) => sp.getAll(k)")
private external fun wSpGetAll(sp: JsAny, k: String): JsAny

@JsFun("(sp, k) => sp.has(k)")
private external fun wSpHas1(sp: JsAny, k: String): Boolean

@JsFun("(sp, k, v) => sp.has(k, v)")
private external fun wSpHas2(sp: JsAny, k: String, v: String): Boolean

@JsFun("(sp, k, v) => { sp.set(k, v); }")
private external fun wSpSet(sp: JsAny, k: String, v: String)

@JsFun("(sp) => { sp.sort(); }")
private external fun wSpSort(sp: JsAny)

@JsFun("(sp) => Array.from(sp.entries())")
private external fun wSpEntries(sp: JsAny): JsAny

@JsFun("(sp) => Array.from(sp.keys())")
private external fun wSpKeys(sp: JsAny): JsAny

@JsFun("(sp) => Array.from(sp.values())")
private external fun wSpValues(sp: JsAny): JsAny

@JsFun("(sp) => sp.toString()")
private external fun wSpToString(sp: JsAny): String

actual class URLSearchParams private constructor(
    internal val raw: JsAny
) : KNodeUrlSearchParams {
    actual constructor(init: String) : this(wNewSearchParams(init))

    actual constructor(init: Map<String, String>) : this(wNewSearchParams("")) {
        for ((k, v) in init) wSpAppend(raw, k, v)
    }

    actual constructor(init: List<Pair<String, String>>) : this(wNewSearchParams("")) {
        for ((k, v) in init) wSpAppend(raw, k, v)
    }

    actual override val size: Int get() = wSpSize(raw)

    actual override fun append(name: String, value: String) = wSpAppend(raw, name, value)

    actual override fun delete(name: String, value: String?) {
        if (value == null) wSpDelete1(raw, name) else wSpDelete2(raw, name, value)
    }

    actual override fun get(name: String): String? = wSpGet(raw, name)

    actual override fun getAll(name: String): List<String> {
        val arr = wSpGetAll(raw, name)
        val len = KNodeJsInterop.arrayLength(arr)
        return List(len) { i -> KNodeJsInterop.asString(KNodeJsInterop.arrayGet(arr, i)) ?: "" }
    }

    actual override fun has(name: String, value: String?): Boolean =
        if (value == null) wSpHas1(raw, name) else wSpHas2(raw, name, value)

    actual override fun set(name: String, value: String) = wSpSet(raw, name, value)

    actual override fun sort() = wSpSort(raw)

    actual override fun entries(): List<Pair<String, String>> {
        val arr = wSpEntries(raw)
        val len = KNodeJsInterop.arrayLength(arr)
        return List(len) { i ->
            val pair = KNodeJsInterop.arrayGet(arr, i)!!
            val k = KNodeJsInterop.asString(KNodeJsInterop.arrayGet(pair, 0)) ?: ""
            val v = KNodeJsInterop.asString(KNodeJsInterop.arrayGet(pair, 1)) ?: ""
            k to v
        }
    }

    actual override fun keys(): List<String> {
        val arr = wSpKeys(raw)
        val len = KNodeJsInterop.arrayLength(arr)
        return List(len) { i -> KNodeJsInterop.asString(KNodeJsInterop.arrayGet(arr, i)) ?: "" }
    }

    actual override fun values(): List<String> {
        val arr = wSpValues(raw)
        val len = KNodeJsInterop.arrayLength(arr)
        return List(len) { i -> KNodeJsInterop.asString(KNodeJsInterop.arrayGet(arr, i)) ?: "" }
    }

    actual override fun toString(): String = wSpToString(raw)

    internal companion object {
        fun wrapRaw(raw: JsAny): URLSearchParams = URLSearchParams(raw)
    }
}
