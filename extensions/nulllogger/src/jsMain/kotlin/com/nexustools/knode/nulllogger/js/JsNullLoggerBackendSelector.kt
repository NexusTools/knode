@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.nulllogger.js

import com.nexustools.knode.nulllogger.NullLoggerBackendSelector
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

/**
 * Registry and selector for named [JsNullLoggerBackend] implementations.
 */
@JsExport
@JsName("NullLoggerBackendSelector")
class JsNullLoggerBackendSelector private constructor() {
    companion object {
        @JsStatic
        fun registerBackend(id: String, factory: () -> JsNullLoggerBackend) {
            NullLoggerBackendSelector.registerBackend(id) { unwrapBackend(factory()) }
        }

        @JsStatic
        fun registeredIds(): Array<String> =
            NullLoggerBackendSelector.registeredIds().toTypedArray()
    }
}
