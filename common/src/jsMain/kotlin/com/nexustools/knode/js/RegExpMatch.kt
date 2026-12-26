@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

actual class RegExpMatch internal constructor(
    internal val raw: JsAny
) {
    actual val index: Int
        get() = (raw.asDynamic().index as Number).toInt()

    actual val input: String
        get() = raw.asDynamic().input as String

    actual val length: Int
        get() = (raw.asDynamic().length as Number).toInt()

    actual fun matchAt(index: Int): String? {
        if (index < 0 || index >= length) return null
        val v: dynamic = raw.asDynamic()[index]
        return if (v == null || v === undefined) null else v as String
    }

    actual fun namedGroup(name: String): String? {
        val groups: dynamic = raw.asDynamic().groups
        if (groups == null || groups === undefined) return null
        val v: dynamic = groups[name]
        return if (v == null || v === undefined) null else v as String
    }
}
