package com.nexustools.knode.nulllogger

/**
 * In-memory [NullLoggerBackend] capturing structured [NullLoggerEntry] objects into [buffer]
 * without writing to standard output/error.
 */
class MemoryLoggerBackend(
    val buffer: NullLoggerMemoryBuffer = NullLoggerMemoryBuffer(),
    private val format: NullLoggerFormat = NullLoggerFormat.default()
) : NullLoggerBackend {
    override val id: String = ID

    override fun log(level: LoggerLevel, scopes: List<Any>, messages: List<Any?>) {
        val bufferMin = buffer.minLevel
        if (bufferMin != null && level.value < bufferMin.value) return
        val plainScopes = scopes.map { NullLoggerFormat.plainScopeName(it) }
        val rawScopes = scopes.map { scope ->
            when (scope) {
                is ColoredText -> "${scope.color}:${scope.text}"
                else -> scope.toString()
            }
        }
        val entry = NullLoggerEntry(
            timestampMs = format.nowMs(),
            level = level,
            scopes = plainScopes,
            rawScopes = rawScopes,
            message = format.formatMessages(messages, colors = false),
            renderedLine = format.formatLine(level, scopes, messages, colors = false).trimEnd('\n')
        )
        buffer.append(entry)
    }

    companion object {
        const val ID: String = "memory"
    }
}
