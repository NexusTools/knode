package com.nexustools.knode.nulllogger

internal expect object PlatformNullLoggerBackends {
    fun registerPlatformBackends(
        factories: MutableMap<String, () -> NullLoggerBackend>,
        formatProvider: () -> NullLoggerFormat
    )

    fun defaultBackend(noColor: Boolean, format: NullLoggerFormat): NullLoggerBackend

    fun writeStdout(text: String)

    fun writeStderr(text: String)
}
