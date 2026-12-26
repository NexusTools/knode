@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.unsafeCast

@JsName("FormData")
private external class JsNativeFormData {
    fun append(name: String, value: String)
    fun append(name: String, value: dynamic)
    fun append(name: String, value: dynamic, filename: String)
    fun set(name: String, value: String)
    fun set(name: String, value: dynamic)
    fun set(name: String, value: dynamic, filename: String)
    fun delete(name: String)
    fun get(name: String): dynamic
    fun getAll(name: String): Array<dynamic>
    fun has(name: String): Boolean
    fun entries(): dynamic
    fun keys(): dynamic
    fun values(): dynamic
}

actual class FormData private constructor(
    internal val raw: JsAny
) {
    private val native: JsNativeFormData = raw.unsafeCast<JsNativeFormData>()

    actual constructor() : this((JsNativeFormData() as Any).unsafeCast<JsAny>())

    actual fun append(name: String, value: String) = native.append(name, value)

    actual fun append(name: String, value: Blob, filename: String?) {
        if (filename != null) native.append(name, value.raw, filename) else native.append(name, value.raw)
    }

    actual fun set(name: String, value: String) = native.set(name, value)

    actual fun set(name: String, value: Blob, filename: String?) {
        if (filename != null) native.set(name, value.raw, filename) else native.set(name, value.raw)
    }

    actual fun delete(name: String) = native.delete(name)

    actual fun get(name: String): FormDataEntry? {
        val v: dynamic = native.get(name)
        if (v == null || v === undefined) return null
        return toEntry(v)
    }

    actual fun getAll(name: String): List<FormDataEntry> {
        val arr = native.getAll(name)
        return List(arr.size) { i -> toEntry(arr[i]) }
    }

    actual fun has(name: String): Boolean = native.has(name)

    actual fun entries(): List<Pair<String, FormDataEntry>> {
        val arr: dynamic = js("Array.from")(native.entries())
        val len = (arr.length as Number).toInt()
        return List(len) { i -> (arr[i][0] as String) to toEntry(arr[i][1]) }
    }

    actual fun keys(): List<String> {
        val arr: dynamic = js("Array.from")(native.keys())
        val len = (arr.length as Number).toInt()
        return List(len) { i -> arr[i] as String }
    }

    actual fun values(): List<FormDataEntry> {
        val arr: dynamic = js("Array.from")(native.values())
        val len = (arr.length as Number).toInt()
        return List(len) { i -> toEntry(arr[i]) }
    }

    private fun toEntry(rawVal: dynamic): FormDataEntry {
        if (rawVal is String) return FormDataEntry.TextValue(rawVal)
        val nameProp: dynamic = rawVal.name
        val filename = if (nameProp != null && nameProp !== undefined) nameProp as String else "blob"
        return FormDataEntry.FileValue(Blob.wrapRaw((rawVal as Any).unsafeCast<JsAny>()), filename)
    }
}
