package com.nexustools.knode.modules.v8

import com.nexustools.knode.model.KNodeV8HeapSpaceStatistics
import com.nexustools.knode.model.KNodeV8HeapStatistics

internal expect object V8PlatformStats {
    fun heapStatistics(): KNodeV8HeapStatistics
    fun heapSpaceStatistics(): List<KNodeV8HeapSpaceStatistics>
}
