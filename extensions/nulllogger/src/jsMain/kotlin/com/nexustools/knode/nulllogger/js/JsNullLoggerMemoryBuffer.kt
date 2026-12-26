@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.nulllogger.js

import com.nexustools.knode.nulllogger.NullLoggerMemoryBuffer
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

/**
 * Thread-safe bounded ring buffer implementing [JsNullLoggerRelay] with sequence cursoring,
 * severity/scope/text filtering, and listener notifications.
 */
@JsExport
@JsName("NullLoggerMemoryBuffer")
class JsNullLoggerMemoryBuffer(
    capacity: Int = 2_000,
    minLevel: JsLoggerLevel? = null
) : JsNullLoggerRelay {
    internal var delegate: NullLoggerMemoryBuffer = NullLoggerMemoryBuffer(
        capacity = capacity,
        minLevel = minLevel?.toCommon()
    )
        private set

    internal fun attachExisting(existing: NullLoggerMemoryBuffer): JsNullLoggerMemoryBuffer {
        delegate = existing
        return this
    }

    val capacity: Int
        get() = delegate.capacity

    override val minLevel: JsLoggerLevel?
        get() = delegate.minLevel?.toJs()

    val size: Int
        get() = delegate.size

    fun onEntry(listener: (JsNullLoggerEntry) -> Unit): () -> Unit =
        delegate.onEntry { entry -> listener(entry.toJs()) }

    fun append(entry: JsNullLoggerEntry): JsNullLoggerEntry =
        delegate.append(entry.toCommon()).toJs()

    override fun onLog(entry: JsNullLoggerEntry) {
        delegate.onLog(entry.toCommon())
    }

    fun snapshot(): Array<JsNullLoggerEntry> =
        delegate.snapshot().map { it.toJs() }.toTypedArray()

    fun tail(limit: Int): Array<JsNullLoggerEntry> =
        delegate.tail(limit).map { it.toJs() }.toTypedArray()

    fun since(afterSequence: Double, limit: Int = capacity): Array<JsNullLoggerEntry> =
        delegate.since(afterSequence.toLong(), limit).map { it.toJs() }.toTypedArray()

    fun filter(
        minimumLevel: JsLoggerLevel = JsLoggerLevel.GEARS,
        scopeQuery: String = "",
        searchQuery: String = ""
    ): Array<JsNullLoggerEntry> =
        delegate.filter(minimumLevel.toCommon(), scopeQuery, searchQuery).map { it.toJs() }.toTypedArray()

    fun clear() {
        delegate.clear()
    }

    fun exportText(
        minimumLevel: JsLoggerLevel = JsLoggerLevel.GEARS,
        scopeQuery: String = "",
        searchQuery: String = ""
    ): String = delegate.exportText(minimumLevel.toCommon(), scopeQuery, searchQuery)
}
