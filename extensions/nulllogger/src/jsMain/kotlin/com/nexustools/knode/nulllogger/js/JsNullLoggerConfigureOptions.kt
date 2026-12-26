@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.nulllogger.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

/**
 * Programmatic configuration options accepted by `NullLogger.configure(...)`.
 */
@JsExport
@JsName("NullLoggerConfigureOptions")
class JsNullLoggerConfigureOptions(
    val minLevel: JsLoggerLevel? = null,
    val impl: String? = null,
    val noColor: Boolean? = null,
    val tagMode: JsNullLoggerTagMode? = null
)
