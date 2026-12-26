@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.nulllogger.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

/**
 * Observer notified of structured [JsNullLoggerEntry] events regardless of the active output backend.
 */
@JsExport
@JsName("NullLoggerRelay")
interface JsNullLoggerRelay {
    val minLevel: JsLoggerLevel?
        get() = null

    fun onLog(entry: JsNullLoggerEntry)
}
