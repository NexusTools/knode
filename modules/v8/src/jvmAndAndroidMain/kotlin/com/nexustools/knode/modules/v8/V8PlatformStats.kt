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
        val available = (maxMem - effectiveUsed).coerceAtLeast(0L)
        return KNodeV8HeapStatistics(
            totalHeapSize = effectiveTotal,
            totalHeapSizeExecutable = 0L,
            totalPhysicalSize = maxOf(effectiveTotal, procMem.rss),
            totalAvailableSize = available,
            usedHeapSize = effectiveUsed,
            heapSizeLimit = maxMem,
            mallocedMemory = procMem.external,
            peakMallocedMemory = procMem.rss,
            externalMemory = procMem.external
        )
    }

    actual fun heapSpaceStatistics(): List<KNodeV8HeapSpaceStatistics> {
        val stats = heapStatistics()
        val halfTotal = stats.totalHeapSize / 2L
        val halfUsed = stats.usedHeapSize / 2L
        return listOf(
            KNodeV8HeapSpaceStatistics(
                spaceName = "new_space",
                spaceSize = halfTotal,
                spaceUsedSize = halfUsed,
                spaceAvailableSize = (halfTotal - halfUsed).coerceAtLeast(0L),
                physicalSpaceSize = halfTotal
            ),
            KNodeV8HeapSpaceStatistics(
                spaceName = "old_space",
                spaceSize = stats.totalHeapSize - halfTotal,
                spaceUsedSize = stats.usedHeapSize - halfUsed,
                spaceAvailableSize = stats.totalAvailableSize,
                physicalSpaceSize = stats.totalPhysicalSize - halfTotal
            )
        )
    }
}
