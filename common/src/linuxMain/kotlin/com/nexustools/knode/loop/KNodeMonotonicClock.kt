@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.loop

import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import platform.posix.CLOCK_MONOTONIC
import platform.posix.clock_gettime
import platform.posix.timespec

internal actual fun knodeMonotonicNanos(): Long = memScoped {
    val ts = alloc<timespec>()
    check(clock_gettime(CLOCK_MONOTONIC, ts.ptr) == 0) {
        "clock_gettime(CLOCK_MONOTONIC) failed"
    }
    ts.tv_sec * 1_000_000_000L + ts.tv_nsec
}
