@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.nulllogger

import com.nexustools.knode.modules.tty.KNodeTty
import com.nexustools.knode.runtime.KNodeProcess
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.posix.STDERR_FILENO
import platform.posix.STDOUT_FILENO
import platform.posix.write

internal actual object PlatformNullLoggerBackends {
    actual fun registerPlatformBackends(
        factories: MutableMap<String, () -> NullLoggerBackend>,
        formatProvider: () -> NullLoggerFormat
    ) {
        factories[SyslogBackend.ID] = { SyslogBackend(format = formatProvider()) }
    }

    actual fun defaultBackend(noColor: Boolean, format: NullLoggerFormat): NullLoggerBackend {
        val isTty = KNodeTty.isatty(1)
        return when {
            isTty && !noColor -> AnsiConsoleLoggerBackend(format = format)
            isTty -> TextLoggerBackend(format = format)
            else -> SyslogBackend(format = format)
        }
    }

    actual fun writeStdout(text: String) {
        val stdout = KNodeProcess.stdout
        if (stdout.isWritable) {
            stdout.write(text)
        } else {
            writeFd(STDOUT_FILENO, text)
        }
    }

    actual fun writeStderr(text: String) {
        val stderr = KNodeProcess.stderr
        if (stderr.isWritable) {
            stderr.write(text)
        } else {
            writeFd(STDERR_FILENO, text)
        }
    }

    private fun writeFd(fd: Int, text: String) {
        val bytes = text.encodeToByteArray()
        if (bytes.isEmpty()) return
        var off = 0
        bytes.usePinned { pinned ->
            while (off < bytes.size) {
                val n = write(fd, pinned.addressOf(off), (bytes.size - off).convert()).toInt()
                if (n <= 0) break
                off += n
            }
        }
    }
}
