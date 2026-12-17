@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.runtime

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.alloc
import kotlinx.cinterop.free
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.ptr
import platform.posix.PTHREAD_MUTEX_RECURSIVE
import platform.posix.pthread_mutex_destroy
import platform.posix.pthread_mutex_init
import platform.posix.pthread_mutex_lock
import platform.posix.pthread_mutex_t
import platform.posix.pthread_mutex_unlock
import platform.posix.pthread_mutexattr_destroy
import platform.posix.pthread_mutexattr_init
import platform.posix.pthread_mutexattr_settype
import platform.posix.pthread_mutexattr_t
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.ref.createCleaner

private class PosixLockResource(
    val mutex: CPointer<pthread_mutex_t>
)

private class PosixLockHandle(
    val resource: PosixLockResource
) {
    @OptIn(ExperimentalNativeApi::class)
    @Suppress("unused")
    private val cleaner = createCleaner(resource) { r ->
        pthread_mutex_destroy(r.mutex)
        nativeHeap.free(r.mutex)
    }
}

private fun allocateRecursiveMutex(): CPointer<pthread_mutex_t> {
    val mutex = nativeHeap.alloc<pthread_mutex_t>()
    var initialized = false
    try {
        memScoped {
            val attr = alloc<pthread_mutexattr_t>()
            check(pthread_mutexattr_init(attr.ptr) == 0) { "pthread_mutexattr_init failed" }
            try {
                check(pthread_mutexattr_settype(attr.ptr, PTHREAD_MUTEX_RECURSIVE.toInt()) == 0) {
                    "pthread_mutexattr_settype failed"
                }
                check(pthread_mutex_init(mutex.ptr, attr.ptr) == 0) {
                    "pthread_mutex_init failed"
                }
                initialized = true
            } finally {
                pthread_mutexattr_destroy(attr.ptr)
            }
        }
    } finally {
        if (!initialized) {
            nativeHeap.free(mutex)
        }
    }
    return mutex.ptr
}

@PublishedApi
internal actual fun createPlatformLockHandle(): Any? =
    PosixLockHandle(PosixLockResource(allocateRecursiveMutex()))

@PublishedApi
internal actual fun lockPlatformHandle(handle: Any?) {
    pthread_mutex_lock((handle as PosixLockHandle).resource.mutex)
}

@PublishedApi
internal actual fun unlockPlatformHandle(handle: Any?) {
    pthread_mutex_unlock((handle as PosixLockHandle).resource.mutex)
}
