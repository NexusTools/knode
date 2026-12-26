@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

@JsFun("() => new globalThis.FormData()")
private external fun wNewFormData(): JsAny

@JsFun("(fd, n, v) => { fd.append(n, v); }")
private external fun wFdAppendStr(fd: JsAny, n: String, v: String)

@JsFun("(fd, n, b) => { fd.append(n, b); }")
private external fun wFdAppendBlob(fd: JsAny, n: String, b: JsAny)

@JsFun("(fd, n, b, fn) => { fd.append(n, b, fn); }")
private external fun wFdAppendBlobNamed(fd: JsAny, n: String, b: JsAny, fn: String)

@JsFun("(fd, n, v) => { fd.set(n, v); }")
private external fun wFdSetStr(fd: JsAny, n: String, v: String)

@JsFun("(fd, n, b) => { fd.set(n, b); }")
private external fun wFdSetBlob(fd: JsAny, n: String, b: JsAny)

@JsFun("(fd, n, b, fn) => { fd.set(n, b, fn); }")
private external fun wFdSetBlobNamed(fd: JsAny, n: String, b: JsAny, fn: String)

@JsFun("(fd, n) => { fd.delete(n); }")
private external fun wFdDelete(fd: JsAny, n: String)

@JsFun("(fd, n) => fd.get(n)")
private external fun wFdGet(fd: JsAny, n: String): JsAny?

@JsFun("(fd, n) => fd.getAll(n)")
private external fun wFdGetAll(fd: JsAny, n: String): JsAny

@JsFun("(fd, n) => fd.has(n)")
private external fun wFdHas(fd: JsAny, n: String): Boolean

@JsFun("(fd) => Array.from(fd.entries())")
private external fun wFdEntries(fd: JsAny): JsAny

@JsFun("(fd) => Array.from(fd.keys())")
private external fun wFdKeys(fd: JsAny): JsAny

@JsFun("(fd) => Array.from(fd.values())")
private external fun wFdValues(fd: JsAny): JsAny

actual class FormData private constructor(
    internal val raw: JsAny
) {
    actual constructor() : this(wNewFormData())

    actual fun append(name: String, value: String) = wFdAppendStr(raw, name, value)

    actual fun append(name: String, value: Blob, filename: String?) {
        if (filename != null) wFdAppendBlobNamed(raw, name, value.raw, filename)
        else wFdAppendBlob(raw, name, value.raw)
    }

    actual fun set(name: String, value: String) = wFdSetStr(raw, name, value)

    actual fun set(name: String, value: Blob, filename: String?) {
        if (filename != null) wFdSetBlobNamed(raw, name, value.raw, filename)
        else wFdSetBlob(raw, name, value.raw)
    }

    actual fun delete(name: String) = wFdDelete(raw, name)

    actual fun get(name: String): FormDataEntry? {
        val v = wFdGet(raw, name) ?: return null
        return toEntry(v)
    }

    actual fun getAll(name: String): List<FormDataEntry> {
        val arr = wFdGetAll(raw, name)
        val len = KNodeJsInterop.arrayLength(arr)
        return List(len) { i -> toEntry(KNodeJsInterop.arrayGet(arr, i)!!) }
    }

    actual fun has(name: String): Boolean = wFdHas(raw, name)

    actual fun entries(): List<Pair<String, FormDataEntry>> {
        val arr = wFdEntries(raw)
        val len = KNodeJsInterop.arrayLength(arr)
        return List(len) { i ->
            val pair = KNodeJsInterop.arrayGet(arr, i)!!
            val k = KNodeJsInterop.asString(KNodeJsInterop.arrayGet(pair, 0)) ?: ""
            val v = toEntry(KNodeJsInterop.arrayGet(pair, 1)!!)
            k to v
        }
    }

    actual fun keys(): List<String> {
        val arr = wFdKeys(raw)
        val len = KNodeJsInterop.arrayLength(arr)
        return List(len) { i -> KNodeJsInterop.asString(KNodeJsInterop.arrayGet(arr, i)) ?: "" }
    }

    actual fun values(): List<FormDataEntry> {
        val arr = wFdValues(raw)
        val len = KNodeJsInterop.arrayLength(arr)
        return List(len) { i -> toEntry(KNodeJsInterop.arrayGet(arr, i)!!) }
    }

    private fun toEntry(rawVal: JsAny): FormDataEntry {
        if (KNodeJsInterop.typeOf(rawVal) == "string") {
            return FormDataEntry.TextValue(KNodeJsInterop.asString(rawVal) ?: "")
        }
        val filename = KNodeJsInterop.asString(KNodeJsInterop.getProp(rawVal, "name")) ?: "blob"
        return FormDataEntry.FileValue(Blob.wrapRaw(rawVal), filename)
    }
}
