@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.nulllogger.js

import com.nexustools.knode.nulllogger.SilentLoggerBackend
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

/**
 * No-op [JsNullLoggerBackend] used when `VERBOSE=silent` or [JsLoggerLevel.SILENT] is active.
 */
@JsExport
@JsName("SilentLoggerBackend")
class JsSilentLoggerBackend : JsNullLoggerBackend {
    internal var delegate: SilentLoggerBackend = SilentLoggerBackend()
        private set

    internal fun attachExisting(existing: SilentLoggerBackend): JsSilentLoggerBackend {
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
        val ID: String = SilentLoggerBackend.ID
    }
}
