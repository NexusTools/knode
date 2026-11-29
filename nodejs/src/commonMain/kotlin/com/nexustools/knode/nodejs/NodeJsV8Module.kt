@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeV8Module
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.model.KNodeV8HeapSpaceStatistics
import com.nexustools.knode.model.KNodeV8HeapStatistics
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:v8`.
 */
class NodeJsV8Module : KNodeV8Module {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:v8")
    }

    override fun getHeapStatistics(): KNodeV8HeapStatistics {
        val raw = NodeJsModuleBridge.call0(rawModule, "getHeapStatistics")!!
        return KNodeV8HeapStatistics(
            totalHeapSize = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "total_heap_size"))?.toLong() ?: 0L,
            totalHeapSizeExecutable = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "total_heap_size_executable"))?.toLong() ?: 0L,
            totalPhysicalSize = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "total_physical_size"))?.toLong() ?: 0L,
            totalAvailableSize = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "total_available_size"))?.toLong() ?: 0L,
            usedHeapSize = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "used_heap_size"))?.toLong() ?: 0L,
            heapSizeLimit = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "heap_size_limit"))?.toLong() ?: 0L,
            mallocedMemory = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "malloced_memory"))?.toLong() ?: 0L,
            peakMallocedMemory = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "peak_malloced_memory"))?.toLong() ?: 0L,
            externalMemory = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "external_memory"))?.toLong() ?: 0L
        )
    }

    override fun getHeapSpaceStatistics(): List<KNodeV8HeapSpaceStatistics> {
        val arr = NodeJsModuleBridge.call0(rawModule, "getHeapSpaceStatistics") ?: return emptyList()
        val len = NodeJsModuleBridge.arrayLength(arr)
        return List(len) { i ->
            val raw = NodeJsModuleBridge.arrayGet(arr, i)!!
            KNodeV8HeapSpaceStatistics(
                spaceName = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, "space_name")) ?: "",
                spaceSize = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "space_size"))?.toLong() ?: 0L,
                spaceUsedSize = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "space_used_size"))?.toLong() ?: 0L,
                spaceAvailableSize = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "space_available_size"))?.toLong() ?: 0L,
                physicalSpaceSize = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "physical_space_size"))?.toLong() ?: 0L
            )
        }
    }

    override fun serialize(value: Any?): KNodeBuffer {
        val jsVal = NodeJsHelpers.toJsValue(value)
        val raw = NodeJsModuleBridge.call1(rawModule, "serialize", jsVal)
        return NodeJsHelpers.toKNodeBufferAny(raw)
    }

    override fun deserialize(buffer: KNodeBuffer): Any? {
        val raw = NodeJsModuleBridge.call1(rawModule, "deserialize", NodeJsModuleBridge.toUint8Array(buffer))
        return NodeJsHelpers.fromJsValue(raw)
    }

    override fun setFlagsFromString(flags: String) {
        NodeJsModuleBridge.call1(rawModule, "setFlagsFromString", NodeJsModuleBridge.fromString(flags))
    }

    override fun takeCoverage() {
        NodeJsModuleBridge.call0(rawModule, "takeCoverage")
    }

    override fun stopCoverage() {
        NodeJsModuleBridge.call0(rawModule, "stopCoverage")
    }
}
