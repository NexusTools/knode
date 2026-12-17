package com.nexustools.knode.modules.v8

import com.nexustools.knode.model.KNodeV8HeapSpaceStatistics
import com.nexustools.knode.model.KNodeV8HeapStatistics
import com.nexustools.knode.runtime.KNodeProcess
import java.lang.management.ManagementFactory
import java.lang.management.MemoryType

internal actual object V8PlatformStats {
    actual fun heapStatistics(): KNodeV8HeapStatistics {
        val memoryMxBean = ManagementFactory.getMemoryMXBean()
        val heapUsage = memoryMxBean.heapMemoryUsage
        val pools = ManagementFactory.getMemoryPoolMXBeans()
        val rt = Runtime.getRuntime()
        val procMem = KNodeProcess.memoryUsage()

        val rtTotal = rt.totalMemory()
        val rtUsed = (rtTotal - rt.freeMemory()).coerceAtLeast(0L)
        val rtMax = rt.maxMemory().let { if (it == Long.MAX_VALUE) rtTotal else it }

        val effectiveTotal = maxOf(heapUsage.committed.coerceAtLeast(0L), rtTotal, procMem.heapTotal)
        val effectiveUsed = maxOf(heapUsage.used.coerceAtLeast(0L), rtUsed, procMem.heapUsed)
        val effectiveLimit = if (heapUsage.max > 0L) maxOf(heapUsage.max, effectiveTotal) else maxOf(rtMax, effectiveTotal)
        val executableSize = pools
            .filter { it.type == MemoryType.NON_HEAP && it.name.contains("code", ignoreCase = true) }
            .sumOf { it.usage.committed.coerceAtLeast(0L) }
        val nonHeapCommitted = memoryMxBean.nonHeapMemoryUsage.committed.coerceAtLeast(0L)
        val peakNonHeap = pools
            .filter { it.type == MemoryType.NON_HEAP }
            .sumOf { (it.peakUsage?.used ?: 0L).coerceAtLeast(0L) }

        return KNodeV8HeapStatistics(
            totalHeapSize = effectiveTotal,
            totalHeapSizeExecutable = executableSize,
            totalPhysicalSize = maxOf(effectiveTotal, procMem.rss),
            totalAvailableSize = (effectiveLimit - effectiveUsed).coerceAtLeast(0L),
            usedHeapSize = effectiveUsed,
            heapSizeLimit = effectiveLimit,
            mallocedMemory = maxOf(procMem.external, nonHeapCommitted),
            peakMallocedMemory = maxOf(procMem.rss, peakNonHeap),
            externalMemory = procMem.external
        )
    }

    actual fun heapSpaceStatistics(): List<KNodeV8HeapSpaceStatistics> {
        val heapPools = ManagementFactory.getMemoryPoolMXBeans()
            .filter { it.type == MemoryType.HEAP }
        if (heapPools.isNotEmpty()) {
            return heapPools.map { pool ->
                val usage = pool.usage
                val committed = usage.committed.coerceAtLeast(0L)
                val used = usage.used.coerceAtLeast(0L)
                val max = if (usage.max > 0L) maxOf(usage.max, committed) else committed
                KNodeV8HeapSpaceStatistics(
                    spaceName = pool.name,
                    spaceSize = committed,
                    spaceUsedSize = used,
                    spaceAvailableSize = (max - used).coerceAtLeast(0L),
                    physicalSpaceSize = committed
                )
            }
        }
        val stats = heapStatistics()
        return listOf(
            KNodeV8HeapSpaceStatistics(
                spaceName = "jvm_heap",
                spaceSize = stats.totalHeapSize,
                spaceUsedSize = stats.usedHeapSize,
                spaceAvailableSize = stats.totalAvailableSize,
                physicalSpaceSize = stats.totalPhysicalSize
            )
        )
    }
}
