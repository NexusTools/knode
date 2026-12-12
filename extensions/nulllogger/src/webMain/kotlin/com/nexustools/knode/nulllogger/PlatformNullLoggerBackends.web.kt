package com.nexustools.knode.nulllogger

internal actual object PlatformNullLoggerBackends {
    actual fun registerPlatformBackends(
        factories: MutableMap<String, () -> NullLoggerBackend>,
        formatProvider: () -> NullLoggerFormat
    ) {
        factories[BrowserConsoleBackend.ID] = { BrowserConsoleBackend(format = formatProvider()) }
    }

    actual fun defaultBackend(noColor: Boolean, format: NullLoggerFormat): NullLoggerBackend {
        if (PlatformWebRuntime.isBrowserEnvironment()) {
            return BrowserConsoleBackend(format = format)
        }
        val isTty = PlatformWebRuntime.isNodeStdoutTty()
        return if (isTty && !noColor) {
            AnsiConsoleLoggerBackend(format = format)
        } else {
            TextLoggerBackend(format = format)
        }
    }

    actual fun writeStdout(text: String) = PlatformWebRuntime.writeStdout(text)

    actual fun writeStderr(text: String) = PlatformWebRuntime.writeStderr(text)
}
