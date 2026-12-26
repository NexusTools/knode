@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.nulllogger.js

import com.nexustools.knode.nulllogger.MemoryLoggerBackend
import com.nexustools.knode.nulllogger.NullLoggerFormat
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

/**
 * In-memory [JsNullLoggerBackend] capturing structured [JsNullLoggerEntry] objects into [buffer].
 */
@JsExport
@JsName("MemoryLoggerBackend")
class JsMemoryLoggerBackend(
    buffer: JsNullLoggerMemoryBuffer? = null,
    format: JsNullLoggerFormat? = null
) : JsNullLoggerBackend {
    private var jsBuffer: JsNullLoggerMemoryBuffer = buffer ?: JsNullLoggerMemoryBuffer()
    internal var delegate: MemoryLoggerBackend = MemoryLoggerBackend(
        buffer = jsBuffer.delegate,
        format = format?.delegate ?: NullLoggerFormat.default()
    )
        private set

    internal fun attachExisting(existing: MemoryLoggerBackend): JsMemoryLoggerBackend {
        delegate = existing
        jsBuffer = existing.buffer.toJs()
        return this
    }

    val buffer: JsNullLoggerMemoryBuffer
        get() = jsBuffer

    override val id: String
        get() = delegate.id

    override val supportsColors: Boolean
        get() = delegate.supportsColors

    override fun log(level: JsLoggerLevel, scopes: Array<Any>, messages: Array<Any?>) {
        delegateBackendLog(delegate, level, scopes, messages)
    }

    companion object {
        @JsStatic
        val ID: String = MemoryLoggerBackend.ID
    }
}
