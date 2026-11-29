@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.tty

import com.nexustools.knode.api.KNodeTtyModule
import com.nexustools.knode.desktop.windows.Win32DesktopRuntime
import com.nexustools.knode.desktop.windows.Win32ErrorTranslator
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.runtime.KNodeProcess
import com.nexustools.knode.system.io.KNodeIoDispatcher
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.launch
import platform.windows.CONSOLE_SCREEN_BUFFER_INFO
import platform.windows.ENABLE_ECHO_INPUT
import platform.windows.ENABLE_LINE_INPUT
import platform.windows.ENABLE_PROCESSED_INPUT
import platform.windows.ENABLE_VIRTUAL_TERMINAL_INPUT
import platform.windows.FILE_TYPE_CHAR
import platform.windows.GetConsoleMode
import platform.windows.GetConsoleScreenBufferInfo
import platform.windows.GetFileType
import platform.windows.GetLastError
import platform.windows.GetStdHandle
import platform.windows.HANDLE
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.ReadFile
import platform.windows.STD_ERROR_HANDLE
import platform.windows.STD_INPUT_HANDLE
import platform.windows.STD_OUTPUT_HANDLE
import platform.windows.SetConsoleMode
import platform.windows.WriteFile

internal class Win32TtyBackend : TtyPlatformBackend {
    override fun isatty(fd: Int): Boolean {
        val handle = stdHandleForFd(fd) ?: return false
        val type = GetFileType(handle).toInt()
        if (type != FILE_TYPE_CHAR) return false
        return memScoped {
            val modeVar = alloc<UIntVar>()
            GetConsoleMode(handle, modeVar.ptr) != 0
        }
    }

    override fun getWindowSize(fd: Int): Pair<Int, Int> {
        val handle = stdHandleForFd(fd) ?: stdHandleForFd(1)
        if (handle != null) {
            memScoped {
                val info = alloc<CONSOLE_SCREEN_BUFFER_INFO>()
                if (GetConsoleScreenBufferInfo(handle, info.ptr) != 0) {
                    val cols = (info.srWindow.Right - info.srWindow.Left + 1).coerceAtLeast(1)
                    val rows = (info.srWindow.Bottom - info.srWindow.Top + 1).coerceAtLeast(1)
                    return cols to rows
                }
            }
        }
        val envCols = KNodeProcess.env["COLUMNS"]?.toIntOrNull()?.takeIf { it > 0 } ?: 80
        val envRows = KNodeProcess.env["LINES"]?.toIntOrNull()?.takeIf { it > 0 } ?: 24
        return envCols to envRows
    }

    override fun setRawMode(fd: Int, mode: Boolean) {
        val handle = stdHandleForFd(fd)
            ?: throw KNodeSystemException(code = "ENOTTY", errno = -25, syscall = "setRawMode", message = "ENOTTY: invalid tty fd=$fd")
        memScoped {
            val modeVar = alloc<UIntVar>()
            if (GetConsoleMode(handle, modeVar.ptr) == 0) {
                throw Win32ErrorTranslator.toSystemException("GetConsoleMode", GetLastError())
            }
            val current = modeVar.value.toInt()
            val next = if (mode) {
                (current and (ENABLE_LINE_INPUT or ENABLE_ECHO_INPUT or ENABLE_PROCESSED_INPUT).inv()) or ENABLE_VIRTUAL_TERMINAL_INPUT
            } else {
                current or ENABLE_LINE_INPUT or ENABLE_ECHO_INPUT or ENABLE_PROCESSED_INPUT
            }
            if (SetConsoleMode(handle, next.toUInt()) == 0) {
                throw Win32ErrorTranslator.toSystemException("SetConsoleMode", GetLastError())
            }
        }
    }

    override fun writeToFd(fd: Int, data: ByteArray) {
        if (data.isEmpty()) return
        val handle = stdHandleForFd(fd)
            ?: throw KNodeSystemException(code = "EBADF", errno = -9, syscall = "WriteFile", message = "Invalid tty fd=$fd")
        memScoped {
            val writtenVar = alloc<UIntVar>()
            val ok = data.usePinned { pinned ->
                WriteFile(handle, pinned.addressOf(0), data.size.toUInt(), writtenVar.ptr, null)
            }
            if (ok == 0) {
                throw Win32ErrorTranslator.toSystemException("WriteFile", GetLastError())
            }
        }
    }

    override fun startReadFd(fd: Int, onChunk: (ByteArray?) -> Unit): KNodeDisposable? {
        val handle = stdHandleForFd(fd) ?: return null
        var cancelled = false
        val job = KNodeIoDispatcher.shared.scope.launch {
            val buf = ByteArray(4096)
            while (!cancelled) {
                val readBytes = memScoped {
                    val nVar = alloc<UIntVar>()
                    val ok = buf.usePinned { pinned ->
                        ReadFile(handle, pinned.addressOf(0), buf.size.toUInt(), nVar.ptr, null)
                    }
                    if (ok == 0) -1 else nVar.value.toInt()
                }
                if (readBytes <= 0) {
                    onChunk(null)
                    break
                }
                onChunk(buf.copyOf(readBytes))
            }
        }
        return object : KNodeDisposable {
            override val isDisposed: Boolean get() = cancelled
            override fun dispose() {
                cancelled = true
                job.cancel()
            }
        }
    }

    private fun stdHandleForFd(fd: Int): HANDLE? {
        val id = when (fd) {
            0 -> STD_INPUT_HANDLE
            1 -> STD_OUTPUT_HANDLE
            2 -> STD_ERROR_HANDLE
            else -> return null
        }
        val h = GetStdHandle(id)
        if (h == null || h == INVALID_HANDLE_VALUE) return null
        return h
    }
}
