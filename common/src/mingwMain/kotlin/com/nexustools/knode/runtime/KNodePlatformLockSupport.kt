@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.runtime

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.alloc
import kotlinx.cinterop.free
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.ptr
import platform.windows.CRITICAL_SECTION
import platform.windows.DeleteCriticalSection
import platform.windows.EnterCriticalSection
import platform.windows.InitializeCriticalSection
import platform.windows.LeaveCriticalSection
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.ref.createCleaner

private class Win32LockResource(
    val cs: CPointer<CRITICAL_SECTION>
)

private class Win32LockHandle(
    val resource: Win32LockResource
) {
    @OptIn(ExperimentalNativeApi::class)
    @Suppress("unused")
    private val cleaner = createCleaner(resource) { r ->
        DeleteCriticalSection(r.cs)
        nativeHeap.free(r.cs)
    }
}

private fun allocateCriticalSection(): CPointer<CRITICAL_SECTION> {
    val cs = nativeHeap.alloc<CRITICAL_SECTION>()
    InitializeCriticalSection(cs.ptr)
    return cs.ptr
}

@PublishedApi
internal actual fun createPlatformLockHandle(): Any? =
    Win32LockHandle(Win32LockResource(allocateCriticalSection()))

@PublishedApi
internal actual fun lockPlatformHandle(handle: Any?) {
    EnterCriticalSection((handle as Win32LockHandle).resource.cs)
}

@PublishedApi
internal actual fun unlockPlatformHandle(handle: Any?) {
    LeaveCriticalSection((handle as Win32LockHandle).resource.cs)
}
