@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import com.nexustools.knode.api.KNodeFetchHeaders
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.unsafeCast

@JsName("Headers")
private external class JsNativeHeaders {
    constructor()
    constructor(init: dynamic)

    fun append(name: String, value: String)
    fun delete(name: String)
    fun get(name: String): String?
    fun has(name: String): Boolean
    fun set(name: String, value: String)
    fun entries(): dynamic
    fun keys(): dynamic
    fun values(): dynamic
}

actual class Headers private constructor(
    internal val raw: JsAny
) : KNodeFetchHeaders {
    private val native: JsNativeHeaders = raw.unsafeCast<JsNativeHeaders>()

    actual constructor() : this((JsNativeHeaders() as Any).unsafeCast<JsAny>())

    actual constructor(init: Map<String, String>) : this(
        (JsNativeHeaders().also { h ->
            for ((k, v) in init) h.append(k, v)
        } as Any).unsafeCast<JsAny>()
    )

    actual constructor(init: List<Pair<String, String>>) : this(
        (JsNativeHeaders().also { h ->
            for ((k, v) in init) h.append(k, v)
        } as Any).unsafeCast<JsAny>()
    )

    actual override fun append(name: String, value: String) {
        try {
            native.append(name, value)
        } catch (t: Throwable) {
            throw TypeError(t.message ?: "Invalid header", cause = t)
        }
    }

    actual override fun delete(name: String) = native.delete(name)
    actual override fun get(name: String): String? = native.get(name)
    actual override fun has(name: String): Boolean = native.has(name)

    actual override fun set(name: String, value: String) {
        try {
            native.set(name, value)
        } catch (t: Throwable) {
            throw TypeError(t.message ?: "Invalid header", cause = t)
        }
    }

    actual override fun entries(): List<Pair<String, String>> {
        val arr: dynamic = js("Array.from")(native.entries())
        val len = (arr.length as Number).toInt()
        return List(len) { i -> (arr[i][0] as String) to (arr[i][1] as String) }
    }

    actual override fun keys(): List<String> {
        val arr: dynamic = js("Array.from")(native.keys())
        val len = (arr.length as Number).toInt()
        return List(len) { i -> arr[i] as String }
    }

    actual override fun values(): List<String> {
        val arr: dynamic = js("Array.from")(native.values())
        val len = (arr.length as Number).toInt()
        return List(len) { i -> arr[i] as String }
    }

    actual fun getSetCookie(): List<String> {
        val d: dynamic = native
        if (js("typeof d.getSetCookie === 'function'") as Boolean) {
            val arr: dynamic = d.getSetCookie()
            val len = (arr.length as Number).toInt()
            return List(len) { i -> arr[i] as String }
        }
        val single = native.get("set-cookie") ?: return emptyList()
        return listOf(single)
    }
}
