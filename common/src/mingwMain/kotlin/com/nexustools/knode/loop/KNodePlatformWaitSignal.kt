@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.loop

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.alloc
import kotlinx.cinterop.free
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.ptr
import platform.windows.AcquireSRWLockExclusive
import platform.windows.CONDITION_VARIABLE
import platform.windows.ERROR_TIMEOUT
import platform.windows.GetLastError
import platform.windows.GetTickCount64
import platform.windows.INFINITE
import platform.windows.InitializeConditionVariable
import platform.windows.InitializeSRWLock
import platform.windows.ReleaseSRWLockExclusive
import platform.windows.SRWLOCK
import platform.windows.SleepConditionVariableSRW
import platform.windows.WakeAllConditionVariable
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.ref.createCleaner

private class Win32WaitSignalResource(
    val lock: CPointer<SRWLOCK>,
    val cond: CPointer<CONDITION_VARIABLE>
)

private fun allocateWin32WaitSignalResource(): Win32WaitSignalResource {
    val lock = nativeHeap.alloc<SRWLOCK>()
    InitializeSRWLock(lock.ptr)
    val cond = nativeHeap.alloc<CONDITION_VARIABLE>()
    InitializeConditionVariable(cond.ptr)
    return Win32WaitSignalResource(lock.ptr, cond.ptr)
}

internal actual class KNodePlatformWaitSignal actual constructor() {
    private val resource = allocateWin32WaitSignalResource()

    @OptIn(ExperimentalNativeApi::class)
    private val cleaner = createCleaner(resource) { r ->
        nativeHeap.free(r.cond)
        nativeHeap.free(r.lock)
    }

    private var signaled: Boolean = false

    actual fun signal() {
        val lock = resource.lock
        val cond = resource.cond
        AcquireSRWLockExclusive(lock)
        try {
            signaled = true
            WakeAllConditionVariable(cond)
        } finally {
            ReleaseSRWLockExclusive(lock)
        }
    }

    actual fun awaitMillis(timeoutMs: Long) {
        val lock = resource.lock
        val cond = resource.cond
        AcquireSRWLockExclusive(lock)
        try {
            if (signaled) {
                signaled = false
                return
            }
            if (timeoutMs == 0L) return
            if (timeoutMs < 0L) {
                while (!signaled) {
                    SleepConditionVariableSRW(cond, lock, INFINITE, 0u)
                }
            } else {
                val startMs = GetTickCount64()
                val addMs = minOf(timeoutMs.toULong(), ULong.MAX_VALUE - startMs)
                val deadlineMs = startMs + addMs
                while (!signaled) {
                    val nowMs = GetTickCount64()
                    if (nowMs >= deadlineMs) break
                    val remaining = deadlineMs - nowMs
                    val waitMs = if (remaining >= INFINITE.toULong()) INFINITE - 1u else remaining.toUInt()
                    val ok = SleepConditionVariableSRW(cond, lock, waitMs, 0u)
                    if (ok == 0 && GetLastError() == ERROR_TIMEOUT.toUInt()) {
                        if (GetTickCount64() >= deadlineMs) break
                    }
                }
            }
            signaled = false
        } finally {
            ReleaseSRWLockExclusive(lock)
        }
    }
}
