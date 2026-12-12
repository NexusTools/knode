package com.nexustools.knode.nulllogger

internal class JvmSystemLoggerBackend(
    private val loggerProvider: (String) -> System.Logger = { System.getLogger(it) },
    private val format: NullLoggerFormat = NullLoggerFormat.default()
) : NullLoggerBackend {
    override val id: String = ID

    override fun log(level: LoggerLevel, scopes: List<Any>, messages: List<Any?>) {
        if (level.value < NullLogger.minLevel().value) return
        val loggerName = if (scopes.isEmpty()) {
            "NullLogger"
        } else {
            scopes.joinToString(".") { NullLoggerFormat.plainScopeName(it) }.ifEmpty { "NullLogger" }
        }
        val sysLevel = mapLevel(level)
        val body = format.formatMessages(messages, colors = false)
        loggerProvider(loggerName).log(sysLevel, body)
    }

    internal fun mapLevel(level: LoggerLevel): System.Logger.Level = when (level) {
        LoggerLevel.GEARS -> System.Logger.Level.TRACE
        LoggerLevel.DEBUGGING, LoggerLevel.PERFORMANCE, LoggerLevel.TIMER -> System.Logger.Level.DEBUG
        LoggerLevel.INFORMATION -> System.Logger.Level.INFO
        LoggerLevel.WARNING -> System.Logger.Level.WARNING
        LoggerLevel.ERROR, LoggerLevel.FATAL -> System.Logger.Level.ERROR
    }

    companion object {
        const val ID: String = "jvm-system"
    }
}
