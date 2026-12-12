package com.nexustools.knode.nulllogger

import com.nexustools.knode.io.KNodeWritable

/**
 * ANSI color-coded [NullLoggerBackend] mirroring `cli-color` formatting from `node-nulllogger`.
 */
class AnsiConsoleLoggerBackend(
    private val outWriter: (String) -> Unit = { PlatformNullLoggerBackends.writeStdout(it) },
    private val errWriter: (String) -> Unit = { PlatformNullLoggerBackends.writeStderr(it) },
    private val format: NullLoggerFormat = NullLoggerFormat.default()
) : NullLoggerBackend {
    constructor(
        out: KNodeWritable,
        err: KNodeWritable = out,
        format: NullLoggerFormat = NullLoggerFormat.default()
    ) : this(
        outWriter = { out.write(it) },
        errWriter = { err.write(it) },
        format = format
    )

    override val id: String = ID
    override val supportsColors: Boolean = true

    override fun log(level: LoggerLevel, scopes: List<Any>, messages: List<Any?>) {
        if (level.value < NullLogger.minLevel().value) return
        val formatted = format.formatLine(
            level = level,
            scopes = scopes,
            messages = messages,
            colors = true,
            tagColorize = ::colorizeTag,
            textColorize = { ct -> ct.toAnsiWrapped() }
        )
        if (level.value >= LoggerLevel.ERROR.value) {
            errWriter(formatted)
        } else {
            outWriter(formatted)
        }
    }

    private fun colorizeTag(level: LoggerLevel, tag: String): String {
        val code = when (level) {
            LoggerLevel.PERFORMANCE, LoggerLevel.TIMER -> "\u001B[34m"
            LoggerLevel.INFORMATION -> return tag
            LoggerLevel.WARNING -> "\u001B[33m"
            LoggerLevel.ERROR, LoggerLevel.FATAL -> "\u001B[31m"
            LoggerLevel.DEBUGGING -> "\u001B[37m"
            LoggerLevel.GEARS -> "\u001B[90m"
        }
        return "$code$tag\u001B[39m"
    }

    companion object {
        const val ID: String = "ansi"
    }
}
