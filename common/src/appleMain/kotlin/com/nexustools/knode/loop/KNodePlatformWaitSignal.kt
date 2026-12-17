@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.loop

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.alloc
import kotlinx.cinterop.free
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.ptr
import platform.posix.ETIMEDOUT
import platform.posix.pthread_cond_broadcast
import platform.posix.pthread_cond_destroy
import platform.posix.pthread_cond_init
import platform.posix.pthread_cond_t
import platform.posix.pthread_cond_timedwait_relative_np
import platform.posix.pthread_cond_wait
import platform.posix.pthread_mutex_destroy
import platform.posix.pthread_mutex_init
import platform.posix.pthread_mutex_lock
import platform.posix.pthread_mutex_t
import platform.posix.pthread_mutex_unlock
import platform.posix.timespec
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.ref.createCleaner
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

private class AppleWaitSignalResource(
    val mutex: CPointer<pthread_mutex_t>,
    val cond: CPointer<pthread_cond_t>
)

private fun allocateAppleWaitSignalResource(): AppleWaitSignalResource {
    val mutex = nativeHeap.alloc<pthread_mutex_t>()
    if (pthread_mutex_init(mutex.ptr, null) != 0) {
        nativeHeap.free(mutex)
        error("pthread_mutex_init failed")
    }
    val cond = nativeHeap.alloc<pthread_cond_t>()
    if (pthread_cond_init(cond.ptr, null) != 0) {
        nativeHeap.free(cond)
        pthread_mutex_destroy(mutex.ptr)
        nativeHeap.free(mutex)
        error("pthread_cond_init failed")
    }
    return AppleWaitSignalResource(mutex.ptr, cond.ptr)
}

internal actual class KNodePlatformWaitSignal actual constructor() {
    private val resource = allocateAppleWaitSignalResource()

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
                val deadline = TimeSource.Monotonic.markNow() + timeoutMs.milliseconds
                memScoped {
                    val relTs = alloc<timespec>()
                    while (!signaled) {
                        val remainingNs = (-deadline.elapsedNow()).inWholeNanoseconds
                        if (remainingNs <= 0L) break
                        relTs.tv_sec = remainingNs / 1_000_000_000L
                        relTs.tv_nsec = remainingNs % 1_000_000_000L
                        val rc = pthread_cond_timedwait_relative_np(cond, mutex, relTs.ptr)
                        if (rc == ETIMEDOUT) break
                    }
                }
            }
            signaled = false
        } finally {
            pthread_mutex_unlock(mutex)
        }
    }
}
