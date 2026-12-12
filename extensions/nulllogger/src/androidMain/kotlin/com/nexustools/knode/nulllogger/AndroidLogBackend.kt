package com.nexustools.knode.nulllogger

import android.os.Build
import android.util.Log

internal class AndroidLogBackend(
    private val logSink: (Int, String, String) -> Unit = { priority, tag, msg -> Log.println(priority, tag, msg) },
    private val sdkIntProvider: () -> Int = { Build.VERSION.SDK_INT },
    private val format: NullLoggerFormat = NullLoggerFormat.default()
) : NullLoggerBackend {
    override val id: String = ID

    override fun log(level: LoggerLevel, scopes: List<Any>, messages: List<Any?>) {
        if (level.value < NullLogger.minLevel().value) return
        val rawTag = if (scopes.isEmpty()) {
            "NullLogger"
        } else {
            NullLoggerFormat.plainScopeName(scopes.last()).ifEmpty { "NullLogger" }
        }
        val tag = if (sdkIntProvider() < 26 && rawTag.length > 23) {
            rawTag.substring(0, 23)
        } else {
            rawTag
        }
        val prefix = if (scopes.size > 1) {
            scopes.dropLast(1).joinToString(" ") { "*${NullLoggerFormat.plainScopeName(it)}*" } + " "
        } else {
            ""
        }
        val body = prefix + format.formatMessages(messages, colors = false)
        logSink(mapPriority(level), tag, body)
    }

    internal fun mapPriority(level: LoggerLevel): Int = when (level) {
        LoggerLevel.GEARS -> Log.VERBOSE
        LoggerLevel.DEBUGGING, LoggerLevel.PERFORMANCE, LoggerLevel.TIMER -> Log.DEBUG
        LoggerLevel.INFORMATION -> Log.INFO
        LoggerLevel.WARNING -> Log.WARN
        LoggerLevel.ERROR -> Log.ERROR
        LoggerLevel.FATAL -> Log.ASSERT
    }

    companion object {
        const val ID: String = "android"
    }
}
