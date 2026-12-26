@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import com.nexustools.knode.api.KNodePerformance
import com.nexustools.knode.model.KNodePerformanceEntry
import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.JsException

@JsFun("() => globalThis.performance")
private external fun wGlobalPerf(): JsAny

@JsFun("(p) => Number(p.timeOrigin || 0)")
private external fun wPerfTimeOrigin(p: JsAny): Double

@JsFun("(p) => p.now()")
private external fun wPerfNow(p: JsAny): Double

@JsFun("(p, n) => p.mark(n)")
private external fun wPerfMark(p: JsAny, n: String): JsAny?

@JsFun("(p, n) => p.measure(n)")
private external fun wPerfMeasure1(p: JsAny, n: String): JsAny?

@JsFun("(p, n, s) => p.measure(n, s)")
private external fun wPerfMeasure2(p: JsAny, n: String, s: String): JsAny?

@JsFun("(p, n, s, e) => p.measure(n, s, e)")
private external fun wPerfMeasure3(p: JsAny, n: String, s: String, e: String): JsAny?

@JsFun("(p) => { p.clearMarks(); }")
private external fun wPerfClearMarks0(p: JsAny)

@JsFun("(p, n) => { p.clearMarks(n); }")
private external fun wPerfClearMarks1(p: JsAny, n: String)

@JsFun("(p) => { p.clearMeasures(); }")
private external fun wPerfClearMeasures0(p: JsAny)

@JsFun("(p, n) => { p.clearMeasures(n); }")
private external fun wPerfClearMeasures1(p: JsAny, n: String)

@JsFun("(p) => p.getEntries()")
private external fun wPerfGetEntries(p: JsAny): JsAny

@JsFun("(p, n) => p.getEntriesByName(n)")
private external fun wPerfGetEntriesByName1(p: JsAny, n: String): JsAny

@JsFun("(p, n, t) => p.getEntriesByName(n, t)")
private external fun wPerfGetEntriesByName2(p: JsAny, n: String, t: String): JsAny

@JsFun("(p, t) => p.getEntriesByType(t)")
private external fun wPerfGetEntriesByType(p: JsAny, t: String): JsAny

actual class Performance private constructor(
    internal val raw: JsAny
) : KNodePerformance {
    actual override val timeOrigin: Double get() = wPerfTimeOrigin(raw)
    actual override fun now(): Double = wPerfNow(raw)

    actual override fun mark(name: String): KNodePerformanceEntry =
        toEntry(wPerfMark(raw, name), fallbackName = name, fallbackType = "mark")

    actual override fun measure(name: String, startMark: String?, endMark: String?): KNodePerformanceEntry {
        val rawEntry = try {
            when {
                startMark != null && endMark != null -> wPerfMeasure3(raw, name, startMark, endMark)
                startMark != null -> wPerfMeasure2(raw, name, startMark)
                else -> wPerfMeasure1(raw, name)
            }
        } catch (ex: JsException) {
            throw KNodeJsInterop.mapJsException(ex, "ERR_SYNTAX_ERROR")
        }
        return toEntry(rawEntry, fallbackName = name, fallbackType = "measure")
    }

    actual override fun clearMarks(name: String?) {
        if (name == null) wPerfClearMarks0(raw) else wPerfClearMarks1(raw, name)
    }

    actual override fun clearMeasures(name: String?) {
        if (name == null) wPerfClearMeasures0(raw) else wPerfClearMeasures1(raw, name)
    }

    actual override fun getEntries(): List<KNodePerformanceEntry> =
        mapEntries(wPerfGetEntries(raw))

    actual override fun getEntriesByName(name: String, type: String?): List<KNodePerformanceEntry> =
        mapEntries(if (type == null) wPerfGetEntriesByName1(raw, name) else wPerfGetEntriesByName2(raw, name, type))

    actual override fun getEntriesByType(type: String): List<KNodePerformanceEntry> =
        mapEntries(wPerfGetEntriesByType(raw, type))

    private fun mapEntries(arr: JsAny): List<KNodePerformanceEntry> {
        val len = KNodeJsInterop.arrayLength(arr)
        return List(len) { i -> toEntry(KNodeJsInterop.arrayGet(arr, i), "", "") }
    }

    private fun toEntry(entry: JsAny?, fallbackName: String, fallbackType: String): KNodePerformanceEntry {
        if (entry == null || KNodeJsInterop.isNullOrUndefined(entry)) {
            return KNodePerformanceEntry(fallbackName, fallbackType, 0.0, 0.0)
        }
        val name = KNodeJsInterop.asString(KNodeJsInterop.getProp(entry, "name")) ?: fallbackName
        val type = KNodeJsInterop.asString(KNodeJsInterop.getProp(entry, "entryType")) ?: fallbackType
        val start = KNodeJsInterop.asDouble(KNodeJsInterop.getProp(entry, "startTime")) ?: 0.0
        val dur = KNodeJsInterop.asDouble(KNodeJsInterop.getProp(entry, "duration")) ?: 0.0
        return KNodePerformanceEntry(name, type, start, dur)
    }

    actual companion object {
        actual val global: Performance = Performance(wGlobalPerf())
    }
}
