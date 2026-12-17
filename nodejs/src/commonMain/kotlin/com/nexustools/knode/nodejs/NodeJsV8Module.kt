@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeV8Module
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.model.KNodeV8HeapSpaceStatistics
import com.nexustools.knode.model.KNodeV8HeapStatistics
import kotlin.js.ExperimentalWasmJsInterop

/**
 * 1:1 lazy wrapper over Node.js `node:v8`.
 */
class NodeJsV8Module : KNodeV8Module {
    private var cached: NodeV8External? = null

    private inline fun raw(): NodeV8External =
        cached ?: loadNodeBuiltin<NodeV8External>("node:v8").also { cached = it }

    override fun getHeapStatistics(): KNodeV8HeapStatistics {
        val s = raw().getHeapStatistics()
        return KNodeV8HeapStatistics(
            totalHeapSize = s.total_heap_size.toLong(),
            totalHeapSizeExecutable = s.total_heap_size_executable.toLong(),
            totalPhysicalSize = s.total_physical_size.toLong(),
            totalAvailableSize = s.total_available_size.toLong(),
            usedHeapSize = s.used_heap_size.toLong(),
            heapSizeLimit = s.heap_size_limit.toLong(),
            mallocedMemory = s.malloced_memory.toLong(),
            peakMallocedMemory = s.peak_malloced_memory.toLong(),
            externalMemory = s.external_memory.toLong()
        )
    }

    override fun getHeapSpaceStatistics(): List<KNodeV8HeapSpaceStatistics> {
        val arr = raw().getHeapSpaceStatistics() ?: return emptyList()
        val len = jsArrayLength(arr)
        return List(len) { i ->
            val s = castJsAny<NodeV8HeapSpaceStatsExternal>(jsArrayGet(arr, i)!!)
            KNodeV8HeapSpaceStatistics(
                spaceName = s.space_name ?: "",
                spaceSize = s.space_size.toLong(),
                spaceUsedSize = s.space_used_size.toLong(),
                spaceAvailableSize = s.space_available_size.toLong(),
                physicalSpaceSize = s.physical_space_size.toLong()
            )
        }
    }

    override fun serialize(value: Any?): KNodeBuffer =
        NodeJsHelpers.toKNodeBufferAny(mapNodeError { raw().serialize(NodeJsHelpers.toJsValue(value)) })

    override fun deserialize(buffer: KNodeBuffer): Any? =
        NodeJsHelpers.fromJsStructuredValue(mapNodeError { raw().deserialize(kBufferToJsView(buffer)) })

    override fun setFlagsFromString(flags: String) {
        raw().setFlagsFromString(flags)
    }

    override fun takeCoverage() {
        raw().takeCoverage()
    }

    override fun stopCoverage() {
        raw().stopCoverage()
    }
}
