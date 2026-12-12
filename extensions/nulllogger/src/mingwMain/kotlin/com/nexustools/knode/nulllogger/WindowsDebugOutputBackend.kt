@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.nulllogger

import platform.windows.OutputDebugStringW

internal class WindowsDebugOutputBackend(
    private val debugSink: (String) -> Unit = { OutputDebugStringW(it) },
    private val errWriter: (String) -> Unit = { PlatformNullLoggerBackends.writeStderr(it) },
    private val format: NullLoggerFormat = NullLoggerFormat.default()
) : NullLoggerBackend {
    override val id: String = ID

    override fun log(level: LoggerLevel, scopes: List<Any>, messages: List<Any?>) {
        if (level.value < NullLogger.minLevel().value) return
        val formatted = format.formatLine(
            level = level,
            scopes = scopes,
            messages = messages,
            colors = false
        )
        debugSink(formatted)
        errWriter(formatted)
    }

    companion object {
        const val ID: String = "win32-debug"
    }
}
