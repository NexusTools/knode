package com.nexustools.knode.daemon

/**
 * Structured log entry captured from daemon stdout/stderr, NullLogger relays, local IPC events,
 * or supervisor transitions.
 */
data class DaemonLogEntry(
    val sequence: Long = 0L,
    val timestampMs: Long = 0L,
    val level: DaemonLogLevel = DaemonLogLevel.INFO,
    val source: String = "stdout",
    val message: String = "",
    val scopes: List<String> = emptyList(),
    val rawScopes: List<String> = emptyList(),
    val loggerLevel: String = level.name
) {
    fun formatLine(): String = "[$timestampMs][${level.label}][$source] $message"
}
