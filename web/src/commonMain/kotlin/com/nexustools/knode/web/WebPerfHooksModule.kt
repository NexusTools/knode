@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.web

import com.nexustools.knode.api.KNodeEventLoopDelayMonitor
import com.nexustools.knode.api.KNodePerfHooksModule
import com.nexustools.knode.api.KNodePerformance
import com.nexustools.knode.api.KNodePerformanceObserver
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.model.KNodePerformanceEntry
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 Web `globalThis.performance` and `PerformanceObserver` implementation for `node:perf_hooks`.
 */
class WebPerfHooksModule : KNodePerfHooksModule {
    override val performance: KNodePerformance = BrowserPerformance()

    override fun createObserver(callback: (List<KNodePerformanceEntry>) -> Unit): KNodePerformanceObserver {
        val rawObs = WebPlatformBridge.createPerformanceObserver { rawEntries ->
            callback(rawEntries.map(::mapEntry))
        }
        return BrowserPerfObserver(rawObs)
    }

    override fun monitorEventLoopDelay(resolutionMs: Int): KNodeEventLoopDelayMonitor =
        throw KNodeUnsupportedCapabilityException(
            capability = "perf_hooks.monitorEventLoopDelay",
            message = "libuv event loop delay histograms are not available in browser environments"
        )

    private fun mapEntry(raw: JsAny): KNodePerformanceEntry = KNodePerformanceEntry(
        name = WebPlatformBridge.asString(WebPlatformBridge.getProp(raw, "name")) ?: "",
        entryType = WebPlatformBridge.asString(WebPlatformBridge.getProp(raw, "entryType")) ?: "",
        startTime = WebPlatformBridge.asDouble(WebPlatformBridge.getProp(raw, "startTime")) ?: 0.0,
        duration = WebPlatformBridge.asDouble(WebPlatformBridge.getProp(raw, "duration")) ?: 0.0
    )

    private fun mapEntryArray(arr: JsAny?): List<KNodePerformanceEntry> {
        if (arr == null || WebPlatformBridge.isNullOrUndefined(arr)) return emptyList()
        val len = WebPlatformBridge.arrayLength(arr)
        return List(len) { i -> mapEntry(WebPlatformBridge.arrayGet(arr, i)!!) }
    }

    private inner class BrowserPerformance : KNodePerformance {
        private val rawPerf: JsAny
            get() = WebPlatformBridge.performanceObject()
                ?: throw KNodeUnsupportedCapabilityException("globalThis.performance is unavailable")

        override val timeOrigin: Double
            get() = WebPlatformBridge.performanceTimeOrigin()

        override fun now(): Double = WebPlatformBridge.performanceNow()

        override fun mark(name: String): KNodePerformanceEntry {
            val res = WebPlatformBridge.call1(rawPerf, "mark", WebPlatformBridge.fromString(name))
            if (res != null && !WebPlatformBridge.isNullOrUndefined(res)) {
                return mapEntry(res)
            }
            return KNodePerformanceEntry(name = name, entryType = "mark", startTime = now(), duration = 0.0)
        }

        override fun measure(name: String, startMark: String?, endMark: String?): KNodePerformanceEntry {
            val res = when {
                startMark != null && endMark != null -> WebPlatformBridge.call3(
                    rawPerf,
                    "measure",
                    WebPlatformBridge.fromString(name),
                    WebPlatformBridge.fromString(startMark),
                    WebPlatformBridge.fromString(endMark)
                )
                startMark != null -> WebPlatformBridge.call2(
                    rawPerf,
                    "measure",
                    WebPlatformBridge.fromString(name),
                    WebPlatformBridge.fromString(startMark)
                )
                else -> WebPlatformBridge.call1(rawPerf, "measure", WebPlatformBridge.fromString(name))
            }
            if (res != null && !WebPlatformBridge.isNullOrUndefined(res)) {
                return mapEntry(res)
            }
            return getEntriesByName(name, "measure").lastOrNull()
                ?: KNodePerformanceEntry(name = name, entryType = "measure", startTime = now(), duration = 0.0)
        }

        override fun clearMarks(name: String?) {
            if (name != null) {
                WebPlatformBridge.call1(rawPerf, "clearMarks", WebPlatformBridge.fromString(name))
            } else {
                WebPlatformBridge.call0(rawPerf, "clearMarks")
            }
        }

        override fun clearMeasures(name: String?) {
            if (name != null) {
                WebPlatformBridge.call1(rawPerf, "clearMeasures", WebPlatformBridge.fromString(name))
            } else {
                WebPlatformBridge.call0(rawPerf, "clearMeasures")
            }
        }

        override fun getEntries(): List<KNodePerformanceEntry> =
            mapEntryArray(WebPlatformBridge.call0(rawPerf, "getEntries"))

        override fun getEntriesByName(name: String, type: String?): List<KNodePerformanceEntry> {
            val res = if (type != null) {
                WebPlatformBridge.call2(
                    rawPerf,
                    "getEntriesByName",
                    WebPlatformBridge.fromString(name),
                    WebPlatformBridge.fromString(type)
                )
            } else {
                WebPlatformBridge.call1(rawPerf, "getEntriesByName", WebPlatformBridge.fromString(name))
            }
            return mapEntryArray(res)
        }

        override fun getEntriesByType(type: String): List<KNodePerformanceEntry> =
            mapEntryArray(WebPlatformBridge.call1(rawPerf, "getEntriesByType", WebPlatformBridge.fromString(type)))
    }

    private class BrowserPerfObserver(private val raw: JsAny) : KNodePerformanceObserver {
        override var isDisposed: Boolean = false

        override fun observe(entryTypes: List<String>) {
            val opts = WebPlatformBridge.newObject()
            WebPlatformBridge.setProp(opts, "entryTypes", WebHelpers.toJsStringArray(entryTypes))
            WebPlatformBridge.call1(raw, "observe", opts)
        }

        override fun disconnect() {
            if (!isDisposed) {
                isDisposed = true
                WebPlatformBridge.call0(raw, "disconnect")
            }
        }

        override fun dispose() {
            disconnect()
        }
    }
}
