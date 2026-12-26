@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import com.nexustools.knode.api.KNodePerformance
import com.nexustools.knode.model.KNodePerformanceEntry
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.unsafeCast

actual class Performance private constructor(
    internal val raw: JsAny
) : KNodePerformance {
    actual override val timeOrigin: Double
        get() {
            val d: dynamic = raw
            return (d.timeOrigin as? Number)?.toDouble() ?: 0.0
        }

    actual override fun now(): Double {
        val d: dynamic = raw
        return (d.now() as Number).toDouble()
    }

    actual override fun mark(name: String): KNodePerformanceEntry {
        val d: dynamic = raw
        return toEntry(d.mark(name), fallbackName = name, fallbackType = "mark")
    }

    actual override fun measure(name: String, startMark: String?, endMark: String?): KNodePerformanceEntry {
        val d: dynamic = raw
        val res: dynamic = try {
            when {
                startMark != null && endMark != null -> d.measure(name, startMark, endMark)
                startMark != null -> d.measure(name, startMark)
                else -> d.measure(name)
            }
        } catch (t: Throwable) {
            throw SyntaxError(t.message ?: "Performance measure failed", cause = t)
        }
        return toEntry(res, fallbackName = name, fallbackType = "measure")
    }

    actual override fun clearMarks(name: String?) {
        val d: dynamic = raw
        if (name == null) d.clearMarks() else d.clearMarks(name)
    }

    actual override fun clearMeasures(name: String?) {
        val d: dynamic = raw
        if (name == null) d.clearMeasures() else d.clearMeasures(name)
    }

    actual override fun getEntries(): List<KNodePerformanceEntry> {
        val d: dynamic = raw
        return mapEntries(d.getEntries())
    }

    actual override fun getEntriesByName(name: String, type: String?): List<KNodePerformanceEntry> {
        val d: dynamic = raw
        val arr = if (type == null) d.getEntriesByName(name) else d.getEntriesByName(name, type)
        return mapEntries(arr)
    }

    actual override fun getEntriesByType(type: String): List<KNodePerformanceEntry> {
        val d: dynamic = raw
        return mapEntries(d.getEntriesByType(type))
    }

    private fun mapEntries(arr: dynamic): List<KNodePerformanceEntry> {
        if (arr == null || arr === undefined) return emptyList()
        val len = (arr.length as Number).toInt()
        return List(len) { i -> toEntry(arr[i], fallbackName = "", fallbackType = "") }
    }

    private fun toEntry(rawEntry: dynamic, fallbackName: String, fallbackType: String): KNodePerformanceEntry {
        if (rawEntry == null || rawEntry === undefined) {
            return KNodePerformanceEntry(fallbackName, fallbackType, 0.0, 0.0)
        }
        return KNodePerformanceEntry(
            name = (rawEntry.name as? String) ?: fallbackName,
            entryType = (rawEntry.entryType as? String) ?: fallbackType,
            startTime = (rawEntry.startTime as? Number)?.toDouble() ?: 0.0,
            duration = (rawEntry.duration as? Number)?.toDouble() ?: 0.0
        )
    }

    actual companion object {
        actual val global: Performance = Performance(
            (js("globalThis.performance") as Any).unsafeCast<JsAny>()
        )
    }
}
