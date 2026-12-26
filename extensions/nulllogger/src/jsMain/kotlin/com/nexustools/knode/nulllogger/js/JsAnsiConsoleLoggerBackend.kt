@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.nulllogger.js

import com.nexustools.knode.nulllogger.AnsiConsoleLoggerBackend
import com.nexustools.knode.nulllogger.NullLoggerFormat
import com.nexustools.knode.nulllogger.PlatformNullLoggerBackends
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

/**
 * ANSI color-coded [JsNullLoggerBackend] mirroring `cli-color` formatting.
 */
@JsExport
@JsName("AnsiConsoleLoggerBackend")
class JsAnsiConsoleLoggerBackend(
    outWriter: ((String) -> Unit)? = null,
    errWriter: ((String) -> Unit)? = null,
    format: JsNullLoggerFormat? = null
) : JsNullLoggerBackend {
    internal var delegate: AnsiConsoleLoggerBackend = AnsiConsoleLoggerBackend(
        outWriter = outWriter ?: { PlatformNullLoggerBackends.writeStdout(it) },
        errWriter = errWriter ?: { PlatformNullLoggerBackends.writeStderr(it) },
        format = format?.delegate ?: NullLoggerFormat.default()
    )
        private set

    internal fun attachExisting(existing: AnsiConsoleLoggerBackend): JsAnsiConsoleLoggerBackend {
        delegate = existing
        return this
    }

    override val id: String
        get() = delegate.id

    override val supportsColors: Boolean
        get() = delegate.supportsColors

    override fun log(level: JsLoggerLevel, scopes: Array<Any>, messages: Array<Any?>) {
        delegateBackendLog(delegate, level, scopes, messages)
    }

    companion object {
        @JsStatic
        val ID: String = AnsiConsoleLoggerBackend.ID
    }
}
