package com.nexustools.knode.api

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.model.KNodeV8HeapSpaceStatistics
import com.nexustools.knode.model.KNodeV8HeapStatistics
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:v8` module contract for heap introspection and structured serialization.
 */
interface KNodeV8Module : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.V8

    fun getHeapStatistics(): KNodeV8HeapStatistics
    fun getHeapSpaceStatistics(): List<KNodeV8HeapSpaceStatistics>
    fun serialize(value: Any?): KNodeBuffer
    fun deserialize(buffer: KNodeBuffer): Any?
    fun setFlagsFromString(flags: String)
    fun takeCoverage()
    fun stopCoverage()
}
