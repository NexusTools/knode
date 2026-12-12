package com.nexustools.knode.nulllogger

import com.nexustools.knode.modules.tty.KNodeTty

internal actual object PlatformNullLoggerBackends {
    actual fun registerPlatformBackends(
        factories: MutableMap<String, () -> NullLoggerBackend>,
        formatProvider: () -> NullLoggerFormat
    ) {
        factories[AppleOsLogBackend.ID] = { AppleOsLogBackend(format = formatProvider()) }
    }

    actual fun defaultBackend(noColor: Boolean, format: NullLoggerFormat): NullLoggerBackend {
        val isTty = KNodeTty.isatty(1)
        return when {
            isTty && !noColor -> AnsiConsoleLoggerBackend(format = format)
            isTty -> TextLoggerBackend(format = format)
            else -> AppleOsLogBackend(format = format)
        }
    }

    actual fun writeStdout(text: String) = AppleStdioWriter.writeStdout(text)

    actual fun writeStderr(text: String) = AppleStdioWriter.writeStderr(text)
}
