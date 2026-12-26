package com.nexustools.knode.daemon

import com.nexustools.knode.nulllogger.LoggerLevel
import com.nexustools.knode.nulllogger.NullLoggerEntry
import com.nexustools.knode.nulllogger.NullLoggerRelay

/**
 * [NullLoggerRelay] translating structured [NullLoggerEntry] items into [DaemonLogEntry]
 * records inside a [DaemonLogBuffer].
 */
class DaemonNullLoggerRelay(
    val logBuffer: DaemonLogBuffer,
    override val minLevel: LoggerLevel? = null
) : NullLoggerRelay {
    override fun onLog(entry: NullLoggerEntry) {
        logBuffer.appendEntry(
            DaemonLogEntry(
                timestampMs = entry.timestampMs,
                level = DaemonLogLevel.fromLoggerLevel(entry.level),
                source = entry.sourceLabel(),
                message = entry.message,
                scopes = entry.scopes,
                rawScopes = entry.rawScopes,
                loggerLevel = entry.level.name
            )
        )
    }
}
