@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeEventLoopDelayMonitor
import com.nexustools.knode.api.KNodePerfHooksModule
import com.nexustools.knode.api.KNodePerformance
import com.nexustools.knode.api.KNodePerformanceObserver
import com.nexustools.knode.model.KNodePerformanceEntry
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:perf_hooks`.
 */
class NodeJsPerfHooksModule : KNodePerfHooksModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:perf_hooks")
    }

    override val performance: KNodePerformance by lazy {
        NativePerformance(NodeJsModuleBridge.getProp(rawModule, "performance")!!)
    }

    override fun createObserver(callback: (List<KNodePerformanceEntry>) -> Unit): KNodePerformanceObserver {
        val cb = NodeJsModuleBridge.fn1 { list ->
            val rawEntries = list?.let { NodeJsModuleBridge.call0(it, "getEntries") }
            callback(mapEntries(rawEntries))
        }
        val raw = NodeJsModuleBridge.construct1(rawModule, "PerformanceObserver", cb)
        return NativeObserver(raw)
    }

    override fun monitorEventLoopDelay(resolutionMs: Int): KNodeEventLoopDelayMonitor {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "resolution", NodeJsModuleBridge.fromInt(resolutionMs))
        val raw = NodeJsModuleBridge.call1(rawModule, "monitorEventLoopDelay", opts)!!
        return NativeDelayMonitor(raw)
    }

    private fun mapEntries(rawArray: JsAny?): List<KNodePerformanceEntry> {
        if (rawArray == null || NodeJsModuleBridge.isNullOrUndefined(rawArray)) return emptyList()
        val len = NodeJsModuleBridge.arrayLength(rawArray)
        return List(len) { i -> mapEntry(NodeJsModuleBridge.arrayGet(rawArray, i)!!) }
    }

    private fun mapEntry(raw: JsAny): KNodePerformanceEntry = KNodePerformanceEntry(
        name = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, "name")) ?: "",
        entryType = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, "entryType")) ?: "",
        startTime = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "startTime")) ?: 0.0,
        duration = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "duration")) ?: 0.0
    )

    private inner class NativePerformance(private val raw: JsAny) : KNodePerformance {
        override val timeOrigin: Double
            get() = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "timeOrigin")) ?: 0.0

        override fun now(): Double =
            NodeJsModuleBridge.asDouble(NodeJsModuleBridge.call0(raw, "now")) ?: 0.0

        override fun mark(name: String): KNodePerformanceEntry =
            mapEntry(NodeJsModuleBridge.call1(raw, "mark", NodeJsModuleBridge.fromString(name))!!)

        override fun measure(name: String, startMark: String?, endMark: String?): KNodePerformanceEntry {
            val res = when {
                startMark != null && endMark != null -> NodeJsModuleBridge.call3(
                    raw,
                    "measure",
                    NodeJsModuleBridge.fromString(name),
                    NodeJsModuleBridge.fromString(startMark),
                    NodeJsModuleBridge.fromString(endMark)
                )
                startMark != null -> NodeJsModuleBridge.call2(
                    raw,
                    "measure",
                    NodeJsModuleBridge.fromString(name),
                    NodeJsModuleBridge.fromString(startMark)
                )
                else -> NodeJsModuleBridge.call1(raw, "measure", NodeJsModuleBridge.fromString(name))
            }
            return mapEntry(res!!)
        }

        override fun clearMarks(name: String?) {
            if (name != null) {
                NodeJsModuleBridge.call1(raw, "clearMarks", NodeJsModuleBridge.fromString(name))
            } else {
                NodeJsModuleBridge.call0(raw, "clearMarks")
            }
        }

        override fun clearMeasures(name: String?) {
            if (name != null) {
                NodeJsModuleBridge.call1(raw, "clearMeasures", NodeJsModuleBridge.fromString(name))
            } else {
                NodeJsModuleBridge.call0(raw, "clearMeasures")
            }
        }

        override fun getEntries(): List<KNodePerformanceEntry> =
            mapEntries(NodeJsModuleBridge.call0(raw, "getEntries"))

        override fun getEntriesByName(name: String, type: String?): List<KNodePerformanceEntry> {
            val res = if (type != null) {
                NodeJsModuleBridge.call2(
                    raw,
                    "getEntriesByName",
                    NodeJsModuleBridge.fromString(name),
                    NodeJsModuleBridge.fromString(type)
                )
            } else {
                NodeJsModuleBridge.call1(raw, "getEntriesByName", NodeJsModuleBridge.fromString(name))
            }
            return mapEntries(res)
        }

        override fun getEntriesByType(type: String): List<KNodePerformanceEntry> =
            mapEntries(NodeJsModuleBridge.call1(raw, "getEntriesByType", NodeJsModuleBridge.fromString(type)))
    }

    private class NativeObserver(private val raw: JsAny) : KNodePerformanceObserver {
        override var isDisposed: Boolean = false

        override fun observe(entryTypes: List<String>) {
            val opts = NodeJsModuleBridge.newObject()
            NodeJsModuleBridge.setProp(opts, "entryTypes", NodeJsHelpers.toJsStringArray(entryTypes))
            NodeJsModuleBridge.call1(raw, "observe", opts)
        }

        override fun disconnect() {
            if (!isDisposed) {
                isDisposed = true
                NodeJsModuleBridge.call0(raw, "disconnect")
            }
        }

        override fun dispose() {
            disconnect()
        }
    }

    private class NativeDelayMonitor(private val raw: JsAny) : KNodeEventLoopDelayMonitor {
        override var isDisposed: Boolean = false

        override val min: Long
            get() = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "min"))?.toLong() ?: 0L

        override val max: Long
            get() = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "max"))?.toLong() ?: 0L

        override val mean: Double
            get() = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "mean")) ?: 0.0

        override val stddev: Double
            get() = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "stddev")) ?: 0.0

        override fun enable(): Boolean =
            NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.call0(raw, "enable")) ?: false

        override fun disable(): Boolean =
            NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.call0(raw, "disable")) ?: false

        override fun reset() {
            NodeJsModuleBridge.call0(raw, "reset")
        }

        override fun percentile(percentile: Double): Long =
            NodeJsModuleBridge.asDouble(
                NodeJsModuleBridge.call1(raw, "percentile", NodeJsModuleBridge.fromDouble(percentile))
            )?.toLong() ?: 0L

        override fun dispose() {
            if (!isDisposed) {
                isDisposed = true
                disable()
            }
        }
    }
}
