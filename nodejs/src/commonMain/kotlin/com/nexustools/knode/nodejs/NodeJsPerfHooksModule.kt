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
    private var cached: NodePerfHooksExternal? = null
    private var cachedPerf: KNodePerformance? = null

    private inline fun raw(): NodePerfHooksExternal =
        cached ?: loadNodeBuiltin<NodePerfHooksExternal>("node:perf_hooks").also { cached = it }

    override val performance: KNodePerformance
        get() = cachedPerf ?: NativePerformance(raw().performance).also { cachedPerf = it }

    override fun createObserver(callback: (List<KNodePerformanceEntry>) -> Unit): KNodePerformanceObserver {
        val cb = jsFn1 { list ->
            val rawEntries = list?.let { castJsAny<NodePerformanceEntryListExternal>(it).getEntries() }
            callback(mapEntries(rawEntries))
        }
        val observer = castJsAny<NodePerformanceObserverExternal>(jsConstruct1(raw().PerformanceObserver, cb))
        return NativeObserver(observer)
    }

    override fun monitorEventLoopDelay(resolutionMs: Int): KNodeEventLoopDelayMonitor {
        val opts = newJsObjectAs<NodeEventLoopDelayOptionsExternal>().apply { resolution = resolutionMs }
        return NativeDelayMonitor(mapNodeError { raw().monitorEventLoopDelay(opts) })
    }

    private fun mapEntries(rawArray: JsAny?): List<KNodePerformanceEntry> {
        if (rawArray == null || jsIsNullOrUndefined(rawArray)) return emptyList()
        val len = jsArrayLength(rawArray)
        return List(len) { i -> mapEntry(castJsAny(jsArrayGet(rawArray, i)!!)) }
    }

    private fun mapEntry(raw: NodePerformanceEntryExternal): KNodePerformanceEntry = KNodePerformanceEntry(
        name = raw.name ?: "",
        entryType = raw.entryType ?: "",
        startTime = jsAsDouble(raw.startTime) ?: 0.0,
        duration = jsAsDouble(raw.duration) ?: 0.0
    )

    private inner class NativePerformance(private val raw: NodePerformanceExternal) : KNodePerformance {
        override val timeOrigin: Double
            get() = jsAsDouble(raw.timeOrigin) ?: 0.0

        override fun now(): Double = raw.now()

        override fun mark(name: String): KNodePerformanceEntry =
            mapEntry(raw.mark(name))

        override fun measure(name: String, startMark: String?, endMark: String?): KNodePerformanceEntry =
            mapEntry(
                mapNodeError {
                    when {
                        startMark != null && endMark != null -> raw.measure(name, startMark, endMark)
                        startMark != null -> raw.measure(name, startMark)
                        else -> raw.measure(name)
                    }
                }
            )

        override fun clearMarks(name: String?) {
            if (name != null) raw.clearMarks(name) else raw.clearMarks()
        }

        override fun clearMeasures(name: String?) {
            if (name != null) raw.clearMeasures(name) else raw.clearMeasures()
        }

        override fun getEntries(): List<KNodePerformanceEntry> =
            mapEntries(raw.getEntries())

        override fun getEntriesByName(name: String, type: String?): List<KNodePerformanceEntry> =
            mapEntries(if (type != null) raw.getEntriesByName(name, type) else raw.getEntriesByName(name))

        override fun getEntriesByType(type: String): List<KNodePerformanceEntry> =
            mapEntries(raw.getEntriesByType(type))
    }

    private class NativeObserver(private val raw: NodePerformanceObserverExternal) : KNodePerformanceObserver {
        override var isDisposed: Boolean = false

        override fun observe(entryTypes: List<String>) {
            val opts = newJsObjectAs<NodePerformanceObserverOptionsExternal>().apply {
                this.entryTypes = NodeJsHelpers.toJsStringArray(entryTypes)
            }
            mapNodeError { raw.observe(opts) }
        }

        override fun disconnect() {
            if (!isDisposed) {
                isDisposed = true
                raw.disconnect()
            }
        }

        override fun dispose() {
            disconnect()
        }
    }

    private class NativeDelayMonitor(private val raw: NodeEventLoopDelayMonitorExternal) : KNodeEventLoopDelayMonitor {
        override var isDisposed: Boolean = false

        override val min: Long
            get() = jsAsDouble(raw.min)?.toLong() ?: 0L

        override val max: Long
            get() = jsAsDouble(raw.max)?.toLong() ?: 0L

        override val mean: Double
            get() = jsAsDouble(raw.mean) ?: 0.0

        override val stddev: Double
            get() = jsAsDouble(raw.stddev) ?: 0.0

        override fun enable(): Boolean = raw.enable()

        override fun disable(): Boolean = raw.disable()

        override fun reset() {
            raw.reset()
        }

        override fun percentile(percentile: Double): Long =
            jsAsDouble(raw.percentile(percentile))?.toLong() ?: 0L

        override fun dispose() {
            if (!isDisposed) {
                isDisposed = true
                disable()
            }
        }
    }
}
