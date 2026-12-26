@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.nulllogger.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

/**
 * Output backend contract for [JsNullLogger].
 */
@JsExport
@JsName("NullLoggerBackend")
interface JsNullLoggerBackend {
    val id: String

    val supportsColors: Boolean
        get() = false

    fun log(level: JsLoggerLevel, scopes: Array<Any>, messages: Array<Any?>)
}
