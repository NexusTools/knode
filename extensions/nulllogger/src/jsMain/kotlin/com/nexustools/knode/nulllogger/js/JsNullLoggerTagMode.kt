@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.nulllogger.js

import com.nexustools.knode.nulllogger.NullLoggerFormat
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

/**
 * Tag formatting mode matching `LOGGER_NO_TIMESTAMP` and `LOGGER_NO_LINEDOWN`.
 */
@JsExport
@JsName("NullLoggerTagMode")
enum class JsNullLoggerTagMode {
    DEFAULT,
    NO_LINEDOWN,
    NO_TIMESTAMP;

    internal fun toCommon(): NullLoggerFormat.TagMode = when (this) {
        DEFAULT -> NullLoggerFormat.TagMode.DEFAULT
        NO_LINEDOWN -> NullLoggerFormat.TagMode.NO_LINEDOWN
        NO_TIMESTAMP -> NullLoggerFormat.TagMode.NO_TIMESTAMP
    }

    companion object {
        @JsStatic
        fun fromEnv(): JsNullLoggerTagMode = NullLoggerFormat.TagMode.fromEnv().toJs()
    }
}
