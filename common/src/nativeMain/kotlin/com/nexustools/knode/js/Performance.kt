package com.nexustools.knode.js

import com.nexustools.knode.api.KNodePerformance
import com.nexustools.knode.model.KNodePerformanceEntry

actual class Performance private constructor() : KNodePerformance {
    private val state = SystemPerformanceState()

    actual override val timeOrigin: Double get() = state.timeOrigin
    actual override fun now(): Double = state.now()
    actual override fun mark(name: String): KNodePerformanceEntry = state.mark(name)
    actual override fun measure(name: String, startMark: String?, endMark: String?): KNodePerformanceEntry =
        state.measure(name, startMark, endMark)
    actual override fun clearMarks(name: String?) = state.clearMarks(name)
    actual override fun clearMeasures(name: String?) = state.clearMeasures(name)
    actual override fun getEntries(): List<KNodePerformanceEntry> = state.getEntries()
    actual override fun getEntriesByName(name: String, type: String?): List<KNodePerformanceEntry> =
        state.getEntriesByName(name, type)
    actual override fun getEntriesByType(type: String): List<KNodePerformanceEntry> =
        state.getEntriesByType(type)

    actual companion object {
        actual val global: Performance = Performance()
    }
}
