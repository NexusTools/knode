@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.desktop.windows

import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.system.loop.KNodeSystemEventLoopDriver
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import platform.posix.WSAGetLastError
import platform.windows.CloseHandle
import platform.windows.CreateIoCompletionPort
import platform.windows.CreateWaitableTimerW
import platform.windows.FILETIME
import platform.windows.GetLastError
import platform.windows.GetModuleHandleW
import platform.windows.GetProcAddress
import platform.windows.GetQueuedCompletionStatus
import platform.windows.GetSystemTimeAsFileTime
import platform.windows.HANDLE
import platform.windows.INFINITE
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.LARGE_INTEGER
import platform.windows.LPOVERLAPPEDVar
import platform.windows.LoadLibraryW
import platform.windows.PostQueuedCompletionStatus
import platform.windows.QueryPerformanceCounter
import platform.windows.QueryPerformanceFrequency
import platform.windows.SetWaitableTimer
import platform.windows.WAIT_OBJECT_0
import platform.windows.WAIT_TIMEOUT
import platform.windows.WaitForSingleObject

/**
 * Windows IOCP (`CreateIoCompletionPort` / `PostQueuedCompletionStatus` / `GetQueuedCompletionStatus`),
 * Waitable Timer (`CreateWaitableTimerW` / `SetWaitableTimer`), `WSAPoll`, and `QueryPerformanceCounter`
 * implementation of [com.nexustools.knode.loop.KNodeEventLoopHook].
 */
open class Win32EventLoopHook(
    override val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default
) : KNodeSystemEventLoopDriver(defaultDispatcher = defaultDispatcher) {
    private val lock = KNodePlatformLock()
    private var closedFlag: Boolean = false

    private val qpcFrequency: Long = memScoped {
        val freq = alloc<LARGE_INTEGER>()
        if (QueryPerformanceFrequency(freq.ptr) != 0 && freq.QuadPart > 0L) {
            freq.QuadPart
        } else {
            10_000_000L
        }
    }

    val iocpHandle: HANDLE = CreateIoCompletionPort(INVALID_HANDLE_VALUE, null, 0uL, 1u)
        ?: throw Win32ErrorTranslator.toSystemException("CreateIoCompletionPort")

    val waitableTimerHandle: HANDLE = CreateWaitableTimerW(null, 0, null)
        ?: run {
            CloseHandle(iocpHandle)
            throw Win32ErrorTranslator.toSystemException("CreateWaitableTimerW")
        }

    private val wsaPollFn: CPointer<CFunction<(CPointer<ULongVar>, UInt, Int) -> Int>>? by lazy {
        val ws2 = GetModuleHandleW("ws2_32.dll") ?: LoadLibraryW("ws2_32.dll")
        ws2?.let { GetProcAddress(it, "WSAPoll") }?.reinterpret()
    }

    val isClosed: Boolean
        get() = lock.withLock { closedFlag }

    override fun currentTimeMillis(): Long = memScoped {
        val ft = alloc<FILETIME>()
        GetSystemTimeAsFileTime(ft.ptr)
        val raw100ns = (ft.dwHighDateTime.toLong() shl 32) or (ft.dwLowDateTime.toLong() and 0xFFFF_FFFFL)
        (raw100ns - EPOCH_DIFF_100NS) / 10_000L
    }

    override fun monotonicNanos(): Long = memScoped {
        val counter = alloc<LARGE_INTEGER>()
        if (QueryPerformanceCounter(counter.ptr) == 0) {
            throw Win32ErrorTranslator.toSystemException("QueryPerformanceCounter")
        }
        val ticks = counter.QuadPart
        (ticks / qpcFrequency) * 1_000_000_000L + ((ticks % qpcFrequency) * 1_000_000_000L) / qpcFrequency
    }

    override fun wakeUp() {
        val handle = lock.withLock { if (closedFlag) null else iocpHandle }
        if (handle != null) {
            PostQueuedCompletionStatus(handle, 0u, WAKE_COMPLETION_KEY, null)
        }
        super.wakeUp()
    }

    fun awaitIocpCompletion(timeoutMs: Long): Boolean {
        if (isClosed) return false
        val waitMs = if (timeoutMs < 0L) INFINITE else timeoutMs.coerceAtMost(Int.MAX_VALUE.toLong()).toUInt()
        return memScoped {
            val bytes = alloc<UIntVar>()
            val key = alloc<ULongVar>()
            val ovl = alloc<LPOVERLAPPEDVar>()
            val ok = GetQueuedCompletionStatus(iocpHandle, bytes.ptr, key.ptr, ovl.ptr, waitMs)
            if (ok != 0) {
                true
            } else {
                val err = GetLastError()
                if (err.toInt() == WAIT_TIMEOUT) {
                    false
                } else {
                    throw Win32ErrorTranslator.toSystemException("GetQueuedCompletionStatus", err)
                }
            }
        }
    }

    fun armWaitableTimer(delayMs: Long, periodMs: Int = 0) {
        if (isClosed) return
        val cleanDelay = delayMs.coerceAtLeast(0L)
        memScoped {
            val due = alloc<LARGE_INTEGER>()
            due.QuadPart = -(cleanDelay * 10_000L).coerceAtLeast(1L)
            if (SetWaitableTimer(waitableTimerHandle, due.ptr, periodMs.coerceAtLeast(0), null, null, 0) == 0) {
                throw Win32ErrorTranslator.toSystemException("SetWaitableTimer")
            }
        }
    }

    fun waitForTimer(timeoutMs: Long = -1L): Boolean {
        if (isClosed) return false
        val waitMs = if (timeoutMs < 0L) INFINITE else timeoutMs.coerceAtMost(Int.MAX_VALUE.toLong()).toUInt()
        val rc = WaitForSingleObject(waitableTimerHandle, waitMs)
        return when (rc) {
            WAIT_OBJECT_0 -> true
            WAIT_TIMEOUT.toUInt() -> false
            else -> throw Win32ErrorTranslator.toSystemException("WaitForSingleObject")
        }
    }

    fun pollSocketReady(socketHandle: ULong, events: Int, timeoutMs: Int): Int {
        val poll = wsaPollFn
            ?: throw Win32ErrorTranslator.toSystemException("WSAPoll", 127u)
        return memScoped {
            // WSAPOLLFD on 64-bit Windows is 16 bytes:
            // slot[0] = SOCKET fd (8B), slot[1] = short events (bits 0..15) | short revents (bits 16..31)
            val pollFd = allocArray<ULongVar>(2)
            pollFd[0] = socketHandle
            pollFd[1] = (events.toLong() and 0xFFFFL).toULong()
            val rc = poll(pollFd, 1u, timeoutMs)
            if (rc < 0) {
                val wsaErr = WSAGetLastError()
                throw Win32ErrorTranslator.toSystemException("WSAPoll", wsaErr.toUInt())
            }
            if (rc == 0) 0 else ((pollFd[1] shr 16) and 0xFFFFuL).toInt()
        }
    }

    fun close() {
        val shouldClose = lock.withLock {
            if (closedFlag) false
            else {
                closedFlag = true
                true
            }
        }
        if (shouldClose) {
            CloseHandle(waitableTimerHandle)
            CloseHandle(iocpHandle)
        }
    }

    companion object {
        const val WAKE_COMPLETION_KEY: ULong = 0x4B4E_4F44_4557uL
        const val POLLIN_MASK: Int = 0x0300
        const val POLLOUT_MASK: Int = 0x0010
        const val POLLERR_MASK: Int = 0x0001
        const val POLLHUP_MASK: Int = 0x0002
        private const val EPOCH_DIFF_100NS: Long = 116_444_736_000_000_000L
    }
}
