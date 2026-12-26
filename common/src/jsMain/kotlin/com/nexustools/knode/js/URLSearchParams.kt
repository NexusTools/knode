@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import com.nexustools.knode.api.KNodeUrlSearchParams
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.unsafeCast

@JsName("URLSearchParams")
private external class JsNativeURLSearchParams {
    constructor()
    constructor(init: String)
    constructor(init: dynamic)

    val size: Int
    fun append(name: String, value: String)
    fun delete(name: String)
    fun delete(name: String, value: String)
    fun get(name: String): String?
    fun getAll(name: String): Array<String>
    fun has(name: String): Boolean
    fun has(name: String, value: String): Boolean
    fun set(name: String, value: String)
    fun sort()
    fun entries(): dynamic
    fun keys(): dynamic
    fun values(): dynamic
    override fun toString(): String
}

actual class URLSearchParams private constructor(
    internal val raw: JsAny
) : KNodeUrlSearchParams {
    private val native: JsNativeURLSearchParams = raw.unsafeCast<JsNativeURLSearchParams>()

    actual constructor(init: String) : this(
        (JsNativeURLSearchParams(init) as Any).unsafeCast<JsAny>()
    )

    actual constructor(init: Map<String, String>) : this(
        (JsNativeURLSearchParams().also { sp ->
            for ((k, v) in init) sp.append(k, v)
        } as Any).unsafeCast<JsAny>()
    )

    actual constructor(init: List<Pair<String, String>>) : this(
        (JsNativeURLSearchParams().also { sp ->
            for ((k, v) in init) sp.append(k, v)
        } as Any).unsafeCast<JsAny>()
    )

    actual override val size: Int get() = native.size

    actual override fun append(name: String, value: String) = native.append(name, value)

    actual override fun delete(name: String, value: String?) {
        if (value == null) native.delete(name) else native.delete(name, value)
    }

    actual override fun get(name: String): String? = native.get(name)

    actual override fun getAll(name: String): List<String> = native.getAll(name).toList()

    actual override fun has(name: String, value: String?): Boolean =
        if (value == null) native.has(name) else native.has(name, value)

    actual override fun set(name: String, value: String) = native.set(name, value)

    actual override fun sort() = native.sort()

    actual override fun entries(): List<Pair<String, String>> {
        val arr: dynamic = js("Array.from")(native.entries())
        val len = (arr.length as Number).toInt()
        return List(len) { i ->
            val pair = arr[i]
            (pair[0] as String) to (pair[1] as String)
        }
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

    actual override fun toString(): String = native.toString()

    internal companion object {
        fun wrapRaw(raw: JsAny): URLSearchParams = URLSearchParams(raw)
    }
}
