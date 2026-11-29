package com.nexustools.knode.model

/**
 * Individual heap space usage statistics returned by `v8.getHeapSpaceStatistics`.
 */
data class KNodeV8HeapSpaceStatistics(
    val spaceName: String,
    val spaceSize: Long,
    val spaceUsedSize: Long,
    val spaceAvailableSize: Long,
    val physicalSpaceSize: Long
)
