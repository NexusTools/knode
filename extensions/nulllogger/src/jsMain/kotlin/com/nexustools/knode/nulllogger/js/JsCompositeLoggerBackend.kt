@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.nulllogger.js

import com.nexustools.knode.nulllogger.CompositeLoggerBackend
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

/**
 * [JsNullLoggerBackend] forwarding log events sequentially to each delegate in [backends].
 */
@JsExport
@JsName("CompositeLoggerBackend")
class JsCompositeLoggerBackend(
    @Suppress("UNUSED_PARAMETER") vararg backends: JsNullLoggerBackend
) : JsNullLoggerBackend {
    internal var delegate: CompositeLoggerBackend = CompositeLoggerBackend(
        extractFlattenedBackends(js("Array.prototype.slice.call(arguments)").unsafeCast<Array<Any?>>())
            .map { unwrapBackend(it) }
    )
        private set

    internal fun attachExisting(existing: CompositeLoggerBackend): JsCompositeLoggerBackend {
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
        val ID: String = CompositeLoggerBackend.ID
    }
}
