package com.nexustools.knode.nulllogger

import com.nexustools.knode.runtime.KNodePlatformLock
import platform.posix.LOG_CRIT
import platform.posix.LOG_DEBUG
import platform.posix.LOG_ERR
import platform.posix.LOG_INFO
import platform.posix.LOG_PID
import platform.posix.LOG_USER
import platform.posix.LOG_WARNING
import platform.posix.openlog
import platform.posix.syslog

internal class SyslogBackend(
    private val ident: String = "knode",
    private val syslogSink: ((Int, String) -> Unit)? = null,
    private val format: NullLoggerFormat = NullLoggerFormat.default()
) : NullLoggerBackend {
    private val lock = KNodePlatformLock()
    private var opened = false

    override val id: String = ID

    override fun log(level: LoggerLevel, scopes: List<Any>, messages: List<Any?>) {
        if (level.value < NullLogger.minLevel().value) return
        val priority = mapPriority(level)
        val scopePart = format.formatScopes(scopes)
        val msgPart = format.formatMessages(messages, colors = false)
        val payload = when {
            scopePart.isNotEmpty() && msgPart.isNotEmpty() -> "$scopePart $msgPart"
            scopePart.isNotEmpty() -> scopePart
            else -> msgPart
        }
        val sink = syslogSink
        if (sink != null) {
            sink(priority, payload)
        } else {
            lock.withLock {
                if (!opened) {
                    openlog(ident, LOG_PID, LOG_USER)
                    opened = true
                }
            }
            syslog(priority, "%s", payload)
        }
    }

    internal fun mapPriority(level: LoggerLevel): Int {
        val severity = when (level) {
            LoggerLevel.GEARS, LoggerLevel.DEBUGGING -> LOG_DEBUG
            LoggerLevel.PERFORMANCE, LoggerLevel.TIMER, LoggerLevel.INFORMATION -> LOG_INFO
            LoggerLevel.WARNING -> LOG_WARNING
            LoggerLevel.ERROR -> LOG_ERR
            LoggerLevel.FATAL -> LOG_CRIT
        }
        return LOG_USER or severity
    }

    companion object {
        const val ID: String = "syslog"
    }
}
