package com.nexustools.knode.model

/**
 * V8-style heap memory summary returned by `v8.getHeapStatistics`.
 */
data class KNodeV8HeapStatistics(
    val totalHeapSize: Long,
    val totalHeapSizeExecutable: Long,
    val totalPhysicalSize: Long,
    val totalAvailableSize: Long,
    val usedHeapSize: Long,
    val heapSizeLimit: Long,
    val mallocedMemory: Long,
    val peakMallocedMemory: Long,
    val externalMemory: Long
)
