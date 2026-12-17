@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.v8

import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.value
import platform.darwin.sysctlbyname
import platform.posix.RLIMIT_AS
import platform.posix.RLIM_INFINITY
import platform.posix.getrlimit
import platform.posix.rlimit
import platform.posix.size_tVar

internal actual object NativeMemoryLimit {
    actual fun queryLimitBytes(): Long = memScoped {
        val sizeVar = alloc<ULongVar>()
        val lenVar = alloc<size_tVar>()
        lenVar.value = sizeOf<ULongVar>().convert()
        val hwMem = if (sysctlbyname("hw.memsize", sizeVar.ptr, lenVar.ptr, null, 0u) == 0) {
            sizeVar.value.toLong().coerceAtLeast(0L)
        } else {
            0L
        }
        val rlim = alloc<rlimit>()
        val inf = RLIM_INFINITY.toULong()
        val asLimit = if (getrlimit(RLIMIT_AS, rlim.ptr) == 0) {
            val cur = rlim.rlim_cur.toULong()
            if (cur != inf && cur > 0uL) cur.toLong().coerceAtLeast(0L) else 0L
        } else {
            0L
        }
        when {
            hwMem > 0L && asLimit > 0L -> minOf(hwMem, asLimit)
            hwMem > 0L -> hwMem
            else -> asLimit
        }
    }
}
