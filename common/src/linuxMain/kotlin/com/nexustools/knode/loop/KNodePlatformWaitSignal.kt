@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.loop

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.alloc
import kotlinx.cinterop.free
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.ptr
import platform.posix.CLOCK_MONOTONIC
import platform.posix.EINTR
import platform.posix.ETIMEDOUT
import platform.posix.clock_gettime
import platform.posix.pthread_cond_broadcast
import platform.posix.pthread_cond_destroy
import platform.posix.pthread_cond_init
import platform.posix.pthread_cond_t
import platform.posix.pthread_cond_timedwait
import platform.posix.pthread_cond_wait
import platform.posix.pthread_condattr_destroy
import platform.posix.pthread_condattr_init
import platform.posix.pthread_condattr_setclock
import platform.posix.pthread_condattr_t
import platform.posix.pthread_mutex_destroy
import platform.posix.pthread_mutex_init
import platform.posix.pthread_mutex_lock
import platform.posix.pthread_mutex_t
import platform.posix.pthread_mutex_unlock
import platform.posix.timespec
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.ref.createCleaner

private class LinuxWaitSignalResource(
    val mutex: CPointer<pthread_mutex_t>,
    val cond: CPointer<pthread_cond_t>
)

private fun allocateLinuxWaitSignalResource(): LinuxWaitSignalResource {
    val mutex = nativeHeap.alloc<pthread_mutex_t>()
    if (pthread_mutex_init(mutex.ptr, null) != 0) {
        nativeHeap.free(mutex)
        error("pthread_mutex_init failed")
    }
    val cond = nativeHeap.alloc<pthread_cond_t>()
    var condInitialized = false
    try {
        memScoped {
            val attr = alloc<pthread_condattr_t>()
            check(pthread_condattr_init(attr.ptr) == 0) { "pthread_condattr_init failed" }
            try {
                check(pthread_condattr_setclock(attr.ptr, CLOCK_MONOTONIC) == 0) {
                    "pthread_condattr_setclock(CLOCK_MONOTONIC) failed"
                }
                check(pthread_cond_init(cond.ptr, attr.ptr) == 0) {
                    "pthread_cond_init failed"
                }
                condInitialized = true
            } finally {
                pthread_condattr_destroy(attr.ptr)
            }
        }
    } finally {
        if (!condInitialized) {
            nativeHeap.free(cond)
            pthread_mutex_destroy(mutex.ptr)
            nativeHeap.free(mutex)
        }
    }
    return LinuxWaitSignalResource(mutex.ptr, cond.ptr)
}

internal actual class KNodePlatformWaitSignal actual constructor() {
    private val resource = allocateLinuxWaitSignalResource()

    @OptIn(ExperimentalNativeApi::class)
    private val cleaner = createCleaner(resource) { r ->
        pthread_cond_destroy(r.cond)
        pthread_mutex_destroy(r.mutex)
        nativeHeap.free(r.cond)
        nativeHeap.free(r.mutex)
    }

    private var signaled: Boolean = false

    actual fun signal() {
        val mutex = resource.mutex
        val cond = resource.cond
        pthread_mutex_lock(mutex)
        try {
            signaled = true
            pthread_cond_broadcast(cond)
        } finally {
            pthread_mutex_unlock(mutex)
        }
    }

    actual fun awaitMillis(timeoutMs: Long) {
        val mutex = resource.mutex
        val cond = resource.cond
        pthread_mutex_lock(mutex)
        try {
            if (signaled) {
                signaled = false
                return
            }
            if (timeoutMs == 0L) return
            if (timeoutMs < 0L) {
                while (!signaled) {
                    pthread_cond_wait(cond, mutex)
                }
            } else {
                memScoped {
                    val ts = alloc<timespec>()
                    check(clock_gettime(CLOCK_MONOTONIC, ts.ptr) == 0) {
                        "clock_gettime(CLOCK_MONOTONIC) failed"
                    }
                    val addSec = timeoutMs / 1_000L
                    val addNs = (timeoutMs % 1_000L) * 1_000_000L
                    val totalNs = ts.tv_nsec + addNs
                    ts.tv_sec += addSec + totalNs / 1_000_000_000L
                    ts.tv_nsec = totalNs % 1_000_000_000L
                    while (!signaled) {
                        val rc = pthread_cond_timedwait(cond, mutex, ts.ptr)
                        if (rc == ETIMEDOUT) break
                        if (rc != 0 && rc != EINTR) break
                    }
                }
            }
            signaled = false
        } finally {
            pthread_mutex_unlock(mutex)
        }
    }
}
