package com.nexustools.knode.nulllogger

import platform.Foundation.NSBundle

internal class AppleOsLogBackend(
    private val subsystem: String = NSBundle.mainBundle.bundleIdentifier ?: "com.nexustools.knode",
    private val emitSink: ((subsystem: String, category: String, logType: UByte, message: String) -> Unit)? = null,
    private val format: NullLoggerFormat = NullLoggerFormat.default()
) : NullLoggerBackend {
    override val id: String = ID

    override fun log(level: LoggerLevel, scopes: List<Any>, messages: List<Any?>) {
        if (level.value < NullLogger.minLevel().value) return
        val category = if (scopes.isEmpty()) {
            "NullLogger"
        } else {
            scopes.joinToString(".") { NullLoggerFormat.plainScopeName(it) }.ifEmpty { "NullLogger" }
        }
        val logType = mapOsLogType(level)
        val body = format.formatMessages(messages, colors = false)
        val sink = emitSink
        if (sink != null) {
            sink(subsystem, category, logType, body)
        } else {
            AppleOsLogNative.emit(subsystem, category, logType, body)
        }
    }

    internal fun mapOsLogType(level: LoggerLevel): UByte = when (level) {
        LoggerLevel.GEARS, LoggerLevel.DEBUGGING -> OS_LOG_TYPE_DEBUG
        LoggerLevel.PERFORMANCE, LoggerLevel.TIMER, LoggerLevel.INFORMATION -> OS_LOG_TYPE_INFO
        LoggerLevel.WARNING -> OS_LOG_TYPE_DEFAULT
        LoggerLevel.ERROR -> OS_LOG_TYPE_ERROR
        LoggerLevel.FATAL -> OS_LOG_TYPE_FAULT
    }

    companion object {
        const val ID: String = "oslog"
        const val OS_LOG_TYPE_DEFAULT: UByte = 0x00u
        const val OS_LOG_TYPE_INFO: UByte = 0x01u
        const val OS_LOG_TYPE_DEBUG: UByte = 0x02u
        const val OS_LOG_TYPE_ERROR: UByte = 0x10u
        const val OS_LOG_TYPE_FAULT: UByte = 0x11u
    }
}
