@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.v8

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.toKString
import platform.posix._SC_PAGESIZE
import platform.posix._SC_PHYS_PAGES
import platform.posix.fclose
import platform.posix.fgets
import platform.posix.fopen
import platform.posix.sysconf

internal actual object NativeMemoryLimit {
    actual fun queryLimitBytes(): Long {
        val pages = sysconf(_SC_PHYS_PAGES)
        val pageSize = sysconf(_SC_PAGESIZE)
        val physMem = if (pages > 0L && pageSize > 0L) pages * pageSize else 0L
        val asLimit = readProcAddressSpaceLimitBytes()
        return when {
            physMem > 0L && asLimit > 0L -> minOf(physMem, asLimit)
            physMem > 0L -> physMem
            else -> asLimit
        }
    }

    private fun readProcAddressSpaceLimitBytes(): Long = memScoped {
        val fp = fopen("/proc/self/limits", "r") ?: return 0L
        try {
            val lineBuf = allocArray<ByteVar>(512)
            while (fgets(lineBuf, 512, fp) != null) {
                val line = lineBuf.toKString()
                if (line.startsWith("Max address space")) {
                    val softToken = line.removePrefix("Max address space").trim().substringBefore(' ').substringBefore('\t')
                    return softToken.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                }
            }
            0L
        } finally {
            fclose(fp)
        }
    }
}
