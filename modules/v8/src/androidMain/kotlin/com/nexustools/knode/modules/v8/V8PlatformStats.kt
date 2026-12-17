package com.nexustools.knode.modules.v8

import com.nexustools.knode.model.KNodeV8HeapSpaceStatistics
import com.nexustools.knode.model.KNodeV8HeapStatistics
import com.nexustools.knode.runtime.KNodeProcess

internal actual object V8PlatformStats {
    actual fun heapStatistics(): KNodeV8HeapStatistics {
        val rt = Runtime.getRuntime()
        val total = rt.totalMemory()
        val free = rt.freeMemory()
        val used = (total - free).coerceAtLeast(0L)
        val maxMem = rt.maxMemory().let { if (it == Long.MAX_VALUE) total else it }
        val procMem = KNodeProcess.memoryUsage()
        val effectiveTotal = maxOf(total, procMem.heapTotal)
        val effectiveUsed = maxOf(used, procMem.heapUsed)
        val effectiveLimit = maxOf(maxMem, effectiveTotal)
        val available = (effectiveLimit - effectiveUsed).coerceAtLeast(0L)
        return KNodeV8HeapStatistics(
            totalHeapSize = effectiveTotal,
            totalHeapSizeExecutable = 0L,
            totalPhysicalSize = maxOf(effectiveTotal, procMem.rss),
            totalAvailableSize = available,
            usedHeapSize = effectiveUsed,
            heapSizeLimit = effectiveLimit,
            mallocedMemory = procMem.external,
            peakMallocedMemory = procMem.rss,
            externalMemory = procMem.external
        )
    }

    actual fun heapSpaceStatistics(): List<KNodeV8HeapSpaceStatistics> {
        val stats = heapStatistics()
        return listOf(
            KNodeV8HeapSpaceStatistics(
                spaceName = "dalvik_heap",
                spaceSize = stats.totalHeapSize,
                spaceUsedSize = stats.usedHeapSize,
                spaceAvailableSize = stats.totalAvailableSize,
                physicalSpaceSize = stats.totalPhysicalSize
            )
        )
    }
}
