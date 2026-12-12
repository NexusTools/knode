@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.nulllogger

import com.nexustools.knode.modules.tty.KNodeTty
import com.nexustools.knode.runtime.KNodeProcess
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import platform.windows.GetStdHandle
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.STD_ERROR_HANDLE
import platform.windows.STD_OUTPUT_HANDLE
import platform.windows.WriteFile

internal actual object PlatformNullLoggerBackends {
    actual fun registerPlatformBackends(
        factories: MutableMap<String, () -> NullLoggerBackend>,
        formatProvider: () -> NullLoggerFormat
    ) {
        factories[WindowsDebugOutputBackend.ID] = { WindowsDebugOutputBackend(format = formatProvider()) }
    }

    actual fun defaultBackend(noColor: Boolean, format: NullLoggerFormat): NullLoggerBackend {
        val isTty = KNodeTty.isatty(1)
        return when {
            isTty && !noColor -> AnsiConsoleLoggerBackend(format = format)
            isTty -> TextLoggerBackend(format = format)
            else -> WindowsDebugOutputBackend(format = format)
        }
    }

    actual fun writeStdout(text: String) {
        val stdout = KNodeProcess.stdout
        if (stdout.isWritable) {
            stdout.write(text)
        } else {
            writeWinStd(STD_OUTPUT_HANDLE, text)
        }
    }

    actual fun writeStderr(text: String) {
        val stderr = KNodeProcess.stderr
        if (stderr.isWritable) {
            stderr.write(text)
        } else {
            writeWinStd(STD_ERROR_HANDLE, text)
        }
    }

    private fun writeWinStd(stdHandleId: UInt, text: String) {
        val bytes = text.encodeToByteArray()
        if (bytes.isEmpty()) return
        val handle = GetStdHandle(stdHandleId)
        if (handle == null || handle == INVALID_HANDLE_VALUE) return
        memScoped {
            val written = alloc<UIntVar>()
            bytes.usePinned { pinned ->
                WriteFile(handle, pinned.addressOf(0), bytes.size.toUInt(), written.ptr, null)
            }
        }
    }
}
