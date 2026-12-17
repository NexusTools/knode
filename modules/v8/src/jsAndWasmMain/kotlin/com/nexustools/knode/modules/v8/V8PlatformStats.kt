package com.nexustools.knode.modules.v8

import com.nexustools.knode.api.KNodeV8Module
import com.nexustools.knode.model.KNodeV8HeapSpaceStatistics
import com.nexustools.knode.model.KNodeV8HeapStatistics
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess

internal actual object V8PlatformStats {
    private fun registeredDelegate(): KNodeV8Module? {
        val mod = KNodeModuleRegistry.getOrNull(KNodeModuleId.V8) as? KNodeV8Module
        return if (mod != null && mod !== KNodeV8) mod else null
    }

    actual fun heapStatistics(): KNodeV8HeapStatistics {
        registeredDelegate()?.let { return it.getHeapStatistics() }
        val mem = KNodeProcess.memoryUsage()
        val total = maxOf(mem.heapTotal, mem.heapUsed)
        return KNodeV8HeapStatistics(
            totalHeapSize = total,
            totalHeapSizeExecutable = 0L,
            totalPhysicalSize = maxOf(mem.rss, total),
            totalAvailableSize = (total - mem.heapUsed).coerceAtLeast(0L),
            usedHeapSize = mem.heapUsed,
            heapSizeLimit = total,
            mallocedMemory = mem.external,
            peakMallocedMemory = mem.rss,
            externalMemory = mem.external
        )
    }

    actual fun heapSpaceStatistics(): List<KNodeV8HeapSpaceStatistics> {
        registeredDelegate()?.let { return it.getHeapSpaceStatistics() }
        val stats = heapStatistics()
        return listOf(
            KNodeV8HeapSpaceStatistics(
                spaceName = "js_heap",
                spaceSize = stats.totalHeapSize,
                spaceUsedSize = stats.usedHeapSize,
                spaceAvailableSize = stats.totalAvailableSize,
                physicalSpaceSize = stats.totalPhysicalSize
            )
        )
    }
}
