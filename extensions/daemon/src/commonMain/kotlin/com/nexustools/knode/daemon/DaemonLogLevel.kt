package com.nexustools.knode.daemon

import com.nexustools.knode.nulllogger.LoggerLevel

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
    ERROR(4, "ERROR"),
    FATAL(5, "FATAL");

    fun matchesMinimum(minimum: DaemonLogLevel): Boolean =
        severityOrder >= minimum.severityOrder

    fun toLoggerLevel(): LoggerLevel = when (this) {
        TRACE -> LoggerLevel.GEARS
        DEBUG -> LoggerLevel.DEBUGGING
        INFO -> LoggerLevel.INFORMATION
        WARN -> LoggerLevel.WARNING
        ERROR -> LoggerLevel.ERROR
        FATAL -> LoggerLevel.FATAL
    }

    companion object {
        fun fromLabel(raw: String?): DaemonLogLevel = when (raw?.trim()?.uppercase()) {
            "TRACE" -> TRACE
            "DEBUG" -> DEBUG
            "WARN", "WARNING" -> WARN
            "ERROR", "ERR" -> ERROR
            "FATAL" -> FATAL
            else -> INFO
        }

        fun fromLoggerLevel(level: LoggerLevel): DaemonLogLevel = when (level) {
            LoggerLevel.GEARS -> TRACE
            LoggerLevel.DEBUGGING -> DEBUG
            LoggerLevel.PERFORMANCE, LoggerLevel.TIMER, LoggerLevel.INFORMATION -> INFO
            LoggerLevel.WARNING -> WARN
            LoggerLevel.ERROR -> ERROR
            LoggerLevel.FATAL -> FATAL
        }
    }
}
