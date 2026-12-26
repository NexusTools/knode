package com.nexustools.knode.nulllogger

/**
 * Structured log entry emitted to [NullLoggerRelay]s and [MemoryLoggerBackend].
 */
data class NullLoggerEntry(
    val sequence: Long = 0L,
    val timestampMs: Long = 0L,
    val level: LoggerLevel = LoggerLevel.INFORMATION,
    val scopes: List<String> = emptyList(),
    val rawScopes: List<String> = emptyList(),
    val message: String = "",
    val renderedLine: String = ""
) {
    fun sourceLabel(): String = scopes.joinToString(":").ifBlank { "default" }

    fun formatLine(): String = renderedLine.ifBlank {
        "[$timestampMs][${level.levelLabel().trim()}][${sourceLabel()}] $message"
    }
}
