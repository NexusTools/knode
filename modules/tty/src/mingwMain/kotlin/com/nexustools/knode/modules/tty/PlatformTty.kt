@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlin.concurrent.atomics.ExperimentalAtomicApi::class
)

package com.nexustools.knode.modules.tty

import com.nexustools.knode.desktop.windows.Win32ErrorTranslator
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.runtime.KNodeProcess
import com.nexustools.knode.runtime.knodeBlockingIoDispatcher
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.set
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import platform.windows.CONSOLE_SCREEN_BUFFER_INFO
import platform.windows.CancelIoEx
import platform.windows.CancelSynchronousIo
import platform.windows.CloseHandle
import platform.windows.CreateEventW
import platform.windows.DUPLICATE_SAME_ACCESS
import platform.windows.DuplicateHandle
import platform.windows.ENABLE_ECHO_INPUT
import platform.windows.ENABLE_LINE_INPUT
import platform.windows.ENABLE_PROCESSED_INPUT
import platform.windows.ENABLE_VIRTUAL_TERMINAL_INPUT
import platform.windows.ENABLE_WINDOW_INPUT
import platform.windows.FALSE
import platform.windows.FILE_TYPE_CHAR
import platform.windows.GetConsoleMode
import platform.windows.GetConsoleScreenBufferInfo
import platform.windows.GetCurrentProcess
import platform.windows.GetCurrentThread
import platform.windows.GetFileType
import platform.windows.GetLastError
import platform.windows.GetStdHandle
import platform.windows.HANDLE
import platform.windows.HANDLEVar
import platform.windows.INFINITE
import platform.windows.INPUT_RECORD
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.PeekConsoleInputW
import platform.windows.ReadConsoleInputW
import platform.windows.ReadFile
import platform.windows.STD_ERROR_HANDLE
import platform.windows.STD_INPUT_HANDLE
import platform.windows.STD_OUTPUT_HANDLE
import platform.windows.SetConsoleMode
import platform.windows.SetEvent
import platform.windows.TRUE
import platform.windows.WAIT_OBJECT_0
import platform.windows.WINDOW_BUFFER_SIZE_EVENT
import platform.windows.WaitForMultipleObjects
import platform.windows.WaitForSingleObject
import platform.windows.WriteFile
import kotlin.concurrent.atomics.AtomicBoolean

internal actual object PlatformTty {
    actual fun isatty(fd: Int): Boolean {
        val handle = stdHandleForFd(fd) ?: return false
        val type = GetFileType(handle).toInt()
        if (type != FILE_TYPE_CHAR) return false
        return memScoped {
            val modeVar = alloc<UIntVar>()
            GetConsoleMode(handle, modeVar.ptr) != 0
        }
    }

    actual fun getWindowSize(fd: Int): Pair<Int, Int> {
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

    actual fun setRawMode(fd: Int, mode: Boolean) {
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

    actual fun writeToFd(fd: Int, data: ByteArray) {
        if (data.isEmpty()) return
        val handle = stdHandleForFd(fd)
            ?: throw KNodeSystemException(code = "EBADF", errno = -9, syscall = "WriteFile", message = "Invalid tty fd=$fd")
        var off = 0
        memScoped {
            val writtenVar = alloc<UIntVar>()
            data.usePinned { pinned ->
                while (off < data.size) {
                    writtenVar.value = 0u
                    val ok = WriteFile(
                        handle,
                        pinned.addressOf(off),
                        (data.size - off).toUInt(),
                        writtenVar.ptr,
                        null
                    )
                    if (ok == 0) {
                        throw Win32ErrorTranslator.toSystemException("WriteFile", GetLastError())
                    }
                    val written = writtenVar.value.toInt()
                    if (written <= 0) {
                        throw KNodeSystemException(
                            code = "EIO",
                            errno = -5,
                            syscall = "WriteFile",
                            message = "WriteFile wrote 0 bytes"
                        )
                    }
                    off += written
                }
            }
        }
    }

    actual fun startReadFd(fd: Int, onChunk: (ByteArray?) -> Unit): KNodeDisposable? {
        val handle = stdHandleForFd(fd) ?: return null
        val cancelled = AtomicBoolean(false)
        val handleLock = KNodePlatformLock()
        var readerThreadHandle: HANDLE? = null

        ttyScope.launch {
            val buf = ByteArray(4096)
            val duplicated = memScoped {
                val outHandle = alloc<HANDLEVar>()
                val ok = DuplicateHandle(
                    GetCurrentProcess(),
                    GetCurrentThread(),
                    GetCurrentProcess(),
                    outHandle.ptr,
                    0u,
                    FALSE,
                    DUPLICATE_SAME_ACCESS.toUInt()
                )
                if (ok != 0) outHandle.value else null
            }
            val shouldAbortEarly = handleLock.withLock {
                if (cancelled.load()) {
                    true
                } else {
                    readerThreadHandle = duplicated
                    false
                }
            }
            if (shouldAbortEarly) {
                if (duplicated != null) CloseHandle(duplicated)
                return@launch
            }
            try {
                while (!cancelled.load()) {
                    val readBytes = memScoped {
                        val nVar = alloc<UIntVar>()
                        val ok = buf.usePinned { pinned ->
                            ReadFile(handle, pinned.addressOf(0), buf.size.toUInt(), nVar.ptr, null)
                        }
                        if (ok == 0) -1 else nVar.value.toInt()
                    }
                    if (cancelled.load()) break
                    if (readBytes <= 0) {
                        onChunk(null)
                        break
                    }
                    onChunk(buf.copyOf(readBytes))
                }
            } finally {
                val toClose = handleLock.withLock {
                    val h = readerThreadHandle
                    readerThreadHandle = null
                    h
                }
                if (toClose != null) {
                    CloseHandle(toClose)
                }
            }
        }

        return object : KNodeDisposable {
            override val isDisposed: Boolean
                get() = cancelled.load()

            override fun dispose() {
                if (!cancelled.compareAndSet(expectedValue = false, newValue = true)) return
                CancelIoEx(handle, null)
                val threadHandle = handleLock.withLock { readerThreadHandle }
                if (threadHandle != null) {
                    CancelSynchronousIo(threadHandle)
                }
            }
        }
    }

    actual fun startWatchResize(fd: Int, onResize: () -> Unit): KNodeDisposable? {
        val stdinHandle = stdHandleForFd(0) ?: return null
        val isConsole = memScoped {
            val modeVar = alloc<UIntVar>()
            GetConsoleMode(stdinHandle, modeVar.ptr) != 0
        }
        if (!isConsole) return null
        val stopEvent = CreateEventW(null, TRUE, FALSE, null) ?: return null
        val cancelled = AtomicBoolean(false)
        val outHandle = stdHandleForFd(fd) ?: stdHandleForFd(1)

        ttyScope.launch {
            try {
                memScoped {
                    val modeVar = alloc<UIntVar>()
                    if (GetConsoleMode(stdinHandle, modeVar.ptr) != 0) {
                        SetConsoleMode(stdinHandle, (modeVar.value.toInt() or ENABLE_WINDOW_INPUT).toUInt())
                    }
                    val handles = allocArray<HANDLEVar>(2)
                    handles[0] = stopEvent
                    handles[1] = stdinHandle
                    val rec = alloc<INPUT_RECORD>()
                    val readCount = alloc<UIntVar>()
                    var lastSize = outHandle?.let { queryConsoleSize(it) }

                    while (!cancelled.load()) {
                        val waitRes = WaitForMultipleObjects(2u, handles, FALSE, INFINITE)
                        if (cancelled.load() || waitRes == WAIT_OBJECT_0) {
                            break
                        }
                        if (waitRes != WAIT_OBJECT_0 + 1u) {
                            break
                        }
                        if (PeekConsoleInputW(stdinHandle, rec.ptr, 1u, readCount.ptr) == 0 || readCount.value == 0u) {
                            break
                        }
                        if (rec.EventType.toInt() == WINDOW_BUFFER_SIZE_EVENT) {
                            ReadConsoleInputW(stdinHandle, rec.ptr, 1u, readCount.ptr)
                            val newSize = outHandle?.let { queryConsoleSize(it) }
                            if (newSize == null || newSize != lastSize) {
                                lastSize = newSize
                                onResize()
                            }
                        } else {
                            // Unconsumed non-resize event remains signaled on stdinHandle; wait on stopEvent
                            // instead of spinning in a tight loop.
                            val newSize = outHandle?.let { queryConsoleSize(it) }
                            if (newSize != null && newSize != lastSize) {
                                lastSize = newSize
                                onResize()
                            }
                            WaitForSingleObject(stopEvent, INFINITE)
                            break
                        }
                    }
                }
            } finally {
                CloseHandle(stopEvent)
            }
        }

        return object : KNodeDisposable {
            override val isDisposed: Boolean
                get() = cancelled.load()

            override fun dispose() {
                if (cancelled.compareAndSet(expectedValue = false, newValue = true)) {
                    SetEvent(stopEvent)
                }
            }
        }
    }

    private fun queryConsoleSize(handle: HANDLE): Pair<Int, Int>? = memScoped {
        val info = alloc<CONSOLE_SCREEN_BUFFER_INFO>()
        if (GetConsoleScreenBufferInfo(handle, info.ptr) != 0) {
            val cols = (info.srWindow.Right - info.srWindow.Left + 1).coerceAtLeast(1)
            val rows = (info.srWindow.Bottom - info.srWindow.Top + 1).coerceAtLeast(1)
            cols to rows
        } else {
            null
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

    private val ttyScope by lazy { CoroutineScope(SupervisorJob() + knodeBlockingIoDispatcher) }
}
