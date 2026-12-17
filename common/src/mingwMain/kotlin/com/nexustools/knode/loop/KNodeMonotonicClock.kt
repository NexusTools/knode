@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.loop

import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import platform.windows.LARGE_INTEGER
import platform.windows.QueryPerformanceCounter
import platform.windows.QueryPerformanceFrequency

private val win32QpcFrequency: Long = memScoped {
    val freq = alloc<LARGE_INTEGER>()
    if (QueryPerformanceFrequency(freq.ptr) != 0 && freq.QuadPart > 0L) {
        freq.QuadPart
    } else {
        10_000_000L
    }
}

internal actual fun knodeMonotonicNanos(): Long = memScoped {
    val counter = alloc<LARGE_INTEGER>()
    check(QueryPerformanceCounter(counter.ptr) != 0) {
        "QueryPerformanceCounter failed"
    }
    val ticks = counter.QuadPart
    val freq = win32QpcFrequency
    (ticks / freq) * 1_000_000_000L + ((ticks % freq) * 1_000_000_000L) / freq
}
