@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.location.internal

import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import platform.windows.FILETIME
import platform.windows.GetSystemTimeAsFileTime

private const val WIN32_EPOCH_DIFF_100NS = 116_444_736_000_000_000L

internal actual fun platformCurrentEpochMs(): Long = memScoped {
    val ft = alloc<FILETIME>()
    GetSystemTimeAsFileTime(ft.ptr)
    val raw100ns = (ft.dwHighDateTime.toLong() shl 32) or (ft.dwLowDateTime.toLong() and 0xFFFF_FFFFL)
    (raw100ns - WIN32_EPOCH_DIFF_100NS) / 10_000L
}
