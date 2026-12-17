package com.nexustools.knode.modules.v8

import com.nexustools.knode.model.KNodeV8HeapSpaceStatistics
import com.nexustools.knode.model.KNodeV8HeapStatistics
import com.nexustools.knode.runtime.KNodeProcess

internal actual object V8PlatformStats {
    actual fun heapStatistics(): KNodeV8HeapStatistics {
        val mem = KNodeProcess.memoryUsage()
        val total = maxOf(mem.heapTotal, mem.heapUsed)
        val osLimit = NativeMemoryLimit.queryLimitBytes()
        val limit = if (osLimit > 0L) maxOf(osLimit, total) else total
        return KNodeV8HeapStatistics(
            totalHeapSize = total,
            totalHeapSizeExecutable = 0L,
            totalPhysicalSize = maxOf(mem.rss, total),
            totalAvailableSize = (limit - mem.heapUsed).coerceAtLeast(0L),
            usedHeapSize = mem.heapUsed,
            heapSizeLimit = limit,
            mallocedMemory = mem.external,
            peakMallocedMemory = mem.rss,
            externalMemory = mem.external
        )
    }

    actual fun heapSpaceStatistics(): List<KNodeV8HeapSpaceStatistics> {
        val stats = heapStatistics()
        return listOf(
            KNodeV8HeapSpaceStatistics(
                spaceName = "native_heap",
                spaceSize = stats.totalHeapSize,
                spaceUsedSize = stats.usedHeapSize,
                spaceAvailableSize = stats.totalAvailableSize,
                physicalSpaceSize = stats.totalPhysicalSize
            )
        )
    }
}
