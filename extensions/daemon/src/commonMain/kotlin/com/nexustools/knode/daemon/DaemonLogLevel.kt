package com.nexustools.knode.daemon

/**
 * Severity levels for buffered daemon and supervisor log entries.
 */
enum class DaemonLogLevel(
    val severityOrder: Int,
    val label: String
) {
    TRACE(0, "TRACE"),
    DEBUG(1, "DEBUG"),
    INFO(2, "INFO"),
    WARN(3, "WARN"),
    ERROR(4, "ERROR");

    fun matchesMinimum(minimum: DaemonLogLevel): Boolean =
        severityOrder >= minimum.severityOrder

    companion object {
        fun fromLabel(raw: String?): DaemonLogLevel = when (raw?.trim()?.uppercase()) {
            "TRACE" -> TRACE
            "DEBUG" -> DEBUG
            "WARN", "WARNING" -> WARN
            "ERROR", "ERR", "FATAL" -> ERROR
            else -> INFO
        }
    }
}
