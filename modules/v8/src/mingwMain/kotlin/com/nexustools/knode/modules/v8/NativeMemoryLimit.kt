@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.v8

import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.sizeOf
import platform.windows.GlobalMemoryStatusEx
import platform.windows.MEMORYSTATUSEX

internal actual object NativeMemoryLimit {
    actual fun queryLimitBytes(): Long = memScoped {
        val status = alloc<MEMORYSTATUSEX>()
        status.dwLength = sizeOf<MEMORYSTATUSEX>().toUInt()
        if (GlobalMemoryStatusEx(status.ptr) != 0) {
            status.ullTotalPhys.toLong().coerceAtLeast(0L)
        } else {
            0L
        }
    }
}
