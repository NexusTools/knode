package com.nexustools.knode.nulllogger

import com.nexustools.knode.modules.tty.KNodeTty
import com.nexustools.knode.runtime.KNodeProcess

internal actual object PlatformNullLoggerBackends {
    actual fun registerPlatformBackends(
        factories: MutableMap<String, () -> NullLoggerBackend>,
        formatProvider: () -> NullLoggerFormat
    ) {
        factories[JvmSystemLoggerBackend.ID] = { JvmSystemLoggerBackend(format = formatProvider()) }
    }

    actual fun defaultBackend(noColor: Boolean, format: NullLoggerFormat): NullLoggerBackend {
        val isTty = KNodeTty.isatty(1)
        return when {
            isTty && !noColor -> AnsiConsoleLoggerBackend(format = format)
            isTty -> TextLoggerBackend(format = format)
            else -> JvmSystemLoggerBackend(format = format)
        }
    }

    actual fun writeStdout(text: String) {
        val stdout = KNodeProcess.stdout
        if (stdout.isWritable) {
            stdout.write(text)
        } else {
            System.out.print(text)
            System.out.flush()
        }
    }

    actual fun writeStderr(text: String) {
        val stderr = KNodeProcess.stderr
        if (stderr.isWritable) {
            stderr.write(text)
        } else {
            System.err.print(text)
            System.err.flush()
        }
    }
}
