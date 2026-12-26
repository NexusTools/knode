@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.nulllogger.js

import com.nexustools.knode.nulllogger.NullLoggerEntry
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

/**
 * Structured log entry emitted to [JsNullLoggerRelay]s and [JsMemoryLoggerBackend].
 */
@JsExport
@JsName("NullLoggerEntry")
class JsNullLoggerEntry(
    val sequence: Double = 0.0,
    val timestampMs: Double = 0.0,
    val level: JsLoggerLevel = JsLoggerLevel.INFORMATION,
    val scopes: Array<String> = emptyArray(),
    val rawScopes: Array<String> = emptyArray(),
    val message: String = "",
    val renderedLine: String = ""
) {
    internal fun toCommon(): NullLoggerEntry = NullLoggerEntry(
        sequence = sequence.toLong(),
        timestampMs = timestampMs.toLong(),
        level = level.toCommon(),
        scopes = scopes.toList(),
        rawScopes = rawScopes.toList(),
        message = message,
        renderedLine = renderedLine
    )

    fun sourceLabel(): String = toCommon().sourceLabel()

    fun formatLine(): String = toCommon().formatLine()

    override fun equals(other: Any?): Boolean =
        other is JsNullLoggerEntry &&
            sequence == other.sequence &&
            timestampMs == other.timestampMs &&
            level == other.level &&
            scopes.contentEquals(other.scopes) &&
            rawScopes.contentEquals(other.rawScopes) &&
            message == other.message &&
            renderedLine == other.renderedLine

    override fun hashCode(): Int {
        var result = sequence.hashCode()
        result = 31 * result + timestampMs.hashCode()
        result = 31 * result + level.hashCode()
        result = 31 * result + scopes.contentHashCode()
        result = 31 * result + rawScopes.contentHashCode()
        result = 31 * result + message.hashCode()
        result = 31 * result + renderedLine.hashCode()
        return result
    }

    override fun toString(): String = toCommon().toString()
}
