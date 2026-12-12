package com.nexustools.knode.nulllogger

internal actual object PlatformNullLoggerBackends {
    actual fun registerPlatformBackends(
        factories: MutableMap<String, () -> NullLoggerBackend>,
        formatProvider: () -> NullLoggerFormat
    ) {
        factories[AppleOsLogBackend.ID] = { AppleOsLogBackend(format = formatProvider()) }
    }

    actual fun defaultBackend(noColor: Boolean, format: NullLoggerFormat): NullLoggerBackend =
        AppleOsLogBackend(format = format)

    actual fun writeStdout(text: String) = AppleStdioWriter.writeStdout(text)

    actual fun writeStderr(text: String) = AppleStdioWriter.writeStderr(text)
}
