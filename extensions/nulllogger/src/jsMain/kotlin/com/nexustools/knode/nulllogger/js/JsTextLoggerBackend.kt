@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.nulllogger.js

import com.nexustools.knode.nulllogger.NullLoggerFormat
import com.nexustools.knode.nulllogger.PlatformNullLoggerBackends
import com.nexustools.knode.nulllogger.TextLoggerBackend
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

/**
 * Plain-text [JsNullLoggerBackend] writing formatted entries to stdout/stderr or injected writers.
 */
@JsExport
@JsName("TextLoggerBackend")
class JsTextLoggerBackend(
    outWriter: ((String) -> Unit)? = null,
    errWriter: ((String) -> Unit)? = null,
    format: JsNullLoggerFormat? = null
) : JsNullLoggerBackend {
    internal var delegate: TextLoggerBackend = TextLoggerBackend(
        outWriter = outWriter ?: { PlatformNullLoggerBackends.writeStdout(it) },
        errWriter = errWriter ?: { PlatformNullLoggerBackends.writeStderr(it) },
        format = format?.delegate ?: NullLoggerFormat.default()
    )
        private set

    internal fun attachExisting(existing: TextLoggerBackend): JsTextLoggerBackend {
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
        val ID: String = TextLoggerBackend.ID
    }
}
